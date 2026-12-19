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
 * The 2026.1 specification calls it an <a
 * href="https://lionweb.io/specification/2026.1/bulk/repo-access-api.html#parameter-types">additional
 * info</a>, and also lets requests carry them: instances of this class are used for those too.
 *
 * <p>Messages can be returned also by successful requests: for example, a retrieve can report an
 * {@code IdNotFound} message while still returning {@code success: true}.
 */
public final class ResponseMessage {
  private final @NotNull String kind;
  private final @NotNull String message;
  private final @NotNull Map<String, String> data;
  private final boolean distribute;

  public ResponseMessage(
      @NotNull String kind, @NotNull String message, @Nullable Map<String, String> data) {
    this(kind, message, data, false);
  }

  /**
   * @param distribute whether the repository should copy this additional info to all the delta
   *     events resulting from the command. Only meaningful for the additional infos of the requests
   *     of the createPartitions, deletePartitions and store commands (2026.1).
   */
  public ResponseMessage(
      @NotNull String kind,
      @NotNull String message,
      @Nullable Map<String, String> data,
      boolean distribute) {
    this(
        kind,
        message,
        data == null || data.isEmpty() ? null : new LinkedHashMap<>(data),
        distribute,
        true);
  }

  /**
   * Takes ownership of {@code data}, which must not be modified afterwards: no defensive copy is
   * made.
   */
  private ResponseMessage(
      @NotNull String kind,
      @NotNull String message,
      @Nullable Map<String, String> data,
      boolean distribute,
      // Never read, and every caller passes true: it only gives this constructor a signature
      // different from the public (String, String, Map, boolean) one. Alternatives considered:
      // - a different parameter order: works, but two constructors with the same parameters in
      //   another order are easy to mix up;
      // - a static factory: it would still need a constructor that does not copy the map;
      // - always going through the public constructor: one more copy of the map for each message
      //   parsed from a response, which this constructor exists to avoid.
      @SuppressWarnings("UnusedVariable") boolean owned) {
    Objects.requireNonNull(kind, "kind must not be null");
    Objects.requireNonNull(message, "message must not be null");
    this.kind = kind;
    this.message = message;
    this.data = immutable(data);
    this.distribute = distribute;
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
   * The optional {@code distribute} flag of 2026.1 additional infos: false when absent. When true
   * in a request, the repository should copy the additional info to the delta events resulting from
   * the command.
   */
  public boolean isDistribute() {
    return distribute;
  }

  /** The JSON representation of this message, as an additional info of the 2026.1 bulk API. */
  public @NotNull JsonObject toJson() {
    JsonObject json = new JsonObject();
    json.addProperty(MESSAGE_KIND, kind);
    if (distribute) {
      json.addProperty(MESSAGE_DISTRIBUTE, true);
    }
    json.addProperty(MESSAGE_TEXT, message);
    JsonObject jsonData = new JsonObject();
    data.forEach(jsonData::addProperty);
    json.add(MESSAGE_DATA, jsonData);
    return json;
  }

  /**
   * The list of messages of a parsed response: its {@code additionalInfos} member (2026.1) or, when
   * that is absent, its {@code messages} member (2024.1). Null if the response has neither, as an
   * array.
   */
  public static @Nullable JsonArray messagesArray(@NotNull JsonObject response) {
    JsonElement element = response.get(ADDITIONAL_INFOS);
    if (element == null || !element.isJsonArray()) {
      element = response.get(MESSAGES);
      if (element == null || !element.isJsonArray()) {
        return null;
      }
    }
    return element.getAsJsonArray();
  }

  /**
   * Extract the messages from the JSON body of a response. Bodies which are not JSON objects, or
   * that contain neither an {@code additionalInfos} nor a {@code messages} array, produce an empty
   * list.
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
   * Extract the messages from a parsed response. They are read from the {@code additionalInfos}
   * array (2026.1) or, when it is absent, from the {@code messages} array (2024.1). Responses with
   * neither produce an empty list; malformed entries are skipped.
   */
  public static @NotNull List<ResponseMessage> fromResponse(@NotNull JsonObject response) {
    JsonArray messagesArray = messagesArray(response);
    if (messagesArray == null || messagesArray.isEmpty()) {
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
      result.add(
          new ResponseMessage(
              kind,
              text == null ? "" : text,
              data,
              isTrue(jsonMessage.get(MESSAGE_DISTRIBUTE)),
              true));
    }
    return Collections.unmodifiableList(result);
  }

  private static boolean isTrue(@Nullable JsonElement element) {
    return element != null
        && element.isJsonPrimitive()
        && element.getAsJsonPrimitive().isBoolean()
        && element.getAsBoolean();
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
    return distribute == that.distribute
        && kind.equals(that.kind)
        && message.equals(that.message)
        && data.equals(that.data);
  }

  @Override
  public int hashCode() {
    return Objects.hash(kind, message, data, distribute);
  }

  @Override
  public String toString() {
    return "ResponseMessage{kind='"
        + kind
        + "', message='"
        + message
        + "', data="
        + data
        + (distribute ? ", distribute=true" : "")
        + '}';
  }
}
