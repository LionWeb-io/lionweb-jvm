package io.lionweb.client;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.client.api.BulkAPIClient;
import io.lionweb.client.api.JSONLevelBulkAPIClient;
import io.lionweb.serialization.IndentationStyle;
import io.lionweb.serialization.JsonFormatting;
import io.lionweb.serialization.LineSeparator;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class RepoSerializationFormattingTest {

  private static final String RAW = "{\"serializationFormatVersion\":\"2023.1\",\"nodes\":[]}";

  @SuppressWarnings("unchecked")
  private static <C extends JSONLevelBulkAPIClient & BulkAPIClient> C client() {
    return (C)
        Proxy.newProxyInstance(
            RepoSerializationFormattingTest.class.getClassLoader(),
            new Class<?>[] {JSONLevelBulkAPIClient.class, BulkAPIClient.class},
            (proxy, method, args) -> {
              switch (method.getName()) {
                case "listPartitionsIDs":
                  return List.of("p1");
                case "rawRetrieve":
                  return RAW;
                default:
                  throw new UnsupportedOperationException(method.getName());
              }
            });
  }

  private static String readFile(File f) throws IOException {
    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
  }

  private static String readZipEntry(File zip) throws IOException {
    try (ZipFile zf = new ZipFile(zip)) {
      return new String(
          zf.getInputStream(zf.getEntry("p1.json")).readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  public void directoryDefaultWritesReceivedJsonUnchanged(@TempDir File dir) throws IOException {
    RepoSerialization rs = new RepoSerialization();
    assertNull(rs.getFormatting());
    rs.downloadRepoAsDirectory(client(), dir);
    assertEquals(RAW + System.lineSeparator(), readFile(new File(dir, "p1.json")));
  }

  @Test
  public void directoryWithFormatting(@TempDir File dir) throws IOException {
    RepoSerialization rs = new RepoSerialization();
    rs.setFormatting(JsonFormatting.of(LineSeparator.CRLF, IndentationStyle.FourSpaces));
    rs.downloadRepoAsDirectory(client(), dir);
    String content = readFile(new File(dir, "p1.json"));
    assertTrue(content.startsWith("{\r\n    \"serializationFormatVersion\": \"2023.1\",\r\n"));
    assertFalse(content.replace("\r\n", "").contains("\n"));
  }

  @Test
  public void zipDefaultWritesReceivedJsonUnchanged(@TempDir File dir) throws IOException {
    File zip = new File(dir, "a.zip");
    new RepoSerialization().downloadRepoAsZip(client(), zip);
    assertEquals(RAW, readZipEntry(zip));
  }

  @Test
  public void zipWithFormatting(@TempDir File dir) throws IOException {
    RepoSerialization rs = new RepoSerialization();
    rs.setFormatting(JsonFormatting.of(LineSeparator.LF, IndentationStyle.FourSpaces));
    File zip = new File(dir, "b.zip");
    rs.downloadRepoAsZip(client(), zip);
    String content = readZipEntry(zip);
    assertTrue(content.startsWith("{\n    \"serializationFormatVersion\""));
    assertFalse(content.contains("\r"));
  }
}
