package io.lionweb.client.inmemory;

import io.lionweb.client.delta.DeltaChannel;
import io.lionweb.client.delta.SplitMessageAssembly;
import io.lionweb.client.delta.messages.DeltaEvent;
import io.lionweb.client.delta.messages.SplittableDeltaCommand;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The server side of one connection of a client to a repository, through a {@link DeltaChannel}.
 * The participation of the client is bound to the connection: it is set by SignOn and Reconnect,
 * and it is not carried by the messages.
 */
final class DeltaSession {
  final @NotNull String repositoryName;
  final @NotNull DeltaChannel channel;

  /**
   * The participation bound to this connection, or null. It is changed only by {@link
   * ParticipationManager}.
   */
  volatile @Nullable ParticipationManager.Participation participation;

  /**
   * The split command received through this connection and waiting for its continued chunks, or
   * null. It is changed while holding the write lock of the repository.
   */
  volatile @Nullable SplitMessageAssembly<SplittableDeltaCommand> pendingSplitCommand;

  DeltaSession(@NotNull String repositoryName, @NotNull DeltaChannel channel) {
    this.repositoryName = Objects.requireNonNull(repositoryName, "repositoryName must not be null");
    this.channel = Objects.requireNonNull(channel, "channel must not be null");
  }

  /** Sends an event, already numbered for the given participation, through this connection. */
  void deliver(@NotNull String participationId, @NotNull DeltaEvent event) {
    channel.sendEvent(participationId, event);
  }
}
