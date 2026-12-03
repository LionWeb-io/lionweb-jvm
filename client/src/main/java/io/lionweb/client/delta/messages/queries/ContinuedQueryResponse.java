package io.lionweb.client.delta.messages.queries;

import io.lionweb.client.delta.messages.DeltaQueryResponse;
import io.lionweb.serialization.data.SerializationChunk;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * A continued chunk of a splittable query response (of SubscribeToPartitionContents, ListPartitions
 * or ListAndSubscribePartitions) sent with {@code split} set to true. The response is identified by
 * its {@link #queryId}.
 *
 * <p>Channels receiving split responses reassemble them (see {@link
 * io.lionweb.client.delta.SplitQueryResponses}) before handing them over. The in-memory repository
 * never splits the responses it sends.
 *
 * @see <a
 *     href="https://lionweb.io/specification/2026.1/delta/delta-api.html#qry-ContinuedQueryResponse">
 *     LionWeb Delta API specification</a>
 */
public final class ContinuedQueryResponse extends DeltaQueryResponse {
  /** The continued chunk. */
  public final @NotNull SerializationChunk chunk;

  /** Whether this message completes the split response. */
  public final boolean continuedChunkCompleted;

  /** Number of this message in the sequence of the continued chunks of the split response. */
  public final int continuedChunkSequenceNumber;

  public ContinuedQueryResponse(
      @NotNull String queryId,
      @NotNull SerializationChunk chunk,
      boolean continuedChunkCompleted,
      int continuedChunkSequenceNumber) {
    super(queryId);
    Objects.requireNonNull(chunk, "chunk must not be null");
    this.chunk = chunk;
    this.continuedChunkCompleted = continuedChunkCompleted;
    this.continuedChunkSequenceNumber = continuedChunkSequenceNumber;
  }

  @Override
  public String toString() {
    return "ContinuedQueryResponse{"
        + "queryId='"
        + queryId
        + '\''
        + ", continuedChunkSequenceNumber="
        + continuedChunkSequenceNumber
        + ", continuedChunkCompleted="
        + continuedChunkCompleted
        + ", chunk="
        + chunk
        + '}';
  }
}
