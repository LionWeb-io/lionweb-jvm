package io.lionweb.client.delta.messages.events;

import com.google.gson.JsonObject;
import io.lionweb.client.delta.messages.BaseDeltaEvent;
import io.lionweb.client.delta.messages.CustomMessage;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * A custom event. A client which does not understand it should ignore it: {@code DeltaClient} only
 * takes its sequence number into account, and hands it over to {@code onCustomEvent}.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html#evnt-custom">LionWeb
 *     Delta API specification</a>
 */
public final class CustomEvent extends BaseDeltaEvent<CustomEvent> implements CustomMessage {
  private final @NotNull String messageKind;
  private final @NotNull JsonObject content;

  /**
   * @param messageKind the kind of the event: it must start with {@code Custom_}
   * @param content the members of the event specific to its kind
   */
  public CustomEvent(int sequenceNumber, @NotNull String messageKind, @NotNull JsonObject content) {
    super(sequenceNumber);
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
    return "CustomEvent{"
        + "messageKind='"
        + messageKind
        + '\''
        + ", sequenceNumber="
        + sequenceNumber
        + ", content="
        + content
        + '}';
  }
}
