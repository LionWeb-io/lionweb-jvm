package io.lionweb.client.delta.messages.events;

import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.serialization.data.SerializationChunk;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * A continued chunk of a splittable event (PartitionAdded, ChildAdded, ChildReplaced,
 * AnnotationAdded or AnnotationReplaced) sent with {@code split} set to true. The split event is
 * identified by its sequence number, {@link #continuedEventSequenceNumber}; this message has its
 * own {@link #sequenceNumber}.
 *
 * <p>{@code DeltaClient} reassembles the split event from its continued chunks, and applies it only
 * once the last chunk ({@link #continuedChunkCompleted} true) has been processed. The in-memory
 * repository never splits the events it sends.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html#evnt-ContinuedEvent">
 *     LionWeb Delta API specification</a>
 */
public final class ContinuedEvent extends BaseDeltaEvent<ContinuedEvent> {
  /** The continued chunk. */
  public final @NotNull SerializationChunk chunk;

  /** Whether this message completes the split event. */
  public final boolean continuedChunkCompleted;

  /** Number of this message in the sequence of the continued chunks of the split event. */
  public final int continuedChunkSequenceNumber;

  /** Sequence number of the split event this message continues. */
  public final int continuedEventSequenceNumber;

  public ContinuedEvent(
      int sequenceNumber,
      @NotNull SerializationChunk chunk,
      boolean continuedChunkCompleted,
      int continuedChunkSequenceNumber,
      int continuedEventSequenceNumber) {
    super(sequenceNumber);
    Objects.requireNonNull(chunk, "chunk must not be null");
    this.chunk = chunk;
    this.continuedChunkCompleted = continuedChunkCompleted;
    this.continuedChunkSequenceNumber = continuedChunkSequenceNumber;
    this.continuedEventSequenceNumber = continuedEventSequenceNumber;
  }

  @Override
  public String toString() {
    return "ContinuedEvent{"
        + "sequenceNumber="
        + sequenceNumber
        + ", continuedEventSequenceNumber="
        + continuedEventSequenceNumber
        + ", continuedChunkSequenceNumber="
        + continuedChunkSequenceNumber
        + ", continuedChunkCompleted="
        + continuedChunkCompleted
        + ", chunk="
        + chunk
        + '}';
  }
}
