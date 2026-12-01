package io.lionweb.validation;

import java.util.Set;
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
}
