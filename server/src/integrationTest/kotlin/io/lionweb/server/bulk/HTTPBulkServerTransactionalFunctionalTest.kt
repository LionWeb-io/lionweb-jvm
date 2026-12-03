package io.lionweb.server.bulk

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.lionweb.LionWebVersion
import io.lionweb.client.api.HistorySupport
import io.lionweb.client.api.RepositoryConfiguration
import io.lionweb.serialization.LowLevelJsonSerialization
import io.lionweb.serialization.data.MetaPointer
import io.lionweb.serialization.data.SerializedClassifierInstance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/**
 * Checks that failing bulk commands are reported with the message kinds of the bulk API
 * specification, and leave the repository unchanged.
 */
class HTTPBulkServerTransactionalFunctionalTest : AbstractHTTPBulkServerFunctionalTest() {
    private val repo = "transactional"
    private val concept = MetaPointer.get("lang", "1", "Concept")
    private val containment = MetaPointer.get("lang", "1", "cont")
    private val http = HttpClient.newHttpClient()
    private val serialization = LowLevelJsonSerialization()

    @BeforeEach
    fun createRepository() {
        if (inMemoryServer.listRepositories().any { it.name == repo }) {
            inMemoryServer.deleteRepository(repo)
        }
        inMemoryServer.createRepository(RepositoryConfiguration(repo, LionWebVersion.v2024_1, HistorySupport.DISABLED))
        val response =
            post(
                "createPartitions",
                chunk(node("p1", null, "c1"), node("c1", "p1", "g1"), node("g1", "c1"), node("p2", null)),
            )
        assertEquals(true, response.get("success").asBoolean)
    }

    private fun node(
        id: String,
        parent: String?,
        vararg children: String,
    ): SerializedClassifierInstance {
        val n = SerializedClassifierInstance(id, concept)
        n.parentNodeID = parent
        if (children.isNotEmpty()) {
            n.unsafeAppendContainmentValue(containment, children.toList())
        }
        return n
    }

    private fun chunk(vararg nodes: SerializedClassifierInstance): String =
        serialization.serializeToJsonString(
            LowLevelJsonSerialization.groupNodesIntoSerializationBlock(nodes.toList(), LionWebVersion.v2024_1),
        )

    private fun post(
        command: String,
        body: String,
        query: String = "",
    ): JsonObject {
        val request =
            HttpRequest
                .newBuilder(URI("http://localhost:$serverPort/bulk/$command?repository=$repo$query"))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
        return JsonParser.parseString(http.send(request, HttpResponse.BodyHandlers.ofString()).body()).asJsonObject
    }

    private fun retrieveAll(): String = post("retrieve", """{"ids":["p1","p2"]}""").get("chunk").toString()

    private fun assertFailure(
        response: JsonObject,
        kind: String,
        dataKey: String? = null,
        dataValue: String? = null,
    ) {
        assertEquals(false, response.get("success").asBoolean, response.toString())
        val message = response.getAsJsonArray("messages")[0].asJsonObject
        assertEquals(kind, message.get("kind").asString, response.toString())
        if (dataKey != null) {
            assertEquals(dataValue, message.getAsJsonObject("data").get(dataKey).asString)
        }
    }

    @Test
    fun failingStoreIsReportedAndChangesNothing() {
        val before = retrieveAll()
        // c1 gets a new child (valid), g1 lists an unknown node (invalid)
        val response =
            post(
                "store",
                chunk(node("c1", "p1", "g1", "n"), node("n", "c1"), node("g1", "c1", "unknown")),
            )
        assertFailure(response, "ParentMissing", "nodeId", "unknown")
        assertEquals(before, retrieveAll())
    }

    @Test
    fun storeWithCycleOrTwoParentsIsReportedAndChangesNothing() {
        val before = retrieveAll()
        assertFailure(post("store", chunk(node("g1", "c1", "c1"), node("c1", "g1", "g1"))), "TreeCycle")
        assertFailure(
            post("store", chunk(node("p2", null, "g1"), node("c1", "p1", "g1"))),
            "NodeHasMultipleParents",
            "nodeId",
            "g1",
        )
        assertEquals(before, retrieveAll())
    }

    @Test
    fun createPartitionsOfExistingPartitionIsReportedAndChangesNothing() {
        val before = retrieveAll()
        val response = post("createPartitions", chunk(node("p3", null), node("p2", null)))
        assertFailure(response, "PartitionAlreadyExists", "nodeId", "p2")
        assertEquals(before, retrieveAll())
        assertEquals(
            listOf("p1", "p2"),
            listedIds("&depthLimit=0"),
        )
    }

    @Test
    fun deletePartitionsOfNonPartitionIsReportedAndChangesNothing() {
        val before = retrieveAll()
        val response = post("deletePartitions", """["p2","c1"]""")
        assertFailure(response, "NodeIsNotPartition", "nodeId", "c1")
        assertEquals(
            "p1",
            response
                .getAsJsonArray("messages")[0]
                .asJsonObject
                .getAsJsonObject("data")
                .get("parentNodeId")
                .asString,
        )
        assertEquals(before, retrieveAll())
    }

    @Test
    fun deletePartitionsOfUnknownIdSucceeds() {
        val response = post("deletePartitions", """["unknown"]""")
        assertEquals(true, response.get("success").asBoolean)
    }

    @Test
    fun retrieveOfUnknownIdSucceedsWithIdNotFoundMessage() {
        val response = post("retrieve", """{"ids":["p2","unknown"]}""")
        assertEquals(true, response.get("success").asBoolean)
        assertEquals(1, response.getAsJsonObject("chunk").getAsJsonArray("nodes").size())
        val message = response.getAsJsonArray("messages")[0].asJsonObject
        assertEquals("IdNotFound", message.get("kind").asString)
        assertEquals("unknown", message.getAsJsonObject("data").get("nodeId").asString)
    }

    @Test
    fun retrieveWithInvalidDepthLimitIsRejected() {
        assertFailure(post("retrieve", """{"ids":["p1"]}""", "&depthLimit=-1"), "DepthLimitIncorrect", "depthLimit", "-1")
        assertFailure(post("retrieve", """{"ids":["p1"]}""", "&depthLimit=abc"), "DepthLimitIncorrect", "depthLimit", "abc")
    }

    @Test
    fun retrieveRespectsDepthLimit() {
        fun count(query: String) =
            post("retrieve", """{"ids":["p1"]}""", query)
                .getAsJsonObject("chunk")
                .getAsJsonArray("nodes")
                .size()
        assertEquals(1, count("&depthLimit=0"))
        assertEquals(2, count("&depthLimit=1"))
        assertEquals(3, count(""))
        assertEquals(3, count("&depthLimit=99999999999999999999"))
    }

    private fun listedIds(query: String): List<String> =
        post("listPartitions", "", query)
            .getAsJsonObject("chunk")
            .getAsJsonArray("nodes")
            .map { it.asJsonObject.get("id").asString }

    @Test
    fun listPartitionsRespectsDepthLimit() {
        // p1 -> c1 -> g1, p2
        assertEquals(listOf("p1", "p2"), listedIds("&depthLimit=0"))
        assertEquals(setOf("p1", "c1", "p2"), listedIds("&depthLimit=1").toSet())
        // Omitted: no limit (2026.1)
        assertEquals(setOf("p1", "c1", "g1", "p2"), listedIds("").toSet())
        assertEquals(setOf("p1", "c1", "g1", "p2"), listedIds("&depthLimit=99999999999999999999").toSet())
    }

    @Test
    fun listPartitionsWithInvalidDepthLimitIsRejected() {
        assertFailure(post("listPartitions", "", "&depthLimit=-1"), "DepthLimitIncorrect", "depthLimit", "-1")
        assertFailure(post("listPartitions", "", "&depthLimit=x"), "DepthLimitIncorrect", "depthLimit", "x")
    }

    @Test
    fun commandIdIsEchoed() {
        assertEquals("cmd-1", post("listPartitions", "", "&commandId=cmd-1").get("commandId").asString)
        assertEquals("cmd-2", post("retrieve", """{"ids":["p1"]}""", "&commandId=cmd-2").get("commandId").asString)
        assertEquals("cmd-3", post("store", chunk(node("p2", null)), "&commandId=cmd-3").get("commandId").asString)
        assertEquals("cmd-4", post("ids", "", "&count=1&commandId=cmd-4").get("commandId").asString)
        // Also in failures
        val failure = post("deletePartitions", """["c1"]""", "&commandId=cmd-5")
        assertEquals(false, failure.get("success").asBoolean)
        assertEquals("cmd-5", failure.get("commandId").asString)
        // Not required, as clients of earlier versions do not send it
        val withoutCommandId = post("listPartitions", "")
        assertTrue(withoutCommandId.get("success").asBoolean)
        assertNull(withoutCommandId.get("commandId"))
    }

    @Test
    fun messagesAreReportedAsAdditionalInfosAndMessages() {
        val response = post("retrieve", """{"ids":["p2","unknown"]}""")
        val additionalInfos = response.getAsJsonArray("additionalInfos")
        assertEquals(additionalInfos, response.getAsJsonArray("messages"))
        assertEquals(2, additionalInfos.size())
        assertEquals("IdNotFound", additionalInfos[0].asJsonObject.get("kind").asString)
        // RepoVersion stays the last one
        assertEquals("RepoVersion", additionalInfos[1].asJsonObject.get("kind").asString)

        val failure = post("deletePartitions", """["c1"]""")
        assertEquals(failure.getAsJsonArray("additionalInfos"), failure.getAsJsonArray("messages"))
        assertEquals(
            "NodeIsNotPartition",
            failure
                .getAsJsonArray("additionalInfos")[0]
                .asJsonObject
                .get("kind")
                .asString,
        )
    }

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)

    @Test
    fun requestAdditionalInfosAreAccepted() {
        val infos = """[{"kind":"Origin","distribute":true,"message":"m","data":{"file":"a"}}]"""
        val stored = post("store", chunk(node("p2", null)), "&commandId=cmd-1&additionalInfos=${encode(infos)}")
        assertTrue(stored.get("success").asBoolean, stored.toString())
        val notDistributed = """[{"kind":"Origin","message":"m","data":{}}]"""
        assertTrue(post("listPartitions", "", "&additionalInfos=${encode(notDistributed)}").get("success").asBoolean)
    }

    @Test
    fun invalidRequestAdditionalInfosAreRejected() {
        assertFailure(post("store", chunk(node("p2", null)), "&additionalInfos=${encode("{")}"), "Error")
        assertFailure(post("store", chunk(node("p2", null)), "&additionalInfos=${encode("[{}]")}"), "Error")
        // distribute is valid only for createPartitions, deletePartitions and store
        val distributed = """[{"kind":"K","distribute":true,"message":"","data":{}}]"""
        assertFailure(post("retrieve", """{"ids":["p1"]}""", "&additionalInfos=${encode(distributed)}"), "Error")
        assertFailure(post("listPartitions", "", "&additionalInfos=${encode(distributed)}"), "Error")
    }

    @Test
    fun retrieveWithEmptyIdListReportsIt() {
        val response = post("retrieve", """{"ids":[]}""")
        assertTrue(response.get("success").asBoolean)
        assertEquals(
            "EmptyIdList",
            response
                .getAsJsonArray("messages")[0]
                .asJsonObject
                .get("kind")
                .asString,
        )
    }
}
