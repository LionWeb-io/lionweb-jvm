package io.lionweb.serialization;

import com.google.common.base.Charsets;
import com.google.gson.*;
import io.lionweb.LionWebVersion;
import io.lionweb.serialization.data.*;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import javax.annotation.Nullable;

/**
 * This class is responsible for handling serialization and deserialization from JSON and the
 * low-level representation of models composed by SerializationBlock and the related classes.
 */
public class LowLevelJsonSerialization {

  /** The formatting of serialized JSON strings. {@link JsonFormatting#DEFAULT} by default. */
  private JsonFormatting formatting = JsonFormatting.DEFAULT;

  /**
   * Whether serialized JSON strings use the line separator of the local OS.
   *
   * @see #getLineSeparator()
   */
  public boolean isOsDependentEol() {
    return formatting.getLineSeparator() == LineSeparator.SYSTEM;
  }

  /**
   * Sets whether serialized JSON strings use the line separator of the local OS (true) or "\n"
   * (false, the default).
   *
   * @deprecated use {@link #setLineSeparator(LineSeparator)}, which also supports CRLF on every OS
   */
  @Deprecated
  public void setOsDependentEol(boolean osDependentEol) {
    setLineSeparator(osDependentEol ? LineSeparator.SYSTEM : LineSeparator.LF);
  }

  /** The line separator used in serialized JSON strings. {@link LineSeparator#LF} by default. */
  public LineSeparator getLineSeparator() {
    return formatting.getLineSeparator();
  }

  /** Sets the line separator used in serialized JSON strings. */
  public void setLineSeparator(LineSeparator lineSeparator) {
    formatting =
        formatting.withLineSeparator(
            Objects.requireNonNull(lineSeparator, "lineSeparator should not be null"));
  }

  public IndentationStyle getIndentationStyle() {
    return formatting.getIndentationStyle();
  }

  /**
   * Sets the indentation used in serialized JSON strings. {@link IndentationStyle#TwoSpaces} (the
   * default) matches Gson's default pretty printing.
   */
  public void setIndentationStyle(IndentationStyle indentationStyle) {
    formatting =
        formatting.withIndentationStyle(
            Objects.requireNonNull(indentationStyle, "indentationStyle should not be null"));
  }

  /** The line separator and indentation used in serialized JSON strings. */
  public JsonFormatting getFormatting() {
    return formatting;
  }

  /** Sets line separator and indentation used in serialized JSON strings at once. */
  public void setFormatting(JsonFormatting formatting) {
    this.formatting = Objects.requireNonNull(formatting, "formatting should not be null");
  }

  /**
   * This will return a lower-level representation of the information stored in JSON. It is intended
   * to load broken models.
   *
   * <p>Possible usages: repair a broken model, extract a language from the model ("model
   * archeology"), etc.
   *
   * <p>This method follows a "best-effort" approach, try to limit exception thrown and return data
   * whenever is possible, in the measure that it is possible.
   */
  public SerializationChunk deserializeSerializationBlock(JsonElement jsonElement) {
    SerializationChunk serializationChunk = new SerializationChunk();
    if (jsonElement.isJsonObject()) {
      JsonObject topLevel = jsonElement.getAsJsonObject();
      checkNoExtraKeys(topLevel, List.of("nodes", "serializationFormatVersion", "languages"));
      readSerializationFormatVersion(serializationChunk, topLevel);
      readLanguages(serializationChunk, topLevel);
      deserializeClassifierInstances(serializationChunk, topLevel);
      return serializationChunk;
    } else {
      throw new IllegalArgumentException(
          "We expected a Json Object, we got instead: " + jsonElement);
    }
  }

  /**
   * This will return a lower-level representation of the information stored in JSON. It is intended
   * to load broken models.
   *
   * <p>Possible usages: repair a broken model, extract a language from the model ("model
   * archeology"), etc.
   *
   * <p>This method follows a "best-effort" approach, try to limit exception thrown and return data
   * whenever is possible, in the measure that it is possible.
   */
  public SerializationChunk deserializeSerializationBlock(String json) {
    // Reading the chunk directly, without building the JSON tree first, is faster and allocates
    // about half the memory
    return deserializeSerializationBlock(new StringReader(json));
  }

  /**
   * This will return a lower-level representation of the information stored in JSON. It is intended
   * to load broken models.
   *
   * <p>Possible usages: repair a broken model, extract a language from the model ("model
   * archeology"), etc.
   *
   * <p>This method follows a "best-effort" approach, try to limit exception thrown and return data
   * whenever is possible, in the measure that it is possible.
   */
  public SerializationChunk deserializeSerializationBlock(File file, Charset charset)
      throws FileNotFoundException {
    return deserializeSerializationBlock(
        // No BufferedReader: JsonReader buffers already, an extra buffer only adds allocations
        new InputStreamReader(new FileInputStream(file), charset));
  }

  /**
   * Reads a chunk from the given reader, without building the JSON tree of the whole chunk. The
   * reader is closed once the chunk has been read. To process the nodes one at a time, without
   * keeping them all in memory, use {@link SerializationChunkReader} instead.
   *
   * <p>The members of the chunk can appear in any order.
   */
  public SerializationChunk deserializeSerializationBlock(Reader reader) {
    return SerializationChunkReader.open(reader).readChunk();
  }

  /**
   * Reads a chunk, encoded in UTF-8, from the given stream, without building the JSON tree of the
   * whole chunk. The stream is closed once the chunk has been read. To process the nodes one at a
   * time, without keeping them all in memory, use {@link SerializationChunkReader} instead.
   *
   * <p>The members of the chunk can appear in any order.
   */
  public SerializationChunk deserializeSerializationBlock(InputStream inputStream) {
    return SerializationChunkReader.open(inputStream).readChunk();
  }

  public SerializationChunk deserializeSerializationBlock(File file) throws FileNotFoundException {
    return deserializeSerializationBlock(file, Charsets.UTF_8);
  }

  public JsonElement serializeToJsonElement(SerializationChunk serializationChunk) {
    JsonObject topLevel = new JsonObject();
    topLevel.addProperty(
        "serializationFormatVersion", serializationChunk.getSerializationFormatVersion());

    JsonArray languages = new JsonArray();
    serializationChunk.getLanguages().forEach(m -> languages.add(serializeToJsonElement(m)));
    topLevel.add("languages", languages);

    JsonArray nodes = new JsonArray();
    for (SerializedClassifierInstance node : serializationChunk.getClassifierInstances()) {
      JsonObject nodeJson = new JsonObject();
      nodeJson.addProperty("id", node.getID());

      nodeJson.add("classifier", serializeToJsonElement(node.getClassifier()));

      JsonArray properties = new JsonArray();
      for (SerializedPropertyValue propertyValue : node.getProperties()) {
        JsonObject property = new JsonObject();
        property.add("property", serializeToJsonElement(propertyValue.getMetaPointer()));
        property.addProperty("value", propertyValue.getValue());
        properties.add(property);
      }
      nodeJson.add("properties", properties);

      JsonArray containments = new JsonArray();
      for (SerializedContainmentValue childrenValue : node.getContainments()) {
        JsonObject children = new JsonObject();
        children.add("containment", serializeToJsonElement(childrenValue.getMetaPointer()));
        children.add("children", SerializationUtils.toJsonArray(childrenValue.getChildrenIds()));
        containments.add(children);
      }
      nodeJson.add("containments", containments);

      JsonArray references = new JsonArray();
      for (SerializedReferenceValue referenceValue : node.getReferences()) {
        JsonObject reference = new JsonObject();
        reference.add("reference", serializeToJsonElement(referenceValue.getMetaPointer()));
        reference.add(
            "targets", SerializationUtils.toJsonArrayOfReferenceValues(referenceValue.getValue()));
        references.add(reference);
      }
      nodeJson.add("references", references);

      JsonArray annotations = new JsonArray();
      for (String annotationID : node.getAnnotations()) {
        annotations.add(annotationID);
      }
      nodeJson.add("annotations", annotations);

      nodeJson.addProperty("parent", node.getParentNodeID());

      nodes.add(nodeJson);
    }
    topLevel.add("nodes", nodes);

    return topLevel;
  }

  public String serializeToJsonString(SerializationChunk serializationChunk) {
    return SerializationUtils.createPrettyPrintingGson(
            formatting.getLineSeparator(), formatting.getIndentationStyle())
        .toJson(serializeToJsonElement(serializationChunk));
  }

  /** Create a SerializationChunk containing the given nodes. */
  public static SerializationChunk groupNodesIntoSerializationBlock(
      Collection<SerializedClassifierInstance> serializedClassifierInstances,
      LionWebVersion lionWebVersion) {
    SerializationChunk serializationChunk = new SerializationChunk();
    serializationChunk.setSerializationFormatVersion(lionWebVersion.getVersionString());
    for (SerializedClassifierInstance serializedClassifierInstance :
        serializedClassifierInstances) {
      serializationChunk.addClassifierInstance(serializedClassifierInstance);
    }
    serializationChunk.populateUsedLanguages();
    return serializationChunk;
  }

  //
  // Private methods
  //

  private void readSerializationFormatVersion(
      SerializationChunk serializationChunk, JsonObject topLevel) {
    if (!topLevel.has("serializationFormatVersion")) {
      throw new IllegalArgumentException("serializationFormatVersion not specified");
    }
    JsonElement serializationFormatVersion = topLevel.get("serializationFormatVersion");
    requireIsString(serializationFormatVersion, "serializationFormatVersion");
    String serializationFormatVersionValue = serializationFormatVersion.getAsString();
    serializationChunk.setSerializationFormatVersion(serializationFormatVersionValue);
  }

  private void readLanguages(SerializationChunk serializationChunk, JsonObject topLevel) {
    if (!topLevel.has("languages")) {
      throw new IllegalArgumentException("languages not specified");
    }
    if (topLevel.get("languages").isJsonArray()) {
      topLevel.get("languages").getAsJsonArray().asList().stream()
          .forEach(
              element -> {
                try {
                  LanguageVersion languageKeyVersion;
                  if (element.isJsonObject()) {
                    JsonObject jsonObject = element.getAsJsonObject();
                    checkNoExtraKeys(jsonObject, List.of("key", "version"));
                    if (!jsonObject.has("key") || !jsonObject.has("version")) {
                      throw new IllegalArgumentException(
                          "Language should have keys key and version. Found: " + element);
                    }
                    requireIsString(jsonObject.get("key"), "key");
                    requireIsString(jsonObject.get("version"), "version");
                    languageKeyVersion =
                        LanguageVersion.of(
                            jsonObject.get("key").getAsString(),
                            jsonObject.get("version").getAsString());
                  } else {
                    throw new IllegalArgumentException(
                        "Language should be an object. Found: " + element);
                  }
                  serializationChunk.addLanguage(languageKeyVersion);
                } catch (Exception e) {
                  throw new DeserializationException("Issue while deserializing " + element, e);
                }
              });
    } else {
      throw new IllegalArgumentException(
          "We expected a Json Array, we got instead: " + topLevel.get("languages"));
    }
  }

  private void deserializeClassifierInstances(
      SerializationChunk serializationChunk, JsonObject topLevel) {
    if (!topLevel.has("nodes")) {
      throw new IllegalArgumentException("nodes not specified");
    }
    JsonElement nodes = topLevel.get("nodes");
    if (nodes.isJsonArray()) {
      JsonArray nodesJA = nodes.getAsJsonArray();
      for (int i = 0, size = nodesJA.size(); i < size; i++) {
        JsonElement element = nodesJA.get(i);
        try {
          SerializedClassifierInstance instance = deserializeClassifierInstance(element);
          serializationChunk.addClassifierInstance(instance);
        } catch (DeserializationException e) {
          throw new DeserializationException("Issue while deserializing classifier instances", e);
        } catch (Exception e) {
          throw new DeserializationException("Issue while deserializing " + element, e);
        }
      }
    } else {
      throw new IllegalArgumentException(
          "We expected a Json Array, we got instead: " + topLevel.get("nodes"));
    }
  }

  private JsonElement serializeToJsonElement(MetaPointer metapointer) {
    JsonObject jsonObject = new JsonObject();
    jsonObject.addProperty("language", metapointer.getLanguage());
    jsonObject.addProperty("version", metapointer.getVersion());
    jsonObject.addProperty("key", metapointer.getKey());
    return jsonObject;
  }

  private JsonElement serializeToJsonElement(LanguageVersion languageKeyVersion) {
    JsonObject jsonObject = new JsonObject();
    jsonObject.addProperty("key", languageKeyVersion.getKey());
    jsonObject.addProperty("version", languageKeyVersion.getVersion());
    return jsonObject;
  }

  @Nullable
  private SerializedClassifierInstance deserializeClassifierInstance(JsonElement jsonElement) {
    if (!jsonElement.isJsonObject()) {
      throw new IllegalArgumentException(
          "Malformed JSON. Object expected but found " + jsonElement);
    }
    try {
      JsonObject jsonObject = jsonElement.getAsJsonObject();

      SerializedClassifierInstance serializedClassifierInstance =
          new SerializedClassifierInstance();
      serializedClassifierInstance.setClassifier(
          SerializationUtils.metaPointerOrNull(jsonObject.get("classifier")));
      serializedClassifierInstance.setParentNodeID(
          SerializationUtils.stringOrNull(jsonObject.get("parent"), "parent"));
      serializedClassifierInstance.setID(
          SerializationUtils.stringOrNull(jsonObject.get("id"), "id"));

      // Plain indexed loops and a single lookup per member: this is the hot path of deserialization
      JsonArray properties = jsonObject.get("properties").getAsJsonArray();
      for (int i = 0, size = properties.size(); i < size; i++) {
        JsonObject propertyJO = properties.get(i).getAsJsonObject();
        serializedClassifierInstance.unsafeAppendPropertyValue(
            SerializedPropertyValue.get(
                SerializationUtils.metaPointerOrNull(propertyJO.get("property")),
                SerializationUtils.stringOrNull(propertyJO.get("value"), "value")));
      }

      JsonElement containmentsJE = jsonObject.get("children");
      if (containmentsJE == null) {
        containmentsJE = jsonObject.get("containments");
      }
      if (containmentsJE == null) {
        throw new UnsupportedOperationException(
            "Node is missing containments entry: " + jsonObject);
      }
      JsonArray containments = containmentsJE.getAsJsonArray();
      for (int i = 0, size = containments.size(); i < size; i++) {
        JsonObject containmentJO = containments.get(i).getAsJsonObject();
        serializedClassifierInstance.unsafeAppendContainmentValue(
            new SerializedContainmentValue(
                SerializationUtils.metaPointerOrNull(containmentJO.get("containment")),
                SerializationUtils.arrayOfIDsOrNull(containmentJO.get("children"))));
      }

      JsonArray references = jsonObject.get("references").getAsJsonArray();
      for (int i = 0, size = references.size(); i < size; i++) {
        JsonObject referenceJO = references.get(i).getAsJsonObject();
        serializedClassifierInstance.unsafeAppendReferenceValue(
            new SerializedReferenceValue(
                SerializationUtils.metaPointerOrNull(referenceJO.get("reference")),
                SerializationUtils.arrayOfReferencesOrNull(referenceJO.get("targets"))));
      }

      JsonElement annotationsJE = jsonObject.get("annotations");
      if (annotationsJE != null) {
        JsonArray annotations = annotationsJE.getAsJsonArray();
        int size = annotations.size();
        List<String> annotationIDs = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
          annotationIDs.add(annotations.get(i).getAsJsonPrimitive().getAsString());
        }
        serializedClassifierInstance.setAnnotations(annotationIDs);
      }

      return serializedClassifierInstance;
    } catch (DeserializationException e) {
      throw new DeserializationException("Issue occurred while deserializing " + jsonElement, e);
    }
  }

  private void checkNoExtraKeys(JsonObject jsonObject, Collection<String> expectedKeys) {
    Collection<String> extraKeys = new HashSet<>(jsonObject.keySet());
    extraKeys.removeAll(expectedKeys);
    if (!extraKeys.isEmpty()) {
      throw new DeserializationException(
          "Extra keys found: " + extraKeys + ". Expected keys: " + expectedKeys);
    }
  }

  private void requireIsString(JsonElement jsonElement, String desc) {
    if (jsonElement == null
        || !jsonElement.isJsonPrimitive()
        || !jsonElement.getAsJsonPrimitive().isString()) {
      throw new DeserializationException(desc + " should be present and be a string value");
    }
  }
}
