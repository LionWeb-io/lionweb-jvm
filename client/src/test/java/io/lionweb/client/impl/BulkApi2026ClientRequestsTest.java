package io.lionweb.client.impl;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import io.lionweb.LionWebVersion;
import io.lionweb.client.BulkRequestFailureException;
import io.lionweb.client.LionWebBulkClient;
import io.lionweb.client.api.BulkAPIClient;
import io.lionweb.client.api.BulkCommandOptions;
import io.lionweb.client.api.RepositoryVersionToken;
import io.lionweb.client.api.ResponseMessage;
import io.lionweb.language.Concept;
import io.lionweb.language.Containment;
import io.lionweb.language.Language;
import io.lionweb.model.ClassifierInstanceUtils;
import io.lionweb.model.Node;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.utils.IdUtils;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Checks the parts of the 2026.1 bulk API supported by the client: command ids, additional infos
 * and the depth limit of listPartitions, while staying compatible with 2024.1 repositories.
 */
public class BulkApi2026ClientRequestsTest {

  private static final String CHUNK_P1_C1 =
      "\"chunk\":{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":["
          + "{\"id\":\"p1\",\"classifier\":{\"language\":\"l\",\"version\":\"1\",\"key\":\"c\"},"
          + "\"properties\":[],\"containments\":[{\"containment\":{\"language\":\"l\","
          + "\"version\":\"1\",\"key\":\"cont\"},\"children\":[\"c1\"]}],\"references\":[],"
          + "\"annotations\":[],\"parent\":null},"
          + "{\"id\":\"c1\",\"classifier\":{\"language\":\"l\",\"version\":\"1\",\"key\":\"c\"},"
          + "\"properties\":[],\"containments\":[],\"references\":[],\"annotations\":[],"
          + "\"parent\":\"p1\"}]}";

  /** A response good for all the commands. */
  private static final String UNIVERSAL_RESPONSE =
      "{\"success\":true,\"additionalInfos\":[{\"kind\":\"RepoVersion\",\"message\":\"\","
          + "\"data\":{\"version\":3}}],\"ids\":[\"a\"],"
          + CHUNK_P1_C1
          + "}";

  private HttpServer server;
  private final List<Map<String, String>> queries = Collections.synchronizedList(new ArrayList<>());
  private final List<byte[]> bodies = Collections.synchronizedList(new ArrayList<>());
  private volatile String responseBody = UNIVERSAL_RESPONSE;
  private LionWebBulkClient client;

  @BeforeEach
  public void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          queries.add(parseQuery(exchange.getRequestURI().getRawQuery()));
          byte[] body;
          try (InputStream is = exchange.getRequestBody()) {
            body = is.readAllBytes();
          }
          if ("gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"))) {
            try (InputStream gz = new GZIPInputStream(new ByteArrayInputStream(body))) {
              body = gz.readAllBytes();
            }
          }
          bodies.add(body);
          byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, bytes.length);
          try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
          }
        });
    server.start();
    client =
        new LionWebBulkClient.Builder()
            .withVersion(LionWebVersion.v2024_1)
            .withPort(server.getAddress().getPort())
            .withClientID("my client")
            .withRepository("MyRepo")
            .build();
    Language language = new Language(LionWebVersion.v2024_1, "l");
    language.setID("l-id");
    language.setKey("l");
    language.setVersion("1");
    Concept concept = new Concept(language, "c", "c-id", "c");
    concept.setPartition(true);
    Containment containment =
        Containment.createMultiple(LionWebVersion.v2024_1, "cont", concept, "cont-id");
    containment.setKey("cont");
    concept.addFeature(containment);
    client.getJsonSerialization().registerLanguage(language);
  }

  @AfterEach
  public void tearDown() {
    server.stop(0);
  }

  private static Map<String, String> parseQuery(String rawQuery) {
    Map<String, String> result = new LinkedHashMap<>();
    if (rawQuery == null) {
      return result;
    }
    for (String part : rawQuery.split("&", -1)) {
      String[] kv = part.split("=", 2);
      result.put(
          URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
          kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
    }
    return result;
  }

  private Map<String, String> lastQuery() {
    return queries.get(queries.size() - 1);
  }

  private static final String EMPTY_JSON_CHUNK =
      "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[]}";

  private static List<SerializedClassifierInstance> someNodes() {
    return List.of(new SerializedClassifierInstance("n1", MetaPointer.get("l", "1", "c")));
  }

  //
  // commandId
  //

  @Test
  public void everyBulkCommandCarriesADistinctCommandId() throws IOException {
    client.ids(1);
    client.listPartitions();
    client.listPartitions(2);
    client.listPartitionsIDs();
    client.listPartitionsWithVersion();
    client.listPartitionsAsChunk(1);
    client.retrieve(List.of("p1"));
    client.retrieveWithVersion(List.of("p1"));
    client.rawRetrieve(List.of("p1"));
    client.retrieveAsChunk(List.of("p1"));
    client.rawStore(EMPTY_JSON_CHUNK);
    client.storeChunk(someNodes());
    client.storeChunk(someNodes().stream());
    client.rawCreatePartitions(EMPTY_JSON_CHUNK);
    client.createPartitionsFromChunk(someNodes());
    client.deletePartitions(List.of("p1"));

    assertEquals(16, queries.size());
    Set<String> commandIds = new HashSet<>();
    for (Map<String, String> query : queries) {
      String commandId = query.get("commandId");
      assertNotNull(commandId, query.toString());
      assertTrue(IdUtils.isValidID(commandId), commandId);
      // The client id, made a valid id, is the prefix
      assertTrue(commandId.startsWith("my-client-"), commandId);
      commandIds.add(commandId);
      // No additional infos unless given
      assertFalse(query.containsKey("additionalInfos"), query.toString());
    }
    assertEquals(16, commandIds.size());
  }

  @Test
  public void nonBulkRequestsCarryNoCommandId() throws IOException {
    client.listPartitions(new RepositoryVersionToken("1"));
    assertFalse(lastQuery().containsKey("commandId"), lastQuery().toString());
  }

  @Test
  public void commandIdCanBeGiven() throws IOException {
    client.rawStore(EMPTY_JSON_CHUNK, BulkCommandOptions.withCommandId("cmd-1"));
    assertEquals("cmd-1", lastQuery().get("commandId"));
    client.storeChunk(someNodes(), BulkCommandOptions.withCommandId("cmd-2"));
    assertEquals("cmd-2", lastQuery().get("commandId"));
    client.listPartitions(0, BulkCommandOptions.withCommandId("cmd-3"));
    assertEquals("cmd-3", lastQuery().get("commandId"));
    client.retrieve(List.of("p1"), 1, BulkCommandOptions.withCommandId("cmd-4"));
    assertEquals("cmd-4", lastQuery().get("commandId"));
    client.ids(2, BulkCommandOptions.withCommandId("cmd-5"));
    assertEquals("cmd-5", lastQuery().get("commandId"));
  }

  @Test
  public void invalidCommandIdIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> BulkCommandOptions.withCommandId("a b"));
    assertThrows(IllegalArgumentException.class, () -> BulkCommandOptions.withCommandId(""));
  }

  //
  // Additional infos of requests
  //

  @Test
  public void additionalInfosAreSentAsQueryParameter() throws IOException {
    ResponseMessage info =
        new ResponseMessage("Origin", "imported & co", Map.of("file", "a"), true);
    ResponseMessage other = new ResponseMessage("Note", "n");
    BulkCommandOptions options =
        BulkCommandOptions.withCommandId("cmd-1").andAdditionalInfo(info).andAdditionalInfo(other);

    client.storeChunk(someNodes(), options);
    Map<String, String> query = lastQuery();
    assertEquals("cmd-1", query.get("commandId"));
    JsonArray sent = JsonParser.parseString(query.get("additionalInfos")).getAsJsonArray();
    assertEquals(2, sent.size());
    assertEquals(info.toJson(), sent.get(0));
    assertEquals(other.toJson(), sent.get(1));
    // The body is still the chunk itself
    String body = new String(bodies.get(bodies.size() - 1), StandardCharsets.UTF_8);
    assertTrue(
        JsonParser.parseString(body).getAsJsonObject().has("serializationFormatVersion"), body);

    client.store(List.of(), options); // nothing to store: no request
    client.createPartitions(List.of(), options);
    assertTrue(lastQuery().containsKey("additionalInfos"));
    client.deletePartitions(List.of("p1"), BulkCommandOptions.withAdditionalInfos(List.of(info)));
    assertEquals(
        info.toJson(),
        JsonParser.parseString(lastQuery().get("additionalInfos")).getAsJsonArray().get(0));
  }

  @Test
  public void distributedAdditionalInfosAreRejectedByReadCommands() throws IOException {
    BulkCommandOptions distributed =
        BulkCommandOptions.withAdditionalInfos(List.of(new ResponseMessage("K", "m", null, true)));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.retrieve(List.of("p1"), BulkAPIClient.INFINITE_DEPTH, distributed));
    assertThrows(IllegalArgumentException.class, () -> client.listPartitions(0, distributed));
    assertThrows(IllegalArgumentException.class, () -> client.ids(1, distributed));
    assertTrue(queries.isEmpty());

    // Additional infos not to be distributed are fine
    client.retrieve(
        List.of("p1"),
        BulkAPIClient.INFINITE_DEPTH,
        BulkCommandOptions.withAdditionalInfos(List.of(new ResponseMessage("K", "m"))));
    assertTrue(lastQuery().containsKey("additionalInfos"));
  }

  //
  // listPartitions depthLimit
  //

  @Test
  public void listPartitionsSendsDepthLimitZeroExplicitly() throws IOException {
    client.listPartitions();
    assertEquals("0", lastQuery().get("depthLimit"));
    client.listPartitionsIDs();
    assertEquals("0", lastQuery().get("depthLimit"));
    client.listPartitionsWithVersion();
    assertEquals("0", lastQuery().get("depthLimit"));
    new ClientForChunkLevelBulkAPIs(
            new ClientConfiguration(
                io.lionweb.client.Protocol.HTTP,
                "localhost",
                server.getAddress().getPort(),
                null,
                "c",
                "MyRepo",
                new okhttp3.OkHttpClient(),
                client.getJsonSerialization()))
        .listPartitionsIDs();
    assertEquals("0", lastQuery().get("depthLimit"));
  }

  @Test
  public void listPartitionsWithDepthLimit() throws IOException {
    client.listPartitions(2);
    assertEquals("2", lastQuery().get("depthLimit"));
    client.listPartitions(BulkAPIClient.INFINITE_DEPTH);
    assertFalse(lastQuery().containsKey("depthLimit"), lastQuery().toString());
    client.listPartitionsAsChunk(1);
    assertEquals("1", lastQuery().get("depthLimit"));
    assertThrows(IllegalArgumentException.class, () -> client.listPartitions(-1));
  }

  @Test
  public void listPartitionsReturnsOnlyPartitions() throws IOException {
    // The response contains a partition and its child
    List<Node> partitions = client.listPartitions(1);
    assertEquals(1, partitions.size());
    Node p1 = partitions.get(0);
    assertEquals("p1", p1.getID());
    assertEquals(1, ClassifierInstanceUtils.getChildren(p1).size());
    assertEquals("c1", ClassifierInstanceUtils.getChildren(p1).get(0).getID());
    assertFalse(ClassifierInstanceUtils.getChildren(p1).get(0).isProxy());

    // Also when the server ignores depthLimit=0 (as a 2026.1 repository would not)
    assertEquals(List.of("p1"), client.listPartitionsIDs());
    assertEquals(1, client.listPartitions().size());
    assertEquals(1, client.listPartitionsWithVersion().getValue().size());

    // The chunk level returns all the nodes
    assertEquals(2, client.listPartitionsAsChunk(1).size());
  }

  //
  // additionalInfos/messages in responses
  //

  @Test
  public void repoVersionIsReadFromAdditionalInfosOrMessages() throws IOException {
    responseBody =
        "{\"success\":true,\"additionalInfos\":[{\"kind\":\"RepoVersion\",\"message\":\"\","
            + "\"data\":{\"version\":7}}]}";
    assertEquals("7", client.deletePartitions(List.of("p1")).getToken());

    responseBody =
        "{\"success\":true,\"messages\":[{\"kind\":\"RepoVersion\",\"message\":\"\","
            + "\"data\":{\"version\":8}}]}";
    assertEquals("8", client.deletePartitions(List.of("p1")).getToken());

    // As our server does: both, with the same content
    responseBody =
        "{\"success\":true,\"additionalInfos\":[{\"kind\":\"RepoVersion\",\"message\":\"\","
            + "\"data\":{\"version\":9}}],\"messages\":[{\"kind\":\"RepoVersion\",\"message\":\"\","
            + "\"data\":{\"version\":9}}]}";
    assertEquals("9", client.deletePartitions(List.of("p1")).getToken());
  }

  @Test
  public void responsesWithoutMessagesDoNotFail() throws IOException {
    responseBody = "{\"success\":true}";
    assertNull(client.deletePartitions(List.of("p1")));
    assertNull(client.rawStore(EMPTY_JSON_CHUNK));
    assertNull(client.storeChunk(someNodes()));

    // Malformed messages are skipped
    responseBody =
        "{\"success\":true,\"additionalInfos\":[1,{\"message\":\"no kind\"},"
            + "{\"kind\":\"RepoVersion\"}]}";
    assertNull(client.deletePartitions(List.of("p1")));
  }

  @Test
  public void listenerReceivesAdditionalInfos() throws IOException {
    List<ResponseMessage> received = new ArrayList<>();
    client.setResponseMessagesListener((url, messages) -> received.addAll(messages));

    responseBody =
        "{\"success\":true,\"additionalInfos\":[{\"kind\":\"IdNotFound\",\"message\":\"x\"}],"
            + CHUNK_P1_C1
            + "}";
    // Streaming
    client.retrieveAsChunk(List.of("p1"));
    // Not streaming
    client.retrieve(List.of("p1"));
    assertEquals(
        List.of(new ResponseMessage("IdNotFound", "x"), new ResponseMessage("IdNotFound", "x")),
        received);
  }

  @Test
  public void failuresExposeAdditionalInfos() {
    responseBody =
        "{\"success\":false,\"additionalInfos\":[{\"kind\":\"Error\",\"message\":\"boom\"}]}";
    BulkRequestFailureException e =
        assertThrows(BulkRequestFailureException.class, () -> client.retrieve(List.of("p1")));
    assertEquals(List.of(new ResponseMessage("Error", "boom")), e.getMessages());
    e =
        assertThrows(
            BulkRequestFailureException.class, () -> client.retrieveAsChunk(List.of("p1")));
    assertEquals(List.of(new ResponseMessage("Error", "boom")), e.getMessages());
  }
}
