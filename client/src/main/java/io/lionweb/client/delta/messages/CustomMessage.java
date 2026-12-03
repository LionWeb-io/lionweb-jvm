package io.lionweb.client.delta.messages;

import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNull;

/**
 * A custom delta message: a message matching the general structure of the delta messages, whose
 * kind starts with {@code Custom_}. Its members other than the ones required for its category
 * ({@code queryId}, {@code commandId}, {@code sequenceNumber}, {@code originCommands} and {@code
 * additionalInfos}) are kept, as they are, in {@link #getContent()}.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html#customMessages">
 *     LionWeb Delta API specification</a>
 */
public interface CustomMessage {

  /** The prefix all the kinds of custom messages start with. */
  String PREFIX = "Custom_";

  /** The kind of the message, e.g. {@code Custom_myQuery}. */
  @NotNull
  String getMessageKind();

  /** The members of the message specific to its kind. */
  @NotNull
  JsonObject getContent();

  /** Whether the given message kind is a valid kind for a custom message. */
  static boolean isCustomMessageKind(@NotNull String messageKind) {
    if (!messageKind.startsWith(PREFIX) || messageKind.length() < PREFIX.length() + 1) {
      return false;
    }
    for (int i = PREFIX.length(); i < messageKind.length(); i++) {
      char c = messageKind.charAt(i);
      if (!(c >= 'a' && c <= 'z')
          && !(c >= 'A' && c <= 'Z')
          && !(c >= '0' && c <= '9')
          && c != '_'
          && c != '-') {
        return false;
      }
    }
    return true;
  }

  /**
   * Checks that the given message kind is a valid kind for a custom message.
   *
   * @throws IllegalArgumentException if it is not
   */
  static @NotNull String requireCustomMessageKind(@NotNull String messageKind) {
    if (messageKind == null || !isCustomMessageKind(messageKind)) {
      throw new IllegalArgumentException(
          "The kind of a custom message must start with "
              + PREFIX
              + " and be followed by letters, digits, '_' or '-': "
              + messageKind);
    }
    return messageKind;
  }
}
