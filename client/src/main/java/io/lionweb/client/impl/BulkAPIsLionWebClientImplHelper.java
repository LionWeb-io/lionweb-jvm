package io.lionweb.client.impl;

import com.google.gson.JsonArray;
import io.lionweb.client.api.BulkAPIClient;
import io.lionweb.client.api.BulkCommandOptions;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.serialization.LowLevelJsonSerialization;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

abstract class BulkAPIsLionWebClientImplHelper extends LionWebClientImplHelper {

  static final String DEPTH_LIMIT = "depthLimit";

  /**
   * Query parameters listing only the partitions. Since the 2026.1 specification, listPartitions
   * returns the partitions with all their descendants when depthLimit is omitted, so the depth
   * limit 0 is sent explicitly.
   */
  static final Map<String, String> ONLY_PARTITIONS_PARAMS =
      Collections.singletonMap(DEPTH_LIMIT, "0");

  BulkAPIsLionWebClientImplHelper(ClientConfiguration clientConfiguration) {
    super(clientConfiguration);
  }

  public @NotNull List<String> ids(int count) throws IOException {
    return ids(count, BulkCommandOptions.DEFAULT);
  }

  public @NotNull List<String> ids(int count, @NotNull BulkCommandOptions options)
      throws IOException {
    if (count < 0) {
      throw new IllegalArgumentException("Count should be greater or equal to zero");
    }
    Objects.requireNonNull(options, "options should not be null");
    if (count == 0) {
      return List.of();
    }
    Map<String, String> params = new HashMap<>();
    params.put("count", Integer.toString(count));
    Request.Builder rq = buildCommandRequest("/bulk/ids", params, options, false);
    Request request = rq.post(RequestBody.create(new byte[0])).build();
    return performJsonCall(
        request,
        responseData ->
            responseData.get("ids").getAsJsonArray().asList().stream()
                .map(je -> je.getAsString())
                .collect(Collectors.toList()));
  }

  List<String> listPartitionsIDs() throws IOException {
    return listPartitionsAsChunk(0, BulkCommandOptions.DEFAULT).stream()
        .filter(n -> n.getParentNodeID() == null)
        .map(n -> n.getID())
        .collect(Collectors.toList());
  }

  /**
   * The nodes returned by listPartitions: the partitions and, depending on the depth limit, their
   * descendants.
   */
  @NotNull
  List<SerializedClassifierInstance> listPartitionsAsChunk(
      int depthLimit, @NotNull BulkCommandOptions options) throws IOException {
    Objects.requireNonNull(options, "options should not be null");
    Request request =
        buildListPartitionsRequest(BULK_LIST_PARTITIONS, listPartitionsParams(depthLimit), options);
    return performJsonCall(
        request,
        responseData -> {
          SerializationChunk serializationBlock =
              new LowLevelJsonSerialization()
                  .deserializeSerializationBlock(responseData.get("chunk"));
          return serializationBlock.getClassifierInstances();
        });
  }

  @Nullable
  RepositoryVersionToken deletePartitions(List<String> ids) throws IOException {
    return deletePartitions(ids, BulkCommandOptions.DEFAULT);
  }

  @Nullable
  RepositoryVersionToken deletePartitions(List<String> ids, @NotNull BulkCommandOptions options)
      throws IOException {
    Objects.requireNonNull(options, "options should not be null");
    JsonArray ja = new JsonArray();
    for (String id : ids) {
      ja.add(id);
    }

    String bodyJson = gson.toJson(ja);
    RequestBody body = RequestBody.create(bodyJson, JSON);

    Request.Builder rq =
        buildCommandRequest("/bulk/deletePartitions", Collections.emptyMap(), options, true);
    Request request = rq.post(body).build();

    return performCall(
        request,
        (response, responseBody) ->
            getRepoVersionFromResponse(parseSuccessfulResponse(request, response, responseBody)));
  }

  /**
   * Query parameters for a retrieve call. The specification has no value for infinite depth: in
   * that case depthLimit must be omitted.
   */
  static Map<String, String> retrieveParams(int limit) {
    Map<String, String> params = new HashMap<>();
    if (limit != BulkAPIClient.INFINITE_DEPTH) {
      params.put(DEPTH_LIMIT, String.valueOf(limit));
    }
    return params;
  }

  /**
   * Query parameters for a listPartitions call (2026.1). As for retrieve, depthLimit is omitted for
   * infinite depth.
   */
  static Map<String, String> listPartitionsParams(int depthLimit) {
    if (depthLimit < 0) {
      throw new IllegalArgumentException("depthLimit should be greater or equal to zero");
    }
    if (depthLimit == 0) {
      return ONLY_PARTITIONS_PARAMS;
    }
    if (depthLimit == BulkAPIClient.INFINITE_DEPTH) {
      return Collections.emptyMap();
    }
    return Collections.singletonMap(DEPTH_LIMIT, Integer.toString(depthLimit));
  }
}
