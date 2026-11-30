package io.lionweb.client.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import io.lionweb.client.BulkRequestFailureException;
import io.lionweb.client.api.BulkAPIClient;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.serialization.LowLevelJsonSerialization;
import io.lionweb.serialization.data.SerializationChunk;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

abstract class BulkAPIsLionWebClientImplHelper extends LionWebClientImplHelper {

  BulkAPIsLionWebClientImplHelper(ClientConfiguration clientConfiguration) {
    super(clientConfiguration);
  }

  public @NotNull List<String> ids(int count) throws IOException {
    if (count < 0) {
      throw new IllegalArgumentException("Count should be greater or equal to zero");
    }
    if (count == 0) {
      return List.of();
    }
    Map<String, String> params = new HashMap<>();
    params.put("count", Integer.toString(count));
    Request.Builder rq = buildRequest("/bulk/ids", true, true, true, params);
    Request request = rq.post(RequestBody.create(new byte[0])).build();
    return performJsonCall(
        request,
        responseData ->
            responseData.get("ids").getAsJsonArray().asList().stream()
                .map(je -> je.getAsString())
                .collect(Collectors.toList()));
  }

  List<String> listPartitionsIDs() throws IOException {
    Request request = buildListPartitionsRequest("/bulk/listPartitions", Collections.emptyMap());
    return performJsonCall(
        request,
        responseData -> {
          SerializationChunk serializationBlock =
              new LowLevelJsonSerialization()
                  .deserializeSerializationBlock(responseData.get("chunk"));
          return serializationBlock.getClassifierInstances().stream()
              .filter(n -> n.getParentNodeID() == null)
              .map(n -> n.getID())
              .collect(Collectors.toList());
        });
  }

  @Nullable
  RepositoryVersionToken deletePartitions(List<String> ids) throws IOException {
    JsonArray ja = new JsonArray();
    for (String id : ids) {
      ja.add(id);
    }

    String bodyJson = gson.toJson(ja);
    RequestBody body = RequestBody.create(bodyJson, JSON);

    Request.Builder rq = buildRequest("/bulk/deletePartitions");
    Request request = rq.post(body).build();

    return performCall(
        request,
        (response, responseBody) -> {
          ensureSuccess(request, response, responseBody);
          return getRepoVersionFromResponse(responseBody);
        });
  }

  /**
   * Query parameters for a retrieve call. The specification has no value for infinite depth: in
   * that case depthLimit must be omitted.
   */
  static Map<String, String> retrieveParams(int limit) {
    Map<String, String> params = new HashMap<>();
    if (limit != BulkAPIClient.INFINITE_DEPTH) {
      params.put("depthLimit", String.valueOf(limit));
    }
    return params;
  }

  void ensureSuccess(Request request, Response response, @Nullable String responseBody) {
    boolean success =
        responseBody != null
            && JsonParser.parseString(responseBody).getAsJsonObject().get("success").getAsBoolean();
    if (!success) {
      throw new BulkRequestFailureException(
          request.url().toString(), response.code(), responseBody);
    }
  }
}
