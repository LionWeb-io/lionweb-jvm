package io.lionweb.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.BulkAPIClient;
import io.lionweb.client.api.BulkCommandOptions;
import io.lionweb.client.api.HistorySupport;
import io.lionweb.client.api.RepositoryConfiguration;
import io.lionweb.client.api.ResponseMessage;
import io.lionweb.model.ClassifierInstanceUtils;
import io.lionweb.model.Node;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.utils.IdUtils;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Runs the bulk API functional tests against lionweb-server with LionWeb 2026.1 repositories (the
 * default repository of the server and the ones created by the tests), plus tests of the 2026.1
 * bulk API features.
 */
@Testcontainers
public class LionWebClientBulkApi2026FunctionalTest
    extends AbstractLionWebClientBulkApiFunctionalTest {

  public LionWebClientBulkApi2026FunctionalTest() {
    super(LionWebVersion.v2026_1);
  }

  private LionWebBulkClient newClientOnNewRepository(String repoName) throws IOException {
    LionWebBulkClient client =
        new LionWebBulkClient(lionWebVersion, "localhost", getServerPort(), repoName);
    client.createRepository(
        new RepositoryConfiguration(repoName, lionWebVersion, HistorySupport.DISABLED));
    client.getJsonSerialization().registerLanguage(properties.getLanguage());
    return client;
  }

  private DynamicNode partitionWithTwoFiles(String partitionId) {
    DynamicNode partition = new DynamicNode(partitionId, properties.getPartition());
    DynamicNode f1 = new DynamicNode(partitionId + "-f1", properties.getFile());
    ClassifierInstanceUtils.setPropertyValueByName(f1, "path", "my-path-1.txt");
    DynamicNode f2 = new DynamicNode(partitionId + "-f2", properties.getFile());
    ClassifierInstanceUtils.setPropertyValueByName(f2, "path", "my-path-2.txt");
    ClassifierInstanceUtils.addChild(partition, "files", f1);
    ClassifierInstanceUtils.addChild(partition, "files", f2);
    return partition;
  }

  /**
   * Every command carries a caller-supplied commandId and additional infos (2026.1). The repository
   * must accept them; the responses are read from additionalInfos or, for 2024.1-style
   * repositories, from messages.
   */
  @Test
  public void commandIdAndAdditionalInfosAreAccepted() throws IOException {
    LionWebBulkClient client = newClientOnNewRepository("repo_commandIdAndAdditionalInfos");
    ResponseMessage origin =
        new ResponseMessage("Origin", "functional test", Map.of("test", "2026.1"), true);
    ResponseMessage note = new ResponseMessage("Note", "not distributed", null, false);

    DynamicNode p1 = new DynamicNode("p1", properties.getPartition());
    client.createPartitions(
        Collections.singletonList(p1),
        BulkCommandOptions.withCommandId("cmd-createPartitions").andAdditionalInfo(origin));

    List<Node> partitions =
        client.listPartitions(
            0, BulkCommandOptions.withCommandId("cmd-listPartitions").andAdditionalInfo(note));
    assertEquals(Collections.singletonList("p1"), ids(partitions));

    DynamicNode stored = partitionWithTwoFiles("p1");
    client.store(
        Collections.singletonList(stored),
        BulkCommandOptions.withCommandId("cmd-store").andAdditionalInfo(origin));

    List<Node> retrieved =
        client.retrieve(
            Collections.singletonList("p1"),
            BulkAPIClient.INFINITE_DEPTH,
            BulkCommandOptions.withCommandId("cmd-retrieve").andAdditionalInfo(note));
    assertEquals(1, retrieved.size());
    assertEquals(stored, retrieved.get(0));

    List<String> freeIds = client.ids(3, BulkCommandOptions.withCommandId("cmd-ids"));
    assertEquals(3, freeIds.size());
    assertTrue(freeIds.stream().allMatch(IdUtils::isValidID));

    client.deletePartitions(
        Collections.singletonList("p1"),
        BulkCommandOptions.withCommandId("cmd-deletePartitions").andAdditionalInfo(origin));
    assertEquals(Collections.emptyList(), client.listPartitionsIDs());
  }

  /** In 2026.1 createPartitions accepts partitions with descendants. */
  @Test
  @Disabled(
      "lionweb-server (develop, 49c2208) still implements the 2024.1 createPartitions: it rejects"
          + " partitions with descendants with PartitionHasChildren")
  public void createPartitionsWithChildren() throws IOException {
    LionWebBulkClient client = newClientOnNewRepository("repo_createPartitionsWithChildren");

    DynamicNode p1 = partitionWithTwoFiles("p1");
    client.createPartition(p1);

    assertEquals(Collections.singletonList("p1"), client.listPartitionsIDs());
    assertEquals(p1, client.retrieve("p1"));
  }

  /** In 2026.1 listPartitions returns the descendants of the partitions up to depthLimit. */
  @Test
  @Disabled(
      "lionweb-server (develop, 49c2208) ignores the depthLimit of listPartitions: it always"
          + " returns only the partitions, as in 2024.1")
  public void listPartitionsWithDepthLimit() throws IOException {
    LionWebBulkClient client = newClientOnNewRepository("repo_listPartitionsWithDepthLimit");

    client.createPartition(new DynamicNode("p1", properties.getPartition()));
    DynamicNode p1 = partitionWithTwoFiles("p1");
    client.store(p1);

    // depthLimit 0: only the partitions
    List<SerializedClassifierInstance> depth0 = client.listPartitionsAsChunk(0);
    assertEquals(Collections.singleton("p1"), chunkIds(depth0));

    // depthLimit 1: the partitions and their children
    List<SerializedClassifierInstance> depth1 = client.listPartitionsAsChunk(1);
    assertEquals(Set.of("p1", "p1-f1", "p1-f2"), chunkIds(depth1));

    List<Node> partitions = client.listPartitions(BulkAPIClient.INFINITE_DEPTH);
    assertEquals(1, partitions.size());
    assertEquals(p1, partitions.get(0));
  }

  private static List<String> ids(List<Node> nodes) {
    return nodes.stream().map(Node::getID).collect(Collectors.toList());
  }

  private static Set<String> chunkIds(List<SerializedClassifierInstance> nodes) {
    return nodes.stream()
        .map(SerializedClassifierInstance::getID)
        .collect(Collectors.toCollection(HashSet::new));
  }
}
