package io.lionweb.validation;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.serialization.data.*;
import java.util.*;
import javax.annotation.Nonnull;
import org.junit.jupiter.api.Test;

/**
 * Verify the API of {@link ChunkValidator} and {@link PartitionChunkValidator} that existed before
 * {@link ChunkValidator.Session} keeps working: {@code validate(SerializationChunk)}, {@code
 * isValid(SerializationChunk)} and subclasses overriding the deprecated {@code
 * additionalChecks(SerializationChunk, Map, ValidationResult)}.
 */
@SuppressWarnings("deprecation")
public class ChunkValidatorLegacyApiTest {

  private static final LanguageVersion LANGUAGE = LanguageVersion.of("test-lang", "1.0");
  private static final MetaPointer CONCEPT = MetaPointer.get("test-lang", "1.0", "Concept");
  private static final MetaPointer CONTAINMENT = MetaPointer.get("test-lang", "1.0", "children");

  /** A subclass of ChunkValidator written against the previous API. */
  private static class LegacyChunkValidator extends ChunkValidator {
    SerializationChunk receivedChunk;
    Map<String, SerializedClassifierInstance> receivedNodesByID;

    @Override
    protected void additionalChecks(
        @Nonnull SerializationChunk chunk,
        @Nonnull Map<String, SerializedClassifierInstance> nodesByID,
        @Nonnull ValidationResult validationResult) {
      receivedChunk = chunk;
      receivedNodesByID = nodesByID;
      validationResult.addError("custom check on " + nodesByID.size() + " nodes");
    }
  }

  /** A subclass of PartitionChunkValidator written against the previous API, calling super. */
  private static class LegacyPartitionValidatorCallingSuper extends PartitionChunkValidator {
    @Override
    protected void additionalChecks(
        @Nonnull SerializationChunk chunk,
        @Nonnull Map<String, SerializedClassifierInstance> nodesByID,
        @Nonnull ValidationResult validationResult) {
      super.additionalChecks(chunk, nodesByID, validationResult);
      validationResult.addError("custom partition check");
    }
  }

  /** A subclass of PartitionChunkValidator replacing its checks, as allowed by the previous API. */
  private static class LegacyPartitionValidatorReplacingChecks extends PartitionChunkValidator {
    @Override
    protected void additionalChecks(
        @Nonnull SerializationChunk chunk,
        @Nonnull Map<String, SerializedClassifierInstance> nodesByID,
        @Nonnull ValidationResult validationResult) {
      validationResult.addError("only the custom check");
    }
  }

  /** A subclass of the legacy subclass, inheriting the override of the deprecated hook. */
  private static class LegacyGrandChild extends LegacyChunkValidator {}

  @Test
  public void validateAndIsValidKeepWorking() {
    SerializationChunk valid = chunk(node("root", null, "child"), node("child", "root"));
    SerializationChunk invalid = chunk(node("root", null, "child"), node("child", "other"));

    for (ChunkValidator validator :
        Arrays.asList(new ChunkValidator(), new PartitionChunkValidator())) {
      // Same calls as before, through the declared types of the previous API
      Validator<SerializationChunk> asValidator = validator;
      assertTrue(validator.validate(valid).isSuccessful());
      assertTrue(validator.isValid(valid));
      assertTrue(asValidator.isValid(valid));
      ValidationResult result = asValidator.validate(invalid);
      assertFalse(result.isSuccessful());
      assertEquals(
          Collections.singleton("child is listed as child of root but it has as parent other"),
          messages(result));
      assertFalse(validator.isValid(invalid));
    }
  }

  @Test
  public void legacyHookOfChunkValidatorIsInvokedWithTheChunkAndTheNodesByID() {
    SerializedClassifierInstance root = node("root", null, "child");
    SerializedClassifierInstance child = node("child", "root");
    SerializedClassifierInstance duplicate = node("child", "root");
    SerializationChunk chunk = chunk(root, child, duplicate);
    LegacyChunkValidator validator = new LegacyChunkValidator();

    ValidationResult result = validator.validate(chunk);

    assertSame(chunk, validator.receivedChunk);
    assertEquals(2, validator.receivedNodesByID.size());
    assertSame(root, validator.receivedNodesByID.get("root"));
    // As before, the first node is kept for duplicate IDs
    assertSame(child, validator.receivedNodesByID.get("child"));
    assertTrue(messages(result).contains("custom check on 2 nodes"));
    assertTrue(messages(result).contains("Duplicate node id: child"));
  }

  @Test
  public void legacyHookIsInheritedBySubclasses() {
    LegacyGrandChild validator = new LegacyGrandChild();

    ValidationResult result = validator.validate(chunk(node("root", null)));

    assertEquals(Collections.singleton("custom check on 1 nodes"), messages(result));
  }

  @Test
  public void legacyHookIsNotInvokedWhenNotOverridden() {
    // The new path does not build the map of nodes when nobody needs it, and adds no issue
    assertTrue(
        new ChunkValidator().validate(chunk(node("a", null), node("b", null))).isSuccessful());
  }

  @Test
  public void legacyPartitionSubclassCallingSuperKeepsThePartitionChecks() {
    ValidationResult result =
        new LegacyPartitionValidatorCallingSuper()
            .validate(chunk(node("root", null, "missing"), node("otherRoot", null)));

    assertEquals(
        new HashSet<>(
            Arrays.asList(
                "Missing node: missing",
                "Expected exactly one root, found: [otherRoot, root]",
                "custom partition check")),
        messages(result));
  }

  @Test
  public void legacyPartitionSubclassNotCallingSuperReplacesThePartitionChecks() {
    ValidationResult result =
        new LegacyPartitionValidatorReplacingChecks()
            .validate(chunk(node("root", null, "missing"), node("otherRoot", null)));

    assertEquals(Collections.singleton("only the custom check"), messages(result));
  }

  @Test
  public void legacyPartitionHookCalledDirectlyDoesThePartitionChecks() {
    SerializedClassifierInstance root = node("root", null, "missing");
    SerializationChunk chunk = chunk(root, node("otherRoot", null));
    Map<String, SerializedClassifierInstance> nodesByID = new HashMap<>();
    chunk.getClassifierInstances().forEach(n -> nodesByID.put(n.getID(), n));
    ValidationResult result = new ValidationResult();

    new PartitionChunkValidator().additionalChecks(chunk, nodesByID, result);

    assertEquals(
        new HashSet<>(
            Arrays.asList(
                "Missing node: missing", "Expected exactly one root, found: [otherRoot, root]")),
        messages(result));
  }

  @Test
  public void validatorsOverridingTheLegacyHookCannotStartASession() {
    for (ChunkValidator validator :
        Arrays.asList(
            new LegacyChunkValidator(),
            new LegacyGrandChild(),
            new LegacyPartitionValidatorCallingSuper())) {
      assertThrows(UnsupportedOperationException.class, validator::startValidation);
    }
    // Validators not overriding it can
    assertNotNull(new ChunkValidator().startValidation());
    assertNotNull(new PartitionChunkValidator().startValidation());
    assertNotNull(new ChunkValidator() {}.startValidation());
  }

  private static Set<String> messages(ValidationResult result) {
    Set<String> messages = new HashSet<>();
    result.getIssues().forEach(issue -> messages.add(issue.getMessage()));
    return messages;
  }

  private static SerializationChunk chunk(SerializedClassifierInstance... nodes) {
    SerializationChunk chunk = new SerializationChunk();
    chunk.addLanguage(LANGUAGE);
    for (SerializedClassifierInstance node : nodes) {
      chunk.addClassifierInstance(node);
    }
    return chunk;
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
