package io.lionweb.client.delta;

import io.lionweb.client.delta.messages.DeltaQueryResponse;
import io.lionweb.client.delta.messages.SplittableMessage;
import io.lionweb.client.delta.messages.events.StandardErrorCode;
import io.lionweb.client.delta.messages.queries.ContinuedQueryResponse;
import io.lionweb.client.delta.messages.queries.ErrorResponse;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reassembles the split query responses received through a channel, so that the channel hands over
 * to the caller of {@link DeltaChannel#sendQuery} only complete responses.
 *
 * <p>A response with {@code split} set to true is kept until its last {@link
 * ContinuedQueryResponse} is received; the complete response, with {@code split} set to false, is
 * then returned. A {@code ContinuedQueryResponse} which cannot be added to its response is turned
 * into an {@link ErrorResponse} for the query, with the error code defined by the specification
 * (e.g. {@code noActiveSplitMessage}), and the response being reassembled is discarded.
 *
 * <p>Instances are thread-safe. Responses which are not split are returned as they are, without any
 * synchronization.
 */
public final class SplitQueryResponses {
  private final Map<String, SplitMessageAssembly<?>> pending = new HashMap<>();
  private volatile boolean anyPending = false;

  /**
   * Receives a response from the channel.
   *
   * @return the response to hand over (the response itself, a reassembled response, or an {@link
   *     ErrorResponse}), or null if the response is not complete yet
   */
  public @Nullable DeltaQueryResponse receive(@NotNull DeltaQueryResponse response) {
    Objects.requireNonNull(response, "response must not be null");
    boolean split =
        response instanceof SplittableMessage && ((SplittableMessage) response).isSplit();
    if (!split && !(response instanceof ContinuedQueryResponse) && !anyPending) {
      return response;
    }
    synchronized (pending) {
      try {
        return receiveLocked(response, split);
      } finally {
        anyPending = !pending.isEmpty();
      }
    }
  }

  private @Nullable DeltaQueryResponse receiveLocked(
      @NotNull DeltaQueryResponse response, boolean split) {
    String queryId = response.queryId;
    if (split) {
      pending.put(queryId, new SplitMessageAssembly<>((SplittableMessage) response));
      return null;
    }
    if (!(response instanceof ContinuedQueryResponse)) {
      // Any other response completes the query: a split response of it, if any, is dropped
      pending.remove(queryId);
      return response;
    }
    ContinuedQueryResponse continued = (ContinuedQueryResponse) response;
    SplitMessageAssembly<?> assembly = pending.get(queryId);
    if (assembly == null) {
      return error(
          queryId,
          StandardErrorCode.NO_ACTIVE_SPLIT_MESSAGE,
          "ContinuedQueryResponse received for query " + queryId + ", which has no split response");
    }
    StandardErrorCode errorCode =
        assembly.add(
            continued.continuedChunkSequenceNumber,
            continued.chunk,
            continued.continuedChunkCompleted);
    if (errorCode != null) {
      pending.remove(queryId);
      return error(
          queryId,
          errorCode,
          "Invalid ContinuedQueryResponse number "
              + continued.continuedChunkSequenceNumber
              + " for query "
              + queryId);
    }
    if (!assembly.isCompleted()) {
      return null;
    }
    pending.remove(queryId);
    return (DeltaQueryResponse) assembly.getCompletedMessage();
  }

  /** Forgets all the responses being reassembled, e.g. because the connection has been closed. */
  public void clear() {
    synchronized (pending) {
      pending.clear();
      anyPending = false;
    }
  }

  private static @NotNull ErrorResponse error(
      @NotNull String queryId, @NotNull StandardErrorCode errorCode, @NotNull String message) {
    return new ErrorResponse(queryId, errorCode, message);
  }
}
