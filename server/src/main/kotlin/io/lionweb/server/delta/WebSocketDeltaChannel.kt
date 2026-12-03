package io.lionweb.server.delta

import io.lionweb.client.delta.DeltaChannel
import io.lionweb.client.delta.DeltaCommandReceiver
import io.lionweb.client.delta.DeltaEventReceiver
import io.lionweb.client.delta.DeltaMessageSerialization
import io.lionweb.client.delta.DeltaQueryReceiver
import io.lionweb.client.delta.DeltaQueryResponseReceiver
import io.lionweb.client.delta.SplitQueryResponses
import io.lionweb.client.delta.messages.DeltaCommand
import io.lionweb.client.delta.messages.DeltaEvent
import io.lionweb.client.delta.messages.DeltaQuery
import io.lionweb.client.delta.messages.DeltaQueryResponse
import io.lionweb.client.delta.messages.queries.CustomQuery
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Function

/**
 * A [DeltaChannel] backed by a WebSocket connection to a [WebSocketDeltaServer].
 *
 * - Queries are sent as plain serialized [DeltaQuery] JSON; the response is matched by `queryId`.
 * - Commands are sent as plain serialized [DeltaCommand] JSON: the server knows the participation
 *   from the connection, on which the client signed on or reconnected.
 * - Incoming messages are dispatched to registered [DeltaEventReceiver]s or to a waiting query
 *   future. Split query responses are reassembled from their `ContinuedQueryResponse`s before
 *   being dispatched; split events are reassembled by the [io.lionweb.client.delta.DeltaClient].
 */
class WebSocketDeltaChannel(
    serverUri: URI,
) : WebSocketClient(serverUri),
    DeltaChannel {
    private val serialization = DeltaMessageSerialization()

    private val eventReceivers = CopyOnWriteArrayList<DeltaEventReceiver>()
    private val queryResponseReceivers = CopyOnWriteArrayList<DeltaQueryResponseReceiver>()
    private val pendingQueries = ConcurrentHashMap<String, CompletableFuture<DeltaQueryResponse>>()
    private val nextQueryId = AtomicInteger(1)
    private val nextCommandId = AtomicInteger(1)
    private val splitResponses = SplitQueryResponses()

    override fun onOpen(handshake: ServerHandshake) {
        // connection ready
    }

    override fun onClose(
        code: Int,
        reason: String,
        remote: Boolean,
    ) {
        // cancel any pending query futures
        pendingQueries.values.forEach { it.cancel(true) }
        pendingQueries.clear()
        splitResponses.clear()
    }

    override fun onError(ex: Exception) {
        System.err.println("WebSocketDeltaChannel error: ${ex.message}")
        pendingQueries.values.forEach { it.completeExceptionally(ex) }
        pendingQueries.clear()
    }

    override fun onMessage(message: String) {
        var msg = serialization.deserialize(message) ?: return
        // Custom responses look like custom queries on the wire: the client only receives responses
        if (msg is CustomQuery) {
            msg = msg.toResponse()
        }
        if (msg is DeltaQueryResponse) {
            // Split responses are handed over only once reassembled from their continued chunks
            msg = splitResponses.receive(msg) ?: return
        }
        when (msg) {
            is DeltaQueryResponse -> {
                // Notify receivers BEFORE completing the future so that by the time
                // sendQuery() unblocks the client state (e.g. participationId) is set.
                // Use try/finally so the future is always completed even if a receiver
                // throws (e.g. DeltaClient throws UnsupportedOperationException for
                // ErrorResponse), which would otherwise cause sendQuery() to hang.
                try {
                    queryResponseReceivers.forEach { it.receiveQueryResponse(msg) }
                } catch (_: Exception) {
                } finally {
                    pendingQueries.remove(msg.queryId)?.complete(msg)
                }
            }
            is DeltaEvent -> {
                eventReceivers.forEach { it.receiveEvent(msg) }
            }
        }
    }

    // ── DeltaChannel ────────────────────────────────────────────────────────

    override fun sendQuery(queryProducer: Function<String, DeltaQuery>): DeltaQueryResponse? {
        val queryId = "q-${nextQueryId.getAndIncrement()}"
        val query = queryProducer.apply(queryId)
        val future = CompletableFuture<DeltaQueryResponse>()
        pendingQueries[queryId] = future
        send(serialization.serialize(query))
        return future.get(30, TimeUnit.SECONDS)
    }

    override fun sendCommand(
        participationId: String,
        commandProducer: Function<String, DeltaCommand>,
    ) {
        val commandId = "cmd-${nextCommandId.getAndIncrement()}"
        // The participation is bound to the connection: it is not part of the message
        send(serialization.serialize(commandProducer.apply(commandId)))
    }

    override fun sendEvent(eventProducer: Function<Int, DeltaEvent>) {
        // clients do not send events
    }

    override fun registerEventReceiver(r: DeltaEventReceiver) {
        eventReceivers.add(r)
    }

    override fun unregisterEventReceiver(r: DeltaEventReceiver) {
        eventReceivers.remove(r)
    }

    override fun registerCommandReceiver(r: DeltaCommandReceiver) {}

    override fun unregisterCommandReceiver(r: DeltaCommandReceiver) {}

    override fun registerQueryReceiver(r: DeltaQueryReceiver) {}

    override fun unregisterQueryReceiver(r: DeltaQueryReceiver) {}

    override fun registerQueryResponseReceiver(r: DeltaQueryResponseReceiver) {
        queryResponseReceivers.add(r)
    }

    override fun unregisterQueryResponseReceiver(r: DeltaQueryResponseReceiver) {
        queryResponseReceivers.remove(r)
    }
}
