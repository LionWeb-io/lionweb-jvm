package io.lionweb.client.impl;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.BulkAPIClient;
import io.lionweb.client.api.BulkCommandOptions;
import io.lionweb.client.api.ChunkLevelBulkAPIClient;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.SerializationProvider;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.io.IOException;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * HTTP client implementation of {@link io.lionweb.client.api.ChunkLevelBulkAPIClient}, exchanging
 * serialization chunks directly without further object mapping.
 */
public class ClientForChunkLevelBulkAPIs extends BulkAPIsLionWebClientImplHelper
    implements ChunkLevelBulkAPIClient {

  private final ClientForJSONLevelBulkAPIs jsonLevelClient;

  public ClientForChunkLevelBulkAPIs(ClientConfiguration clientConfiguration) {
    super(clientConfiguration);
    jsonLevelClient = new ClientForJSONLevelBulkAPIs(clientConfiguration);
  }

  @NotNull
  @Override
  public LionWebVersion getLionWebVersion() {
    return conf.getJsonSerialization().getLionWebVersion();
  }

  @NotNull
  @Override
  public List<String> listPartitionsIDs() throws IOException {
    return super.listPartitionsIDs();
  }

  /**
   * The partitions, with their descendants up to the given depth, in a single listPartitions call
   * (2026.1). A repository not supporting the depth limit returns only the partitions.
   */
  @NotNull
  @Override
  public List<SerializedClassifierInstance> listPartitionsAsChunk(int depthLimit)
      throws IOException {
    return listPartitionsAsChunk(depthLimit, BulkCommandOptions.DEFAULT);
  }

  /** Like {@link #listPartitionsAsChunk(int)}, with the given command id and additional infos. */
  @NotNull
  @Override
  public List<SerializedClassifierInstance> listPartitionsAsChunk(
      int depthLimit, @NotNull BulkCommandOptions options) throws IOException {
    return super.listPartitionsAsChunk(depthLimit, options);
  }

  @Nullable
  @Override
  public RepositoryVersionToken createPartitionsFromChunk(
      @NotNull List<SerializedClassifierInstance> data) throws IOException {
    return createPartitionsFromChunk(data, BulkCommandOptions.DEFAULT);
  }

  /**
   * Like {@link #createPartitionsFromChunk(List)}, with the given command id and additional infos.
   */
  @Nullable
  public RepositoryVersionToken createPartitionsFromChunk(
      @NotNull List<SerializedClassifierInstance> data, @NotNull BulkCommandOptions options)
      throws IOException {
    JsonSerialization serialization =
        SerializationProvider.getStandardJsonSerialization(getLionWebVersion());
    String json =
        serialization.serializeToJsonString(
            SerializationChunk.fromNodes(getLionWebVersion(), data));
    return jsonLevelClient.rawCreatePartitions(json, options);
  }

  @Nullable
  @Override
  public RepositoryVersionToken deletePartitions(List<String> ids) throws IOException {
    return super.deletePartitions(ids);
  }

  /** Like {@link #deletePartitions(List)}, with the given command id and additional infos. */
  @Nullable
  @Override
  public RepositoryVersionToken deletePartitions(
      List<String> ids, @NotNull BulkCommandOptions options) throws IOException {
    return super.deletePartitions(ids, options);
  }

  /**
   * Stores the nodes, writing them to the request while it is sent, without building the JSON of
   * the whole chunk in memory.
   */
  @Nullable
  @Override
  public RepositoryVersionToken storeChunk(@NotNull List<SerializedClassifierInstance> nodes)
      throws IOException {
    return storeChunk(nodes, BulkCommandOptions.DEFAULT);
  }

  /** Like {@link #storeChunk(List)}, with the given command id and additional infos. */
  @Nullable
  public RepositoryVersionToken storeChunk(
      @NotNull List<SerializedClassifierInstance> nodes, @NotNull BulkCommandOptions options)
      throws IOException {
    Objects.requireNonNull(nodes, "nodes should not be null");
    Objects.requireNonNull(options, "options should not be null");
    if (nodes.isEmpty()) {
      // As SerializationChunk.fromNodes, previously used here
      throw new IllegalArgumentException("nodes should not be empty");
    }
    return store(new StreamingChunkRequestBody(versionString(), nodes::iterator, false), options);
  }

  /**
   * Stores the nodes, consuming the stream while the request is sent: the nodes are never all held
   * in memory, by this method. The stream is not closed.
   */
  @Nullable
  @Override
  public RepositoryVersionToken storeChunk(@NotNull Stream<SerializedClassifierInstance> nodes)
      throws IOException {
    return storeChunk(nodes, BulkCommandOptions.DEFAULT);
  }

  /** Like {@link #storeChunk(Stream)}, with the given command id and additional infos. */
  @Nullable
  public RepositoryVersionToken storeChunk(
      @NotNull Stream<SerializedClassifierInstance> nodes, @NotNull BulkCommandOptions options)
      throws IOException {
    Objects.requireNonNull(nodes, "nodes should not be null");
    Objects.requireNonNull(options, "options should not be null");
    Iterator<SerializedClassifierInstance> iterator = nodes.iterator();
    if (!iterator.hasNext()) {
      throw new IllegalArgumentException("nodes should not be empty");
    }
    return store(new StreamingChunkRequestBody(versionString(), () -> iterator, true), options);
  }

  @NotNull
  @Override
  public List<SerializedClassifierInstance> retrieveAsChunk(
      @Nullable List<String> nodeIds, int limit) throws IOException {
    return retrieveStreaming(nodeIds, limit).readAll();
  }

  @NotNull
  @Override
  public List<SerializedClassifierInstance> retrieveAsChunk(@Nullable List<String> nodeIds)
      throws IOException {
    return retrieveAsChunk(nodeIds, BulkAPIClient.INFINITE_DEPTH);
  }

  /**
   * Retrieves the nodes, returning them while they are read from the response, without holding the
   * whole response in memory. The returned stream must be closed if it is not consumed completely,
   * to release the connection: using it in a try-with-resources statement is recommended.
   */
  @NotNull
  @Override
  public Stream<SerializedClassifierInstance> retrieveAsStreamChunk(
      @NotNull Stream<String> nodeIds, int limit) throws IOException {
    Objects.requireNonNull(nodeIds, "nodeIds should not be null");
    return retrieveStreaming(nodeIds.collect(Collectors.toList()), limit).stream();
  }

  private StreamingChunkResponse retrieveStreaming(@Nullable List<String> nodeIds, int limit)
      throws IOException {
    Request request =
        buildRetrieveRequest(
            "/bulk/retrieve", nodeIds, retrieveParams(limit), BulkCommandOptions.DEFAULT);
    return StreamingChunkResponse.execute(
        conf.getHttpClient(), request, conf.getResponseMessagesListener());
  }

  private @Nullable RepositoryVersionToken store(
      @NotNull RequestBody body, @NotNull BulkCommandOptions options) throws IOException {
    Request request =
        addGZipCompressionHeader(
                buildCommandRequest("/bulk/store", Collections.emptyMap(), options, true))
            .post(body)
            .build();
    return performCall(
        request,
        (response, responseBody) ->
            getRepoVersionFromResponse(parseSuccessfulResponse(request, response, responseBody)));
  }

  private @NotNull String versionString() {
    return getLionWebVersion().getVersionString();
  }
}
