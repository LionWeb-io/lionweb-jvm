package io.lionweb.client.impl;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import io.lionweb.client.BulkRequestFailureException;
import io.lionweb.client.api.BulkResponseKeys;
import io.lionweb.client.api.ResponseMessage;
import io.lionweb.client.api.ResponseMessagesListener;
import io.lionweb.serialization.SerializationChunkReader;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.HttpURLConnection;
import java.util.*;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The nodes of the chunk contained in the response of a repository (e.g., to a retrieve request),
 * read incrementally from the body of the response, as they are returned.
 *
 * <p>The members of the response other than {@code chunk} ({@code success}, {@code additionalInfos}
 * or {@code messages}, ...) can precede or follow the chunk. A response reporting failure before
 * the chunk is reported when the instance is created, while one reporting failure after the chunk
 * is reported once the nodes have been read. The messages (read from {@code additionalInfos} or,
 * when absent, from {@code messages}) are passed to the {@link ResponseMessagesListener} once the
 * whole response has been read.
 *
 * <p>The HTTP response is released when all the nodes have been read, when an error occurs or when
 * the instance is closed.
 */
final class StreamingChunkResponse implements Iterator<SerializedClassifierInstance>, Closeable {
  private static final String CHUNK = "chunk";

  private final Request request;
  private final Response response;
  private final JsonReader in;
  private final @Nullable ResponseMessagesListener listener;

  /** The members of the response other than the chunk. */
  private final JsonObject otherMembers = new JsonObject();

  private @Nullable SerializationChunkReader chunkReader;
  private boolean chunkRead = false;
  private boolean closed = false;

  private StreamingChunkResponse(
      @NotNull Request request,
      @NotNull Response response,
      @Nullable ResponseMessagesListener listener) {
    this.request = request;
    this.response = response;
    this.listener = listener;
    ResponseBody body = Objects.requireNonNull(response.body());
    this.in = new JsonReader(body.charStream());
  }

  /** Executes the request and reads the response up to the first node of the chunk. */
  static @NotNull StreamingChunkResponse execute(
      @NotNull OkHttpClient httpClient,
      @NotNull Request request,
      @Nullable ResponseMessagesListener listener)
      throws IOException {
    Response response = httpClient.newCall(request).execute();
    try {
      if (response.code() != HttpURLConnection.HTTP_OK) {
        String body = response.body() == null ? null : response.body().string();
        throw new BulkRequestFailureException(request.url().toString(), response.code(), body);
      }
      StreamingChunkResponse result = new StreamingChunkResponse(request, response, listener);
      result.start();
      return result;
    } catch (IOException | RuntimeException e) {
      response.close();
      throw e;
    }
  }

  private void start() throws IOException {
    if (in.peek() != JsonToken.BEGIN_OBJECT) {
      throw failure();
    }
    in.beginObject();
    readMembers();
  }

  /** Reads the members of the response up to the chunk (excluded) or to the end of the response. */
  private void readMembers() throws IOException {
    while (in.hasNext()) {
      String name = in.nextName();
      if (CHUNK.equals(name) && !chunkRead) {
        chunkRead = true;
        chunkReader = SerializationChunkReader.inside(in);
        return;
      }
      JsonElement value = JsonParser.parseReader(in);
      otherMembers.add(name, value);
      if (BulkResponseKeys.SUCCESS.equals(name) && !isTrue(value)) {
        // Read the rest of the response, to report it, skipping the chunk
        while (in.hasNext()) {
          String otherName = in.nextName();
          if (CHUNK.equals(otherName)) {
            in.skipValue();
          } else {
            otherMembers.add(otherName, JsonParser.parseReader(in));
          }
        }
        throw failure();
      }
    }
    in.endObject();
    if (!isTrue(otherMembers.get(BulkResponseKeys.SUCCESS)) || !chunkRead) {
      throw failure();
    }
    notifyMessages();
    close();
  }

  private static boolean isTrue(@Nullable JsonElement value) {
    return value != null
        && value.isJsonPrimitive()
        && value.getAsJsonPrimitive().isBoolean()
        && value.getAsBoolean();
  }

  private BulkRequestFailureException failure() {
    return new BulkRequestFailureException(
        request.url().toString(), response.code(), new Gson().toJson(otherMembers));
  }

  private void notifyMessages() {
    if (listener == null) {
      return;
    }
    List<ResponseMessage> messages = ResponseMessage.fromResponse(otherMembers);
    if (!messages.isEmpty()) {
      listener.onMessages(request.url().toString(), messages);
    }
  }

  @Override
  public boolean hasNext() {
    if (chunkReader == null) {
      return false;
    }
    try {
      if (chunkReader.hasNext()) {
        return true;
      }
      chunkReader = null;
      readMembers();
      return false;
    } catch (IOException e) {
      close();
      throw new UncheckedIOException(e);
    } catch (RuntimeException e) {
      close();
      throw e;
    }
  }

  @Override
  public SerializedClassifierInstance next() {
    if (!hasNext()) {
      throw new NoSuchElementException();
    }
    try {
      return chunkReader.next();
    } catch (RuntimeException e) {
      close();
      throw e;
    }
  }

  /** Reads all the remaining nodes. The response is released afterwards. */
  @NotNull
  List<SerializedClassifierInstance> readAll() {
    try {
      List<SerializedClassifierInstance> nodes = new ArrayList<>();
      while (hasNext()) {
        nodes.add(next());
      }
      return nodes;
    } finally {
      close();
    }
  }

  /** The remaining nodes, as a stream that must be closed if not consumed completely. */
  @NotNull
  Stream<SerializedClassifierInstance> stream() {
    return StreamSupport.stream(
            Spliterators.spliteratorUnknownSize(this, Spliterator.ORDERED | Spliterator.NONNULL),
            false)
        .onClose(this::close);
  }

  @Override
  public void close() {
    if (closed) {
      return;
    }
    closed = true;
    chunkReader = null;
    response.close();
  }
}
