package io.lionweb.client.delta.messages;

import org.jetbrains.annotations.NotNull;

/**
 * Base class for the commands that the LionWeb Delta protocol (2026.1) allows to be split into
 * several parts: {@code AddPartition}, {@code AddChild}, {@code ReplaceChild}, {@code
 * AddAnnotation} and {@code ReplaceAnnotation}.
 */
public abstract class SplittableDeltaCommand extends DeltaCommand implements SplittableMessage {
  /**
   * Whether more parts of this message follow in {@code Continued*} messages. Only written on the
   * wire when true.
   */
  public boolean split;

  public SplittableDeltaCommand(@NotNull String commandId) {
    super(commandId);
  }

  @Override
  public boolean isSplit() {
    return split;
  }

  public void setSplit(boolean split) {
    this.split = split;
  }
}
