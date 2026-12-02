package io.lionweb.client.impl;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.lionweb.LionWebVersion;
import io.lionweb.client.BulkRequestFailureException;
import io.lionweb.client.LionWebBulkClient;
import io.lionweb.client.api.ResponseMessage;
import io.lionweb.serialization.DeserializationException;
import io.lionweb.serialization.LowLevelJsonSerialization;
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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Checks the streaming store and retrieve of the chunk level bulk APIs. */
public class ChunkLevelStreamingTest {

  private static final String STORE_RESPONSE =
      "{\"success\":true,\"messages\":[{\"kind\":\"RepoVersion\",\"message\":\"\","
          + "\"data\":{\"version\":3}}]}";

  private HttpServer server;
  private volatile int responseCode;
  private volatile String responseBody;
  private volatile String lastRequestBody;
  private volatile String lastContentEncoding;
  private volatile String lastTransferEncoding;
  private volatile String lastContentLength;
  private LionWebBulkClient client;

  @BeforeEach
  public void setUp() throws IOException {
    responseCode = 200;
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          lastContentEncoding = exchange.getRequestHeaders().getFirst("Content-Encoding");
          lastTransferEncoding = exchange.getRequestHeaders().getFirst("Transfer-Encoding");
          lastContentLength = exchange.getRequestHeaders().getFirst("Content-Length");
          InputStream is = exchange.getRequestBody();
          if ("gzip".equals(lastContentEncoding)) {
            is = new GZIPInputStream(is);
          }
          try (InputStream in = is) {
            lastRequestBody = new String(in.readAllBytes(), StandardCharsets.UTF_8);
          }
          byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(responseCode, bytes.length);
          try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
          }
        });
    server.start();
    client =
        new LionWebBulkClient(
            LionWebVersion.v2024_1, "localhost", server.getAddress().getPort(), "MyRepo");
  }

  @AfterEach
  public void tearDown() {
    server.stop(0);
  }

  private static List<SerializedClassifierInstance> nodes(int count) {
    MetaPointer concept = MetaPointer.get("lang", "1", "Concept");
    MetaPointer name = MetaPointer.get("lang", "1", "name");
    MetaPointer children = MetaPointer.get("lang", "1", "children");
    MetaPointer ref = MetaPointer.get("lang2", "2", "ref");
    List<SerializedClassifierInstance> nodes = new ArrayList<>();
    SerializedClassifierInstance root = new SerializedClassifierInstance("root", concept);
    root.setPropertyValue(name, "root");
    nodes.add(root);
    for (int i = 0; i < count - 1; i++) {
      SerializedClassifierInstance child = new SerializedClassifierInstance("n" + i, concept);
      child.setPropertyValue(name, "node \"" + i + "\" àè");
      child.setParentNodeID("root");
      child.addReferenceValue(ref, new SerializedReferenceValue.Entry("root", "root"));
      root.addChild(children, child.getID());
      nodes.add(child);
    }
    return nodes;
  }

  private static String chunkJson(List<SerializedClassifierInstance> nodes) {
    return new LowLevelJsonSerialization()
        .serializeToJsonString(
            LowLevelJsonSerialization.groupNodesIntoSerializationBlock(
                nodes, LionWebVersion.v2024_1));
  }

  private static String chunkResponse(List<SerializedClassifierInstance> nodes) {
    return "{\"success\":true,\"messages\":[],\"chunk\":" + chunkJson(nodes) + "}";
  }

  @Test
  public void storeChunkFromStreamSendsTheNodesCompressedAndChunked() throws IOException {
    responseBody = STORE_RESPONSE;
    List<SerializedClassifierInstance> nodes = nodes(1000);
    AtomicInteger consumed = new AtomicInteger();
    Stream<SerializedClassifierInstance> stream =
        nodes.stream().peek(n -> consumed.incrementAndGet());

    assertEquals("3", client.storeChunk(stream).getToken());

    assertEquals(1000, consumed.get());
    assertEquals("gzip", lastContentEncoding);
    assertEquals("chunked", lastTransferEncoding);
    assertNull(lastContentLength);
    SerializationChunk sent =
        new LowLevelJsonSerialization().deserializeSerializationBlock(lastRequestBody);
    assertEquals(LionWebVersion.v2024_1.getVersionString(), sent.getSerializationFormatVersion());
    assertEquals(nodes, sent.getClassifierInstances());
    assertEquals(
        LowLevelJsonSerialization.groupNodesIntoSerializationBlock(nodes, LionWebVersion.v2024_1),
        sent);
  }

  @Test
  public void storeChunkFromListSendsTheSameChunk() throws IOException {
    responseBody = STORE_RESPONSE;
    List<SerializedClassifierInstance> nodes = nodes(10);
    assertEquals("3", client.storeChunk(nodes).getToken());
    assertEquals(
        LowLevelJsonSerialization.groupNodesIntoSerializationBlock(nodes, LionWebVersion.v2024_1),
        new LowLevelJsonSerialization().deserializeSerializationBlock(lastRequestBody));
  }

  @Test
  public void storeChunkOfNoNodesIsRejectedAsBefore() {
    responseBody = STORE_RESPONSE;
    assertThrows(IllegalArgumentException.class, () -> client.storeChunk(Collections.emptyList()));
    assertThrows(IllegalArgumentException.class, () -> client.storeChunk(Stream.empty()));
  }

  @Test
  public void storeChunkChecksSuccess() {
    responseBody = "{\"success\":false,\"messages\":[{\"kind\":\"Error\",\"message\":\"boom\"}]}";
    assertThrows(BulkRequestFailureException.class, () -> client.storeChunk(nodes(3).stream()));
    responseCode = 500;
    assertThrows(BulkRequestFailureException.class, () -> client.storeChunk(nodes(3)));
  }

  @Test
  public void storeChunkFailingWhileProducingTheNodesDoesNotSendAValidChunk() {
    responseBody = STORE_RESPONSE;
    Stream<SerializedClassifierInstance> failing =
        Stream.concat(
            nodes(3).stream(),
            Stream.of(1)
                .map(
                    i -> {
                      throw new IllegalStateException("cannot produce the node");
                    }));
    assertThrows(Exception.class, () -> client.storeChunk(failing));
  }

  @Test
  public void retrieveAsStreamChunkReturnsTheNodes() throws IOException {
    List<SerializedClassifierInstance> nodes = nodes(1000);
    responseBody = chunkResponse(nodes);
    try (Stream<SerializedClassifierInstance> retrieved =
        client.retrieveAsStreamChunk(Stream.of("root"))) {
      assertEquals(nodes, retrieved.collect(Collectors.toList()));
    }
    assertTrue(lastRequestBody.contains("\"root\""));
    assertEquals(nodes, client.retrieveAsChunk(List.of("root")));
    assertEquals(nodes, client.retrieveAsChunk(List.of("root"), 3));
  }

  @Test
  public void retrieveAsStreamChunkCanBeClosedBeforeTheEnd() throws IOException {
    List<SerializedClassifierInstance> nodes = nodes(1000);
    responseBody = chunkResponse(nodes);
    for (int i = 0; i < 10; i++) {
      try (Stream<SerializedClassifierInstance> retrieved =
          client.retrieveAsStreamChunk(Stream.of("root"))) {
        assertEquals(nodes.subList(0, 5), retrieved.limit(5).collect(Collectors.toList()));
      }
    }
    // The connections have been released
    assertEquals(nodes, client.retrieveAsChunk(List.of("root")));
  }

  @Test
  public void retrieveAcceptsTheMembersOfTheResponseInAnyOrder() throws IOException {
    List<SerializedClassifierInstance> nodes = nodes(5);
    String chunk = chunkJson(nodes);
    for (String response :
        List.of(
            "{\"chunk\":" + chunk + ",\"success\":true,\"messages\":[]}",
            "{\"messages\":[],\"chunk\":" + chunk + ",\"success\":true}",
            "{\"success\":true,\"chunk\":" + chunk + ",\"messages\":[]}")) {
      responseBody = response;
      assertEquals(nodes, client.retrieveAsChunk(List.of("root")), response);
      try (Stream<SerializedClassifierInstance> retrieved =
          client.retrieveAsStreamChunk(Stream.of("root"))) {
        assertEquals(nodes, retrieved.collect(Collectors.toList()), response);
      }
    }
  }

  @Test
  public void retrieveReportsFailures() throws IOException {
    String chunk = chunkJson(nodes(5));
    // Failure reported before the chunk
    responseBody =
        "{\"success\":false,\"messages\":[{\"kind\":\"Error\",\"message\":\"boom\"}],\"chunk\":"
            + chunk
            + "}";
    assertThrows(
        BulkRequestFailureException.class, () -> client.retrieveAsStreamChunk(Stream.of("root")));
    // Failure reported after the chunk: noticed once the nodes have been read
    responseBody = "{\"chunk\":" + chunk + ",\"success\":false,\"messages\":[]}";
    assertThrows(BulkRequestFailureException.class, () -> client.retrieveAsChunk(List.of("root")));
    // No chunk
    responseBody = "{\"success\":true,\"messages\":[]}";
    assertThrows(BulkRequestFailureException.class, () -> client.retrieveAsChunk(List.of("root")));
    // HTTP error
    responseCode = 500;
    responseBody = "{\"success\":false,\"messages\":[]}";
    BulkRequestFailureException e =
        assertThrows(
            BulkRequestFailureException.class, () -> client.retrieveAsChunk(List.of("root")));
    assertEquals(500, e.getResponseCode());
    responseCode = 200;
    // Malformed chunk
    responseBody =
        "{\"success\":true,\"messages\":[],\"chunk\":{\"serializationFormatVersion\":\"2024.1\","
            + "\"languages\":[],\"nodes\":[{\"id\":\"a\"}]}}";
    assertThrows(DeserializationException.class, () -> client.retrieveAsChunk(List.of("root")));
    // Truncated response
    responseBody = chunkResponse(nodes(5)).substring(0, 300);
    assertThrows(RuntimeException.class, () -> client.retrieveAsChunk(List.of("root")));
  }

  @Test
  public void retrieveNotifiesTheMessages() throws IOException {
    List<SerializedClassifierInstance> nodes = nodes(3);
    responseBody =
        "{\"success\":true,\"chunk\":"
            + chunkJson(nodes)
            + ",\"messages\":[{\"kind\":\"IdNotFound\",\"message\":\"not found\","
            + "\"data\":{\"id\":\"n1\"}}]}";
    List<ResponseMessage> received = new ArrayList<>();
    client.setResponseMessagesListener((url, messages) -> received.addAll(messages));
    try (Stream<SerializedClassifierInstance> retrieved =
        client.retrieveAsStreamChunk(Stream.of("root"))) {
      assertEquals(nodes, retrieved.collect(Collectors.toList()));
    }
    assertEquals(
        List.of(new ResponseMessage("IdNotFound", "not found", Map.of("id", "n1"))), received);
  }

  @Test
  public void retrieveLargeChunk() throws IOException {
    List<SerializedClassifierInstance> nodes = nodes(50_000);
    responseBody = chunkResponse(nodes);
    try (Stream<SerializedClassifierInstance> retrieved =
        client.retrieveAsStreamChunk(Stream.of("root"))) {
      assertEquals(50_000L, retrieved.count());
    }
    assertEquals(
        IntStream.range(0, 49_999).mapToObj(i -> "n" + i).collect(Collectors.toList()),
        client.retrieveAsChunk(List.of("root")).stream()
            .skip(1)
            .map(SerializedClassifierInstance::getID)
            .collect(Collectors.toList()));
  }
}
