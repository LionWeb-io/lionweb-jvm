package io.lionweb.client.delta;

import static io.lionweb.client.delta.JsonComparison.assertJSONEquivalence;
import static io.lionweb.client.delta.JsonComparison.extractMessageKind;
import static io.lionweb.client.delta.JsonComparison.isNotYetSupportedKind;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

import io.lionweb.client.delta.messages.DeltaCommand;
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
 * Integration tests verifying that delta command JSON examples from lionweb-integration-testing can
 * be deserialized to the correct Java classes.
 *
 * <p>Only split ({@code Continued*}) and custom ({@code Custom_*}) messages, which are not
 * supported yet (issue #474), are skipped.
 */
public class DeltaCommandsIntegrationTest {

  private static final DeltaMessageSerialization DESERIALIZER = new DeltaMessageSerialization();

  static List<Path> commandFiles() throws IOException {
    String dirEnv = System.getenv("deltaIntegrationTestingDir");
    assertNotNull(dirEnv, "Environment variable deltaIntegrationTestingDir must be set");
    Path commandDir = Paths.get(dirEnv).resolve("command");
    assertTrue(
        Files.isDirectory(commandDir),
        "Delta command directory not found: " + commandDir.toAbsolutePath());
    try (Stream<Path> paths = Files.walk(commandDir)) {
      return paths
          .filter(Files::isRegularFile)
          .filter(p -> p.toString().endsWith(".delta.json"))
          .collect(Collectors.toList());
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("commandFiles")
  void canDeserializeCommandFile(Path file) throws IOException {
    String json = Files.readString(file);

    String messageKind = extractMessageKind(json);
    assumeFalse(
        isNotYetSupportedKind(messageKind),
        "Skipping not yet supported messageKind: " + messageKind);
    assertTrue(
        DESERIALIZER.isKnownKind(messageKind), "Unknown command messageKind: " + messageKind);

    Object result = DESERIALIZER.deserialize(json);

    assertNotNull(result, "Deserialization returned null for " + file.getFileName());
    assertInstanceOf(
        DeltaCommand.class,
        result,
        "Expected DeltaCommand but got " + result.getClass().getSimpleName());

    DeltaCommand command = (DeltaCommand) result;
    assertNotNull(command.commandId, "commandId must not be null in " + file.getFileName());
    assertFalse(
        command.commandId.isEmpty(), "commandId must not be empty in " + file.getFileName());

    assertJSONEquivalence(
        json, DESERIALIZER.serialize(result), "Round-trip mismatch for " + file.getFileName());
  }
}
