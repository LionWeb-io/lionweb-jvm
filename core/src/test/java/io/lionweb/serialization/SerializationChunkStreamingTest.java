package io.lionweb.serialization;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import io.lionweb.serialization.data.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class SerializationChunkStreamingTest {

  private static String resource(String name) throws IOException {
    try (InputStream is =
        SerializationChunkStreamingTest.class.getResourceAsStream("/serialization/" + name)) {
      assertNotNull(is, name);
      return new String(is.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static SerializationChunk readWithJsonTree(String json) {
    return new LowLevelJsonSerialization()
        .deserializeSerializationBlock(JsonParser.parseString(json));
  }

  private static SerializationChunk readStreaming(String json) {
    return SerializationChunkReader.open(new StringReader(json)).readChunk();
  }

  /** The same chunk, with the members of the top-level object in the given order. */
  private static String reorder(String json, String... keys) {
    JsonObject original = JsonParser.parseString(json).getAsJsonObject();
    JsonObject reordered = new JsonObject();
    for (String key : keys) {
      reordered.add(key, original.get(key));
    }
    return reordered.toString();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "LargeLanguage.json",
        "TestLang-language.json",
        "bobslibrary.json",
        "extendedlibrary-language.json",
        "foo-library.json",
        "langeng-library.json",
        "library-language-with-duplicate.json",
        "library-language.json",
        "lioncore.json",
        "partial-library-language.json",
        "partialTree.json",
        "propertiesLanguage.json",
        "todosLanguage.json",
        "todosWithChildrenNotProvided.json",
        "todosWithExternalReferences.json",
        "todosWithMultipleProxies.json"
      })
  public void streamingReadIsEquivalentToJsonTreeRead(String name) throws IOException {
    String json = resource(name);
    SerializationChunk expected = readWithJsonTree(json);
    assertEquals(expected, readStreaming(json));
    assertEquals(
        expected,
        new LowLevelJsonSerialization()
            .deserializeSerializationBlock(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))));
    // Languages after the nodes, as written by SerializationChunkWriter
    assertEquals(
        expected, readStreaming(reorder(json, "nodes", "languages", "serializationFormatVersion")));
    assertEquals(
        expected, readStreaming(reorder(json, "serializationFormatVersion", "nodes", "languages")));

    // Nodes one at a time
    List<SerializedClassifierInstance> nodes = new ArrayList<>();
    try (SerializationChunkReader reader = SerializationChunkReader.open(new StringReader(json))) {
      assertEquals(
          expected.getSerializationFormatVersion(), reader.getSerializationFormatVersion());
      reader.forEachRemaining(nodes::add);
      assertTrue(reader.isCompleted());
    }
    assertEquals(expected.getClassifierInstances(), nodes);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"LargeLanguage.json", "bobslibrary.json", "lioncore.json", "partialTree.json"})
  public void writeAndReadBack(String name) throws IOException {
    SerializationChunk chunk = readWithJsonTree(resource(name));
    StringWriter out = new StringWriter();
    try (SerializationChunkWriter writer =
        SerializationChunkWriter.open(out, chunk.getSerializationFormatVersion())) {
      chunk.getLanguages().forEach(writer::addLanguage);
      writer.writeNodes(chunk.getClassifierInstances());
      writer.finish();
    }
    String written = out.toString();
    assertEquals(chunk, readWithJsonTree(written));
    assertEquals(chunk, readStreaming(written));
    SerializedJsonComparisonUtils.assertEquivalentLionWebJson(
        new LowLevelJsonSerialization().serializeToJsonElement(chunk).getAsJsonObject(),
        JsonParser.parseString(written).getAsJsonObject());
  }

  @Test
  public void writerDeclaresTheLanguagesUsed() {
    SerializedClassifierInstance node =
        new SerializedClassifierInstance("n1", MetaPointer.get("l", "1", "c"));
    node.setPropertyValue(MetaPointer.get("l2", "1", "p"), "v");
    StringWriter out = new StringWriter();
    SerializationChunkWriter writer = SerializationChunkWriter.open(out, "2023.1");
    writer.writeNode(node).finish();
    SerializationChunk chunk = readStreaming(out.toString());
    assertEquals(
        Arrays.asList(LanguageVersion.of("l", "1"), LanguageVersion.of("l2", "1")),
        chunk.getLanguages());
    assertEquals(Collections.singletonList(node), chunk.getClassifierInstances());
  }

  @Test
  public void writerNotFinishedLeavesTheOutputIncomplete() {
    StringWriter out = new StringWriter();
    try (SerializationChunkWriter writer = SerializationChunkWriter.open(out, "2023.1")) {
      writer.writeNode(new SerializedClassifierInstance("n1", MetaPointer.get("l", "1", "c")));
    }
    assertThrows(DeserializationException.class, () -> readStreaming(out.toString()));
  }

  @Test
  public void emptyArrays() {
    String json = "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[]}";
    SerializationChunk chunk = readStreaming(json);
    assertEquals(readWithJsonTree(json), chunk);
    assertEquals("2024.1", chunk.getSerializationFormatVersion());
    assertTrue(chunk.getClassifierInstances().isEmpty());
    assertTrue(chunk.getLanguages().isEmpty());

    SerializationChunkReader reader = SerializationChunkReader.open(new StringReader(json));
    assertFalse(reader.hasNext());
    assertTrue(reader.isCompleted());
  }

  @Test
  public void nodeWithEmptyAndMissingOptionalMembers() {
    String json =
        "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":["
            + "{\"id\":\"a\",\"classifier\":{\"language\":\"l\",\"version\":\"1\",\"key\":\"c\"},"
            + "\"properties\":[],\"containments\":[],\"references\":[],\"parent\":null},"
            + "{\"id\":\"b\",\"classifier\":{\"language\":\"l\",\"version\":\"1\",\"key\":\"c\"},"
            + "\"properties\":[],\"children\":[{\"containment\":{\"language\":\"l\",\"version\":\"1\",\"key\":\"k\"},\"children\":[]}],"
            + "\"references\":[{\"reference\":{\"language\":\"l\",\"version\":\"1\",\"key\":\"r\"},\"targets\":[]}],"
            + "\"annotations\":[],\"parent\":\"a\",\"unknownMember\":{\"x\":[1,2]}}]}";
    assertEquals(readWithJsonTree(json), readStreaming(json));
  }

  @Test
  public void streamIsLazyAndClosesTheReader() {
    String json =
        "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":["
            + "{\"id\":\"a\",\"properties\":[],\"containments\":[],\"references\":[]},"
            + "{\"id\":\"b\",\"properties\":[],\"containments\":[],\"references\":[]},"
            // Broken: it fails only if it is read
            + "{\"id\":\"c\"}]}";
    AtomicBoolean closed = new AtomicBoolean(false);
    Reader reader =
        new StringReader(json) {
          @Override
          public void close() {
            closed.set(true);
            super.close();
          }
        };
    try (Stream<SerializedClassifierInstance> stream =
        SerializationChunkReader.open(reader).stream()) {
      assertEquals(
          Arrays.asList("a", "b"),
          stream.limit(2).map(SerializedClassifierInstance::getID).collect(Collectors.toList()));
      assertFalse(closed.get());
    }
    assertTrue(closed.get());
  }

  @Test
  public void readerIsClosedWhenTheChunkIsCompleted() {
    AtomicBoolean closed = new AtomicBoolean(false);
    Reader reader =
        new StringReader("{\"serializationFormatVersion\":\"1\",\"languages\":[],\"nodes\":[]}") {
          @Override
          public void close() {
            closed.set(true);
            super.close();
          }
        };
    SerializationChunkReader.open(reader).forEachRemaining(n -> fail());
    assertTrue(closed.get());
  }

  @Test
  public void chunkInsideALargerDocument() throws IOException {
    String json =
        "{\"success\":true,\"chunk\":{\"nodes\":[{\"id\":\"a\",\"properties\":[],\"containments\":[],\"references\":[]}],"
            + "\"languages\":[{\"key\":\"l\",\"version\":\"1\"}],\"serializationFormatVersion\":\"2024.1\"},"
            + "\"messages\":[]}";
    JsonReader jsonReader = new JsonReader(new StringReader(json));
    jsonReader.beginObject();
    assertEquals("success", jsonReader.nextName());
    assertTrue(jsonReader.nextBoolean());
    assertEquals("chunk", jsonReader.nextName());
    SerializationChunkReader reader = SerializationChunkReader.inside(jsonReader);
    assertTrue(reader.getLanguages().isEmpty());
    assertEquals("a", reader.next().getID());
    assertFalse(reader.hasNext());
    assertEquals(Collections.singletonList(LanguageVersion.of("l", "1")), reader.getLanguages());
    assertEquals("2024.1", reader.getSerializationFormatVersion());
    assertEquals("messages", jsonReader.nextName());
    jsonReader.skipValue();
    jsonReader.endObject();
  }

  @Test
  public void malformedInputIsRejected() {
    List<String> malformed =
        Arrays.asList(
            // not an object
            "[]",
            // truncated
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[",
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[{\"id\":",
            // missing members
            "{\"languages\":[],\"nodes\":[]}",
            "{\"serializationFormatVersion\":\"2024.1\",\"nodes\":[]}",
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[]}",
            // extra member
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[],\"x\":1}",
            // wrong types
            "{\"serializationFormatVersion\":1,\"languages\":[],\"nodes\":[]}",
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":{},\"nodes\":[]}",
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":{}}",
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[1],\"nodes\":[]}",
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[1]}",
            // node without required members
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[{\"id\":\"a\"}]}",
            // property value not a string
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[{\"id\":\"a\","
                + "\"properties\":[{\"property\":null,\"value\":1}],\"containments\":[],\"references\":[]}]}",
            // null child ID
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[{\"id\":\"a\","
                + "\"properties\":[],\"containments\":[{\"containment\":null,\"children\":[null]}],\"references\":[]}]}",
            // content after the chunk
            "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[],\"nodes\":[]} {}");
    for (String json : malformed) {
      RuntimeException e = assertThrows(RuntimeException.class, () -> readStreaming(json), json);
      assertTrue(
          e instanceof DeserializationException || e instanceof IllegalArgumentException,
          json + " -> " + e);
    }
  }

  @Test
  public void languageErrorsAreReportedAsByTheJsonTreeRead() {
    String json =
        "{\"serializationFormatVersion\":\"2024.1\",\"languages\":[{\"key\":\"l\",\"version\":\"1\",\"extra\":1}],\"nodes\":[]}";
    DeserializationException e =
        assertThrows(DeserializationException.class, () -> readStreaming(json));
    assertTrue(e.getCause().getMessage().contains("Extra keys found: [extra]"));
  }
}
