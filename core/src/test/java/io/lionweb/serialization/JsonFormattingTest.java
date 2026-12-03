package io.lionweb.serialization;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.language.Language;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class JsonFormattingTest {

  private static Language language() {
    Language language = new Language(LionWebVersion.v2023_1, "MyLang");
    language.setID("my-lang");
    language.setKey("my-lang");
    language.setVersion("1");
    return language;
  }

  private static String read(File file) throws IOException {
    return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
  }

  /** Indentation of the second line, splitting lines on the given separator. */
  private static int indentOfSecondLine(String json, String separator) {
    String line = json.split(separator)[1];
    return line.length() - line.trim().length();
  }

  private static JsonSerialization serialization() {
    return SerializationProvider.getStandardJsonSerialization(LionWebVersion.v2023_1);
  }

  @Test
  public void lineSeparatorValues() {
    assertEquals("\n", LineSeparator.LF.getSeparator());
    assertEquals("\r\n", LineSeparator.CRLF.getSeparator());
    assertEquals(System.lineSeparator(), LineSeparator.SYSTEM.getSeparator());
  }

  @Test
  public void defaultFormatting() {
    assertSame(
        JsonFormatting.DEFAULT, JsonFormatting.of(LineSeparator.LF, IndentationStyle.TwoSpaces));
    assertEquals(LineSeparator.LF, JsonFormatting.DEFAULT.getLineSeparator());
    assertEquals(IndentationStyle.TwoSpaces, JsonFormatting.DEFAULT.getIndentationStyle());
    assertEquals(
        JsonFormatting.of(LineSeparator.CRLF, IndentationStyle.FourSpaces),
        JsonFormatting.DEFAULT
            .withLineSeparator(LineSeparator.CRLF)
            .withIndentationStyle(IndentationStyle.FourSpaces));
    assertThrows(
        NullPointerException.class, () -> JsonFormatting.of(null, IndentationStyle.TwoSpaces));
  }

  @Test
  public void serializationsDefaultToDefaultFormatting() {
    assertSame(JsonFormatting.DEFAULT, new JsonSerialization().getFormatting());
    assertSame(JsonFormatting.DEFAULT, new LowLevelJsonSerialization().getFormatting());
    assertEquals(LineSeparator.LF, new JsonSerialization().getLineSeparator());
  }

  @Test
  @SuppressWarnings("deprecation")
  public void deprecatedOsDependentEolMapsToLineSeparator() {
    JsonSerialization js = new JsonSerialization();
    js.setOsDependentEol(true);
    assertEquals(LineSeparator.SYSTEM, js.getLineSeparator());
    assertTrue(js.isOsDependentEol());
    js.setOsDependentEol(false);
    assertEquals(LineSeparator.LF, js.getLineSeparator());
    assertFalse(js.isOsDependentEol());

    LowLevelJsonSerialization ll = new LowLevelJsonSerialization();
    ll.setOsDependentEol(true);
    assertEquals(LineSeparator.SYSTEM, ll.getLineSeparator());
    ll.setLineSeparator(LineSeparator.CRLF);
    assertFalse(ll.isOsDependentEol());
  }

  @Test
  public void crlfOnAnyOs() {
    JsonSerialization js = serialization();
    js.setLineSeparator(LineSeparator.CRLF);
    String json = js.serializeTreesToJsonString(language());
    assertTrue(json.contains("\r\n"));
    assertFalse(json.replace("\r\n", "").contains("\n"));
    assertEquals(2, indentOfSecondLine(json, "\r\n"));

    LowLevelJsonSerialization ll = new LowLevelJsonSerialization();
    ll.setLineSeparator(LineSeparator.CRLF);
    ll.setIndentationStyle(IndentationStyle.FourSpaces);
    String llJson =
        ll.serializeToJsonString(serialization().serializeNodesToSerializationChunk(language()));
    assertFalse(llJson.replace("\r\n", "").contains("\n"));
    assertEquals(4, indentOfSecondLine(llJson, "\r\n"));
  }

  @Test
  public void setFormattingAppliesToBothSerializations() {
    JsonSerialization js = serialization();
    js.setFormatting(JsonFormatting.of(LineSeparator.CRLF, IndentationStyle.FourSpaces));
    assertEquals(LineSeparator.CRLF, js.getLineSeparator());
    assertEquals(IndentationStyle.FourSpaces, js.getIndentationStyle());
    String json = js.serializeTreesToJsonString(language());
    assertTrue(json.contains("\r\n    \""));
    String chunkJson = js.serializeToJsonString(js.serializeNodesToSerializationChunk(language()));
    assertTrue(chunkJson.contains("\r\n    \""));
    assertThrows(NullPointerException.class, () -> js.setFormatting(null));
    assertThrows(NullPointerException.class, () -> js.setLineSeparator(null));
  }

  @Test
  public void reformat() {
    String json = "{\"a\":[1,2],\"b\":null}";
    assertEquals(
        "{\r\n    \"a\": [\r\n        1,\r\n        2\r\n    ],\r\n    \"b\": null\r\n}",
        JsonFormatting.of(LineSeparator.CRLF, IndentationStyle.FourSpaces).reformat(json));
    assertEquals(
        "{\n  \"a\": [\n    1,\n    2\n  ],\n  \"b\": null\n}",
        JsonFormatting.DEFAULT.reformat(json));
  }

  @Test
  public void saveLanguageToFileDefaultsAreUnchanged(@TempDir File dir) throws IOException {
    File file = new File(dir, "sub/lang.json");
    JsonSerialization.saveLanguageToFile(language(), file);
    String content = read(file);
    assertFalse(content.contains("\r"));
    assertEquals(2, indentOfSecondLine(content, "\n"));

    File file2 = new File(dir, "lang2.json");
    JsonSerialization.saveLanguageToFile(language(), file2, StandardCharsets.UTF_8);
    assertEquals(content, read(file2));
    File file3 = new File(dir, "lang3.json");
    JsonSerialization.saveLanguageToFile(language(), file3, JsonFormatting.DEFAULT);
    assertEquals(content, read(file3));
  }

  @Test
  public void saveLanguageToFileWithFormatting(@TempDir File dir) throws IOException {
    File file = new File(dir, "sub/lang.json");
    JsonSerialization.saveLanguageToFile(
        language(), file, JsonFormatting.of(LineSeparator.CRLF, IndentationStyle.FourSpaces));
    String content = read(file);
    assertTrue(content.contains("\r\n    \""));
    assertFalse(content.replace("\r\n", "").contains("\n"));

    File file2 = new File(dir, "lang2.json");
    JsonSerialization.saveLanguageToFile(
        language(),
        file2,
        StandardCharsets.UTF_8,
        JsonFormatting.of(LineSeparator.LF, IndentationStyle.FourSpaces));
    String content2 = read(file2);
    assertFalse(content2.contains("\r"));
    assertEquals(4, indentOfSecondLine(content2, "\n"));

    // the content is still a valid language
    assertEquals("MyLang", serialization().loadLanguage(file).getName());
  }
}
