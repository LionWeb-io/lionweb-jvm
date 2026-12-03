package io.lionweb.server.bulk

import io.lionweb.LionWebVersion
import io.lionweb.client.LionWebBulkClient
import io.lionweb.client.api.BulkAPIClient
import io.lionweb.client.api.BulkCommandOptions
import io.lionweb.client.api.HistorySupport
import io.lionweb.client.api.RepositoryConfiguration
import io.lionweb.client.api.RepositoryVersionToken
import io.lionweb.client.api.ResponseMessage
import io.lionweb.model.ClassifierInstanceUtils
import io.lionweb.model.impl.DynamicNode
import io.lionweb.serialization.data.SerializationChunk
import io.lionweb.utils.IdUtils
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.stream.Collectors
import java.util.stream.Stream

class HTTPBulkServerBulkApiFunctionalTest : AbstractHTTPBulkServerFunctionalTest() {
    @Test
    fun readsExposeTheRepositoryVersion() {
        val repoName = "repo_readsExposeTheRepositoryVersion"
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, repoName)
        client.createRepository(
            RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED),
        )
        client.jsonSerialization.registerLanguage(PropertiesLanguage.propertiesLanguage)

        val initial = client.listPartitionsWithVersion()
        assertEquals(emptyList<Any>(), initial.value)
        assertEquals(RepositoryVersionToken("0"), initial.repoVersion)

        val vCreated = client.createPartition(DynamicNode("p1", PropertiesLanguage.propertiesPartition))
        val listed = client.listPartitionsWithVersion()
        assertEquals(listOf("p1"), listed.value.map { it.id })
        assertEquals(vCreated, listed.repoVersion)

        // retrieve -> modify -> store
        val read = client.retrieveWithVersion(listOf("p1"))
        assertEquals(vCreated, read.repoVersion)
        val p1 = read.value.single()
        val f1 = DynamicNode("f1", PropertiesLanguage.propertiesFile)
        ClassifierInstanceUtils.setPropertyValueByName(f1, "path", "my-path-1.txt")
        ClassifierInstanceUtils.addChild(p1, "files", f1)
        val vStored = client.store(p1)
        // No other change happened between the retrieve and the store
        assertEquals(read.repoVersion!!.token.toLong() + 1, vStored!!.token.toLong())

        // Unknown ids are reported as messages, and the version is still returned
        val withUnknown = client.retrieveWithVersion(listOf("p1", "unknown"), 0)
        assertEquals(listOf("p1"), withUnknown.value.map { it.id })
        assertEquals(vStored, withUnknown.repoVersion)
    }

    @Test
    fun listPartitionsWithDepthLimitAndCommandOptions() {
        val repoName = "repo_listPartitionsWithDepthLimit"
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, repoName)
        client.createRepository(
            RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED),
        )
        client.jsonSerialization.registerLanguage(PropertiesLanguage.propertiesLanguage)

        val p1 = DynamicNode("p1", PropertiesLanguage.propertiesPartition)
        val f1 = DynamicNode("f1", PropertiesLanguage.propertiesFile)
        ClassifierInstanceUtils.setPropertyValueByName(f1, "path", "my-path-1.txt")
        ClassifierInstanceUtils.addChild(p1, "files", f1)
        // Since 2026.1 partitions can be created with their descendants
        val info = ResponseMessage("Origin", "test", mapOf("by" to "me"), true)
        val created =
            client.createPartitions(listOf(p1), BulkCommandOptions.withCommandId("create-1").andAdditionalInfo(info))
        assertNotNull(created)

        // depthLimit 0, sent by the methods without depth limit
        val partitions = client.listPartitions()
        assertEquals(listOf("p1"), partitions.map { it.id })
        assertTrue(ClassifierInstanceUtils.getChildren(partitions[0]).all { it.isProxy })
        assertEquals(listOf("p1"), client.listPartitionsIDs())
        assertEquals(listOf("p1"), client.listPartitionsAsChunk(0).map { it.id })

        // depthLimit 1: the files are returned as well, reachable from the partition
        val withChildren = client.listPartitions(1, BulkCommandOptions.withCommandId("list-1"))
        assertEquals(listOf("p1"), withChildren.map { it.id })
        assertEquals(p1, withChildren[0])
        assertEquals(setOf("p1", "f1"), client.listPartitionsAsChunk(1).map { it.id }.toSet())
        assertEquals(setOf("p1", "f1"), client.listPartitionsAsChunk(BulkAPIClient.INFINITE_DEPTH).map { it.id }.toSet())

        val stored = client.store(listOf(p1), BulkCommandOptions.withAdditionalInfos(listOf(info)))
        assertEquals(created!!.token.toLong() + 1, stored!!.token.toLong())
        assertNotNull(client.deletePartitions(listOf("p1"), BulkCommandOptions.withCommandId("delete-1")))
        assertEquals(emptyList<String>(), client.listPartitionsIDs())
    }

    @Test
    fun noPartitionsOnNewModelRepository() {
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, "default")
        val partitions = client.listPartitions()
        assertEquals(emptyList<Any>(), partitions)
    }

    @Test
    fun partitionsCRUD() {
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, "default")
        client.jsonSerialization.registerLanguage(PropertiesLanguage.propertiesLanguage)

        // Create partition
        val f1 = DynamicNode("f1", PropertiesLanguage.propertiesPartition)
        client.rawCreatePartitions(client.jsonSerialization.serializeNodesToJsonString(f1))

        // Check list
        val nodes1 = client.listPartitions()
        assertEquals(1, nodes1.size)
        assertEquals("f1", nodes1[0].id)
        assertEquals(PropertiesLanguage.propertiesPartition, nodes1[0].classifier)
        assertEquals(listOf("f1"), client.listPartitionsIDs())

        // Create partitions
        val f2 = DynamicNode("f2", PropertiesLanguage.propertiesPartition)
        val f3 = DynamicNode("f3", PropertiesLanguage.propertiesPartition)
        client.rawCreatePartitions(client.jsonSerialization.serializeNodesToJsonString(f2, f3))

        // Check list
        val nodes2 = client.listPartitions()
        assertEquals(3, nodes2.size)
        assertEquals(
            setOf("f1", "f2", "f3"),
            client.listPartitionsIDs().toSet(),
        )

        // Delete partitions
        client.deletePartitions(listOf("f1", "f3"))

        // Check list
        val nodes3 = client.listPartitions()
        assertEquals(1, nodes3.size)
        assertEquals("f2", nodes3[0].id)
        assertEquals(PropertiesLanguage.propertiesPartition, nodes3[0].classifier)
        assertEquals(listOf("f2"), client.listPartitionsIDs())

        // Delete partition
        client.deletePartitions(listOf("f2"))

        // Check list
        val nodes4 = client.listPartitions()
        assertEquals(0, nodes4.size)
        assertEquals(emptyList<Any>(), client.listPartitionsIDs())
    }

    @Test
    fun partitionsCRUDUsingChunkLevelAPIs() {
        val repoName = "repo_partitionsCRUDUsingChunkLevelAPIs"
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, repoName)
        client.createRepository(
            RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED),
        )
        client.jsonSerialization.registerLanguage(PropertiesLanguage.propertiesLanguage)

        // Create partition
        val f1 = DynamicNode("f1", PropertiesLanguage.propertiesPartition)
        client.createPartitionsFromChunk(
            client.jsonSerialization.serializeNodesToSerializationChunk(f1).classifierInstances,
        )

        // Check list
        val nodes1 = client.listPartitions()
        assertEquals(1, nodes1.size)
        assertEquals("f1", nodes1[0].id)
        assertEquals(PropertiesLanguage.propertiesPartition, nodes1[0].classifier)
        assertEquals(listOf("f1"), client.listPartitionsIDs())

        // Create partitions
        val f2 = DynamicNode("f2", PropertiesLanguage.propertiesPartition)
        val f3 = DynamicNode("f3", PropertiesLanguage.propertiesPartition)
        client.createPartitionsFromChunk(
            client.jsonSerialization.serializeNodesToSerializationChunk(f2, f3).classifierInstances,
        )

        // Check list
        val nodes2 = client.listPartitions()
        assertEquals(3, nodes2.size)
        assertEquals(
            setOf("f1", "f2", "f3"),
            client.listPartitionsIDs().toSet(),
        )
    }

    @Test
    fun storeOnCustomRepository() {
        val repoName = "my_repo"
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, repoName)
        client.createRepository(
            RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED),
        )
        client.jsonSerialization.registerLanguage(PropertiesLanguage.propertiesLanguage)

        // Create partition
        val partition = DynamicNode("partition", PropertiesLanguage.propertiesPartition)
        client.rawCreatePartitions(client.jsonSerialization.serializeNodesToJsonString(partition))

        // Check list
        val nodes1 = client.listPartitions()
        assertEquals(1, nodes1.size)
        assertEquals("partition", nodes1[0].id)
        assertEquals(PropertiesLanguage.propertiesPartition, nodes1[0].classifier)
        assertEquals(listOf("partition"), client.listPartitionsIDs())

        val f1 = DynamicNode("f1", PropertiesLanguage.propertiesFile)
        ClassifierInstanceUtils.addChild(partition, "files", f1)

        val f2 = DynamicNode("f2", PropertiesLanguage.propertiesFile)
        ClassifierInstanceUtils.addChild(partition, "files", f2)

        client.store(partition)

        val retrievedPartition = client.retrieve(partition.id!!)
        assertEquals(partition, retrievedPartition)
    }

    @Test
    fun ids() {
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, "default")

        val ids1 = client.ids(78)
        assertEquals(78, ids1.size)
        assertTrue(ids1.all { IdUtils.isValidID(it) })

        val ids2 = client.ids(0)
        assertEquals(0, ids2.size)

        val ids3 = client.ids(1)
        assertEquals(1, ids3.size)
        assertTrue(ids3.all { IdUtils.isValidID(it) })
    }

    @Test
    fun storeAndRetrieve() {
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, "default")
        client.jsonSerialization.registerLanguage(PropertiesLanguage.propertiesLanguage)

        val p1 = DynamicNode("p1", PropertiesLanguage.propertiesPartition)
        client.rawCreatePartitions(client.jsonSerialization.serializeNodesToJsonString(p1))

        val f1 = DynamicNode("f1", PropertiesLanguage.propertiesFile)
        ClassifierInstanceUtils.setPropertyValueByName(f1, "path", "my-path-1.txt")
        val f2 = DynamicNode("f2", PropertiesLanguage.propertiesFile)
        ClassifierInstanceUtils.setPropertyValueByName(f2, "path", "my-path-2.txt")
        ClassifierInstanceUtils.addChild(p1, "files", f1)
        ClassifierInstanceUtils.addChild(p1, "files", f2)

        client.store(listOf(p1))

        val retrievedNodes1 = client.retrieve(listOf("p1"), 10)
        assertEquals(1, retrievedNodes1.size)
        assertEquals(p1, retrievedNodes1[0])
    }

    @Test
    fun storeAtChunkLevelAndRetrieve() {
        val repoName = "repo_storeAtChunkLevelAndRetrieve"
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, repoName)
        client.createRepository(
            RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED),
        )
        client.jsonSerialization.registerLanguage(PropertiesLanguage.propertiesLanguage)

        val p1 = DynamicNode("p1", PropertiesLanguage.propertiesPartition)
        client.createPartitionsFromChunk(
            client.jsonSerialization.serializeTreeToSerializationChunk(p1).classifierInstances,
        )

        val f1 = DynamicNode("f1", PropertiesLanguage.propertiesFile)
        ClassifierInstanceUtils.setPropertyValueByName(f1, "path", "my-path-1.txt")
        val f2 = DynamicNode("f2", PropertiesLanguage.propertiesFile)
        ClassifierInstanceUtils.setPropertyValueByName(f2, "path", "my-path-2.txt")
        ClassifierInstanceUtils.addChild(p1, "files", f1)
        ClassifierInstanceUtils.addChild(p1, "files", f2)

        client.storeChunk(client.jsonSerialization.serializeTreeToSerializationChunk(p1).classifierInstances)

        val retrievedNodes1Chunk =
            client.retrieveAsChunk(listOf("p1"), 0)
        assertEquals(1, retrievedNodes1Chunk.size)
        val retrievedNodes1 =
            client.jsonSerialization
                .deserializeSerializationChunk(
                    SerializationChunk.fromNodes(LionWebVersion.v2023_1, retrievedNodes1Chunk),
                )
        assertEquals(1, retrievedNodes1.size)
        assertEquals(p1, retrievedNodes1[0])
    }

    @Test
    fun storeChunkFromStreamAndRetrieveAsStream() {
        val repoName = "repo_storeChunkFromStreamAndRetrieveAsStream"
        val client = LionWebBulkClient(LionWebVersion.v2023_1, "localhost", serverPort, repoName)
        client.createRepository(
            RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED),
        )
        client.jsonSerialization.registerLanguage(PropertiesLanguage.propertiesLanguage)

        val p1 = DynamicNode("p1", PropertiesLanguage.propertiesPartition)
        client.createPartitionsFromChunk(
            client.jsonSerialization.serializeTreeToSerializationChunk(p1).classifierInstances,
        )
        for (i in 0 until 2000) {
            val file = DynamicNode("f$i", PropertiesLanguage.propertiesFile)
            ClassifierInstanceUtils.setPropertyValueByName(file, "path", "my-path-$i.txt")
            ClassifierInstanceUtils.addChild(p1, "files", file)
        }
        val nodes = client.jsonSerialization.serializeTreeToSerializationChunk(p1).classifierInstances

        client.storeChunk(nodes.stream())

        val retrieved = client.retrieveAsStreamChunk(Stream.of("p1")).use { it.collect(Collectors.toList()) }
        assertEquals(nodes.toSet(), retrieved.toSet())
        assertEquals(retrieved, client.retrieveAsChunk(listOf("p1")))
        val partitionOnly = client.retrieveAsStreamChunk(Stream.of("p1"), 0).use { it.collect(Collectors.toList()) }
        assertEquals(listOf("p1"), partitionOnly.map { it.id })
    }
}
