package io.lionweb.client.delta.messages;

import io.lionweb.client.delta.CommandSource;
import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * Base class used by most delta events. Events that may be split into several parts extend {@link
 * SplittableDeltaEvent}.
 */
public abstract class BaseDeltaEvent<T extends BaseDeltaEvent<?>> extends DeltaEvent {
  public final int sequenceNumber;
  public final List<CommandSource> originCommands = new LinkedList<>();

  public BaseDeltaEvent(int sequenceNumber) {
    this.sequenceNumber = sequenceNumber;
  }

  @SuppressWarnings("unchecked")
  public @NotNull T addSource(@NotNull CommandSource source) {
    Objects.requireNonNull(source, "source should not be null");
    originCommands.add(source);
    return (T) this;
  }
}
