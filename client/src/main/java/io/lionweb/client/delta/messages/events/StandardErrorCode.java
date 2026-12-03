package io.lionweb.client.delta.messages.events;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The error codes defined by the LionWeb Delta protocol (section 5.4 of the specification), which
 * may appear in {@link ErrorEvent} and {@link
 * io.lionweb.client.delta.messages.queries.ErrorResponse} messages. {@link #code} is the technical
 * name used on the wire.
 *
 * <p>Implementation specific error codes are in {@link CustomErrorCode}.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html#errors">LionWeb Delta
 *     API specification, Errors</a>
 */
public enum StandardErrorCode {
  // Generic errors
  INVALID_PARTICIPATION("invalidParticipation"),
  MESSAGE_SYNTAX_INCORRECT("messageSyntaxIncorrect"),
  MESSAGE_KIND_UNKNOWN("messageKindUnknown"),
  MISSING_REQUIRED_MESSAGE_PARAMETER("missingRequiredMessageParameter"),
  UNKNOWN_NODE("unknownNode"),
  PARENT_MISMATCH("parentMismatch"),
  INDEX_OUT_OF_RANGE("indexOutOfRange"),
  // Chunk errors
  INVALID_ANCHOR_NODE("invalidAnchorNode"),
  DUPLICATE_NODE_ID("duplicateNodeId"),
  PARENT_CONTAINMENT_MISMATCH("parentContainmentMismatch"),
  CIRCULAR_CONTAINMENT("circularContainment"),
  // Create node errors
  NODE_ALREADY_EXISTS("nodeAlreadyExists"),
  // Move errors
  OLD_AND_NEW_PARENT_IDENTICAL("oldAndNewParentIdentical"),
  OLD_AND_NEW_CONTAINMENT_IDENTICAL("oldAndNewContainmentIdentical"),
  OLD_AND_NEW_INDEX_IDENTICAL("oldAndNewIndexIdentical"),
  INVALID_INDEX_OFFSET("invalidIndexOffset"),
  // Annotation errors
  INDEX_ANNOTATION_MISMATCH("indexAnnotationMismatch"),
  // Containment errors
  UNKNOWN_CONTAINMENT("unknownContainment"),
  INDEX_CHILD_MISMATCH("indexChildMismatch"),
  // Reference errors
  UNKNOWN_REFERENCE("unknownReference"),
  REFERENCE_ALREADY_SET("referenceAlreadySet"),
  REFERENCE_NOT_SET("referenceNotSet"),
  INDEX_REFERENCE_MISMATCH("indexReferenceMismatch"),
  UNDEFINED_REFERENCE_TARGET("undefinedReferenceTarget"),
  // Property errors
  UNKNOWN_PROPERTY("unknownProperty"),
  PROPERTY_ALREADY_SET("propertyAlreadySet"),
  PROPERTY_NOT_SET("propertyNotSet"),
  // Subscription errors
  MIXED_INFORM_ABOUT_AND_SUBSCRIBE_TO_CHANGING_PARTITIONS(
      "mixedInformAboutAndSubscribeToChangingPartitions"),
  ALREADY_SUBSCRIBED_TO_PARTITION("alreadySubscribedToPartition"),
  NOT_SUBSCRIBED_TO_PARTITION("notSubscribedToPartition"),
  INVALID_DEPTH_LIMIT("invalidDepthLimit"),
  UNSUPPORTED_PROTOCOL_VERSION("unsupportedProtocolVersion"),
  UNKNOWN_REPOSITORY("unknownRepository"),
  // Splittable message errors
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

  /**
   * The standard error code with the given technical name, or null if it is not one of the error
   * codes defined by the specification (e.g. a {@link CustomErrorCode}).
   */
  public static @Nullable StandardErrorCode fromCode(@Nullable String code) {
    if (code == null) {
      return null;
    }
    for (StandardErrorCode value : values()) {
      if (value.code.equals(code)) {
        return value;
      }
    }
    return null;
  }
}
