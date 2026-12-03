package io.lionweb.client.delta;

/**
 * Receives notifications from a {@link DeltaClient} about anomalies in the sequence numbers of the
 * events it receives.
 *
 * <p>The repository numbers the events sent to each participation consecutively, starting at 1. The
 * {@link DeltaClient} applies the events in order of sequence number: an event received ahead of
 * time (i.e., while some event preceding it has not yet been received) is kept in a buffer until
 * the events preceding it arrive. If they do not arrive before the buffer reaches the maximum size
 * configured through {@link DeltaClient#setMaxBufferedEvents(int)}, or if {@link
 * DeltaClient#skipMissingEvents()} is invoked, the missing events are considered lost and the
 * buffered events are applied.
 *
 * <p>All methods have an empty default implementation, and are invoked on the thread delivering the
 * events to the client. Exceptions thrown by the methods are propagated to the caller of {@link
 * DeltaClient#receiveEvent}.
 */
public interface DeltaEventSequenceListener {

  /**
   * An event has been received ahead of time: it has been buffered, waiting for the events
   * preceding it. This method is invoked for every event received ahead of time.
   *
   * @param expectedSequenceNumber the sequence number of the next event to be applied
   * @param receivedSequenceNumber the sequence number of the event received
   */
  default void outOfOrderEventReceived(long expectedSequenceNumber, long receivedSequenceNumber) {}

  /**
   * The client gave up waiting for some events, which have been considered lost: the events
   * following them have been, or are about to be, applied. The local model may now be out of sync
   * with the repository: a typical reaction is to reload the affected partitions.
   *
   * @param firstMissingSequenceNumber the sequence number of the first missing event
   * @param lastMissingSequenceNumber the sequence number of the last missing event
   */
  default void eventsMissed(long firstMissingSequenceNumber, long lastMissingSequenceNumber) {}

  /**
   * An event with a sequence number which has already been processed (or is already buffered) has
   * been received: it has been ignored.
   *
   * @param sequenceNumber the sequence number of the ignored event
   */
  default void duplicateEventIgnored(long sequenceNumber) {}

  /**
   * A split event (an event with {@code split} set to true) could not be reassembled from its
   * {@code ContinuedEvent}s: for example a {@code ContinuedEvent} was received while no split event
   * was waiting for it, or another event was received before the split event was completed. Unless
   * the error code is {@code duplicateContinuedChunk}, the split event, if any, has been discarded
   * without being applied: the local model may now be out of sync with the repository.
   *
   * @param sequenceNumber the sequence number of the event which could not be processed
   * @param errorCode the code of the error, among the ones the LionWeb delta protocol defines for
   *     continued chunks
   * @param message a description of the error
   */
  default void splitEventNotReassembled(
      long sequenceNumber,
      @org.jetbrains.annotations.NotNull String errorCode,
      @org.jetbrains.annotations.NotNull String message) {}
}
