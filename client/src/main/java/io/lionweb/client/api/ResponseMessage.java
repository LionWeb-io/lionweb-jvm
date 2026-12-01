package io.lionweb.client.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.*;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A message included in a response of the repository, as described in the <a
 * href="https://lionweb.io/specification/2024.1/bulk/repo-access-api.html#responses">specification</a>.
 *
 * <p>Messages can be returned also by successful requests: for example, a retrieve can report an
 * {@code IdNotFound} message while still returning {@code success: true}.
 */
public final class ResponseMessage {
  private final @NotNull String kind;
  private final @NotNull String message;
  private final @NotNull Map<String, String> data;

  public ResponseMessage(
      @NotNull String kind, @NotNull String message, @Nullable Map<String, String> data) {
    Objects.requireNonNull(kind, "kind must not be null");
    Objects.requireNonNull(message, "message must not be null");
    this.kind = kind;
    this.message = message;
    this.data =
        data == null
            ? Collections.emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(data));
  }

  public ResponseMessage(@NotNull String kind, @NotNull String message) {
    this(kind, message, null);
  }

  /** The kind of message, for example {@code IdNotFound} or {@code RepoVersion}. */
  public @NotNull String getKind() {
    return kind;
  }

  /** The human-readable description of the message. */
  public @NotNull String getMessage() {
    return message;
  }

  /**
   * Additional, machine-readable data associated with the message. Values that are not strings in
   * the response (e.g., numbers) are represented through their JSON representation.
   */
  public @NotNull Map<String, String> getData() {
    return data;
  }

  /**
   * Extract the messages from the JSON body of a response. Bodies which are not JSON objects, or
   * that do not contain a {@code messages} array, produce an empty list.
   */
  public static @NotNull List<ResponseMessage> fromResponseBody(@Nullable String responseBody) {
    if (responseBody == null) {
      return Collections.emptyList();
    }
    try {
      JsonElement parsed = JsonParser.parseString(responseBody);
      if (!parsed.isJsonObject()) {
        return Collections.emptyList();
      }
      return fromResponse(parsed.getAsJsonObject());
    } catch (RuntimeException e) {
      return Collections.emptyList();
    }
  }

  /**
   * Extract the messages from a parsed response. Responses without a {@code messages} array produce
   * an empty list; malformed entries are skipped.
   */
  public static @NotNull List<ResponseMessage> fromResponse(@NotNull JsonObject response) {
    JsonElement messages = response.get("messages");
    if (messages == null || !messages.isJsonArray()) {
      return Collections.emptyList();
    }
    List<ResponseMessage> result = new ArrayList<>();
    for (JsonElement element : messages.getAsJsonArray()) {
      if (!element.isJsonObject()) {
        continue;
      }
      JsonObject jsonMessage = element.getAsJsonObject();
      String kind = stringOrNull(jsonMessage.get("kind"));
      if (kind == null) {
        continue;
      }
      String text = stringOrNull(jsonMessage.get("message"));
      Map<String, String> data = new LinkedHashMap<>();
      JsonElement jsonData = jsonMessage.get("data");
      if (jsonData != null && jsonData.isJsonObject()) {
        for (Map.Entry<String, JsonElement> entry : jsonData.getAsJsonObject().entrySet()) {
          data.put(entry.getKey(), stringOrNull(entry.getValue()));
        }
      }
      result.add(new ResponseMessage(kind, text == null ? "" : text, data));
    }
    return Collections.unmodifiableList(result);
  }

  private static @Nullable String stringOrNull(@Nullable JsonElement element) {
    if (element == null || element.isJsonNull()) {
      return null;
    }
    if (element.isJsonPrimitive()) {
      return element.getAsString();
    }
    return element.toString();
  }

  @Override
  public boolean equals(Object o) {
    if (!(o instanceof ResponseMessage)) return false;
    ResponseMessage that = (ResponseMessage) o;
    return kind.equals(that.kind) && message.equals(that.message) && data.equals(that.data);
  }

  @Override
  public int hashCode() {
    return Objects.hash(kind, message, data);
  }

  @Override
  public String toString() {
    return "ResponseMessage{kind='" + kind + "', message='" + message + "', data=" + data + '}';
  }
}
