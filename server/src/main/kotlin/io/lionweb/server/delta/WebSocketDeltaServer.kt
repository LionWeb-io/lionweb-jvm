package io.lionweb.server.delta

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.lionweb.client.delta.DeltaChannel
import io.lionweb.client.delta.DeltaCommandReceiver
import io.lionweb.client.delta.DeltaEventReceiver
import io.lionweb.client.delta.DeltaMessageSerialization
import io.lionweb.client.delta.DeltaQueryReceiver
import io.lionweb.client.delta.DeltaQueryResponseReceiver
import io.lionweb.client.delta.messages.CustomMessage
import io.lionweb.client.delta.messages.DeltaCommand
import io.lionweb.client.delta.messages.DeltaEvent
import io.lionweb.client.delta.messages.DeltaQuery
import io.lionweb.client.delta.messages.DeltaQueryResponse
import io.lionweb.client.delta.messages.events.StandardErrorCode
import io.lionweb.client.delta.messages.queries.ErrorResponse
import io.lionweb.client.inmemory.InMemoryServer
import io.lionweb.server.ui.MessageLog
import io.lionweb.server.ui.MessageLogEntry
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Function

/**
 * Accepts WebSocket connections from delta-protocol clients and connects each of them to an
 * [InMemoryServer].
 *
 * Each connection is a [ConnectionChannel] monitored by the [InMemoryServer]: the participation of
 * the client is bound to the connection by SignOn and Reconnect, so messages follow the delta
 * protocol schema and do not carry the participation id. Subscriptions, sequence numbers and event
 * routing are handled by the [InMemoryServer], which sends each event only through the connections
 * of the participations it is addressed to.
 */
class WebSocketDeltaServer(
    port: Int,
    private val inMemoryServer: InMemoryServer,
    private val repositoryName: String,
    val messageLog: MessageLog? = null,
) : WebSocketServer(InetSocketAddress(port)) {
    private val serialization = DeltaMessageSerialization()
    private val startLatch = CountDownLatch(1)
    private val startError = AtomicReference<Exception?>(null)
    private val channels = ConcurrentHashMap<WebSocket, ConnectionChannel>()

    override fun onOpen(
        conn: WebSocket,
        handshake: ClientHandshake,
    ) {
        val channel = ConnectionChannel(conn)
        channels[conn] = channel
        inMemoryServer.monitorDeltaChannel(repositoryName, channel)
    }

    override fun onClose(
        conn: WebSocket,
        code: Int,
        reason: String,
        remote: Boolean,
    ) {
        // The participation stays active, so that the client can resume it with a Reconnect
        channels.remove(conn)?.let { inMemoryServer.unmonitorDeltaChannel(it) }
    }

    override fun onMessage(
        conn: WebSocket,
        message: String,
    ) {
        val channel = channels[conn] ?: return
        val root =
            try {
                JsonParser.parseString(message).takeIf { it.isJsonObject }?.asJsonObject
            } catch (_: Exception) {
                null
            }
        val kind = root?.get("messageKind")?.takeIf { it.isJsonPrimitive }?.asString
        val targetClass = kind?.let { serialization.getClassForKind(it) }
        // Custom messages are handed over to the repository, which answers the ones it does not
        // understand with a messageKindUnknown error attributed to the query or command
        val isCustom = targetClass == null && kind != null && CustomMessage.isCustomMessageKind(kind)
        val isCommand =
            (targetClass != null && DeltaMessageSerialization.isCommandClass(targetClass)) ||
                (isCustom && root?.has("commandId") == true)
        val isQuery =
            (targetClass != null && DeltaMessageSerialization.isQueryClass(targetClass)) ||
                (isCustom && !isCommand && root?.has("queryId") == true)
        val category =
            when {
                isCommand -> "command"
                isQuery -> "query"
                else -> "unknown"
            }
        log(channel, "received", category, kind ?: "unknown", message)
        if (root == null || kind == null) {
            reportError(channel, root, StandardErrorCode.MESSAGE_SYNTAX_INCORRECT, "The message is not a delta message")
            return
        }
        if (!isCommand && !isQuery) {
            // Unknown kinds, and events or responses, which clients must not send
            reportError(channel, root, StandardErrorCode.MESSAGE_KIND_UNKNOWN, "Unknown message kind: $kind")
            return
        }
        val deserialized =
            try {
                serialization.deserialize(message)
            } catch (e: Exception) {
                reportError(channel, root, StandardErrorCode.MESSAGE_SYNTAX_INCORRECT, "Invalid $kind: ${e.message}")
                return
            }
        when (deserialized) {
            is DeltaCommand -> channel.commandReceiver?.receiveCommand(deserialized)
            is DeltaQuery -> {
                val response = channel.queryReceiver?.receiveQuery(deserialized) ?: return
                channel.sendMessage("response", response.javaClass.simpleName, serialization.serialize(response))
            }
        }
    }

    /**
     * Answers a message which could not be handled: with an [ErrorResponse] if it carries a query id,
     * otherwise with an error event sent to the participation of the connection.
     */
    private fun reportError(
        channel: ConnectionChannel,
        root: JsonObject?,
        errorCode: StandardErrorCode,
        message: String,
    ) {
        val queryId = root?.get("queryId")?.takeIf { it.isJsonPrimitive }?.asString
        if (queryId != null) {
            val response = ErrorResponse(queryId, errorCode, message)
            channel.sendMessage("response", response.javaClass.simpleName, serialization.serialize(response))
        } else {
            inMemoryServer.sendErrorEvent(channel, errorCode.code, message)
        }
    }

    private fun log(
        channel: ConnectionChannel,
        direction: String,
        category: String,
        messageKind: String,
        json: String,
    ) {
        messageLog?.add(
            MessageLogEntry(
                timestamp = System.currentTimeMillis(),
                direction = direction,
                category = category,
                messageKind = messageKind,
                clientId = inMemoryServer.getClientId(channel),
                participationId = inMemoryServer.getParticipationId(channel),
                json = json,
            ),
        )
    }

    override fun onError(
        conn: WebSocket?,
        ex: Exception,
    ) {
        if (conn == null) {
            // Server-level error (e.g. port already in use) — signal startup failure.
            startError.set(ex)
            startLatch.countDown()
        } else {
            System.err.println("WebSocket error on ${conn.remoteSocketAddress}: ${ex.message}")
        }
    }

    override fun onStart() {
        startLatch.countDown()
    }

    /**
     * Waits until the server has either bound successfully or failed, then throws if it failed.
     * Call this immediately after [start] to get a reliable "is it actually listening?" answer.
     */
    fun awaitStart(timeoutSeconds: Long = 5) {
        if (!startLatch.await(timeoutSeconds, TimeUnit.SECONDS)) {
            throw IllegalStateException("WebSocket server did not start within ${timeoutSeconds}s")
        }
        startError.get()?.let { throw IllegalStateException("WebSocket server failed to start: ${it.message}", it) }
    }

    /**
     * The server side of one WebSocket connection. The [InMemoryServer] sends through it the events
     * addressed to the participation bound to the connection.
     */
    inner class ConnectionChannel(
        private val conn: WebSocket,
    ) : DeltaChannel {
        var commandReceiver: DeltaCommandReceiver? = null
            private set
        var queryReceiver: DeltaQueryReceiver? = null
            private set

        fun sendMessage(
            category: String,
            messageKind: String,
            json: String,
        ) {
            log(this, "sent", category, messageKind, json)
            if (conn.isOpen) {
                conn.send(json)
            }
        }

        override fun sendEvent(
            participationId: String,
            event: DeltaEvent,
        ) {
            sendMessage("event", event.javaClass.simpleName, serialization.serialize(event))
        }

        override fun sendEvent(eventProducer: Function<Int, DeltaEvent>) {
            // Only used for events not belonging to any participation, numbered by the repository
            val event = eventProducer.apply(0)
            sendMessage("event", event.javaClass.simpleName, serialization.serialize(event))
        }

        override fun sendQuery(queryProducer: Function<String, DeltaQuery>): DeltaQueryResponse? =
            throw UnsupportedOperationException("The server does not send queries")

        override fun sendCommand(
            participationId: String,
            commandProducer: Function<String, DeltaCommand>,
        ): Unit = throw UnsupportedOperationException("The server does not send commands")

        override fun registerEventReceiver(r: DeltaEventReceiver) {}

        override fun unregisterEventReceiver(r: DeltaEventReceiver) {}

        override fun registerCommandReceiver(r: DeltaCommandReceiver) {
            commandReceiver = r
        }

        override fun unregisterCommandReceiver(r: DeltaCommandReceiver) {
            if (commandReceiver === r) commandReceiver = null
        }

        override fun registerQueryReceiver(r: DeltaQueryReceiver) {
            queryReceiver = r
        }

        override fun unregisterQueryReceiver(r: DeltaQueryReceiver) {
            if (queryReceiver === r) queryReceiver = null
        }

        override fun registerQueryResponseReceiver(r: DeltaQueryResponseReceiver) {}

        override fun unregisterQueryResponseReceiver(r: DeltaQueryResponseReceiver) {}
    }
}
