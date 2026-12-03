package io.lionweb.server.integration

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.lionweb.LionWebVersion
import io.lionweb.client.api.HistorySupport
import io.lionweb.client.api.RepositoryConfiguration
import io.lionweb.client.inmemory.InMemoryServer
import io.lionweb.serialization.data.MetaPointer
import io.lionweb.serialization.data.SerializedClassifierInstance
import io.lionweb.server.delta.WebSocketDeltaServer
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private const val REPO = "RoutingRepo"

/**
 * Tests the routing of the [WebSocketDeltaServer] at the wire level, with raw WebSocket clients
 * sending the messages defined by the delta protocol schema (commands do not carry the
 * participation id).
 */
class WebSocketRoutingTest {
    private lateinit var server: WebSocketDeltaServer
    private var port = 0
    private val clients = mutableListOf<RawClient>()

    private class RawClient(
        uri: URI,
    ) : WebSocketClient(uri) {
        val messages = LinkedBlockingQueue<JsonObject>()

        override fun onOpen(handshakedata: ServerHandshake) {}

        override fun onMessage(message: String) {
            messages.add(JsonParser.parseString(message).asJsonObject)
        }

        override fun onClose(
            code: Int,
            reason: String,
            remote: Boolean,
        ) {}

        override fun onError(ex: Exception) {}

        fun next(): JsonObject = messages.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("No message received")

        fun nothingMore() {
            assertNull(messages.poll(300, TimeUnit.MILLISECONDS))
        }

        fun query(json: String): JsonObject {
            send(json)
            return next()
        }

        fun signOn(clientId: String): String {
            val response =
                query(
                    """{"messageKind":"SignOnRequest","queryId":"q-$clientId","deltaProtocolVersion":"2026.1",""" +
                        """"clientId":"$clientId","repositoryId":"$REPO","additionalInfos":[]}""",
                )
            assertEquals("SignOnResponse", response["messageKind"].asString, response.toString())
            return response["participationId"].asString
        }

        fun subscribe(partition: String) {
            val response =
                query(
                    """{"messageKind":"SubscribeToPartitionContentsRequest","queryId":"s-$partition",""" +
                        """"partition":"$partition","additionalInfos":[]}""",
                )
            assertEquals("SubscribeToPartitionContentsResponse", response["messageKind"].asString, response.toString())
        }

        fun changeName(
            commandId: String,
            node: String,
            value: String,
        ) {
            send(
                """{"messageKind":"ChangeProperty","commandId":"$commandId","node":"$node",""" +
                    """"property":{"language":"r-lang","version":"1","key":"name"},"newValue":"$value",""" +
                    """"additionalInfos":[]}""",
            )
        }
    }

    @BeforeEach
    fun setUp() {
        val inMemoryServer = InMemoryServer()
        inMemoryServer.createRepository(RepositoryConfiguration(REPO, LionWebVersion.v2024_1, HistorySupport.DISABLED))
        val partitionClassifier = MetaPointer.get("r-lang", "1", "Partition")
        // ChangeProperty requires the property to be set
        val name = MetaPointer.get("r-lang", "1", "name")
        inMemoryServer.createPartitionFromChunk(
            REPO,
            listOf("p", "q").map { id ->
                SerializedClassifierInstance(id, partitionClassifier).apply { setPropertyValue(name, id) }
            },
        )
        port = ServerSocket(0).use { it.localPort }
        server = WebSocketDeltaServer(port, inMemoryServer, REPO)
        server.isReuseAddr = true
        server.start()
        server.awaitStart()
    }

    @AfterEach
    fun tearDown() {
        clients.forEach { it.closeBlocking() }
        server.stop(1000)
    }

    private fun connect(): RawClient {
        val client = RawClient(URI("ws://localhost:$port"))
        assertTrue(client.connectBlocking(5, TimeUnit.SECONDS))
        clients += client
        return client
    }

    private fun messageKindsAndSequenceNumbers(event: JsonObject) = event["messageKind"].asString to event["sequenceNumber"].asInt

    @Test
    fun `events are routed to the sender and to the subscribers, numbered per participation`() {
        val sender = connect()
        val senderPid = sender.signOn("sender")
        val subscriber = connect()
        subscriber.signOn("subscriber")
        subscriber.subscribe("p")
        val notSubscribed = connect()
        notSubscribed.signOn("not-subscribed")

        sender.changeName("cmd-1", "p", "A")
        val own = sender.next()
        assertEquals("PropertyChanged" to 1, messageKindsAndSequenceNumbers(own))
        assertEquals(senderPid, own["originCommands"].asJsonArray[0].asJsonObject["participationId"].asString)
        assertEquals("PropertyChanged" to 1, messageKindsAndSequenceNumbers(subscriber.next()))

        sender.changeName("cmd-2", "q", "B")
        assertEquals("PropertyChanged" to 2, messageKindsAndSequenceNumbers(sender.next()))

        subscriber.changeName("cmd-1", "p", "C")
        assertEquals("PropertyChanged" to 2, messageKindsAndSequenceNumbers(subscriber.next()))

        notSubscribed.nothingMore()
        sender.nothingMore()
        subscriber.nothingMore()
    }

    @Test
    fun `commands without a participation are rejected`() {
        val client = connect()
        client.changeName("cmd-1", "p", "A")
        val error = client.next()
        assertEquals("ErrorEvent", error["messageKind"].asString)
        assertEquals("invalidParticipation", error["errorCode"].asString)
    }

    @Test
    fun `unknown message kinds are answered with an error`() {
        val client = connect()
        client.signOn("client")
        val response = client.query("""{"messageKind":"WhatIsThis","queryId":"q-x","additionalInfos":[]}""")
        assertEquals("ErrorResponse", response["messageKind"].asString)
        assertEquals("q-x", response["queryId"].asString)
        assertEquals("messageKindUnknown", response["errorCode"].asString)

        client.send("""{"messageKind":"WhatIsThat","commandId":"c-x","additionalInfos":[]}""")
        val event = client.next()
        assertEquals("ErrorEvent", event["messageKind"].asString)
        assertEquals("messageKindUnknown", event["errorCode"].asString)
        assertEquals(1, event["sequenceNumber"].asInt)
    }

    @Test
    fun `custom messages are answered with messageKindUnknown`() {
        val client = connect()
        val pid = client.signOn("client")
        val response =
            client.query("""{"messageKind":"Custom_myQuery","queryId":"q-c","myMember":1,"additionalInfos":[]}""")
        assertEquals("ErrorResponse", response["messageKind"].asString)
        assertEquals("q-c", response["queryId"].asString)
        assertEquals("messageKindUnknown", response["errorCode"].asString)

        client.send("""{"messageKind":"Custom_myCommand","commandId":"c-c","myMember":1,"additionalInfos":[]}""")
        val event = client.next()
        assertEquals("ErrorEvent", event["messageKind"].asString)
        assertEquals("messageKindUnknown", event["errorCode"].asString)
        val origin = event["originCommands"].asJsonArray[0].asJsonObject
        assertEquals(pid, origin["participationId"].asString)
        assertEquals("c-c", origin["commandId"].asString)
    }

    @Test
    fun `split commands are executed once their continued chunks are received`() {
        val client = connect()
        client.signOn("client")
        val partition = """{"language":"r-lang","version":"1","key":"Partition"}"""
        val children = """{"language":"r-lang","version":"1","key":"children"}"""
        client.send(
            """{"messageKind":"AddChild","commandId":"cmd-1","parent":"p","index":0,"containment":$children,""" +
                """"newChild":{"nodes":[{"id":"n","classifier":$partition,"properties":[],""" +
                """"containments":[{"containment":$children,"children":["n1"]}],"references":[],""" +
                """"annotations":[],"parent":"p"}]},"split":true,"additionalInfos":[]}""",
        )
        client.nothingMore()
        client.send(
            """{"messageKind":"ContinuedCommand","commandId":"cmd-1","continuedChunkCompleted":true,""" +
                """"continuedChunkSequenceNumber":1,"chunk":{"nodes":[{"id":"n1","classifier":$partition,""" +
                """"properties":[],"containments":[],"references":[],"annotations":[],"parent":"n"}]},""" +
                """"additionalInfos":[]}""",
        )
        val event = client.next()
        assertEquals("ChildAdded", event["messageKind"].asString, event.toString())
        assertFalse(event.has("split"))
        assertEquals(2, event["newChild"].asJsonObject["nodes"].asJsonArray.size())
    }

    @Test
    fun `composite commands produce composite events`() {
        val sender = connect()
        sender.signOn("sender")
        val subscriber = connect()
        subscriber.signOn("subscriber")
        subscriber.subscribe("p")
        val name = """{"language":"r-lang","version":"1","key":"title"}"""
        sender.send(
            """{"messageKind":"CompositeCommand","commandId":"cmd-1","parts":[""" +
                """{"messageKind":"AddProperty","commandId":"cmd-1-1","node":"p","property":$name,""" +
                """"newValue":"A","additionalInfos":[]},""" +
                """{"messageKind":"AddProperty","commandId":"cmd-1-2","node":"q","property":$name,""" +
                """"newValue":"B","additionalInfos":[]}],"additionalInfos":[]}""",
        )
        val all = sender.next()
        assertEquals("CompositeEvent" to 1, messageKindsAndSequenceNumbers(all))
        assertEquals(2, all["parts"].asJsonArray.size())
        val ofP = subscriber.next()
        assertEquals("CompositeEvent" to 1, messageKindsAndSequenceNumbers(ofP))
        val parts = ofP["parts"].asJsonArray
        assertEquals(1, parts.size())
        assertEquals("PropertyAdded" to 2, messageKindsAndSequenceNumbers(parts[0].asJsonObject))
    }

    @Test
    fun `sign on with unsupported version or unknown repository is rejected`() {
        val client = connect()
        val wrongVersion =
            client.query(
                """{"messageKind":"SignOnRequest","queryId":"q-1","deltaProtocolVersion":"1999.1",""" +
                    """"clientId":"c","repositoryId":"$REPO","additionalInfos":[]}""",
            )
        assertEquals("ErrorResponse", wrongVersion["messageKind"].asString)
        assertEquals("unsupportedProtocolVersion", wrongVersion["errorCode"].asString)

        val wrongRepository =
            client.query(
                """{"messageKind":"SignOnRequest","queryId":"q-2","deltaProtocolVersion":"2026.1",""" +
                    """"clientId":"c","repositoryId":"other","additionalInfos":[]}""",
            )
        assertEquals("ErrorResponse", wrongRepository["messageKind"].asString)
        assertEquals("unknownRepository", wrongRepository["errorCode"].asString)
    }

    @Test
    fun `a participation survives the connection and can be resumed`() {
        val first = connect()
        val pid = first.signOn("client")
        first.subscribe("p")
        val other = connect()
        other.signOn("other")
        other.changeName("cmd-1", "p", "A")
        assertEquals("PropertyChanged" to 1, messageKindsAndSequenceNumbers(first.next()))

        first.closeBlocking()
        other.changeName("cmd-2", "p", "B")
        // Consumed by "other", as sender
        other.next()
        other.next()

        val second = connect()
        val response =
            second.query(
                """{"messageKind":"ReconnectRequest","queryId":"r-1","deltaProtocolVersion":"2026.1",""" +
                    """"clientId":"client","repositoryId":"$REPO","participationId":"$pid",""" +
                    """"lastReceivedSequenceNumber":1,"additionalInfos":[]}""",
            )
        assertEquals("ReconnectResponse", response["messageKind"].asString, response.toString())
        // The event of cmd-2 is numbered only if it was sent before the server noticed the closing
        val lastSent = response["lastSentSequenceNumber"].asInt
        assertTrue(lastSent == 1 || lastSent == 2, response.toString())

        other.changeName("cmd-3", "p", "C")
        val event = second.next()
        assertEquals("PropertyChanged" to lastSent + 1, messageKindsAndSequenceNumbers(event))
        assertFalse(event.has("participationId"))
        assertNotNull(event["newValue"])
    }
}
