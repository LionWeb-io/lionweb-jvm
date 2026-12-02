package io.lionweb.client.delta.messages.events.partitions;

import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.SplittableMessage;
import io.lionweb.serialization.data.SerializationChunk;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * Delta event fired when a new partition is added to the repository.
 *
 * @see <a href="https://lionweb.io/specification/delta/delta-api.html">LionWeb Delta API
 *     specification</a>
 */
public class PartitionAdded extends BaseDeltaEvent<PartitionAdded> implements SplittableMessage {
  /**
   * Whether more parts of this message follow in {@code Continued*} messages. Only written on the
   * wire when true.
   */
  public boolean split;

  public final @NotNull SerializationChunk newPartition;

  public PartitionAdded(int sequenceNumber, @NotNull SerializationChunk newPartition) {
    super(sequenceNumber);
    Objects.requireNonNull(newPartition, "newPartition should not be null");
    this.newPartition = newPartition;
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
    return "PartitionAdded{" + "newPartition=" + newPartition + '}';
  }
}
