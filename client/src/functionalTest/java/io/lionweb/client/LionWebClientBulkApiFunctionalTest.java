package io.lionweb.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.HistorySupport;
import io.lionweb.client.api.RepositoryConfiguration;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.client.api.VersionedResult;
import io.lionweb.client.languages.PropertiesLanguage;
import io.lionweb.client.testing.AbstractClientFunctionalTest;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.ClassifierInstanceUtils;
import io.lionweb.model.Node;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.utils.IdUtils;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
public class LionWebClientBulkApiFunctionalTest extends AbstractClientFunctionalTest {

  public LionWebClientBulkApiFunctionalTest() {
    super(LionWebVersion.v2023_1, false);
  }

  @Test
  public void noPartitionsOnNewModelRepository() throws IOException {
    LionWebBulkClient client =
        new LionWebBulkClient(LionWebVersion.v2023_1, "localhost", getServerPort(), "default");
    List<Node> partitions = client.listPartitions();
    assertEquals(Collections.emptyList(), partitions);
  }

  @Test
  public void partitionsCRUD() throws IOException {
    LionWebBulkClient client =
        new LionWebBulkClient(LionWebVersion.v2023_1, "localhost", getServerPort(), "default");
    client.getJsonSerialization().registerLanguage(PropertiesLanguage.propertiesLanguage);

    // Create partition
    DynamicNode f1 = new DynamicNode("f1", PropertiesLanguage.propertiesPartition);
    client.rawCreatePartitions(client.getJsonSerialization().serializeNodesToJsonString(f1));

    // Check list
    List<Node> nodes1 = client.listPartitions();
    assertEquals(1, nodes1.size());
    assertEquals("f1", nodes1.get(0).getID());
    assertEquals(PropertiesLanguage.propertiesPartition, nodes1.get(0).getClassifier());
    assertEquals(Collections.singletonList("f1"), client.listPartitionsIDs());

    // Create partitions
    DynamicNode f2 = new DynamicNode("f2", PropertiesLanguage.propertiesPartition);
    DynamicNode f3 = new DynamicNode("f3", PropertiesLanguage.propertiesPartition);
    client.rawCreatePartitions(client.getJsonSerialization().serializeNodesToJsonString(f2, f3));

    // Check list
    List<Node> nodes2 = client.listPartitions();
    assertEquals(3, nodes2.size());
    assertEquals(
        new HashSet<>(Arrays.asList("f1", "f2", "f3")), new HashSet<>(client.listPartitionsIDs()));

    // Delete partitions
    client.deletePartitions(Arrays.asList("f1", "f3"));

    // Check list
    List<Node> nodes3 = client.listPartitions();
    assertEquals(1, nodes3.size());
    assertEquals("f2", nodes3.get(0).getID());
    assertEquals(PropertiesLanguage.propertiesPartition, nodes3.get(0).getClassifier());
    assertEquals(Collections.singletonList("f2"), client.listPartitionsIDs());

    // Delete partition
    client.deletePartitions(Collections.singletonList("f2"));

    // Check list
    List<Node> nodes4 = client.listPartitions();
    assertEquals(0, nodes4.size());
    assertEquals(Collections.emptyList(), client.listPartitionsIDs());
  }

  @Test
  public void partitionsCRUDUsingChunkLevelAPIs() throws IOException {
    String repoName = "repo_partitionsCRUDUsingChunkLevelAPIs";
    LionWebBulkClient client =
        new LionWebBulkClient(LionWebVersion.v2023_1, "localhost", getServerPort(), repoName);
    client.createRepository(
        new RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED));
    client.getJsonSerialization().registerLanguage(PropertiesLanguage.propertiesLanguage);

    // Create partition
    DynamicNode f1 = new DynamicNode("f1", PropertiesLanguage.propertiesPartition);
    client.createPartitionsFromChunk(
        client.getJsonSerialization().serializeNodesToSerializationChunk(f1));

    // Check list
    List<Node> nodes1 = client.listPartitions();
    assertEquals(1, nodes1.size());
    assertEquals("f1", nodes1.get(0).getID());
    assertEquals(PropertiesLanguage.propertiesPartition, nodes1.get(0).getClassifier());
    assertEquals(Collections.singletonList("f1"), client.listPartitionsIDs());

    // Create partitions
    DynamicNode f2 = new DynamicNode("f2", PropertiesLanguage.propertiesPartition);
    DynamicNode f3 = new DynamicNode("f3", PropertiesLanguage.propertiesPartition);
    client.createPartitionsFromChunk(
        client.getJsonSerialization().serializeNodesToSerializationChunk(f2, f3));

    // Check list
    List<Node> nodes2 = client.listPartitions();
    assertEquals(3, nodes2.size());
    assertEquals(
        new HashSet<>(Arrays.asList("f1", "f2", "f3")), new HashSet<>(client.listPartitionsIDs()));
  }

  @Test
  public void storeOnCustomRepository() throws IOException {
    String repoName = "my_repo";
    LionWebBulkClient client =
        new LionWebBulkClient(LionWebVersion.v2023_1, "localhost", getServerPort(), repoName);
    client.createRepository(
        new RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED));
    client.getJsonSerialization().registerLanguage(PropertiesLanguage.propertiesLanguage);

    // Create partition
    DynamicNode partition = new DynamicNode("partition", PropertiesLanguage.propertiesPartition);
    client.rawCreatePartitions(client.getJsonSerialization().serializeNodesToJsonString(partition));

    // Check list
    List<Node> nodes1 = client.listPartitions();
    assertEquals(1, nodes1.size());
    assertEquals("partition", nodes1.get(0).getID());
    assertEquals(PropertiesLanguage.propertiesPartition, nodes1.get(0).getClassifier());
    assertEquals(Collections.singletonList("partition"), client.listPartitionsIDs());

    DynamicNode f1 = new DynamicNode("f1", PropertiesLanguage.propertiesFile);
    ClassifierInstanceUtils.addChild(partition, "files", f1);

    DynamicNode f2 = new DynamicNode("f2", PropertiesLanguage.propertiesFile);
    ClassifierInstanceUtils.addChild(partition, "files", f2);

    client.store(partition);

    Node retrievedPartition = client.retrieve(partition.getID());
    assertEquals(partition, retrievedPartition);
  }

  @Test
  public void ids() throws IOException {
    LionWebBulkClient client =
        new LionWebBulkClient(LionWebVersion.v2023_1, "localhost", getServerPort(), "default");

    List<String> ids1 = client.ids(78);
    assertEquals(78, ids1.size());
    assertTrue(ids1.stream().allMatch(IdUtils::isValidID));

    List<String> ids2 = client.ids(0);
    assertEquals(0, ids2.size());

    List<String> ids3 = client.ids(1);
    assertEquals(1, ids3.size());
    assertTrue(ids3.stream().allMatch(IdUtils::isValidID));
  }

  @Test
  public void storeAndRetrieve() throws IOException {
    LionWebBulkClient client =
        new LionWebBulkClient(LionWebVersion.v2023_1, "localhost", getServerPort(), "default");
    client.getJsonSerialization().registerLanguage(PropertiesLanguage.propertiesLanguage);

    DynamicNode p1 = new DynamicNode("p1", PropertiesLanguage.propertiesPartition);
    client.rawCreatePartitions(client.getJsonSerialization().serializeNodesToJsonString(p1));

    DynamicNode f1 = new DynamicNode("f1", PropertiesLanguage.propertiesFile);
    ClassifierInstanceUtils.setPropertyValueByName(f1, "path", "my-path-1.txt");
    DynamicNode f2 = new DynamicNode("f2", PropertiesLanguage.propertiesFile);
    ClassifierInstanceUtils.setPropertyValueByName(f2, "path", "my-path-2.txt");
    ClassifierInstanceUtils.addChild(p1, "files", f1);
    ClassifierInstanceUtils.addChild(p1, "files", f2);

    client.store(Collections.singletonList(p1));

    List<Node> retrievedNodes1 = client.retrieve(Collections.singletonList("p1"), 10);
    assertEquals(1, retrievedNodes1.size());
    assertEquals(p1, retrievedNodes1.get(0));
  }

  @Test
  public void retrieveModifyStoreWithVersion() throws IOException {
    String repoName = "repo_retrieveModifyStoreWithVersion";
    LionWebBulkClient client =
        new LionWebBulkClient(LionWebVersion.v2023_1, "localhost", getServerPort(), repoName);
    client.createRepository(
        new RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED));
    client.getJsonSerialization().registerLanguage(PropertiesLanguage.propertiesLanguage);

    RepositoryVersionToken vCreated =
        client.createPartition(new DynamicNode("p1", PropertiesLanguage.propertiesPartition));

    VersionedResult<List<Node>> listed = client.listPartitionsWithVersion();
    assertEquals(1, listed.getValue().size());
    assertEquals(vCreated, listed.getRepoVersion());

    VersionedResult<List<Node>> read = client.retrieveWithVersion(Collections.singletonList("p1"));
    assertEquals(vCreated, read.getRepoVersion());
    Node p1 = read.getValue().get(0);
    DynamicNode f1 = new DynamicNode("f1", PropertiesLanguage.propertiesFile);
    ClassifierInstanceUtils.setPropertyValueByName(f1, "path", "my-path-1.txt");
    ClassifierInstanceUtils.addChild(p1, "files", f1);
    RepositoryVersionToken vStored = client.store(p1);
    assertNotNull(vStored);
    assertTrue(
        Long.parseLong(vStored.getToken()) > Long.parseLong(read.getRepoVersion().getToken()));

    assertEquals(
        vStored, client.retrieveWithVersion(Collections.singletonList("p1")).getRepoVersion());
  }

  @Test
  public void storeAtChunkLevelAndRetrieve() throws IOException {
    String repoName = "repo_storeAtChunkLevelAndRetrieve";
    LionWebBulkClient client =
        new LionWebBulkClient(LionWebVersion.v2023_1, "localhost", getServerPort(), repoName);
    client.createRepository(
        new RepositoryConfiguration(repoName, LionWebVersion.v2023_1, HistorySupport.DISABLED));
    client.getJsonSerialization().registerLanguage(PropertiesLanguage.propertiesLanguage);

    DynamicNode p1 = new DynamicNode("p1", PropertiesLanguage.propertiesPartition);
    client.createPartitionsFromChunk(
        client.getJsonSerialization().serializeTreeToSerializationChunk(p1));

    DynamicNode f1 = new DynamicNode("f1", PropertiesLanguage.propertiesFile);
    ClassifierInstanceUtils.setPropertyValueByName(f1, "path", "my-path-1.txt");
    DynamicNode f2 = new DynamicNode("f2", PropertiesLanguage.propertiesFile);
    ClassifierInstanceUtils.setPropertyValueByName(f2, "path", "my-path-2.txt");
    ClassifierInstanceUtils.addChild(p1, "files", f1);
    ClassifierInstanceUtils.addChild(p1, "files", f2);

    client.storeChunk(client.getJsonSerialization().serializeTreeToSerializationChunk(p1));

    List<SerializedClassifierInstance> retrievedNodes1Chunk =
        client.retrieveAsChunk(Collections.singletonList("p1"), 0);
    assertEquals(1, retrievedNodes1Chunk.size());
    List<ClassifierInstance<?>> retrievedNodes1 =
        client
            .getJsonSerialization()
            .deserializeSerializationChunk(
                SerializationChunk.fromNodes(LionWebVersion.v2023_1, retrievedNodes1Chunk));
    assertEquals(1, retrievedNodes1.size());
    assertEquals(p1, retrievedNodes1.get(0));
  }
}
