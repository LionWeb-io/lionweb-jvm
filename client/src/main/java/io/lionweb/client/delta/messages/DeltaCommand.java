package io.lionweb.client.delta.messages;

import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * Abstract base for commands sent by a client to request model changes via the LionWeb Delta
 * protocol. A DeltaCommand is uniquely identified by a {@code commandId}.
 *
 * <p>Commands that may be split into several parts extend {@link SplittableDeltaCommand}.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html">LionWeb Delta API
 *     specification</a>
 */
public abstract class DeltaCommand {
  public final @NotNull String commandId;

  /**
   * Represents additional information associated with a protocol message in the Delta framework.
   */
  public final List<AdditionalInfo> additionalInfos = new LinkedList<>();

  public DeltaCommand(@NotNull String commandId) {
    Objects.requireNonNull(commandId, "commandId should not be null");
    this.commandId = commandId;
  }

  @Override
  public boolean equals(Object o) {
    if (o == null || getClass() != o.getClass()) return false;
    DeltaCommand that = (DeltaCommand) o;
    return Objects.equals(commandId, that.commandId);
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(commandId);
  }
}
