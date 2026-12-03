package io.lionweb.client.delta;

import io.lionweb.client.delta.messages.DeltaCommand;
import org.jetbrains.annotations.NotNull;

/**
 * Handles incoming {@link io.lionweb.client.delta.messages.DeltaCommand} messages from a
 * participation.
 */
public interface DeltaCommandReceiver {

  /**
   * Handles a command sent by the given participation.
   *
   * <p>Repositories bind the participation to the connection (the channel) on which the client
   * signed on or reconnected: implementations can use the given id only to check that the client
   * agrees on which participation is bound to the connection.
   */
  void receiveCommand(@NotNull String participationId, @NotNull DeltaCommand command);

  /**
   * Handles a command sent by the participation bound to the connection the command was received
   * from. This is what a channel receiving commands as specified by the delta protocol, which do
   * not carry the participation id, uses.
   */
  default void receiveCommand(@NotNull DeltaCommand command) {
    throw new UnsupportedOperationException(
        "This receiver does not support commands without participation id");
  }
}
