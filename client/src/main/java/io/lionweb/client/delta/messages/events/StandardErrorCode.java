package io.lionweb.client.delta.messages.events;

import org.jetbrains.annotations.NotNull;

/**
 * Well-known error codes that may appear in {@link ErrorEvent} messages.
 *
 * @see <a href="https://lionweb.io/specification/delta/delta-api.html">LionWeb Delta API
 *     specification</a>
 */
public enum StandardErrorCode {
  INVALID_PARTICIPATION("invalidParticipation"),
  MESSAGE_KIND_UNKNOWN("messageKindUnknown"),
  NODE_ALREADY_EXISTS("nodeAlreadyExists"),
  UNKNOWN_NODE("unknownNode"),
  UNKNOWN_INDEX("unknownIndex"),
  INDEX_NODE_MISMATCH("indexNodeMismatch"),
  MOVE_WITHOUT_PARENT("moveWithoutParent"),
  INVALID_MOVE("invalidMove"),
  UNDEFINED_REFERENCE_TARGET("undefinedReferenceTarget"),
  PARENT_MISMATCH("parentMismatch"),
  INDEX_OUT_OF_RANGE("indexOutOfRange"),
  CIRCULAR_CONTAINMENT("circularContainment"),
  OLD_AND_NEW_PARENT_IDENTICAL("oldAndNewParentIdentical"),
  OLD_AND_NEW_CONTAINMENT_IDENTICAL("oldAndNewContainmentIdentical"),
  OLD_AND_NEW_INDEX_IDENTICAL("oldAndNewIndexIdentical"),
  INVALID_INDEX_OFFSET("invalidIndexOffset"),
  INDEX_ANNOTATION_MISMATCH("indexAnnotationMismatch"),
  UNKNOWN_CONTAINMENT("unknownContainment"),
  INDEX_CHILD_MISMATCH("indexChildMismatch"),
  MESSAGE_SYNTAX_INCORRECT("messageSyntaxIncorrect"),
  UNSUPPORTED_PROTOCOL_VERSION("unsupportedProtocolVersion"),
  UNKNOWN_REPOSITORY("unknownRepository"),
  MIXED_INFORM_ABOUT_AND_SUBSCRIBE_TO_CHANGING_PARTITIONS(
      "mixedInformAboutAndSubscribeToChangingPartitions"),
  INVALID_DEPTH_LIMIT("invalidDepthLimit"),
  NO_ACTIVE_SPLIT_MESSAGE("noActiveSplitMessage"),
  DUPLICATE_CONTINUED_CHUNK("duplicateContinuedChunk"),
  UNKNOWN_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK("unknownSplittableMessageInContinuedChunk"),
  INVALID_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK("invalidSplittableMessageInContinuedChunk"),
  INTERRUPTED_CONTINUED_CHUNK("interruptedContinuedChunk"),
  COMPOSITE_COMMAND_CONTAINS_SPLITTABLE("compositeCommandContainsSplittable");

  public final @NotNull String code;

  StandardErrorCode(@NotNull String code) {
    this.code = code;
  }
}
