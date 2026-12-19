package io.lionweb.lioncore;

import static io.lionweb.serialization.SerializationProvider.getStandardJsonSerialization;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.lionweb.LionWebVersion;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.model.ModelComparator;
import io.lionweb.model.Node;
import io.lionweb.serialization.JsonSerialization;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;

public class CorrespondanceWithDocumentationTest {

  private static final String SPECIFICATION_2023_1_COMMIT_CONSIDERED =
      "73b1c88e8e8f365c76bcf13340da310ed74d5f8e";

  private static final String SPECIFICATION_2024_1_COMMIT_CONSIDERED =
      "73b1c88e8e8f365c76bcf13340da310ed74d5f8e";

  private static final String SPECIFICATION_LIONCORE_2023_1_PATH =
      "/2023.1/metametamodel/lioncore.json";
  private static final String SPECIFICATION_LIONCORE_2024_1_PATH =
      "/2024.1/metametamodel/lioncore.json";
  private static final String SPECIFICATION_LIONCOREBUILTINS_2023_1_PATH =
      "/2023.1/metametamodel/builtins.json";
  private static final String SPECIFICATION_LIONCOREBUILTINS_2024_1_PATH =
      "/2024.1/metametamodel/builtins.json";

  /**
   * The 2026.1 reference models are vendored as test resources, taken from the LionWeb-io/
   * specification repository at commit {@value #SPECIFICATION_2026_1_COMMIT_CONSIDERED}.
   */
  // Only referenced from the Javadoc above, to document where the vendored resources come from
  @SuppressWarnings("UnusedVariable")
  private static final String SPECIFICATION_2026_1_COMMIT_CONSIDERED =
      "854f229158a74716def254b88aa27b942c50d999";

  private static final String SPECIFICATION_LIONCORE_2026_1_RESOURCE =
      "/specification/2026.1/metametamodel/lioncore.json";
  private static final String SPECIFICATION_LIONCOREBUILTINS_2026_1_RESOURCE =
      "/specification/2026.1/metametamodel/builtins.json";

  private static JsonElement loadResource(String path) throws IOException {
    try (InputStream is = CorrespondanceWithDocumentationTest.class.getResourceAsStream(path)) {
      assertNotNull(is, "Resource not found: " + path);
      return JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8));
    }
  }

  /**
   * Produce a canonical version of a serialization chunk: the order of nodes and the order of the
   * properties, containments, and references entries of each node are not significant, so we sort
   * them. Everything else (including the order of children and reference targets, empty entries,
   * and null reference ids) is kept as is, so that the comparison is otherwise exact.
   */
  private static JsonObject canonicalize(JsonElement chunk) {
    JsonObject result = chunk.deepCopy().getAsJsonObject();
    List<JsonElement> nodes = new ArrayList<>();
    result.getAsJsonArray("nodes").forEach(nodes::add);
    nodes.sort(Comparator.comparing(n -> n.getAsJsonObject().get("id").getAsString()));
    JsonArray sortedNodes = new JsonArray();
    for (JsonElement node : nodes) {
      JsonObject nodeObj = node.getAsJsonObject();
      sortEntries(nodeObj, "properties", "property");
      sortEntries(nodeObj, "containments", "containment");
      sortEntries(nodeObj, "references", "reference");
      sortedNodes.add(nodeObj);
    }
    result.add("nodes", sortedNodes);
    return result;
  }

  private static void sortEntries(JsonObject node, String arrayName, String metaPointerName) {
    List<JsonElement> entries = new ArrayList<>();
    node.getAsJsonArray(arrayName).forEach(entries::add);
    entries.sort(Comparator.comparing(e -> e.getAsJsonObject().get(metaPointerName).toString()));
    JsonArray sorted = new JsonArray();
    entries.forEach(sorted::add);
    node.add(arrayName, sorted);
  }

  private static void assertEquivalent(Language expected, Language actual) {
    ModelComparator.ComparisonResult comparison = new ModelComparator().compare(actual, expected);
    assertTrue(comparison.areEquivalent(), comparison.toString());
  }

  @Test
  public void lioncoreIsTheSameAsInTheSpecification2026_1() throws IOException {
    JsonSerialization jsonSer = getStandardJsonSerialization(LionWebVersion.v2026_1);
    JsonElement specJson = loadResource(SPECIFICATION_LIONCORE_2026_1_RESOURCE);

    List<Node> nodes = jsonSer.deserializeToNodes(specJson);
    assertEquivalent(LionCore.getInstance(LionWebVersion.v2026_1), (Language) nodes.get(0));

    // In 2026.1 the known id typos of 2024.1 have been fixed, so the serialization must match the
    // reference model exactly (modulo the order of nodes and of features within a node, which is
    // not significant)
    assertEquals(
        canonicalize(specJson),
        canonicalize(
            jsonSer.serializeTreeToJsonElement(LionCore.getInstance(LionWebVersion.v2026_1))));
  }

  @Test
  public void builtInIsTheSameAsInTheSpecification2026_1() throws IOException {
    JsonSerialization jsonSer = getStandardJsonSerialization(LionWebVersion.v2026_1);
    JsonElement specJson = loadResource(SPECIFICATION_LIONCOREBUILTINS_2026_1_RESOURCE);

    List<Node> nodes = jsonSer.deserializeToNodes(specJson);
    assertEquivalent(LionCoreBuiltins.getInstance(LionWebVersion.v2026_1), (Language) nodes.get(0));

    assertEquals(
        canonicalize(specJson),
        canonicalize(
            jsonSer.serializeTreeToJsonElement(
                LionCoreBuiltins.getInstance(LionWebVersion.v2026_1))));
  }

  @Test
  public void lioncoreIsTheSameAsInTheOrganizationRepo2023_1() throws IOException {
    JsonSerialization jsonSer = getStandardJsonSerialization(LionWebVersion.v2023_1);

    URL url =
        new URL(
            "https://raw.githubusercontent.com/LionWeb-io/specification/"
                + SPECIFICATION_2023_1_COMMIT_CONSIDERED
                + SPECIFICATION_LIONCORE_2023_1_PATH);
    List<Node> nodes = jsonSer.deserializeToNodes(url);

    Language deserializedLioncore = (Language) nodes.get(0);
    ModelComparator.ComparisonResult comparison =
        new ModelComparator()
            .compare(deserializedLioncore, LionCore.getInstance(LionWebVersion.v2023_1));
    System.out.println("Differences " + comparison.getDifferences().size());
    for (String difference : comparison.getDifferences()) {
      System.out.println(" - " + difference);
    }
    assertTrue(comparison.areEquivalent(), comparison.toString());
  }

  @Test
  public void lioncoreIsTheSameAsInTheOrganizationRepo2024_1() throws IOException {
    JsonSerialization jsonSer = getStandardJsonSerialization(LionWebVersion.v2024_1);

    URL url =
        new URL(
            "https://raw.githubusercontent.com/LionWeb-io/specification/"
                + SPECIFICATION_2024_1_COMMIT_CONSIDERED
                + SPECIFICATION_LIONCORE_2024_1_PATH);
    List<Node> nodes = jsonSer.deserializeToNodes(url);

    Language deserializedLioncore = (Language) nodes.get(0);
    ModelComparator.ComparisonResult comparison =
        new ModelComparator()
            .compare(deserializedLioncore, LionCore.getInstance(LionWebVersion.v2024_1));
    System.out.println("Differences " + comparison.getDifferences().size());
    for (String difference : comparison.getDifferences()) {
      System.out.println(" - " + difference);
    }
    assertTrue(comparison.areEquivalent(), comparison.toString());
  }

  @Test
  public void builtInIsTheSameAsInTheOrganizationRepo2023_1() throws IOException {
    JsonSerialization jsonSer = getStandardJsonSerialization(LionWebVersion.v2023_1);

    URL url =
        new URL(
            "https://raw.githubusercontent.com/LionWeb-io/specification/"
                + SPECIFICATION_2023_1_COMMIT_CONSIDERED
                + SPECIFICATION_LIONCOREBUILTINS_2023_1_PATH);
    List<Node> nodes = jsonSer.deserializeToNodes(url);

    Language deserializedBuiltins = (Language) nodes.get(0);
    ModelComparator.ComparisonResult comparison =
        new ModelComparator()
            .compare(deserializedBuiltins, LionCoreBuiltins.getInstance(LionWebVersion.v2023_1));
    System.out.println("Differences " + comparison.getDifferences().size());
    for (String difference : comparison.getDifferences()) {
      System.out.println(" - " + difference);
    }
    assertTrue(comparison.areEquivalent(), comparison.toString());
  }

  @Test
  public void builtInIsTheSameAsInTheOrganizationRepo2024_1() throws IOException {
    JsonSerialization jsonSer = getStandardJsonSerialization(LionWebVersion.v2024_1);

    URL url =
        new URL(
            "https://raw.githubusercontent.com/LionWeb-io/specification/"
                + SPECIFICATION_2024_1_COMMIT_CONSIDERED
                + SPECIFICATION_LIONCOREBUILTINS_2024_1_PATH);
    List<Node> nodes = jsonSer.deserializeToNodes(url);

    Language deserializedBuiltins = (Language) nodes.get(0);
    ModelComparator.ComparisonResult comparison =
        new ModelComparator()
            .compare(deserializedBuiltins, LionCoreBuiltins.getInstance(LionWebVersion.v2024_1));
    System.out.println("Differences " + comparison.getDifferences().size());
    for (String difference : comparison.getDifferences()) {
      System.out.println(" - " + difference);
    }
    assertTrue(comparison.areEquivalent(), comparison.toString());
  }
}
