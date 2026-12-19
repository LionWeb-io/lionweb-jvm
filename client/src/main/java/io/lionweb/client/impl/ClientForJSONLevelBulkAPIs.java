package io.lionweb.client.impl;

import io.lionweb.LionWebVersion;
import io.lionweb.client.BulkRequestFailureException;
import io.lionweb.client.api.BulkCommandOptions;
import io.lionweb.client.api.JSONLevelBulkAPIClient;
import io.lionweb.client.api.RepositoryVersionToken;
import java.io.IOException;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.util.*;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.Buffer;
import okio.BufferedSink;
import okio.GzipSink;
import okio.Okio;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * HTTP client implementation of {@link io.lionweb.client.api.JSONLevelBulkAPIClient} that exchanges
 * raw JSON payloads without deserializing them into model objects.
 */
public class ClientForJSONLevelBulkAPIs extends BulkAPIsLionWebClientImplHelper
    implements JSONLevelBulkAPIClient {

  public ClientForJSONLevelBulkAPIs(ClientConfiguration clientConfiguration) {
    super(clientConfiguration);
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

  @Override
  public @Nullable RepositoryVersionToken rawCreatePartitions(@NotNull String data)
      throws IOException {
    return rawCreatePartitions(data, BulkCommandOptions.DEFAULT);
  }

  /** Like {@link #rawCreatePartitions(String)}, with the given command id and additional infos. */
  public @Nullable RepositoryVersionToken rawCreatePartitions(
      @NotNull String data, @NotNull BulkCommandOptions options) throws IOException {
    Objects.requireNonNull(options, "options should not be null");
    return nodesStoringOperation(data, "createPartitions", options);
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

  @Nullable
  @Override
  public RepositoryVersionToken rawStore(@NotNull String json) throws IOException {
    return rawStore(json, BulkCommandOptions.DEFAULT);
  }

  /** Like {@link #rawStore(String)}, with the given command id and additional infos. */
  @Nullable
  public RepositoryVersionToken rawStore(@NotNull String json, @NotNull BulkCommandOptions options)
      throws IOException {
    Objects.requireNonNull(options, "options should not be null");
    Request.Builder rq = buildCommandRequest("/bulk/store", Collections.emptyMap(), options, true);
    rq = addGZipCompressionHeader(rq);
    RequestBody uncompressedBody = RequestBody.create(json, JSON);
    Request request = rq.post(gzipCompress(uncompressedBody)).build();
    return performCall(
        request,
        (response, responseBody) ->
            getRepoVersionFromResponse(parseSuccessfulResponse(request, response, responseBody)));
  }

  @NotNull
  @Override
  public String rawRetrieve(@NotNull List<String> nodeIds, int limit) throws IOException {
    Request request =
        buildRetrieveRequest(
            "/bulk/retrieve", nodeIds, retrieveParams(limit), BulkCommandOptions.DEFAULT);
    return performJsonCall(request, responseData -> gson.toJson(responseData.get("chunk")));
  }

  private @Nullable RepositoryVersionToken nodesStoringOperation(
      final String json, final String operation, final BulkCommandOptions options) {
    // Build the request
    Request.Builder rb =
        buildCommandRequest("/bulk/" + operation, Collections.emptyMap(), options, true);
    rb = addGZipCompressionHeader(rb);
    RequestBody body =
        CompressionSupport.compress(
            json); // assuming CompressUtil.compress(String) handles JSON compression
    Request request = rb.post(body).build();

    String url = request.url().toString();
    try {
      try (Response response = conf.getHttpClient().newCall(request).execute()) {
        String responseBody = response.body() != null ? response.body().string() : null;
        if (response.code() != HttpURLConnection.HTTP_OK) {
          throw new BulkRequestFailureException(url, response.code(), responseBody);
        } else {
          return getRepoVersionFromResponse(
              parseSuccessfulResponse(request, response, responseBody));
        }
      }
    } catch (ConnectException e) {
      String jsonExcerpt = json.length() > 10000 ? json.substring(0, 1000) + "..." : json;
      throw new RuntimeException(
          "Cannot get answer from the client when contacting at URL "
              + url
              + ". Body: "
              + jsonExcerpt,
          e);
    } catch (IOException e) {
      throw new RuntimeException("IO error while contacting URL " + url, e);
    }
  }

  private RequestBody gzipCompress(RequestBody original) throws IOException {
    Buffer buffer = new Buffer();
    original.writeTo(buffer);

    RequestBody gzippedBody =
        new RequestBody() {
          @Override
          public MediaType contentType() {
            return original.contentType();
          }

          @Override
          public long contentLength() {
            return -1; // unknown
          }

          @Override
          public void writeTo(BufferedSink sink) throws IOException {
            GzipSink gzipSink = new GzipSink(sink);
            BufferedSink compressedSink = Okio.buffer(gzipSink);
            buffer.copyTo(compressedSink.getBuffer(), 0, buffer.size());
            compressedSink.close();
          }
        };

    return gzippedBody;
  }
}
