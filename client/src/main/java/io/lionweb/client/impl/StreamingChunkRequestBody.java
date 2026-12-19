package io.lionweb.client.impl;

import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.SerializationChunkWriter;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.Iterator;
import java.util.function.Supplier;
import okhttp3.MediaType;
import okhttp3.RequestBody;
import okio.BufferedSink;
import okio.GzipSink;
import okio.Okio;
import org.jetbrains.annotations.NotNull;

/**
 * A request body containing a serialization chunk, written one node at a time while the request is
 * sent, compressed with gzip. Neither the JSON of the chunk nor the compressed body is ever held in
 * memory as a whole: the request is sent with chunked transfer encoding.
 */
final class StreamingChunkRequestBody extends RequestBody {
  private static final MediaType JSON = MediaType.get("application/json");

  private final String serializationFormatVersion;
  private final Supplier<Iterator<SerializedClassifierInstance>> nodes;
  private final boolean oneShot;

  /**
   * @param nodes provides the nodes to write. It is invoked each time the body is written, which
   *     can happen more than once (e.g., when the request is retried) unless the body is one-shot.
   * @param oneShot true when the nodes can be iterated only once, e.g., when they come from a
   *     stream.
   */
  StreamingChunkRequestBody(
      @NotNull String serializationFormatVersion,
      @NotNull Supplier<Iterator<SerializedClassifierInstance>> nodes,
      boolean oneShot) {
    this.serializationFormatVersion = serializationFormatVersion;
    this.nodes = nodes;
    this.oneShot = oneShot;
  }

  @Override
  public MediaType contentType() {
    return JSON;
  }

  @Override
  public long contentLength() {
    return -1;
  }

  @Override
  public boolean isOneShot() {
    return oneShot;
  }

  @Override
  public void writeTo(@NotNull BufferedSink sink) throws IOException {
    BufferedSink gzipSink = Okio.buffer(new GzipSink(sink));
    Writer writer =
        new BufferedWriter(
            new OutputStreamWriter(gzipSink.outputStream(), JsonSerialization.LIONWEB_CHARSET),
            1024);
    try {
      // The writer is deliberately not closed: on failure the body must stay incomplete, and on
      // success closing gzipSink is enough
      SerializationChunkWriter chunkWriter =
          SerializationChunkWriter.open(writer, serializationFormatVersion);
      Iterator<SerializedClassifierInstance> iterator = nodes.get();
      while (iterator.hasNext()) {
        chunkWriter.writeNode(iterator.next());
      }
      chunkWriter.finish();
      writer.flush();
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    gzipSink.close();
  }
}
