package io.lionweb.validation;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.serialization.data.*;
import java.util.*;
import javax.annotation.Nonnull;
import org.junit.jupiter.api.Test;

/**
 * Verify the entry points of {@link ChunkValidator} and {@link PartitionChunkValidator} that
 * existed before {@link ChunkValidator.Session} keep working: {@code validate(SerializationChunk)}
 * and {@code isValid(SerializationChunk)}. Also shows how a subclass of the previous API,
 * overriding {@code additionalChecks(SerializationChunk, Map, ValidationResult)}, is migrated to
 * {@code additionalChecks(Session, ValidationResult)}.
 */
public class ChunkValidatorPublicApiTest {

  private static final LanguageVersion LANGUAGE = LanguageVersion.of("test-lang", "1.0");
  private static final MetaPointer CONCEPT = MetaPointer.get("test-lang", "1.0", "Concept");
  private static final MetaPointer CONTAINMENT = MetaPointer.get("test-lang", "1.0", "children");

  /**
   * A subclass migrated to the Session-based hook: it keeps the checks of PartitionChunkValidator,
   * through super, and adds one using what the session knows about the nodes it examined.
   */
  private static class MigratedPartitionValidator extends PartitionChunkValidator {
    @Override
    protected void additionalChecks(
        @Nonnull Session session, @Nonnull ValidationResult validationResult) {
      super.additionalChecks(session, validationResult);
      validationResult.addError(
          "custom check: "
              + session.getRootIDs().size()
              + " roots, contains child: "
              + session.containsNode("child"));
    }
  }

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
  public void subclassMigratedToTheSessionHookWorksWithValidateAndSessions() {
    MigratedPartitionValidator validator = new MigratedPartitionValidator();
    Set<String> expected =
        new HashSet<>(
            Arrays.asList(
                "Missing node: missing",
                "Expected exactly one root, found: [otherRoot, root]",
                "custom check: 2 roots, contains child: false"));

    ValidationResult viaValidate =
        validator.validate(chunk(node("root", null, "missing"), node("otherRoot", null)));
    ValidationResult viaSession =
        validator
            .startValidation()
            .addLanguage(LANGUAGE)
            .addNode(node("root", null, "missing"))
            .addNode(node("otherRoot", null))
            .finish();

    assertEquals(expected, messages(viaValidate));
    assertEquals(expected, messages(viaSession));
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
