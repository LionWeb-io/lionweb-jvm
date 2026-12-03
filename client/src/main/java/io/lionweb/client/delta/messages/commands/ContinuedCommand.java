package io.lionweb.client.delta.messages.commands;

import io.lionweb.client.delta.messages.DeltaCommand;
import io.lionweb.serialization.data.SerializationChunk;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * A continued chunk of a splittable command (AddPartition, AddChild, ReplaceChild, AddAnnotation or
 * ReplaceAnnotation) sent with {@code split} set to true. The split command is identified by {@link
 * #commandId}, which is the id of the split command.
 *
 * <p>The in-memory repository reassembles the split command from its continued chunks, and executes
 * it only once the last chunk ({@link #continuedChunkCompleted} true) has been received. LionWeb
 * JVM never splits the commands it sends.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html#cmd-ContinuedCommand">
 *     LionWeb Delta API specification</a>
 */
public final class ContinuedCommand extends DeltaCommand {
  /** The continued chunk. */
  public final @NotNull SerializationChunk chunk;

  /** Whether this message completes the split command. */
  public final boolean continuedChunkCompleted;

  /** Number of this message in the sequence of the continued chunks of the split command. */
  public final int continuedChunkSequenceNumber;

  public ContinuedCommand(
      @NotNull String commandId,
      @NotNull SerializationChunk chunk,
      boolean continuedChunkCompleted,
      int continuedChunkSequenceNumber) {
    super(commandId);
    Objects.requireNonNull(chunk, "chunk must not be null");
    this.chunk = chunk;
    this.continuedChunkCompleted = continuedChunkCompleted;
    this.continuedChunkSequenceNumber = continuedChunkSequenceNumber;
  }

  @Override
  public String toString() {
    return "ContinuedCommand{"
        + "commandId='"
        + commandId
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
