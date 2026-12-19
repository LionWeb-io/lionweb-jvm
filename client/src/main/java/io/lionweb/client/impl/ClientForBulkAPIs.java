package io.lionweb.client.impl;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.BulkAPIClient;
import io.lionweb.client.api.BulkCommandOptions;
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
 *
 * <p>Each command carries a command id (2026.1): a generated one, or the one given through the
 * {@link BulkCommandOptions} accepted by some overloads, which can also carry the additional infos
 * of the request.
 */
public class ClientForBulkAPIs extends BulkAPIsLionWebClientImplHelper implements BulkAPIClient {

  private final ClientForJSONLevelBulkAPIs jsonLevelClient;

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
    return createPartitions(partitions, BulkCommandOptions.DEFAULT);
  }

  /** Like {@link #createPartitions(List)}, with the given command id and additional infos. */
  public @Nullable RepositoryVersionToken createPartitions(
      List<Node> partitions, @NotNull BulkCommandOptions options) throws IOException {
    return jsonLevelClient.rawCreatePartitions(
        conf.getJsonSerialization()
            .serializeTreesToJsonString(partitions.toArray(new ClassifierInstance<?>[0])),
        options);
  }

  @Override
  public @Nullable RepositoryVersionToken deletePartitions(List<String> ids) throws IOException {
    return super.deletePartitions(ids);
  }

  /** Like {@link #deletePartitions(List)}, with the given command id and additional infos. */
  @Override
  public @Nullable RepositoryVersionToken deletePartitions(
      List<String> ids, @NotNull BulkCommandOptions options) throws IOException {
    return super.deletePartitions(ids, options);
  }

  @Override
  public List<String> listPartitionsIDs() throws IOException {
    return listPartitions().stream().map(n -> n.getID()).collect(Collectors.toList());
  }

  /** The partitions, without their descendants: depthLimit 0 is sent explicitly. */
  @Override
  public List<Node> listPartitions() throws IOException {
    return listPartitions(0, BulkCommandOptions.DEFAULT);
  }

  /**
   * The partitions, with their descendants up to the given depth, in a single listPartitions call
   * (2026.1). A repository not supporting the depth limit returns only the partitions.
   */
  @Override
  public List<Node> listPartitions(int depthLimit) throws IOException {
    return listPartitions(depthLimit, BulkCommandOptions.DEFAULT);
  }

  /** Like {@link #listPartitions(int)}, with the given command id and additional infos. */
  public List<Node> listPartitions(int depthLimit, @NotNull BulkCommandOptions options)
      throws IOException {
    Objects.requireNonNull(options, "options should not be null");
    return listPartitionRoots(listPartitionsParams(depthLimit), options);
  }

  /**
   * Like {@link #listPartitions()}, also returning the version of the repository the partitions
   * were read from.
   */
  public VersionedResult<List<Node>> listPartitionsWithVersion() throws IOException {
    return listPartitionsNodesWithVersion(
        BULK_LIST_PARTITIONS, ONLY_PARTITIONS_PARAMS, BulkCommandOptions.DEFAULT);
  }

  @Override
  public @Nullable RepositoryVersionToken store(List<Node> nodes) throws IOException {
    return store(nodes, BulkCommandOptions.DEFAULT);
  }

  /** Like {@link #store(List)}, with the given command id and additional infos. */
  public @Nullable RepositoryVersionToken store(
      List<Node> nodes, @NotNull BulkCommandOptions options) throws IOException {
    Objects.requireNonNull(options, "options should not be null");
    if (nodes.isEmpty()) {
      return null;
    }
    String json =
        conf.getJsonSerialization()
            .serializeTreesToJsonString(nodes.toArray(new ClassifierInstance<?>[0]));
    return jsonLevelClient.rawStore(json, options);
  }

  @Override
  public List<Node> retrieve(List<String> nodeIds, int limit) throws IOException {
    return retrieve(nodeIds, limit, BulkCommandOptions.DEFAULT);
  }

  /** Like {@link #retrieve(List, int)}, with the given command id and additional infos. */
  public List<Node> retrieve(List<String> nodeIds, int limit, @NotNull BulkCommandOptions options)
      throws IOException {
    Objects.requireNonNull(options, "options should not be null");
    if (nodeIds.isEmpty()) {
      return List.of();
    }
    return retrieveRoots("/bulk/retrieve", nodeIds, retrieveParams(limit), options);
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
    return retrieveRootsWithVersion(
        "/bulk/retrieve", nodeIds, retrieveParams(limit), BulkCommandOptions.DEFAULT);
  }
}
