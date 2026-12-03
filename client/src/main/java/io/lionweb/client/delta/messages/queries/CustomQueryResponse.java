package io.lionweb.client.delta.messages.queries;

import com.google.gson.JsonObject;
import io.lionweb.client.delta.messages.CustomMessage;
import io.lionweb.client.delta.messages.DeltaQueryResponse;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * The response to a {@link CustomQuery}, sent by a repository which understands it.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html#qry-custom">LionWeb
 *     Delta API specification</a>
 */
public final class CustomQueryResponse extends DeltaQueryResponse implements CustomMessage {
  private final @NotNull String messageKind;
  private final @NotNull JsonObject content;

  /**
   * @param messageKind the kind of the response: it must start with {@code Custom_}
   * @param content the members of the response specific to its kind
   */
  public CustomQueryResponse(
      @NotNull String queryId, @NotNull String messageKind, @NotNull JsonObject content) {
    super(queryId);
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
    return "CustomQueryResponse{"
        + "messageKind='"
        + messageKind
        + '\''
        + ", queryId='"
        + queryId
        + '\''
        + ", content="
        + content
        + '}';
  }
}
