package io.lionweb.serialization;

import com.google.gson.JsonParser;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

/**
 * Compares the JsonElement based chunk (de)serialization with the streaming one ({@link
 * SerializationChunkReader} and {@link SerializationChunkWriter}), on LargeLanguage.json. Run it
 * with {@code ./gradlew :core:jmhBenchmark -PjmhArgs="StreamingChunkBenchmark -prof gc"}: {@code
 * gc.alloc.rate.norm} reports the bytes allocated per operation.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 3, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 3, timeUnit = TimeUnit.SECONDS)
@Fork(1)
@State(Scope.Thread)
public class StreamingChunkBenchmark {

  private byte[] jsonBytes;
  private SerializationChunk chunk;

  @Setup(Level.Trial)
  public void setup() throws IOException {
    try (InputStream is = getClass().getResourceAsStream("/serialization/LargeLanguage.json")) {
      if (is == null) {
        throw new IllegalStateException("Resource /serialization/LargeLanguage.json not found");
      }
      jsonBytes = is.readAllBytes();
    }
    chunk =
        new LowLevelJsonSerialization()
            .deserializeSerializationBlock(
                JsonParser.parseString(new String(jsonBytes, StandardCharsets.UTF_8)));
  }

  /** Bytes to chunk, through the JSON tree: what reading a response as a String used to do. */
  @Benchmark
  public SerializationChunk readWithJsonTree() {
    return new LowLevelJsonSerialization()
        .deserializeSerializationBlock(
            JsonParser.parseReader(
                new InputStreamReader(
                    new ByteArrayInputStream(jsonBytes), StandardCharsets.UTF_8)));
  }

  /** Bytes to chunk, streaming. */
  @Benchmark
  public SerializationChunk readStreamingToChunk() {
    return SerializationChunkReader.open(new ByteArrayInputStream(jsonBytes)).readChunk();
  }

  /** Bytes to nodes, streaming, consuming the nodes one at a time without retaining them. */
  @Benchmark
  public void readStreamingNodeByNode(Blackhole bh) {
    try (SerializationChunkReader reader =
        SerializationChunkReader.open(new ByteArrayInputStream(jsonBytes))) {
      while (reader.hasNext()) {
        SerializedClassifierInstance node = reader.next();
        bh.consume(node);
      }
    }
  }

  /** Chunk to bytes, through the JSON tree. */
  @Benchmark
  public byte[] writeWithJsonTree() {
    return new LowLevelJsonSerialization()
        .serializeToJsonString(chunk)
        .getBytes(StandardCharsets.UTF_8);
  }

  /** Chunk to bytes, streaming. */
  @Benchmark
  public byte[] writeStreaming() {
    ByteArrayOutputStream out = new ByteArrayOutputStream(jsonBytes.length);
    try (SerializationChunkWriter writer =
        SerializationChunkWriter.open(out, chunk.getSerializationFormatVersion())) {
      writer.writeNodes(chunk.getClassifierInstances());
      writer.finish();
    }
    return out.toByteArray();
  }
}
