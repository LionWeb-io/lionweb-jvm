package io.lionweb.client.delta.messages.commands;

import com.google.gson.JsonObject;
import io.lionweb.client.delta.messages.CustomMessage;
import io.lionweb.client.delta.messages.DeltaCommand;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * A custom command. A repository which does not understand it answers with an {@code ErrorEvent}
 * with error code {@code messageKindUnknown}, as the in-memory repository does.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html#cmd-custom">LionWeb
 *     Delta API specification</a>
 */
public final class CustomCommand extends DeltaCommand implements CustomMessage {
  private final @NotNull String messageKind;
  private final @NotNull JsonObject content;

  /**
   * @param messageKind the kind of the command: it must start with {@code Custom_}
   * @param content the members of the command specific to its kind
   */
  public CustomCommand(
      @NotNull String commandId, @NotNull String messageKind, @NotNull JsonObject content) {
    super(commandId);
    this.messageKind = CustomMessage.requireCustomMessageKind(messageKind);
    this.content = Objects.requireNonNull(content, "content must not be null");
  }

  @Override
  public @NotNull String getMessageKind() {
    return messageKind;
  }

  @Override
  public @NotNull JsonObject getContent() {
    return content;
  }

  @Override
  public String toString() {
    return "CustomCommand{"
        + "messageKind='"
        + messageKind
        + '\''
        + ", commandId='"
        + commandId
        + '\''
        + ", content="
        + content
        + '}';
  }
}
