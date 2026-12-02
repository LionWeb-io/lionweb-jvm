package io.lionweb.client.delta.messages;

/**
 * Base class for the events that the LionWeb Delta protocol (2026.1) allows to be split into
 * several parts: {@code PartitionAdded}, {@code ChildAdded}, {@code ChildReplaced}, {@code
 * AnnotationAdded} and {@code AnnotationReplaced}.
 */
public abstract class SplittableDeltaEvent<T extends BaseDeltaEvent<?>> extends BaseDeltaEvent<T>
    implements SplittableMessage {
  /**
   * Whether more parts of this message follow in {@code Continued*} messages. Only written on the
   * wire when true.
   */
  public boolean split;

  public SplittableDeltaEvent(int sequenceNumber) {
    super(sequenceNumber);
  }

  @Override
  public boolean isSplit() {
    return split;
  }

  public void setSplit(boolean split) {
    this.split = split;
  }
}
