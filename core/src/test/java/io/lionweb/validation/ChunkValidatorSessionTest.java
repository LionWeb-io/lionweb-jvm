package io.lionweb.validation;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.serialization.data.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Tests for the validation of chunks one node at a time, with {@link ChunkValidator.Session}. */
public class ChunkValidatorSessionTest {

  private static final LanguageVersion LANGUAGE = LanguageVersion.of("test-lang", "1.0");
  private static final MetaPointer CONCEPT = MetaPointer.get("test-lang", "1.0", "Concept");
  private static final MetaPointer CONTAINMENT = MetaPointer.get("test-lang", "1.0", "children");

  @Test
  public void validTreeIsAcceptedWithChildrenBeforeParents() {
    ValidationResult result =
        new PartitionChunkValidator()
            .startValidation()
            .addNode(node("c2", "c1"))
            .addNode(node("c1", "root", "c2"))
            .addNode(node("root", null, "c1"))
            .addLanguage(LANGUAGE)
            .setSerializationFormatVersion(LionWebVersion.currentVersion.getVersionString())
            .finish();

    assertTrue(result.isSuccessful(), result.toString());
  }

  @Test
  public void childWithAnotherParentIsReportedInAnyOrder() {
    String expected = "child is listed as child of root but it has as parent other";
    // The container comes first: the check is done when the child is examined
    assertHasError(validate(node("root", null, "child"), node("child", "other")), expected);
    // The child comes first: the check is done when the container is examined
    assertHasError(validate(node("child", "other"), node("root", null, "child")), expected);
  }

  @Test
  public void annotationWithAnotherParentIsReportedInAnyOrder() {
    SerializedClassifierInstance root = node("root", null);
    root.addAnnotation("ann");
    String expected = "ann is listed as an annotation of root but it has as parent other";
    assertHasError(validate(root, node("ann", "other")), expected);
    assertHasError(validate(node("ann", "other"), root), expected);
  }

  @Test
  public void parentNotContainingTheNodeIsReportedInAnyOrder() {
    String expected = "child list as parent root but such parent does not contain it";
    assertHasError(validate(node("root", null), node("child", "root")), expected);
    assertHasError(validate(node("child", "root"), node("root", null)), expected);
  }

  @Test
  public void nodeListedInMultiplePlacesIsReported() {
    ValidationResult result =
        validate(
            node("root", null, "a", "b"),
            node("a", "root", "shared"),
            node("b", "root", "shared"),
            node("shared", "a"));

    assertHasError(
        result,
        "shared is listed in multiple places: [a at "
            + CONTAINMENT
            + "] and now b at "
            + CONTAINMENT);
    assertHasError(result, "shared is listed as child of b but it has as parent a");
  }

  @Test
  public void cyclesAreReported() {
    ValidationResult result = validate(node("a", "b", "b"), node("b", "a", "a"));

    assertHasError(result, "Cycle in the containment hierarchy: a -> b");
  }

  @Test
  public void languagesCanBeDeclaredAfterTheNodes() {
    ChunkValidator.Session session = new ChunkValidator().startValidation();
    session.addNode(node("root", null));
    assertTrue(session.addLanguage(LANGUAGE).finish().isSuccessful());
  }

  @Test
  public void undeclaredLanguageIsReported() {
    ValidationResult result =
        new ChunkValidator().startValidation().addNode(node("n", null)).finish();

    assertFalse(result.isSuccessful());
    assertTrue(
        result.getIssues().stream()
            .anyMatch(issue -> issue.getMessage().contains("Missing languages: test-lang/1.0")));
  }

  @Test
  public void partitionChecksAreDoneWhenFinishing() {
    ValidationResult result =
        new PartitionChunkValidator()
            .startValidation()
            .addLanguage(LANGUAGE)
            .addNode(node("root", null, "missing"))
            .addNode(node("otherRoot", null))
            .finish();

    assertHasError(result, "Missing node: missing");
    assertHasError(result, "Expected exactly one root, found: [otherRoot, root]");
  }

  @Test
  public void sessionExposesWhatItExamined() {
    ChunkValidator.Session session =
        new ChunkValidator()
            .startValidation()
            .addNode(node("root", null, "a", "b"))
            .addNode(node("a", "root"));

    assertTrue(session.containsNode("root"));
    assertTrue(session.containsNode("a"));
    assertFalse(session.containsNode("b"));
    assertEquals(new java.util.HashSet<>(Arrays.asList("a", "b")), session.getContainedNodeIDs());
    assertEquals(Collections.singleton("root"), session.getRootIDs());
    assertThrows(UnsupportedOperationException.class, () -> session.getRootIDs().clear());
  }

  @Test
  public void sessionCannotBeUsedAfterFinishing() {
    ChunkValidator.Session session = new ChunkValidator().startValidation();
    session.finish();

    assertThrows(IllegalStateException.class, session::finish);
    assertThrows(IllegalStateException.class, () -> session.addNode(node("n", null)));
    assertThrows(IllegalStateException.class, () -> session.addLanguage(LANGUAGE));
    assertThrows(
        IllegalStateException.class, () -> session.setSerializationFormatVersion("2024.1"));
  }

  @Test
  public void serializationFormatVersionCanBeSetOnlyOnce() {
    ChunkValidator.Session session = new ChunkValidator().startValidation();
    session.setSerializationFormatVersion(null);

    assertThrows(
        IllegalStateException.class, () -> session.setSerializationFormatVersion("2024.1"));
  }

  @Test
  public void sameIssuesWhateverTheOrderOfTheNodes() {
    SerializedClassifierInstance root = node("root", null, "a", "b", "ghost");
    root.addAnnotation("a");
    root.addAnnotation("bad id");
    SerializedClassifierInstance a = node("a", "root", "c");
    SerializedClassifierInstance b = node("b", "other");
    SerializedClassifierInstance c = node("c", "root");
    SerializedClassifierInstance self = node("self", "self");
    SerializedClassifierInstance noClassifier = node("nc", null);
    noClassifier.setClassifier(null);
    List<SerializedClassifierInstance> nodes = Arrays.asList(root, a, b, c, self, noClassifier);
    List<SerializedClassifierInstance> reversed = new ArrayList<>(nodes);
    Collections.reverse(reversed);

    for (ChunkValidator validator :
        Arrays.asList(new ChunkValidator(), new PartitionChunkValidator())) {
      SerializationChunk chunk = new SerializationChunk();
      chunk.setSerializationFormatVersion("unknown");
      chunk.addLanguage(LANGUAGE);
      chunk.addLanguage(LanguageVersion.of("unused", "1"));
      nodes.forEach(chunk::addClassifierInstance);

      ChunkValidator.Session session = validator.startValidation();
      reversed.forEach(session::addNode);
      session.addLanguage(LANGUAGE);
      session.addLanguage(LanguageVersion.of("unused", "1"));
      session.setSerializationFormatVersion("unknown");

      Set<Issue> expected = validator.validate(chunk).getIssues();
      assertTrue(expected.size() >= 10, expected::toString);
      assertEquals(messages(expected), messages(session.finish().getIssues()));
    }
  }

  private static ValidationResult validate(SerializedClassifierInstance... nodes) {
    ChunkValidator.Session session = new ChunkValidator().startValidation();
    session.addLanguage(LANGUAGE);
    for (SerializedClassifierInstance node : nodes) {
      session.addNode(node);
    }
    return session.finish();
  }

  private static void assertHasError(ValidationResult result, String message) {
    assertTrue(
        result.getIssues().stream().anyMatch(issue -> issue.getMessage().equals(message)),
        () -> "Expected error '" + message + "' among " + result);
  }

  private static List<String> messages(Set<Issue> issues) {
    return issues.stream().map(Issue::toString).sorted().collect(Collectors.toList());
  }

  private static SerializedClassifierInstance node(
      String id, String parentId, String... childrenIds) {
    SerializedClassifierInstance node = new SerializedClassifierInstance();
    node.setID(id);
    node.setParentNodeID(parentId);
    node.setClassifier(CONCEPT);
    if (childrenIds.length > 0) {
      node.unsafeAppendContainmentValue(
          new SerializedContainmentValue(CONTAINMENT, new ArrayList<>(Arrays.asList(childrenIds))));
    }
    return node;
  }
}
