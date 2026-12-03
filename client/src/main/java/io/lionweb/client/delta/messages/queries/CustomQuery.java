package io.lionweb.client.delta.messages.queries;

import com.google.gson.JsonObject;
import io.lionweb.client.delta.messages.CustomMessage;
import io.lionweb.client.delta.messages.DeltaQuery;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;

/**
 * A custom query. A repository which does not understand it answers with an {@link ErrorResponse}
 * with error code {@code messageKindUnknown}, as the in-memory repository does.
 *
 * <p>Custom queries and their responses look the same on the wire: {@code
 * DeltaMessageSerialization} reads both as {@code CustomQuery}, and the client side turns the ones
 * it receives into responses with {@link #toResponse()}.
 *
 * @see <a href="https://lionweb.io/specification/2026.1/delta/delta-api.html#qry-custom">LionWeb
 *     Delta API specification</a>
 */
public final class CustomQuery extends DeltaQuery implements CustomMessage {
  private final @NotNull String messageKind;
  private final @NotNull JsonObject content;

  /**
   * @param messageKind the kind of the query: it must start with {@code Custom_}
   * @param content the members of the query specific to its kind
   */
  public CustomQuery(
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

  /** The response with the same kind, query id, content and additional infos as this message. */
  public @NotNull CustomQueryResponse toResponse() {
    CustomQueryResponse response = new CustomQueryResponse(queryId, messageKind, content);
    response.additionalInfos.addAll(additionalInfos);
    return response;
  }

  @Override
  public String toString() {
    return "CustomQuery{"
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
