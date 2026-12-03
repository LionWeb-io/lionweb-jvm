package io.lionweb.serialization;

import com.google.gson.FormattingStyle;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.lionweb.serialization.data.MetaPointer;
import io.lionweb.serialization.data.SerializedReferenceValue;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;

/** Collection of utility methods to simplify serialization and deserialization to JSON. */
class SerializationUtils {

  private SerializationUtils() {
    // Prevent instantiation
  }

  /**
   * Creates a Gson instance for pretty-printing serialized JSON. By default Gson's standard pretty
   * printing is used ("\n" newlines, {@link IndentationStyle#TwoSpaces}). When {@code
   * osDependentEol} is true, the newline is the local OS line separator from {@link
   * System#lineSeparator()}.
   */
  static Gson createPrettyPrintingGson(boolean osDependentEol, IndentationStyle indentationStyle) {
    return createPrettyPrintingGson(
        osDependentEol ? LineSeparator.SYSTEM : LineSeparator.LF, indentationStyle);
  }

  /**
   * Creates a Gson instance for pretty-printing serialized JSON with the given line separator and
   * indentation. With LF and {@link IndentationStyle#TwoSpaces} Gson's standard pretty printing is
   * used, with no extra work.
   */
  static Gson createPrettyPrintingGson(
      LineSeparator lineSeparator, IndentationStyle indentationStyle) {
    GsonBuilder builder = new GsonBuilder().serializeNulls();
    if (lineSeparator != LineSeparator.LF || indentationStyle != IndentationStyle.TwoSpaces) {
      builder.setFormattingStyle(
          FormattingStyle.PRETTY
              .withNewline(lineSeparator.getSeparator())
              .withIndent(indentationStyle.getIndent()));
    } else {
      builder.setPrettyPrinting();
    }
    return builder.create();
  }

  @Nullable
  static String getAsStringOrNull(JsonElement element) {
    if (element == null || element.isJsonNull()) {
      return null;
    } else {
      return element.getAsString();
    }
  }

  /**
   * Returns the value of a member that must be either a JSON string or null. A missing member is
   * treated as null.
   */
  @Nullable
  static String getStringOrNullProperty(JsonObject jsonObject, String propertyName) {
    return stringOrNull(jsonObject.get(propertyName), propertyName);
  }

  /**
   * Returns the given member value, which must be either a JSON string or null. A missing member
   * (null) is treated as null.
   */
  @Nullable
  static String stringOrNull(@Nullable JsonElement value, String propertyName) {
    if (value == null || value.isJsonNull()) {
      return null;
    }
    if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
      return value.getAsString();
    }
    throw new DeserializationException(
        "Expected " + propertyName + " to be a string or null, but found " + value);
  }

  @Nullable
  static MetaPointer tryToGetMetaPointerProperty(JsonObject jsonObject, String propertyName) {
    return metaPointerOrNull(jsonObject.get(propertyName));
  }

  /** Returns the meta-pointer represented by the given member value, or null if it is not one. */
  @Nullable
  static MetaPointer metaPointerOrNull(@Nullable JsonElement value) {
    if (value == null || !value.isJsonObject()) {
      return null;
    }
    JsonObject valueJO = value.getAsJsonObject();
    return MetaPointer.get(
        getStringOrNullProperty(valueJO, "language"),
        getStringOrNullProperty(valueJO, "version"),
        getStringOrNullProperty(valueJO, "key"));
  }

  @Nullable
  static List<String> tryToGetArrayOfIDs(JsonObject jsonObject, String propertyName) {
    return arrayOfIDsOrNull(jsonObject.get(propertyName));
  }

  /** Returns the IDs in the given member value, or null if it is not an array. */
  @Nullable
  static List<String> arrayOfIDsOrNull(@Nullable JsonElement value) {
    if (value == null || !value.isJsonArray()) {
      return null;
    }
    JsonArray valueJA = value.getAsJsonArray();
    int size = valueJA.size();
    List<String> result = new ArrayList<>(size);
    for (int i = 0; i < size; i++) {
      JsonElement e = valueJA.get(i);
      if (e.isJsonNull()) {
        throw new DeserializationException("Unable to deserialize child identified by Null ID");
      }
      result.add(e.getAsString());
    }
    return result;
  }

  @Nullable
  static List<SerializedReferenceValue.Entry> tryToGetArrayOfReferencesProperty(
      JsonObject jsonObject, String propertyName) {
    return arrayOfReferencesOrNull(jsonObject.get(propertyName));
  }

  /** Returns the reference entries in the given member value, or null if it is not an array. */
  @Nullable
  static List<SerializedReferenceValue.Entry> arrayOfReferencesOrNull(@Nullable JsonElement value) {
    if (value == null || !value.isJsonArray()) {
      return null;
    }
    JsonArray valueJA = value.getAsJsonArray();
    int size = valueJA.size();
    List<SerializedReferenceValue.Entry> result = new ArrayList<>(size);
    for (int i = 0; i < size; i++) {
      JsonObject entryJO = valueJA.get(i).getAsJsonObject();
      result.add(
          new SerializedReferenceValue.Entry(
              getStringOrNullProperty(entryJO, "reference"),
              getStringOrNullProperty(entryJO, "resolveInfo")));
    }
    return result;
  }

  static JsonArray toJsonArray(List<String> stringList) {
    JsonArray jsonArray = new JsonArray();
    stringList.forEach(s -> jsonArray.add(s));
    return jsonArray;
  }

  static JsonArray toJsonArrayOfReferenceValues(List<SerializedReferenceValue.Entry> entries) {
    JsonArray jsonArray = new JsonArray();
    entries.forEach(
        e -> {
          JsonObject entryJson = new JsonObject();
          entryJson.addProperty("resolveInfo", e.getResolveInfo());
          entryJson.addProperty("reference", e.getReference());
          jsonArray.add(entryJson);
        });
    return jsonArray;
  }
}
