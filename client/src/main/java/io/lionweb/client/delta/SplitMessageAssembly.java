package io.lionweb.client.delta;

import io.lionweb.client.delta.messages.SplittableDeltaCommand;
import io.lionweb.client.delta.messages.SplittableDeltaEvent;
import io.lionweb.client.delta.messages.SplittableMessage;
import io.lionweb.client.delta.messages.commands.annotations.AddAnnotation;
import io.lionweb.client.delta.messages.commands.annotations.ReplaceAnnotation;
import io.lionweb.client.delta.messages.commands.children.AddChild;
import io.lionweb.client.delta.messages.commands.children.ReplaceChild;
import io.lionweb.client.delta.messages.commands.partitions.AddPartition;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.events.annotations.AnnotationAdded;
import io.lionweb.client.delta.messages.events.annotations.AnnotationReplaced;
import io.lionweb.client.delta.messages.events.children.ChildAdded;
import io.lionweb.client.delta.messages.events.children.ChildReplaced;
import io.lionweb.client.delta.messages.events.partitions.PartitionAdded;
import io.lionweb.client.delta.messages.queries.ListAndSubscribePartitionsResponse;
import io.lionweb.client.delta.messages.queries.ListPartitionsResponse;
import io.lionweb.client.delta.messages.queries.subscriptions.SubscribeToPartitionContentsResponse;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reassembles a split message (a {@link SplittableMessage} with {@code split} set to true) from the
 * continued chunks following it ({@code ContinuedCommand}, {@code ContinuedEvent} or {@code
 * ContinuedQueryResponse}).
 *
 * <p>The nodes of each continued chunk are appended to the chunk of the split message, which is
 * changed in place. The continued chunks must be numbered consecutively; the first one can have
 * number 0 or 1 (the specification says the numbers start at 1, but its JSON schema allows 0, and
 * its scenario of a split response starts at 0).
 *
 * <p>LionWeb JVM never splits the messages it sends: this class is used to receive split messages
 * sent by other implementations.
 *
 * @param <T> the type of the split message
 */
public final class SplitMessageAssembly<T extends SplittableMessage> {
  private final @NotNull T message;
  private final @NotNull SerializationChunk chunk;
  private int lastChunkSequenceNumber = -1;
  private boolean completed = false;

  /**
   * @param message the split message: its {@code split} member must be true
   * @throws IllegalArgumentException if the message is not split
   */
  public SplitMessageAssembly(@NotNull T message) {
    Objects.requireNonNull(message, "message must not be null");
    if (!message.isSplit()) {
      throw new IllegalArgumentException("The message is not split: " + message);
    }
    this.message = message;
    this.chunk = chunkOf(message);
  }

  /** The split message, as received. */
  public @NotNull T getMessage() {
    return message;
  }

  /** Whether the last continued chunk has been added. */
  public boolean isCompleted() {
    return completed;
  }

  /**
   * Adds a continued chunk.
   *
   * @return null if the chunk has been added, otherwise the code of the error which prevents adding
   *     it: {@code duplicateContinuedChunk} if a chunk with the same or a following number has
   *     already been added, {@code invalidSplittableMessageInContinuedChunk} if some chunk is
   *     missing before this one, and {@code noActiveSplitMessage} if the message is already
   *     complete. Nothing is changed when an error is returned.
   */
  public @Nullable StandardErrorCode add(
      int continuedChunkSequenceNumber,
      @NotNull SerializationChunk continuedChunk,
      boolean continuedChunkCompleted) {
    Objects.requireNonNull(continuedChunk, "continuedChunk must not be null");
    if (completed) {
      return StandardErrorCode.NO_ACTIVE_SPLIT_MESSAGE;
    }
    if (lastChunkSequenceNumber < 0) {
      if (continuedChunkSequenceNumber != 0 && continuedChunkSequenceNumber != 1) {
        return StandardErrorCode.INVALID_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK;
      }
    } else if (continuedChunkSequenceNumber <= lastChunkSequenceNumber) {
      return StandardErrorCode.DUPLICATE_CONTINUED_CHUNK;
    } else if (continuedChunkSequenceNumber != lastChunkSequenceNumber + 1) {
      return StandardErrorCode.INVALID_SPLITTABLE_MESSAGE_IN_CONTINUED_CHUNK;
    }
    List<SerializedClassifierInstance> nodes = continuedChunk.getClassifierInstances();
    for (int i = 0, n = nodes.size(); i < n; i++) {
      chunk.addClassifierInstance(nodes.get(i));
    }
    lastChunkSequenceNumber = continuedChunkSequenceNumber;
    completed = continuedChunkCompleted;
    return null;
  }

  /**
   * The reassembled message, with {@code split} set to false. Commands and events are changed in
   * place and returned; for query responses, whose {@code split} member cannot be changed, a new
   * response with the same query id, chunk and additional infos is returned.
   *
   * @throws IllegalStateException if the last continued chunk has not been added yet
   */
  @SuppressWarnings("unchecked")
  public @NotNull T getCompletedMessage() {
    if (!completed) {
      throw new IllegalStateException("The split message is not complete yet");
    }
    if (message instanceof SplittableDeltaCommand) {
      ((SplittableDeltaCommand) message).setSplit(false);
      return message;
    }
    if (message instanceof SplittableDeltaEvent) {
      ((SplittableDeltaEvent<?>) message).setSplit(false);
      return message;
    }
    if (message instanceof ListPartitionsResponse) {
      ((ListPartitionsResponse) message).split = false;
      return message;
    }
    if (message instanceof ListAndSubscribePartitionsResponse) {
      ListAndSubscribePartitionsResponse response = (ListAndSubscribePartitionsResponse) message;
      ListAndSubscribePartitionsResponse result =
          new ListAndSubscribePartitionsResponse(response.queryId, chunk, false);
      result.additionalInfos.addAll(response.additionalInfos);
      return (T) result;
    }
    if (message instanceof SubscribeToPartitionContentsResponse) {
      SubscribeToPartitionContentsResponse response =
          (SubscribeToPartitionContentsResponse) message;
      SubscribeToPartitionContentsResponse result =
          new SubscribeToPartitionContentsResponse(response.queryId, chunk, false);
      result.additionalInfos.addAll(response.additionalInfos);
      return (T) result;
    }
    throw new IllegalStateException("Unsupported split message: " + message);
  }

  /**
   * The chunk of a splittable message: the one continued by the continued chunks.
   *
   * @throws IllegalArgumentException if the message is not one of the splittable messages of the
   *     LionWeb delta protocol
   */
  public static @NotNull SerializationChunk chunkOf(@NotNull SplittableMessage message) {
    if (message instanceof AddPartition) return ((AddPartition) message).newPartition;
    if (message instanceof AddChild) return ((AddChild) message).newChild;
    if (message instanceof ReplaceChild) return ((ReplaceChild) message).newChild;
    if (message instanceof AddAnnotation) return ((AddAnnotation) message).newAnnotation;
    if (message instanceof ReplaceAnnotation) return ((ReplaceAnnotation) message).newAnnotation;
    if (message instanceof PartitionAdded) return ((PartitionAdded) message).newPartition;
    if (message instanceof ChildAdded) return ((ChildAdded) message).newChild;
    if (message instanceof ChildReplaced) return ((ChildReplaced) message).newChild;
    if (message instanceof AnnotationAdded) return ((AnnotationAdded) message).newAnnotation;
    if (message instanceof AnnotationReplaced) return ((AnnotationReplaced) message).newAnnotation;
    if (message instanceof ListPartitionsResponse)
      return ((ListPartitionsResponse) message).partitions;
    if (message instanceof ListAndSubscribePartitionsResponse)
      return ((ListAndSubscribePartitionsResponse) message).partitions;
    if (message instanceof SubscribeToPartitionContentsResponse)
      return ((SubscribeToPartitionContentsResponse) message).contents;
    throw new IllegalArgumentException("Unsupported splittable message: " + message);
  }
}
