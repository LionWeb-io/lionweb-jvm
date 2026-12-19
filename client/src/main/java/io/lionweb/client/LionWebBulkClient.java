package io.lionweb.client;

import io.lionweb.LionWebVersion;
import io.lionweb.client.api.*;
import io.lionweb.client.impl.*;
import io.lionweb.model.Node;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.SerializationProvider;
import io.lionweb.serialization.UnavailableNodePolicy;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import okhttp3.*;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** LionWeb Client to operate on all the bulk APIs. */
public class LionWebBulkClient
    implements JSONLevelBulkAPIClient,
        ChunkLevelBulkAPIClient,
        BulkAPIClient,
        DBAdminAPIClient,
        InspectionAPIClient,
        HistoryAPIClient {

  public static class Builder {
    protected LionWebVersion lionWebVersion = LionWebVersion.currentVersion;
    protected String hostname = "localhost";
    protected int port = 3005;
    protected String authorizationToken = null;
    protected String clientID = "GenericJavaBasedLionWebClient";
    protected String repository = "default";
    protected long connectTimeoutInSeconds = 60;
    protected long callTimeoutInSeconds = 60;
    protected @Nullable ResponseMessagesListener responseMessagesListener = null;

    public Builder withVersion(LionWebVersion version) {
      this.lionWebVersion = version;
      return this;
    }

    public Builder withHostname(String hostname) {
      this.hostname = hostname;
      return this;
    }

    public Builder withPort(int port) {
      this.port = port;
      return this;
    }

    public Builder withAuthorizationToken(String token) {
      this.authorizationToken = token;
      return this;
    }

    public Builder withClientID(String clientID) {
      this.clientID = clientID;
      return this;
    }

    public Builder withRepository(String repository) {
      this.repository = repository;
      return this;
    }

    public Builder withConnectTimeout(long seconds) {
      this.connectTimeoutInSeconds = seconds;
      return this;
    }

    public Builder withCallTimeout(long seconds) {
      this.callTimeoutInSeconds = seconds;
      return this;
    }

    /**
     * Set a listener notified of the messages included in successful responses.
     *
     * @see LionWebBulkClient#setResponseMessagesListener(ResponseMessagesListener)
     */
    public Builder withResponseMessagesListener(@Nullable ResponseMessagesListener listener) {
      this.responseMessagesListener = listener;
      return this;
    }

    public LionWebBulkClient build() {
      LionWebBulkClient client =
          new LionWebBulkClient(
              lionWebVersion,
              hostname,
              port,
              authorizationToken,
              clientID,
              repository,
              connectTimeoutInSeconds,
              callTimeoutInSeconds);
      client.setResponseMessagesListener(responseMessagesListener);
      return client;
    }
  }

  protected static final MediaType JSON = MediaType.get("application/json");

  protected final Protocol protocol = Protocol.HTTP;
  protected final String hostname;
  protected final int port;
  protected final String authorizationToken;
  protected final String clientID;
  protected final String repository;
  protected final OkHttpClient httpClient;
  protected final JsonSerialization jsonSerialization;
  private volatile @Nullable ResponseMessagesListener responseMessagesListener;

  private final ClientForInspectionAPIs inspectionAPIs;
  private final ClientForDBAdminAPIs dbAdminAPIs;
  private final ClientForBulkAPIs bulkAPIs;
  private final ClientForChunkLevelBulkAPIs chunkLevelBulkAPIs;
  private final ClientForJSONLevelBulkAPIs jsonLevelBulkAPIs;
  private final ClientForHistoryAPIs historyAPIs;

  //
  // Constructors
  //

  public LionWebBulkClient(
      @NotNull LionWebVersion lionWebVersion, String hostname, int port, String repository) {
    this(lionWebVersion, hostname, port, null, "GenericJavaBasedLionWebClient", repository, 60, 60);
  }

  public LionWebBulkClient(
      @NotNull LionWebVersion lionWebVersion,
      @NotNull String hostname,
      int port,
      @Nullable String authorizationToken,
      @NotNull String clientID,
      @NotNull String repository,
      long connectTimeoutInSeconds,
      long callTimeoutInSeconds) {
    this.hostname = hostname;
    this.port = port;
    this.authorizationToken = authorizationToken;
    this.clientID = clientID;
    this.repository = repository;

    this.httpClient =
        new OkHttpClient.Builder()
            .connectTimeout(connectTimeoutInSeconds, TimeUnit.SECONDS)
            .readTimeout(callTimeoutInSeconds, TimeUnit.SECONDS)
            .writeTimeout(callTimeoutInSeconds, TimeUnit.SECONDS)
            .callTimeout(callTimeoutInSeconds, TimeUnit.SECONDS)
            .build();

    this.jsonSerialization = SerializationProvider.getStandardJsonSerialization(lionWebVersion);
    this.jsonSerialization.enableDynamicNodes();
    this.jsonSerialization.setUnavailableChildrenPolicy(UnavailableNodePolicy.PROXY_NODES);
    this.jsonSerialization.setUnavailableParentPolicy(UnavailableNodePolicy.PROXY_NODES);
    this.jsonSerialization.setUnavailableReferenceTargetPolicy(UnavailableNodePolicy.PROXY_NODES);

    ClientConfiguration conf = buildRepositoryConfiguration();
    this.inspectionAPIs = new ClientForInspectionAPIs(conf);
    this.dbAdminAPIs = new ClientForDBAdminAPIs(conf);
    this.jsonLevelBulkAPIs = new ClientForJSONLevelBulkAPIs(conf);
    this.chunkLevelBulkAPIs = new ClientForChunkLevelBulkAPIs(conf);
    this.bulkAPIs = new ClientForBulkAPIs(conf);
    this.historyAPIs = new ClientForHistoryAPIs(conf);
  }

  protected ClientConfiguration buildRepositoryConfiguration() {
    return new ClientConfiguration(
        protocol,
        hostname,
        port,
        authorizationToken,
        clientID,
        repository,
        httpClient,
        jsonSerialization,
        this::notifyResponseMessages);
  }

  private void notifyResponseMessages(
      @NotNull String url, @NotNull List<ResponseMessage> messages) {
    ResponseMessagesListener listener = responseMessagesListener;
    if (listener != null) {
      listener.onMessages(url, messages);
    }
  }

  //
  // Configuration
  //

  public @NotNull JsonSerialization getJsonSerialization() {
    return jsonSerialization;
  }

  /**
   * Set the listener notified of the messages included in successful responses, such as {@code
   * IdNotFound} messages returned by a retrieve. Messages of failed responses are instead available
   * through {@link BulkRequestFailureException#getMessages()}. Pass null to remove the listener.
   */
  public void setResponseMessagesListener(@Nullable ResponseMessagesListener listener) {
    this.responseMessagesListener = listener;
  }

  public @Nullable ResponseMessagesListener getResponseMessagesListener() {
    return responseMessagesListener;
  }

  //
  // Raw Bulk APIs
  //

  @Override
  public @Nullable RepositoryVersionToken rawCreatePartitions(@NotNull String data)
      throws IOException {
    return jsonLevelBulkAPIs.rawCreatePartitions(data);
  }

  /**
   * Like {@link #rawCreatePartitions(String)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  public @Nullable RepositoryVersionToken rawCreatePartitions(
      @NotNull String data, @NotNull BulkCommandOptions options) throws IOException {
    return jsonLevelBulkAPIs.rawCreatePartitions(data, options);
  }

  @Override
  @Nullable
  public RepositoryVersionToken rawStore(@NotNull String nodes) throws IOException {
    return jsonLevelBulkAPIs.rawStore(nodes);
  }

  /**
   * Like {@link #rawStore(String)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  public @Nullable RepositoryVersionToken rawStore(
      @NotNull String nodes, @NotNull BulkCommandOptions options) throws IOException {
    return jsonLevelBulkAPIs.rawStore(nodes, options);
  }

  @Override
  @NotNull
  public String rawRetrieve(@NotNull List<String> nodeIds, int limit) throws IOException {
    return jsonLevelBulkAPIs.rawRetrieve(nodeIds, limit);
  }

  @NotNull
  @Override
  public String rawRetrieve(@Nullable List<String> nodeIds) throws IOException {
    return JSONLevelBulkAPIClient.super.rawRetrieve(nodeIds);
  }

  //
  // Bulk APIs
  //

  @Nullable
  @Override
  public RepositoryVersionToken createPartitions(List<Node> partitions) throws IOException {
    return bulkAPIs.createPartitions(partitions);
  }

  /**
   * Like {@link #createPartitions(List)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  public @Nullable RepositoryVersionToken createPartitions(
      List<Node> partitions, @NotNull BulkCommandOptions options) throws IOException {
    return bulkAPIs.createPartitions(partitions, options);
  }

  public @Nullable RepositoryVersionToken createPartition(@NotNull Node partition)
      throws IOException {
    return createPartitions(List.of(partition));
  }

  @Override
  public @Nullable RepositoryVersionToken deletePartitions(List<String> ids) throws IOException {
    return bulkAPIs.deletePartitions(ids);
  }

  /**
   * Like {@link #deletePartitions(List)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  public @Nullable RepositoryVersionToken deletePartitions(
      List<String> ids, @NotNull BulkCommandOptions options) throws IOException {
    return bulkAPIs.deletePartitions(ids, options);
  }

  /** The partitions, without their descendants: the depth limit 0 is sent explicitly. */
  @Override
  public List<Node> listPartitions() throws IOException {
    return bulkAPIs.listPartitions();
  }

  /**
   * The partitions, with their descendants up to the given depth limit ({@link
   * BulkAPIClient#INFINITE_DEPTH} for no limit), read with a single listPartitions call (2026.1).
   * Only the partitions are returned: their descendants are reachable from them. A repository not
   * supporting the depth limit of listPartitions returns only the partitions.
   */
  @Override
  public List<Node> listPartitions(int depthLimit) throws IOException {
    return bulkAPIs.listPartitions(depthLimit);
  }

  /**
   * Like {@link #listPartitions(int)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  public List<Node> listPartitions(int depthLimit, @NotNull BulkCommandOptions options)
      throws IOException {
    return bulkAPIs.listPartitions(depthLimit, options);
  }

  /**
   * Like {@link #listPartitions()}, also returning the version of the repository the partitions
   * were read from, as reported by the {@code RepoVersion} message of the response.
   *
   * @return the partitions and the repository version, which is null if the repository did not
   *     report it
   * @see #retrieveWithVersion(List, int)
   */
  public @NotNull VersionedResult<List<Node>> listPartitionsWithVersion() throws IOException {
    return bulkAPIs.listPartitionsWithVersion();
  }

  @NotNull
  @Override
  public List<String> listPartitionsIDs() throws IOException {
    return listPartitions().stream().map(Node::getID).collect(Collectors.toList());
  }

  @NotNull
  @Override
  public List<String> ids(int count) throws IOException {
    return bulkAPIs.ids(count);
  }

  /**
   * Like {@link #ids(int)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  public @NotNull List<String> ids(int count, @NotNull BulkCommandOptions options)
      throws IOException {
    return bulkAPIs.ids(count, options);
  }

  @Override
  public @Nullable RepositoryVersionToken store(List<Node> nodes) throws IOException {
    return bulkAPIs.store(nodes);
  }

  /**
   * Like {@link #store(List)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  public @Nullable RepositoryVersionToken store(
      List<Node> nodes, @NotNull BulkCommandOptions options) throws IOException {
    return bulkAPIs.store(nodes, options);
  }

  public @Nullable RepositoryVersionToken store(@NotNull Node node) throws IOException {
    return store(List.of(node));
  }

  @Override
  public List<Node> retrieve(List<String> nodeIds) throws IOException {
    return retrieve(nodeIds, BulkAPIClient.INFINITE_DEPTH);
  }

  public @NotNull Node retrieve(@NotNull String nodeId) throws IOException {
    Objects.requireNonNull(nodeId, "nodeId should not be null");
    List<Node> nodes = retrieve(List.of(nodeId), BulkAPIClient.INFINITE_DEPTH);
    List<Node> matchingNodes =
        nodes.stream().filter(n -> nodeId.equals(n.getID())).collect(Collectors.toList());
    if (matchingNodes.size() != 1) {
      throw new IllegalArgumentException("Node not found: " + nodeId);
    }
    return matchingNodes.get(0);
  }

  @Override
  public List<Node> retrieve(List<String> nodeIds, int limit) throws IOException {
    return bulkAPIs.retrieve(nodeIds, limit);
  }

  /**
   * Like {@link #retrieve(List, int)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  public List<Node> retrieve(List<String> nodeIds, int limit, @NotNull BulkCommandOptions options)
      throws IOException {
    return bulkAPIs.retrieve(nodeIds, limit, options);
  }

  /**
   * Like {@link #retrieve(List, int)}, also returning the version of the repository the nodes were
   * read from, as reported by the {@code RepoVersion} message of the response. The response is
   * parsed once, as for {@link #retrieve(List, int)}.
   *
   * <p>This supports the retrieve → modify → store workflow:
   *
   * <pre>{@code
   * VersionedResult<List<Node>> read = client.retrieveWithVersion(List.of("p1"), INFINITE_DEPTH);
   * RepositoryVersionToken readVersion = read.getRepoVersion();
   * // ... modify read.getValue() ...
   * RepositoryVersionToken storedVersion = client.store(read.getValue());
   * }</pre>
   *
   * Knowing the version read, the caller can tell whether other changes may have happened between
   * the retrieve and the store. The client performs no check of its own: the store is not
   * conditional on the version read and no conflict is detected.
   *
   * @return the root nodes retrieved and the repository version, which is null if the repository
   *     did not report it or if {@code nodeIds} is empty (no request is sent in that case)
   */
  public @NotNull VersionedResult<List<Node>> retrieveWithVersion(
      @NotNull List<String> nodeIds, int limit) throws IOException {
    return bulkAPIs.retrieveWithVersion(nodeIds, limit);
  }

  /**
   * Like {@link #retrieveWithVersion(List, int)} with no depth limit.
   *
   * @see #retrieveWithVersion(List, int)
   */
  public @NotNull VersionedResult<List<Node>> retrieveWithVersion(@NotNull List<String> nodeIds)
      throws IOException {
    return retrieveWithVersion(nodeIds, BulkAPIClient.INFINITE_DEPTH);
  }

  @NotNull
  @Override
  public LionWebVersion getLionWebVersion() {
    return jsonSerialization.getLionWebVersion();
  }

  //
  // Bulk APIs - Chunk level
  //

  @NotNull
  @Override
  public List<SerializedClassifierInstance> listPartitionsAsChunk(int depthLimit)
      throws IOException {
    return this.chunkLevelBulkAPIs.listPartitionsAsChunk(depthLimit);
  }

  /**
   * Like {@link #listPartitionsAsChunk(int)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  @NotNull
  public List<SerializedClassifierInstance> listPartitionsAsChunk(
      int depthLimit, @NotNull BulkCommandOptions options) throws IOException {
    return this.chunkLevelBulkAPIs.listPartitionsAsChunk(depthLimit, options);
  }

  @Nullable
  @Override
  public RepositoryVersionToken createPartitionsFromChunk(
      @NotNull List<SerializedClassifierInstance> data) throws IOException {
    return this.chunkLevelBulkAPIs.createPartitionsFromChunk(data);
  }

  /**
   * Like {@link #createPartitionsFromChunk(List)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  @Nullable
  public RepositoryVersionToken createPartitionsFromChunk(
      @NotNull List<SerializedClassifierInstance> data, @NotNull BulkCommandOptions options)
      throws IOException {
    return this.chunkLevelBulkAPIs.createPartitionsFromChunk(data, options);
  }

  @Nullable
  @Override
  public RepositoryVersionToken storeChunk(@NotNull List<SerializedClassifierInstance> nodes)
      throws IOException {
    return this.chunkLevelBulkAPIs.storeChunk(nodes);
  }

  /**
   * Like {@link #storeChunk(List)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  @Nullable
  public RepositoryVersionToken storeChunk(
      @NotNull List<SerializedClassifierInstance> nodes, @NotNull BulkCommandOptions options)
      throws IOException {
    return this.chunkLevelBulkAPIs.storeChunk(nodes, options);
  }

  /**
   * Like {@link #storeChunk(Stream)}, with the given command id and additional infos.
   *
   * @see BulkCommandOptions
   */
  @Nullable
  public RepositoryVersionToken storeChunk(
      @NotNull Stream<SerializedClassifierInstance> nodes, @NotNull BulkCommandOptions options)
      throws IOException {
    return this.chunkLevelBulkAPIs.storeChunk(nodes, options);
  }

  @NotNull
  @Override
  public List<SerializedClassifierInstance> retrieveAsChunk(
      @Nullable List<String> nodeIds, int limit) throws IOException {
    return this.chunkLevelBulkAPIs.retrieveAsChunk(nodeIds, limit);
  }

  @NotNull
  @Override
  public List<SerializedClassifierInstance> retrieveAsChunk(@Nullable List<String> nodeIds)
      throws IOException {
    return this.chunkLevelBulkAPIs.retrieveAsChunk(nodeIds);
  }

  @Nullable
  @Override
  public RepositoryVersionToken storeChunk(@NotNull Stream<SerializedClassifierInstance> nodes)
      throws IOException {
    return this.chunkLevelBulkAPIs.storeChunk(nodes);
  }

  @NotNull
  @Override
  public Stream<SerializedClassifierInstance> retrieveAsStreamChunk(
      @NotNull Stream<String> nodeIds, int limit) throws IOException {
    return this.chunkLevelBulkAPIs.retrieveAsStreamChunk(nodeIds, limit);
  }

  //
  // DBAdmin APIs
  //

  @Override
  public void createRepository(@NotNull RepositoryConfiguration repositoryConfiguration)
      throws IOException {
    dbAdminAPIs.createRepository(repositoryConfiguration);
  }

  @Override
  public void deleteRepository(@NotNull String repositoryName) throws IOException {
    dbAdminAPIs.deleteRepository(repositoryName);
  }

  @Override
  public void createDatabase() throws IOException {
    dbAdminAPIs.createDatabase();
  }

  @Override
  public @NotNull Set<RepositoryConfiguration> listRepositories() throws IOException {
    return dbAdminAPIs.listRepositories();
  }

  //
  // Inspection APIs
  //

  @Override
  public Map<ClassifierKey, ClassifierResult> nodesByClassifier(@Nullable Integer limit)
      throws IOException {
    return inspectionAPIs.nodesByClassifier(limit);
  }

  @Override
  public Map<String, ClassifierResult> nodesByLanguage(@Nullable Integer limit) throws IOException {
    return inspectionAPIs.nodesByLanguage(limit);
  }

  //
  // History APIs
  //

  @NotNull
  @Override
  public List<Node> listPartitions(@NotNull RepositoryVersionToken repoVersion) throws IOException {
    Objects.requireNonNull(repoVersion, "repoVersion cannot be null");
    return historyAPIs.listPartitions(repoVersion);
  }

  @NotNull
  @Override
  public List<Node> retrieve(
      @NotNull RepositoryVersionToken repoVersion, @NotNull List<String> nodeIds, int limit)
      throws IOException {
    Objects.requireNonNull(repoVersion, "repoVersion cannot be null");
    Objects.requireNonNull(nodeIds, "nodeIds cannot be null");
    return historyAPIs.retrieve(repoVersion, nodeIds, limit);
  }
}
