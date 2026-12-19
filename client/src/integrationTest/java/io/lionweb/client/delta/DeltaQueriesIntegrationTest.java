package io.lionweb.client.delta;

import static io.lionweb.client.delta.JsonComparison.assertJSONEquivalence;
import static io.lionweb.client.delta.JsonComparison.extractMessageKind;
import static io.lionweb.client.delta.JsonComparison.isNotYetSupportedKind;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import io.lionweb.client.delta.messages.DeltaQuery;
import io.lionweb.client.delta.messages.DeltaQueryResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Integration tests verifying that delta query/response JSON examples from
 * lionweb-integration-testing can be deserialized to the correct Java classes.
 *
 * <p>Only split ({@code Continued*}) and custom ({@code Custom_*}) messages, which are not
 * supported yet (issue #474), are skipped.
 */
public class DeltaQueriesIntegrationTest {

  private static final DeltaMessageSerialization DESERIALIZER = new DeltaMessageSerialization();

  static List<Path> queryFiles() throws IOException {
    String dirEnv = System.getenv("deltaIntegrationTestingDir");
    assertNotNull(dirEnv, "Environment variable deltaIntegrationTestingDir must be set");
    Path queryDir = Paths.get(dirEnv).resolve("query");
    assertTrue(
        Files.isDirectory(queryDir),
        "Delta query directory not found: " + queryDir.toAbsolutePath());
    try (Stream<Path> paths = Files.walk(queryDir)) {
      return paths
          .filter(Files::isRegularFile)
          .filter(p -> p.toString().endsWith(".delta.json"))
          .collect(Collectors.toList());
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("queryFiles")
  void canDeserializeQueryFile(Path file) throws IOException {
    String json = Files.readString(file);

    String messageKind = extractMessageKind(json);
    assumeFalse(
        isNotYetSupportedKind(messageKind),
        "Skipping not yet supported messageKind: " + messageKind);
    assertTrue(DESERIALIZER.isKnownKind(messageKind), "Unknown query messageKind: " + messageKind);

    Object result = DESERIALIZER.deserialize(json);

    assertNotNull(result, "Deserialization returned null for " + file.getFileName());

    boolean isQueryOrResponse =
        result instanceof DeltaQuery || result instanceof DeltaQueryResponse;
    assertTrue(
        isQueryOrResponse,
        "Expected DeltaQuery or DeltaQueryResponse but got " + result.getClass().getSimpleName());

    if (result instanceof DeltaQuery) {
      DeltaQuery query = (DeltaQuery) result;
      assertNotNull(query.queryId, "queryId must not be null in " + file.getFileName());
      assertFalse(query.queryId.isEmpty(), "queryId must not be empty in " + file.getFileName());
    } else if (result instanceof DeltaQueryResponse) {
      DeltaQueryResponse response = (DeltaQueryResponse) result;
      assertNotNull(response.queryId, "queryId must not be null in " + file.getFileName());
      assertFalse(response.queryId.isEmpty(), "queryId must not be empty in " + file.getFileName());
    }

    assertJSONEquivalence(
        json, DESERIALIZER.serialize(result), "Round-trip mismatch for " + file.getFileName());
  }
}
