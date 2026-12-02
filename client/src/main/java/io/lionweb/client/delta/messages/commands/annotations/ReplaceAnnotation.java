package io.lionweb.client.delta.messages.commands.annotations;

import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.SplittableMessage;
import io.lionweb.serialization.data.SerializationChunk;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * Delete current node replacedAnnotation at parent's annotations at index, and all its descendants
 * (including annotation instances). Does NOT change references to any of the deleted nodes.
 */
public final class ReplaceAnnotation extends DeltaCommand implements SplittableMessage {
  /**
   * Whether more parts of this message follow in {@code Continued*} messages. Only written on the
   * wire when true.
   */
  public boolean split;

  public final @NotNull String parent;
  public final @NotNull SerializationChunk newAnnotation;
  public final int index;
  public final @NotNull String replacedAnnotation;

  public ReplaceAnnotation(
      @NotNull String commandId,
      @NotNull SerializationChunk newAnnotation,
      @NotNull String parent,
      int index,
      @NotNull String replacedAnnotation) {
    super(commandId);
    Objects.requireNonNull(newAnnotation, "newAnnotation must not be null");
    Objects.requireNonNull(parent, "parent must not be null");
    if (index < 0) {
      throw new IllegalArgumentException("index must be non-negative");
    }
    Objects.requireNonNull(replacedAnnotation, "replacedAnnotation must not be null");
    this.newAnnotation = newAnnotation;
    this.parent = parent;
    this.index = index;
    this.replacedAnnotation = replacedAnnotation;
  }

  @Override
  public boolean isSplit() {
    return split;
  }

  public void setSplit(boolean split) {
    this.split = split;
  }

  @Override
  public String toString() {
    return "ReplaceAnnotation{"
        + "newAnnotation="
        + newAnnotation
        + ", parent='"
        + parent
        + '\''
        + ", index="
        + index
        + ", replacedAnnotation='"
        + replacedAnnotation
        + '\''
        + ", commandId='"
        + commandId
        + '\''
        + ", additionalInfos="
        + additionalInfos
        + '}';
  }
}
