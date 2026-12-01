package io.lionweb.client.api;

import static io.lionweb.client.api.BulkResponseKeys.*;

import com.google.gson.JsonArray;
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
    this(kind, message, data == null || data.isEmpty() ? null : new LinkedHashMap<>(data), true);
  }

  /**
   * Takes ownership of {@code data}, which must not be modified afterwards: no defensive copy is
   * made.
   */
  private ResponseMessage(
      @NotNull String kind,
      @NotNull String message,
      @Nullable Map<String, String> data,
      boolean owned) {
    Objects.requireNonNull(kind, "kind must not be null");
    Objects.requireNonNull(message, "message must not be null");
    this.kind = kind;
    this.message = message;
    this.data = immutable(data);
  }

  private static @NotNull Map<String, String> immutable(@Nullable Map<String, String> data) {
    if (data == null || data.isEmpty()) {
      return Collections.emptyMap();
    }
    if (data.size() == 1) {
      Map.Entry<String, String> entry = data.entrySet().iterator().next();
      return Collections.singletonMap(entry.getKey(), entry.getValue());
    }
    return Collections.unmodifiableMap(data);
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
    JsonElement messages = response.get(MESSAGES);
    if (messages == null || !messages.isJsonArray()) {
      return Collections.emptyList();
    }
    JsonArray messagesArray = messages.getAsJsonArray();
    if (messagesArray.isEmpty()) {
      return Collections.emptyList();
    }
    List<ResponseMessage> result = new ArrayList<>(messagesArray.size());
    for (JsonElement element : messagesArray) {
      if (!element.isJsonObject()) {
        continue;
      }
      JsonObject jsonMessage = element.getAsJsonObject();
      String kind = stringOrNull(jsonMessage.get(MESSAGE_KIND));
      if (kind == null) {
        continue;
      }
      String text = stringOrNull(jsonMessage.get(MESSAGE_TEXT));
      Map<String, String> data = null;
      JsonElement jsonData = jsonMessage.get(MESSAGE_DATA);
      if (jsonData != null && jsonData.isJsonObject() && !jsonData.getAsJsonObject().isEmpty()) {
        JsonObject dataObject = jsonData.getAsJsonObject();
        // Sized so that it never needs to be resized
        data = new LinkedHashMap<>((int) (dataObject.size() / 0.75f) + 1);
        for (Map.Entry<String, JsonElement> entry : dataObject.entrySet()) {
          data.put(entry.getKey(), stringOrNull(entry.getValue()));
        }
      }
      // The map was built here: no need for a defensive copy
      result.add(new ResponseMessage(kind, text == null ? "" : text, data, true));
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
