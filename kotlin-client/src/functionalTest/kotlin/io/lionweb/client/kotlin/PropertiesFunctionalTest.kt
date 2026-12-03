package io.lionweb.client.kotlin

import io.lionweb.LionWebVersion
import io.lionweb.client.api.ClassifierKey
import io.lionweb.client.testing.AbstractClientFunctionalTest
import io.lionweb.kotlin.dynamicNode
import io.lionweb.kotlin.setPropertyValueByName
import io.lionweb.model.ClassifierInstanceUtils
import io.lionweb.serialization.extensions.NodeInfo
import org.junit.jupiter.api.assertThrows
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Functional tests of the Kotlin client against lionweb-server. Subclasses run them on repositories
 * using other LionWeb versions.
 */
@Testcontainers
open class PropertiesFunctionalTest(
    lionWebVersion: LionWebVersion = LionWebVersion.currentVersion,
) : AbstractClientFunctionalTest(lionWebVersion, true) {
    companion object {
        private val counter = AtomicInteger(0)
    }

    private val properties = PropertiesLanguage(lionWebVersion)
    private var repoName = ""

    @BeforeTest
    fun prepare() {
        repoName = "repo_test_${counter.getAndIncrement()}"
        val client = LionWebClient(port = server!!.firstMappedPort, lionWebVersion = lionWebVersion, repository = repoName)
        client.createRepository(name = repoName, lionWebVersion = lionWebVersion, history = false)
    }

    @Test
    fun noPartitionsOnNewModelRepository() {
        val client = LionWebClient(port = server!!.firstMappedPort, lionWebVersion = lionWebVersion, repository = repoName)
        assertEquals(emptyList(), client.getPartitionIDs())
    }

    @Test
    fun isNodeExisting() {
        val client = LionWebClient(port = server!!.firstMappedPort, lionWebVersion = lionWebVersion, repository = repoName)
        assertEquals(false, client.isNodeExisting("pp1"))
        assertEquals(false, client.isNodeExisting("pf1"))
        assertEquals(false, client.isNodeExisting("prop1"))
        assertEquals(false, client.isNodeExisting("prop2"))
        assertEquals(false, client.isNodeExisting("prop3"))

        val pp1 = properties.partition.dynamicNode("pp1")
        client.createPartition(pp1)

        assertEquals(true, client.isNodeExisting("pp1"))
        assertEquals(false, client.isNodeExisting("pf1"))
        assertEquals(false, client.isNodeExisting("prop1"))
        assertEquals(false, client.isNodeExisting("prop2"))
        assertEquals(false, client.isNodeExisting("prop3"))

        val pf =
            properties.file.dynamicNode("pf1").apply {
                parent = pp1
            }
        val prop1 =
            properties.property.dynamicNode("prop1").apply {
                setPropertyValueByName("name", "Prop1")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop2 =
            properties.property.dynamicNode("prop2").apply {
                setPropertyValueByName("name", "Prop2")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop3 =
            properties.property.dynamicNode("prop3").apply {
                setPropertyValueByName("name", "Prop3")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        client.storeTree(pf)

        assertEquals(true, client.isNodeExisting("pp1"))
        assertEquals(true, client.isNodeExisting("pf1"))
        assertEquals(true, client.isNodeExisting("prop1"))
        assertEquals(true, client.isNodeExisting("prop2"))
        assertEquals(true, client.isNodeExisting("prop3"))

        client.deletePartition("pp1")
        assertEquals(false, client.isNodeExisting("pp1"))
        assertEquals(false, client.isNodeExisting("pf1"))
        assertEquals(false, client.isNodeExisting("prop1"))
        assertEquals(false, client.isNodeExisting("prop2"))
        assertEquals(false, client.isNodeExisting("prop3"))
    }

    @Test
    fun gettingPartitionsAfterStoringPartitions() {
        val client = LionWebClient(port = server!!.firstMappedPort, lionWebVersion = lionWebVersion, repository = repoName)
        client.registerLanguage(properties.language)

        val pp1 = properties.partition.dynamicNode("pp1")
        assertEquals(emptyList(), client.getPartitionIDs())
        client.createPartition(pp1)
        assertEquals(listOf("pp1"), client.getPartitionIDs())
        assertEquals(pp1, client.retrieve("pp1"))
    }

    @Test
    fun gettingNodesAfterStoringNodes() {
        val client = LionWebClient(port = server!!.firstMappedPort, lionWebVersion = lionWebVersion, repository = repoName)
        client.registerLanguage(properties.language)

        val pp1 = properties.partition.dynamicNode("pp1")
        client.createPartition(pp1)

        val pf =
            properties.file.dynamicNode("pf1").apply {
                parent = pp1
            }
        val prop1 =
            properties.property.dynamicNode("prop1").apply {
                setPropertyValueByName("name", "Prop1")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop2 =
            properties.property.dynamicNode().apply {
                setPropertyValueByName("name", "Prop2")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop3 =
            properties.property.dynamicNode().apply {
                setPropertyValueByName("name", "Prop3")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        client.storeTree(pf)

        val retrieved = client.retrieve("pp1")
        assertEquals(null, retrieved.parent)
        assertEquals("pp1", retrieved.id)
        assertEquals(properties.partition, retrieved.classifier)
    }

    @Test
    fun getNodesByClassifier() {
        val client = LionWebClient(port = server!!.firstMappedPort, lionWebVersion = lionWebVersion, repository = repoName)
        client.registerLanguage(properties.language)

        val pp1 = properties.partition.dynamicNode("pp1")
        client.createPartition(pp1)

        val pf =
            properties.file.dynamicNode("pf1").apply {
                parent = pp1
            }
        val prop1 =
            properties.property.dynamicNode("prop1").apply {
                setPropertyValueByName("name", "Prop1")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop2 =
            properties.property.dynamicNode("prop2").apply {
                setPropertyValueByName("name", "Prop2")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop3 =
            properties.property.dynamicNode("prop3").apply {
                setPropertyValueByName("name", "Prop3")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        client.storeTree(pf)

        val nodesByClassifier = client.nodesByClassifier()
        assertEquals(
            mapOf(
                ClassifierKey("language-properties-key", "properties-Property-key") to setOf("prop1", "prop2", "prop3"),
                ClassifierKey("language-properties-key", "properties-PropertiesPartition-key") to setOf("pp1"),
                ClassifierKey("language-properties-key", "properties-PropertiesFile-key") to setOf("pf1"),
            ),
            nodesByClassifier.map { it.key to it.value.ids }.toMap(),
        )
    }

    @Test
    fun gettingParentIdOfUnexistingNode() {
        val client = LionWebClient(port = server!!.firstMappedPort, lionWebVersion = lionWebVersion, repository = repoName)
        assertThrows<UnexistingNodeException> { client.getParentId("my-unexistingNode") }
    }

    @Test
    fun getNodesWithProxyParent() {
        val proxyRepoName = "repo_getNodesWithProxyParent_${counter.get()}"
        val client = LionWebClient(port = server!!.firstMappedPort, lionWebVersion = lionWebVersion, repository = proxyRepoName)
        client.createRepository(proxyRepoName, lionWebVersion, false)
        client.registerLanguage(properties.language)

        val pp1 = properties.partition.dynamicNode("pp1")
        client.createPartition(pp1)

        val pf =
            properties.file.dynamicNode("pf1").apply {
                ClassifierInstanceUtils.addChild(pp1, "files", this)
            }
        val prop1 =
            properties.property.dynamicNode("prop1").apply {
                setPropertyValueByName("name", "Prop1")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop2 =
            properties.property.dynamicNode("prop2").apply {
                setPropertyValueByName("name", "Prop2")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop3 =
            properties.property.dynamicNode("prop3").apply {
                setPropertyValueByName("name", "Prop3")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        client.listRepositiories()
        client.storeTree(pp1)

        val prop3retrievedWithProxyParent = client.retrieve("prop3")
        assertEquals("pf1", prop3retrievedWithProxyParent.parent!!.id)
    }

    @Test
    fun getNodeTree() {
        val client = LionWebClient(port = server!!.firstMappedPort, lionWebVersion = lionWebVersion, repository = repoName)
        client.registerLanguage(properties.language)

        val pp1 = properties.partition.dynamicNode("pp1")
        client.createPartition(pp1)

        val pf =
            properties.file.dynamicNode("pf1").apply {
                parent = pp1
            }
        val prop1 =
            properties.property.dynamicNode("prop1").apply {
                setPropertyValueByName("name", "Prop1")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop2 =
            properties.property.dynamicNode("prop2").apply {
                setPropertyValueByName("name", "Prop2")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        val prop3 =
            properties.property.dynamicNode("prop3").apply {
                setPropertyValueByName("name", "Prop3")
                pf.addChild(pf.classifier.getContainmentByName("properties")!!, this)
            }
        client.storeTree(pf)

        assertEquals(
            listOf(
                NodeInfo("pf1", "pp1", 0),
                NodeInfo("prop1", "pf1", 1),
                NodeInfo("prop2", "pf1", 1),
                NodeInfo("prop3", "pf1", 1),
            ),
            client.nodeTree("pf1"),
        )
        assertEquals(
            listOf(
                NodeInfo("pp1", null, 0),
                NodeInfo("prop1", "pf1", 0),
                NodeInfo("pf1", "pp1", 1),
                NodeInfo("prop1", "pf1", 2),
                NodeInfo("prop2", "pf1", 2),
                NodeInfo("prop3", "pf1", 2),
            ),
            client.nodeTree(listOf("pp1", "prop1")),
        )
    }
}
