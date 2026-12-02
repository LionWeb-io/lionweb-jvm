package io.lionweb.client.delta.messages.commands.partitions;

import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.client.delta.messages.SplittableMessage;
import io.lionweb.serialization.data.SerializationChunk;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

public final class AddPartition extends DeltaCommand implements SplittableMessage {
  /**
   * Whether more parts of this message follow in {@code Continued*} messages. Only written on the
   * wire when true.
   */
  public boolean split;

  public final @NotNull SerializationChunk newPartition;

  public AddPartition(
      @NotNull String commandId, @NotNull SerializationChunk newPartition, boolean split) {
    super(commandId);
    Objects.requireNonNull(newPartition, "newPartition must not be null");
    this.newPartition = newPartition;
    this.split = split;
  }

  public AddPartition(@NotNull String commandId, @NotNull SerializationChunk newPartition) {
    this(commandId, newPartition, false);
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
    return "AddPartition{"
        + "newPartition="
        + newPartition
        + ", commandId='"
        + commandId
        + '\''
        + ", split="
        + split
        + ", additionalInfos="
        + additionalInfos
        + '}';
  }
}
