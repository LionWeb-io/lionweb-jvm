package io.lionweb.validation;

import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedContainmentValue;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import javax.annotation.Nonnull;

/**
 * Verify a Chunk represents a valid partition. It does all the checks done by ChunkValidator, plus
 * some checks specific to partitions: all contained nodes are present in the chunk and there is
 * exactly one root. Like {@link ChunkValidator}, it can validate a chunk one node at a time, with
 * {@link #startValidation()}.
 */
public class PartitionChunkValidator extends ChunkValidator {

  @Override
  protected void additionalChecks(
      @Nonnull Session session, @Nonnull ValidationResult validationResult) {
    if (overridesLegacyAdditionalChecks()) {
      // A subclass overrides the deprecated hook: it decides whether the checks of this class are
      // done, by calling it through super, as before the introduction of sessions
      super.additionalChecks(session, validationResult);
      return;
    }
    // All contained nodes are present in the chunk
    for (String containedId : session.getContainedNodeIDs()) {
      if (!session.containsNode(containedId)) {
        validationResult.addError("Missing node: " + containedId, containedId);
      }
    }

    // There is just one root in the chunk
    Set<String> roots = session.getRootIDs();
    if (roots.size() != 1) {
      validationResult.addError("Expected exactly one root, found: " + roots);
    }
  }

  /**
   * The checks of this class, done on a whole chunk. Kept for subclasses overriding it and calling
   * it through {@code super}.
   *
   * @deprecated override {@link #additionalChecks(Session, ValidationResult)} instead.
   */
  @Deprecated
  @Override
  protected void additionalChecks(
      @Nonnull SerializationChunk chunk,
      @Nonnull Map<String, SerializedClassifierInstance> nodesByID,
      @Nonnull ValidationResult validationResult) {
    Set<String> roots = new TreeSet<>(Comparator.nullsFirst(Comparator.naturalOrder()));
    for (SerializedClassifierInstance node : chunk.getClassifierInstances()) {
      // All contained nodes are present in the chunk
      for (SerializedContainmentValue containmentValue : node.getContainments()) {
        for (String childId : containmentValue.getChildrenIds()) {
          if (!nodesByID.containsKey(childId)) {
            validationResult.addError("Missing node: " + childId, childId);
          }
        }
      }
      for (String annotationId : node.getAnnotations()) {
        if (!nodesByID.containsKey(annotationId)) {
          validationResult.addError("Missing node: " + annotationId, annotationId);
        }
      }
      if (node.getParentNodeID() == null) {
        roots.add(node.getID());
      }
    }

    // There is just one root in the chunk
    if (roots.size() != 1) {
      validationResult.addError("Expected exactly one root, found: " + roots);
    }
  }
}
