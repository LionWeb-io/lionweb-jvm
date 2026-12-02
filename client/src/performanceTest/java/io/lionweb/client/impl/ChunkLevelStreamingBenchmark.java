package io.lionweb.client.impl;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import io.lionweb.LionWebVersion;
import io.lionweb.client.LionWebBulkClient;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.serialization.LowLevelJsonSerialization;
import io.lionweb.serialization.SerializationProvider;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedReferenceValue;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.openjdk.jmh.annotations.*;

/**
 * Compares retrieving and storing a large chunk through the chunk level bulk APIs, as they were
 * implemented before (reading and writing the whole JSON as strings and JSON trees) and streaming.
 * The server is a minimal local HTTP server returning a fixed response, so that the client side
 * dominates the measure. Run it with {@code ./gradlew :client:jmh
 * -PjmhArgs="ChunkLevelStreamingBenchmark -prof gc"}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 3, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 3, timeUnit = TimeUnit.SECONDS)
@Fork(1)
@State(Scope.Benchmark)
public class ChunkLevelStreamingBenchmark {

  @Param({"100000"})
  public int nodesCount;

  private HttpServer server;
  private byte[] retrieveResponse;
  private List<SerializedClassifierInstance> nodes;
  private LionWebBulkClient client;
  private static final List<String> IDS = List.of("root");

  @Setup(Level.Trial)
  public void setup() throws IOException {
    nodes = nodes(nodesCount);
    String chunk =
        new LowLevelJsonSerialization()
            .serializeToJsonString(
                LowLevelJsonSerialization.groupNodesIntoSerializationBlock(
                    nodes, LionWebVersion.v2024_1));
    retrieveResponse =
        ("{\"success\":true,\"messages\":[],\"chunk\":" + chunk + "}")
            .getBytes(StandardCharsets.UTF_8);
    byte[] storeResponse =
        "{\"success\":true,\"messages\":[{\"kind\":\"RepoVersion\",\"message\":\"\",\"data\":{\"version\":1}}]}"
            .getBytes(StandardCharsets.UTF_8);
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          try (InputStream is = exchange.getRequestBody()) {
            is.transferTo(OutputStream.nullOutputStream());
          }
          byte[] response =
              exchange.getRequestURI().getPath().endsWith("/retrieve")
                  ? retrieveResponse
                  : storeResponse;
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, response.length);
          try (OutputStream os = exchange.getResponseBody()) {
            os.write(response);
          }
        });
    server.start();
    client =
        new LionWebBulkClient(
            LionWebVersion.v2024_1, "localhost", server.getAddress().getPort(), "repo");
  }

  @TearDown(Level.Trial)
  public void tearDown() {
    server.stop(0);
  }

  private static List<SerializedClassifierInstance> nodes(int count) {
    MetaPointer concept = MetaPointer.get("lang", "1", "Concept");
    MetaPointer name = MetaPointer.get("lang", "1", "name");
    MetaPointer children = MetaPointer.get("lang", "1", "children");
    MetaPointer ref = MetaPointer.get("lang", "1", "ref");
    List<SerializedClassifierInstance> nodes = new ArrayList<>(count);
    SerializedClassifierInstance root = new SerializedClassifierInstance("root", concept);
    nodes.add(root);
    for (int i = 1; i < count; i++) {
      SerializedClassifierInstance node = new SerializedClassifierInstance("n" + i, concept);
      node.setPropertyValue(name, "name of node " + i);
      node.addReferenceValue(ref, new SerializedReferenceValue.Entry("root", "root"));
      node.setParentNodeID("root");
      root.addChild(children, node.getID());
      nodes.add(node);
    }
    return nodes;
  }

  /** What retrieveAsChunk did before. */
  @Benchmark
  public List<SerializedClassifierInstance> retrieveAsChunkBefore() throws IOException {
    String json = client.rawRetrieve(IDS, Integer.MAX_VALUE);
    return new LowLevelJsonSerialization()
        .deserializeSerializationBlock(JsonParser.parseString(json))
        .getClassifierInstances();
  }

  @Benchmark
  public List<SerializedClassifierInstance> retrieveAsChunk() throws IOException {
    return client.retrieveAsChunk(IDS, Integer.MAX_VALUE);
  }

  /** Counting the nodes, without keeping them in memory. */
  @Benchmark
  public long retrieveAsStreamChunk() throws IOException {
    try (Stream<SerializedClassifierInstance> stream =
        client.retrieveAsStreamChunk(IDS.stream(), Integer.MAX_VALUE)) {
      return stream.count();
    }
  }

  /** What storeChunk did before. */
  @Benchmark
  public RepositoryVersionToken storeChunkBefore() throws IOException {
    String json =
        SerializationProvider.getStandardJsonSerialization(LionWebVersion.v2024_1)
            .serializeToJsonString(SerializationChunk.fromNodes(LionWebVersion.v2024_1, nodes));
    return client.rawStore(json);
  }

  @Benchmark
  public RepositoryVersionToken storeChunk() throws IOException {
    return client.storeChunk(nodes);
  }

  @Benchmark
  public RepositoryVersionToken storeChunkFromStream() throws IOException {
    return client.storeChunk(nodes.stream());
  }
}
