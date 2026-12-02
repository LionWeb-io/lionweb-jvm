package io.lionweb.client.impl;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.BulkAPIClient;
import io.lionweb.client.api.ChunkLevelBulkAPIClient;
import io.lionweb.client.api.JSONLevelBulkAPIClient;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.SerializationProvider;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.io.IOException;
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

  private final JSONLevelBulkAPIClient jsonLevelClient;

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

  @Nullable
  @Override
  public RepositoryVersionToken createPartitionsFromChunk(
      @NotNull List<SerializedClassifierInstance> data) throws IOException {
    JsonSerialization serialization =
        SerializationProvider.getStandardJsonSerialization(getLionWebVersion());
    String json =
        serialization.serializeToJsonString(
            SerializationChunk.fromNodes(getLionWebVersion(), data));
    return jsonLevelClient.rawCreatePartitions(json);
  }

  @Nullable
  @Override
  public RepositoryVersionToken deletePartitions(List<String> ids) throws IOException {
    return super.deletePartitions(ids);
  }

  /**
   * Stores the nodes, writing them to the request while it is sent, without building the JSON of
   * the whole chunk in memory.
   */
  @Nullable
  @Override
  public RepositoryVersionToken storeChunk(@NotNull List<SerializedClassifierInstance> nodes)
      throws IOException {
    Objects.requireNonNull(nodes, "nodes should not be null");
    if (nodes.isEmpty()) {
      // As SerializationChunk.fromNodes, previously used here
      throw new IllegalArgumentException("nodes should not be empty");
    }
    return store(new StreamingChunkRequestBody(versionString(), nodes::iterator, false));
  }

  /**
   * Stores the nodes, consuming the stream while the request is sent: the nodes are never all held
   * in memory, by this method. The stream is not closed.
   */
  @Nullable
  @Override
  public RepositoryVersionToken storeChunk(@NotNull Stream<SerializedClassifierInstance> nodes)
      throws IOException {
    Objects.requireNonNull(nodes, "nodes should not be null");
    Iterator<SerializedClassifierInstance> iterator = nodes.iterator();
    if (!iterator.hasNext()) {
      throw new IllegalArgumentException("nodes should not be empty");
    }
    return store(new StreamingChunkRequestBody(versionString(), () -> iterator, true));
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
    Request request = buildRetrieveRequest("/bulk/retrieve", nodeIds, retrieveParams(limit));
    return StreamingChunkResponse.execute(
        conf.getHttpClient(), request, conf.getResponseMessagesListener());
  }

  private @Nullable RepositoryVersionToken store(@NotNull RequestBody body) throws IOException {
    Request request = addGZipCompressionHeader(buildRequest("/bulk/store")).post(body).build();
    return performCall(
        request,
        (response, responseBody) ->
            getRepoVersionFromResponse(parseSuccessfulResponse(request, response, responseBody)));
  }

  private @NotNull String versionString() {
    return getLionWebVersion().getVersionString();
  }
}
