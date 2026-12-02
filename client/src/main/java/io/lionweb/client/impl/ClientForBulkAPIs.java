package io.lionweb.client.impl;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.BulkAPIClient;
import io.lionweb.client.api.JSONLevelBulkAPIClient;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.client.api.VersionedResult;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.Node;
import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * HTTP client implementation of {@link BulkAPIClient}, mapping high-level node operations to bulk
 * REST calls.
 */
public class ClientForBulkAPIs extends BulkAPIsLionWebClientImplHelper implements BulkAPIClient {

  private final JSONLevelBulkAPIClient jsonLevelClient;

  public ClientForBulkAPIs(ClientConfiguration clientConfiguration) {
    super(clientConfiguration);
    jsonLevelClient = new ClientForJSONLevelBulkAPIs(clientConfiguration);
  }

  @NotNull
  @Override
  public LionWebVersion getLionWebVersion() {
    return conf.getJsonSerialization().getLionWebVersion();
  }

  @Override
  public @Nullable RepositoryVersionToken createPartitions(List<Node> partitions)
      throws IOException {
    return jsonLevelClient.rawCreatePartitions(
        conf.getJsonSerialization()
            .serializeTreesToJsonString(partitions.toArray(new ClassifierInstance[0])));
  }

  @Override
  public @Nullable RepositoryVersionToken deletePartitions(List<String> ids) throws IOException {
    return super.deletePartitions(ids);
  }

  @Override
  public List<String> listPartitionsIDs() throws IOException {
    return listPartitions().stream().map(n -> n.getID()).collect(Collectors.toList());
  }

  @Override
  public List<Node> listPartitions() throws IOException {
    return listPartitionsNodes("/bulk/listPartitions", Collections.emptyMap());
  }

  /**
   * Like {@link #listPartitions()}, also returning the version of the repository the partitions
   * were read from.
   */
  public VersionedResult<List<Node>> listPartitionsWithVersion() throws IOException {
    return listPartitionsNodesWithVersion("/bulk/listPartitions", Collections.emptyMap());
  }

  @Override
  public @Nullable RepositoryVersionToken store(List<Node> nodes) throws IOException {
    if (nodes.isEmpty()) {
      return null;
    }
    String json =
        conf.getJsonSerialization()
            .serializeTreesToJsonString(nodes.toArray(new ClassifierInstance<?>[0]));
    return jsonLevelClient.rawStore(json);
  }

  @Override
  public List<Node> retrieve(List<String> nodeIds, int limit) throws IOException {
    if (nodeIds.isEmpty()) {
      return List.of();
    }
    return retrieveRoots("/bulk/retrieve", nodeIds, retrieveParams(limit));
  }

  /**
   * Like {@link #retrieve(List, int)}, also returning the version of the repository the nodes were
   * read from. When no ids are given no request is sent and the version is null.
   */
  public VersionedResult<List<Node>> retrieveWithVersion(List<String> nodeIds, int limit)
      throws IOException {
    if (nodeIds.isEmpty()) {
      return new VersionedResult<>(List.of(), null);
    }
    return retrieveRootsWithVersion("/bulk/retrieve", nodeIds, retrieveParams(limit));
  }
}
