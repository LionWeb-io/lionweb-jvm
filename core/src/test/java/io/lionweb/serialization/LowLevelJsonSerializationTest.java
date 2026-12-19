package io.lionweb.serialization;

import static io.lionweb.serialization.SerializationProvider.getStandardJsonSerialization;
import static io.lionweb.serialization.SerializedJsonComparisonUtils.assertEquivalentLionWebJson;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import io.lionweb.LionWebVersion;
import io.lionweb.language.Annotation;
import io.lionweb.language.Concept;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.lioncore.LionCore;
import io.lionweb.model.Node;
import io.lionweb.model.impl.DynamicAnnotationInstance;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.data.*;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

public class LowLevelJsonSerializationTest extends SerializationTest {

  @Test
  public void deserializeLionCoreToSerializedNodes() {
    InputStream inputStream = this.getClass().getResourceAsStream("/serialization/lioncore.json");
    JsonElement jsonElement =
        JsonParser.parseReader(
            new InputStreamReader(inputStream, JsonSerialization.LIONWEB_CHARSET));
    LowLevelJsonSerialization jsonSerialization = new LowLevelJsonSerialization();
    SerializationChunk serializationChunk =
        jsonSerialization.deserializeSerializationBlock(jsonElement);
    List<SerializedClassifierInstance> deserializedSerializedClassifierInstanceData =
        serializationChunk.getClassifierInstances();

    SerializedClassifierInstance lioncore = deserializedSerializedClassifierInstanceData.get(0);
    assertEquals(MetaPointer.get("LionCore-M3", "2023.1", "Language"), lioncore.getClassifier());
    assertEquals("-id-LionCore-M3", lioncore.getID());
    assertEquals("LionCore_M3", lioncore.getPropertyValue("LionCore-builtins-INamed-name"));
    assertEquals(
        "LionCore_M3",
        lioncore.getPropertyValue(
            LionCoreBuiltins.getINamed(LionWebVersion.v2023_1)
                .getPropertyByName("name")
                .toMetaPointer()));
    assertEquals(16, lioncore.getChildren().size());
    assertNull(lioncore.getParentNodeID());
  }

  @Test
  public void deserializeLibraryLanguageToSerializedNodes() {
    InputStream inputStream =
        this.getClass().getResourceAsStream("/serialization/library-language.json");
    JsonElement jsonElement =
        JsonParser.parseReader(
            new InputStreamReader(inputStream, JsonSerialization.LIONWEB_CHARSET));
    LowLevelJsonSerialization jsonSerialization = new LowLevelJsonSerialization();
    SerializationChunk serializationChunk =
        jsonSerialization.deserializeSerializationBlock(jsonElement);
    SerializedClassifierInstance book = serializationChunk.getInstanceByID("library-Book");
    assertEquals("Book", book.getPropertyValue("LionCore-builtins-INamed-name"));

    SerializedClassifierInstance guidedBookWriter =
        serializationChunk.getInstanceByID("library-GuideBookWriter");
    assertEquals(
        "GuideBookWriter", guidedBookWriter.getPropertyValue("LionCore-builtins-INamed-name"));
    assertEquals(
        Arrays.asList(new SerializedReferenceValue.Entry("library-Writer", "Writer")),
        guidedBookWriter.getReferenceValues("Concept-extends"));
    assertEquals(
        Arrays.asList(new SerializedReferenceValue.Entry("library-Writer", "Writer")),
        guidedBookWriter.getReferenceValues(
            LionCore.getConcept(LionWebVersion.v2023_1)
                .getReferenceByName("extends")
                .toMetaPointer()));
    assertEquals(
        Arrays.asList("library-GuideBookWriter-countries"),
        guidedBookWriter.getContainmentValues(
            LionCore.getConcept(LionWebVersion.v2023_1)
                .getContainmentByName("features")
                .toMetaPointer()));
  }

  @Test
  public void reserializeLibraryLanguage() {
    assertTheFileIsReserializedFromLowLevelCorrectly("/serialization/library-language.json");
  }

  @Test
  public void reserializeBobsLibrary() {
    assertTheFileIsReserializedFromLowLevelCorrectly("/serialization/bobslibrary.json");
  }

  @Test
  public void reserializeLanguageEngineeringLibrary() {
    assertTheFileIsReserializedFromLowLevelCorrectly("/serialization/langeng-library.json");
  }

  @Test
  public void serializeAnnotations() {
    Language l = new Language("l", "l", "l", "1");
    Annotation a1 = new Annotation(l, "a1", "a1", "a1");
    Annotation a2 = new Annotation(l, "a2", "a2", "a2");
    Concept c = new Concept(l, "c", "c", "c");

    DynamicNode n1 = new DynamicNode("n1", c);
    new DynamicAnnotationInstance("a1_1", a1, n1);
    new DynamicAnnotationInstance("a1_2", a1, n1);
    new DynamicAnnotationInstance("a2_3", a2, n1);

    JsonSerialization hjs = getStandardJsonSerialization();
    hjs.enableDynamicNodes();

    JsonElement je = hjs.serializeNodesToJsonElement(n1);
    List<Node> deserializedNodes = hjs.deserializeToNodes(je);
    assertEquals(1, deserializedNodes.size());
    assertInstancesAreEquals(n1, deserializedNodes.get(0));
  }

  @Test
  public void deserializeLionCoreFromFile() throws IOException {
    File tempFile = File.createTempFile("lioncore", ".json");
    tempFile.deleteOnExit();
    try (InputStream in = this.getClass().getResourceAsStream("/serialization/lioncore.json");
        OutputStream out = Files.newOutputStream(tempFile.toPath())) {
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
    }
    LowLevelJsonSerialization jsonSerialization = new LowLevelJsonSerialization();
    SerializationChunk serializationChunk =
        jsonSerialization.deserializeSerializationBlock(tempFile);
    assertFalse(serializationChunk.getClassifierInstances().isEmpty());
  }

  @Test
  public void unexepectedProperty() {
    String json =
        "{\n"
            + "  \"serializationFormatVersion\": \"1\",\n"
            + "  \"languages\": [],\n"
            + "  \"nodes\": [],\n"
            + "  \"info\": \"should not be here\"\n"
            + "}";
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    assertThrows(DeserializationException.class, () -> lljs.deserializeSerializationBlock(json));
  }

  private static String chunkWithLanguage(String jsonLanguage) {
    return "{\n"
        + "  \"serializationFormatVersion\": \"2024.1\",\n"
        + "  \"languages\": ["
        + jsonLanguage
        + "],\n"
        + "  \"nodes\": []\n"
        + "}";
  }

  @Test
  public void languageWithExtraKeysIsRejected() {
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    DeserializationException e =
        assertThrows(
            DeserializationException.class,
            () ->
                lljs.deserializeSerializationBlock(
                    chunkWithLanguage("{\"key\": \"l\", \"version\": \"1\", \"extra\": 1}")));
    assertTrue(e.getCause().getMessage().contains("Extra keys found: [extra]"));
  }

  @Test
  public void languageWithNonStringVersionIsRejected() {
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    DeserializationException e =
        assertThrows(
            DeserializationException.class,
            () ->
                lljs.deserializeSerializationBlock(
                    chunkWithLanguage("{\"key\": \"l\", \"version\": 1}")));
    assertTrue(
        e.getCause().getMessage().contains("version should be present and be a string value"));
  }

  private static String chunkWithPropertyValue(String jsonValue) {
    return "{\n"
        + "  \"serializationFormatVersion\": \"2024.1\",\n"
        + "  \"languages\": [],\n"
        + "  \"nodes\": [{\n"
        + "    \"id\": \"n1\",\n"
        + "    \"classifier\": {\"language\": \"l\", \"version\": \"1\", \"key\": \"c\"},\n"
        + "    \"properties\": [{\n"
        + "      \"property\": {\"language\": \"l\", \"version\": \"1\", \"key\": \"p\"},\n"
        + "      \"value\": "
        + jsonValue
        + "\n"
        + "    }],\n"
        + "    \"containments\": [],\n"
        + "    \"references\": [],\n"
        + "    \"annotations\": [],\n"
        + "    \"parent\": null\n"
        + "  }]\n"
        + "}";
  }

  @Test
  public void propertyValueStringOrNullIsAccepted() {
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    for (String jsonValue : Arrays.asList("\"abc\"", "\"\"", "\"123\"")) {
      SerializationChunk chunk =
          lljs.deserializeSerializationBlock(chunkWithPropertyValue(jsonValue));
      assertEquals(
          JsonParser.parseString(jsonValue).getAsString(),
          chunk.getClassifierInstances().get(0).getProperties().get(0).getValue());
    }
    SerializationChunk chunk = lljs.deserializeSerializationBlock(chunkWithPropertyValue("null"));
    assertNull(chunk.getClassifierInstances().get(0).getProperties().get(0).getValue());
  }

  @Test
  public void propertyValueNotStringNorNullIsRejected() {
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    for (String jsonValue : Arrays.asList("123", "-1", "true", "{}", "[\"a\"]")) {
      assertThrows(
          DeserializationException.class,
          () -> lljs.deserializeSerializationBlock(chunkWithPropertyValue(jsonValue)),
          jsonValue);
    }
  }

  private void assertTheFileIsReserializedFromLowLevelCorrectly(String filePath) {
    InputStream inputStream = this.getClass().getResourceAsStream(filePath);
    JsonElement jsonElement =
        JsonParser.parseReader(
            new InputStreamReader(inputStream, JsonSerialization.LIONWEB_CHARSET));
    LowLevelJsonSerialization jsonSerialization = new LowLevelJsonSerialization();
    SerializationChunk serializationChunk =
        jsonSerialization.deserializeSerializationBlock(jsonElement);
    JsonElement reserialized = jsonSerialization.serializeToJsonElement(serializationChunk);
    assertEquivalentLionWebJson(jsonElement.getAsJsonObject(), reserialized.getAsJsonObject());
  }

  private static SerializationChunk sampleChunk() {
    SerializationChunk chunk = new SerializationChunk();
    chunk.setSerializationFormatVersion(LionWebVersion.v2024_1.getVersionString());
    SerializedClassifierInstance instance = new SerializedClassifierInstance();
    instance.setID("node-1");
    instance.setClassifier(MetaPointer.get("concept-1", null, null));
    chunk.addClassifierInstance(instance);
    return chunk;
  }

  private static int leadingSpacesOfSecondLine(String json) {
    String[] lines = json.split("\r\n|\n", -1);
    assertTrue(lines.length > 1, "expected multi-line JSON, got: " + json);
    int count = 0;
    while (count < lines[1].length() && lines[1].charAt(count) == ' ') {
      count++;
    }
    return count;
  }

  private static void assertOnlySystemLineBreaks(String json) {
    assertTrue(json.contains(System.lineSeparator()), "expected the OS line separator in: " + json);
    for (String line : json.split("\r\n|\n", -1)) {
      assertFalse(line.contains("\n"), "found a raw \\n in: " + json);
      assertFalse(line.contains("\r"), "found a raw \\r in: " + json);
    }
  }

  @Test
  public void formattingFlagsDefaultToGsonPrettyPrinting() {
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    assertEquals(LineSeparator.LF, lljs.getLineSeparator());
    assertEquals(IndentationStyle.TwoSpaces, lljs.getIndentationStyle());

    String json = lljs.serializeToJsonString(sampleChunk());
    // identical to what main produces: Gson's default pretty printing
    String expected =
        new GsonBuilder()
            .serializeNulls()
            .setPrettyPrinting()
            .create()
            .toJson(lljs.serializeToJsonElement(sampleChunk()));
    assertEquals(expected, json);
    assertEquals(2, leadingSpacesOfSecondLine(json));
    assertFalse(json.contains("\r"));
  }

  @Test
  public void systemLineSeparatorUsesSystemLineSeparator() {
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    lljs.setLineSeparator(LineSeparator.SYSTEM);
    String json = lljs.serializeToJsonString(sampleChunk());
    assertOnlySystemLineBreaks(json);
    // indentation is unaffected
    assertEquals(2, leadingSpacesOfSecondLine(json));
  }

  @Test
  public void fourSpacesIndentationStyle() {
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    lljs.setIndentationStyle(IndentationStyle.FourSpaces);
    String json = lljs.serializeToJsonString(sampleChunk());
    assertEquals(4, leadingSpacesOfSecondLine(json));
    // EOL is unaffected
    assertFalse(json.contains("\r"));
  }

  @Test
  public void systemLineSeparatorAndFourSpacesCombined() {
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    lljs.setLineSeparator(LineSeparator.SYSTEM);
    lljs.setIndentationStyle(IndentationStyle.FourSpaces);
    String json = lljs.serializeToJsonString(sampleChunk());
    assertOnlySystemLineBreaks(json);
    assertEquals(4, leadingSpacesOfSecondLine(json));
  }

  @Test
  public void nullIndentationStyleIsRejected() {
    LowLevelJsonSerialization lljs = new LowLevelJsonSerialization();
    assertThrows(NullPointerException.class, () -> lljs.setIndentationStyle(null));
  }

  @Test
  public void indentationStyleProvidesIndentStrings() {
    assertEquals("  ", IndentationStyle.TwoSpaces.getIndent());
    assertEquals("    ", IndentationStyle.FourSpaces.getIndent());
  }
}
