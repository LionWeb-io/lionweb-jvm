package io.lionweb.client.impl;

import com.google.gson.*;
import io.lionweb.client.BulkRequestFailureException;
import io.lionweb.client.api.BulkCommandOptions;
import io.lionweb.client.api.BulkResponseKeys;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.client.api.ResponseMessage;
import io.lionweb.client.api.ResponseMessagesListener;
import io.lionweb.client.api.VersionedResult;
import io.lionweb.model.Node;
import io.lionweb.utils.IdUtils;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import okhttp3.*;
import org.jetbrains.annotations.Nullable;

abstract class LionWebClientImplHelper {
  protected static final MediaType JSON = MediaType.get("application/json");

  protected final ClientConfiguration conf;
  protected final Gson gson = new GsonBuilder().serializeNulls().create();

  public LionWebClientImplHelper(ClientConfiguration clientConfiguration) {
    this.conf = clientConfiguration;
  }

  public interface ResponseHandler<R> {
    R handleResponse(Response response, String body);
  }

  protected HttpUrl.Builder buildURL(String api) {
    return buildURL(api, true, true);
  }

  protected HttpUrl.Builder buildURL(
      String api, boolean specifyingClientID, boolean specifyingRepository) {
    if (!api.startsWith("/") || api.length() < 2) {
      throw new IllegalArgumentException(
          "api path expected to start with a slash and be at least two characters long");
    }
    HttpUrl.Builder urlBuilder =
        new HttpUrl.Builder()
            .scheme(conf.getProtocol().value)
            .host(conf.getHostname())
            .port(conf.getPort())
            .addPathSegments(api.substring(1));
    if (specifyingClientID) {
      urlBuilder.addQueryParameter("clientId", conf.getClientID());
    }
    if (specifyingRepository) {
      urlBuilder.addQueryParameter("repository", conf.getRepository());
    }
    return urlBuilder;
  }

  protected Request.Builder buildRequest(String api) {
    return buildRequest(api, true, true, true, Collections.emptyMap());
  }

  protected Request.Builder buildRequest(
      String api,
      boolean specifyingClientID,
      boolean specifyingRepository,
      boolean considerAuthenticationToken,
      Map<String, String> additionalParams) {
    HttpUrl.Builder urlBuilder = buildURL(api, specifyingClientID, specifyingRepository);
    additionalParams
        .entrySet()
        .forEach(entry -> urlBuilder.addQueryParameter(entry.getKey(), entry.getValue()));
    Request.Builder rq = new Request.Builder().url(urlBuilder.build());
    if (considerAuthenticationToken) {
      rq = considerAuthenticationToken(rq);
    }
    return rq;
  }

  /**
   * Build the request of a bulk command: besides the given query parameters, it carries the command
   * id (given by the options or generated) and the additional infos of the options, if any.
   *
   * @param options the options of the command, or null for requests which are not bulk commands
   *     (e.g., history requests), which then carry neither command id nor additional infos
   * @param distributable whether the command accepts additional infos to distribute (only
   *     createPartitions, deletePartitions and store do)
   */
  protected Request.Builder buildCommandRequest(
      String api,
      Map<String, String> params,
      @Nullable BulkCommandOptions options,
      boolean distributable) {
    HttpUrl.Builder urlBuilder = buildURL(api, true, true);
    if (!params.isEmpty()) {
      for (Map.Entry<String, String> entry : params.entrySet()) {
        urlBuilder.addQueryParameter(entry.getKey(), entry.getValue());
      }
    }
    if (options != null) {
      addCommandParameters(urlBuilder, options, distributable);
    }
    return considerAuthenticationToken(new Request.Builder().url(urlBuilder.build()));
  }

  private void addCommandParameters(
      HttpUrl.Builder urlBuilder, BulkCommandOptions options, boolean distributable) {
    String commandId = options.getCommandId();
    urlBuilder.addQueryParameter(
        BulkResponseKeys.COMMAND_ID, commandId == null ? conf.nextCommandId() : commandId);
    List<ResponseMessage> additionalInfos = options.getAdditionalInfos();
    if (!additionalInfos.isEmpty()) {
      JsonArray array = new JsonArray(additionalInfos.size());
      for (ResponseMessage additionalInfo : additionalInfos) {
        if (additionalInfo.isDistribute() && !distributable) {
          throw new IllegalArgumentException(
              "Additional infos can be distributed only by the createPartitions, deletePartitions"
                  + " and store commands");
        }
        array.add(additionalInfo.toJson());
      }
      urlBuilder.addQueryParameter(BulkResponseKeys.REQUEST_ADDITIONAL_INFOS, gson.toJson(array));
    }
  }

  protected <R> R performCall(Request request, ResponseHandler<R> responseHandler)
      throws IOException {
    try (Response response = conf.getHttpClient().newCall(request).execute()) {
      String body = Objects.requireNonNull(response.body()).string();
      if (response.code() == HttpURLConnection.HTTP_OK) {
        return responseHandler.handleResponse(response, body);
      } else {
        throw new BulkRequestFailureException(request.url().toString(), response.code(), body);
      }
    }
  }

  /**
   * Perform a call and, once the response is a successful one, pass the parsed JSON body to the
   * given function.
   */
  protected <R> R performJsonCall(Request request, Function<JsonObject, R> handler)
      throws IOException {
    return performCall(
        request,
        (response, responseBody) ->
            handler.apply(parseSuccessfulResponse(request, response, responseBody)));
  }

  /**
   * Parse the body of a LionWeb response, verifying that it reports success. The messages of the
   * response are passed to the {@link ResponseMessagesListener}, if one is configured.
   *
   * @throws BulkRequestFailureException if the response does not report success
   */
  protected JsonObject parseSuccessfulResponse(
      Request request, Response response, @Nullable String responseBody) {
    if (responseBody == null) {
      throw new BulkRequestFailureException(request.url().toString(), response.code(), null);
    }
    JsonObject responseData = JsonParser.parseString(responseBody).getAsJsonObject();
    JsonElement success = responseData.get(BulkResponseKeys.SUCCESS);
    if (success == null || !success.isJsonPrimitive() || !success.getAsBoolean()) {
      throw new BulkRequestFailureException(
          request.url().toString(), response.code(), responseBody);
    }
    notifyResponseMessages(request, responseData);
    return responseData;
  }

  private void notifyResponseMessages(Request request, JsonObject responseData) {
    ResponseMessagesListener listener = conf.getResponseMessagesListener();
    if (listener == null) {
      return;
    }
    List<ResponseMessage> messages = ResponseMessage.fromResponse(responseData);
    if (!messages.isEmpty()) {
      listener.onMessages(request.url().toString(), messages);
    }
  }

  /** Build the request listing the partitions, for the given API and query parameters. */
  protected Request buildListPartitionsRequest(String api, Map<String, String> params) {
    return buildListPartitionsRequest(api, params, null);
  }

  /**
   * Build the request listing the partitions, for the given API, query parameters and command
   * options (null when the request is not a bulk command).
   */
  protected Request buildListPartitionsRequest(
      String api, Map<String, String> params, @Nullable BulkCommandOptions options) {
    return buildCommandRequest(api, params, options, false)
        .addHeader("Accept-Encoding", "gzip")
        .post(RequestBody.create(new byte[0], null))
        .build();
  }

  protected List<Node> listPartitionsNodes(String api, Map<String, String> params)
      throws IOException {
    Request request = buildListPartitionsRequest(api, params);
    return performJsonCall(request, this::nodesOf);
  }

  protected static final String BULK_LIST_PARTITIONS = "/bulk/listPartitions";

  /**
   * List the partitions through the bulk API, returning only the partitions themselves (the nodes
   * without parent): their descendants, if requested through the depth limit, are reachable from
   * them.
   */
  protected List<Node> listPartitionRoots(Map<String, String> params, BulkCommandOptions options)
      throws IOException {
    Request request = buildListPartitionsRequest(BULK_LIST_PARTITIONS, params, options);
    return performJsonCall(request, responseData -> partitionsOf(nodesOf(responseData)));
  }

  /**
   * The nodes without parent, i.e., the partitions. A repository not supporting the depth limit of
   * listPartitions (introduced in 2026.1) returns only partitions anyway.
   */
  private static List<Node> partitionsOf(List<Node> nodes) {
    // Usually the response contains only partitions: no need to copy the list then
    boolean onlyPartitions = true;
    for (int i = 0, size = nodes.size(); i < size; i++) {
      Node n = nodes.get(i);
      if (n.isProxy() || n.getParent() != null) {
        onlyPartitions = false;
        break;
      }
    }
    if (onlyPartitions) {
      return nodes;
    }
    return nodes.stream()
        .filter(n -> !n.isProxy() && n.getParent() == null)
        .collect(Collectors.toList());
  }

  /**
   * Like {@link #listPartitionsNodes(String, Map)}, also returning the repository version reported
   * in the same response.
   */
  protected VersionedResult<List<Node>> listPartitionsNodesWithVersion(
      String api, Map<String, String> params, @Nullable BulkCommandOptions options)
      throws IOException {
    Request request = buildListPartitionsRequest(api, params, options);
    return performJsonCall(
        request,
        responseData ->
            new VersionedResult<>(
                partitionsOf(nodesOf(responseData)), getRepoVersionFromResponse(responseData)));
  }

  private List<Node> nodesOf(JsonObject responseData) {
    return conf.getJsonSerialization().deserializeToNodes(responseData.get("chunk"));
  }

  /** Verify the IDs are valid and build the JSON body of a retrieve request. */
  protected static String retrieveRequestBody(List<String> nodeIds) {
    List<String> invalidIDs =
        nodeIds.stream().filter(id -> !IdUtils.isValidID(id)).collect(Collectors.toList());
    if (!invalidIDs.isEmpty()) {
      throw new IllegalArgumentException("IDs must all be valid. Invalid IDs found: " + invalidIDs);
    }
    return "{\"ids\":["
        + String.join(", ", nodeIds.stream().map(id -> "\"" + id + "\"").toArray(String[]::new))
        + "]}";
  }

  protected Request buildRetrieveRequest(
      String api, List<String> nodeIds, Map<String, String> params) {
    return buildRetrieveRequest(api, nodeIds, params, null);
  }

  /**
   * Build a retrieve request, carrying the given command options (null when the request is not a
   * bulk command).
   */
  protected Request buildRetrieveRequest(
      String api,
      List<String> nodeIds,
      Map<String, String> params,
      @Nullable BulkCommandOptions options) {
    String bodyJson = retrieveRequestBody(nodeIds);
    return buildCommandRequest(api, params, options, false)
        .post(RequestBody.create(bodyJson, JSON))
        .build();
  }

  /** Retrieve the nodes and return only the roots of the trees returned. */
  protected List<Node> retrieveRoots(String api, List<String> nodeIds, Map<String, String> params)
      throws IOException {
    return retrieveRoots(api, nodeIds, params, null);
  }

  /**
   * Retrieve the nodes and return only the roots of the trees returned, carrying the given command
   * options (null when the request is not a bulk command).
   */
  protected List<Node> retrieveRoots(
      String api,
      List<String> nodeIds,
      Map<String, String> params,
      @Nullable BulkCommandOptions options)
      throws IOException {
    Request request = buildRetrieveRequest(api, nodeIds, params, options);
    return performJsonCall(request, this::rootsOf);
  }

  /**
   * Like {@link #retrieveRoots(String, List, Map)}, also returning the repository version reported
   * in the same response.
   */
  protected VersionedResult<List<Node>> retrieveRootsWithVersion(
      String api,
      List<String> nodeIds,
      Map<String, String> params,
      @Nullable BulkCommandOptions options)
      throws IOException {
    Request request = buildRetrieveRequest(api, nodeIds, params, options);
    return performJsonCall(
        request,
        responseData ->
            new VersionedResult<>(rootsOf(responseData), getRepoVersionFromResponse(responseData)));
  }

  /** Deserialize the chunk of a retrieve response and return only the roots of the trees. */
  private List<Node> rootsOf(JsonObject responseData) {
    List<Node> allNodes = nodesOf(responseData);
    Set<String> idsReturned =
        allNodes.stream().filter(n -> !n.isProxy()).map(n -> n.getID()).collect(Collectors.toSet());
    // We want to return only the roots of the trees returned. From those, the other nodes can
    // be accessed
    return allNodes.stream()
        .filter(
            n ->
                !n.isProxy()
                    && (n.getParent() == null || !idsReturned.contains(n.getParent().getID())))
        .collect(Collectors.toList());
  }

  protected Request.Builder considerAuthenticationToken(Request.Builder builder) {
    return (conf.getAuthorizationToken() == null)
        ? builder
        : builder.addHeader("Authorization", conf.getAuthorizationToken());
  }

  protected Request.Builder addGZipCompressionHeader(Request.Builder builder) {
    return builder.addHeader("Content-Encoding", "gzip");
  }

  protected @Nullable RepositoryVersionToken getRepoVersionFromResponse(String responseBody) {
    return getRepoVersionFromResponse(JsonParser.parseString(responseBody).getAsJsonObject());
  }

  /**
   * The version reported by the {@code RepoVersion} message of the response, or null if the
   * response has no such message. Messages are read from the {@code additionalInfos} array (2026.1)
   * or, when it is absent, from the {@code messages} array (2024.1).
   */
  protected @Nullable RepositoryVersionToken getRepoVersionFromResponse(JsonObject responseData) {
    JsonArray messages = ResponseMessage.messagesArray(responseData);
    if (messages == null) {
      return null;
    }
    // The RepoVersion message is the last one, in the responses of our server
    for (int i = messages.size() - 1; i >= 0; i--) {
      JsonElement element = messages.get(i);
      if (!element.isJsonObject()) {
        continue;
      }
      JsonObject message = element.getAsJsonObject();
      JsonElement kind = message.get(BulkResponseKeys.MESSAGE_KIND);
      if (kind == null
          || !kind.isJsonPrimitive()
          || !BulkResponseKeys.REPO_VERSION_KIND.equals(kind.getAsString())) {
        continue;
      }
      JsonElement data = message.get(BulkResponseKeys.MESSAGE_DATA);
      JsonElement version =
          data != null && data.isJsonObject()
              ? data.getAsJsonObject().get(BulkResponseKeys.REPO_VERSION_VERSION)
              : null;
      if (version == null || !version.isJsonPrimitive()) {
        return null;
      }
      return new RepositoryVersionToken(Long.toString(version.getAsLong()));
    }
    return null;
  }
}
