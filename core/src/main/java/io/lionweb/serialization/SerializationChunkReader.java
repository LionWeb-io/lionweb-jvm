package io.lionweb.serialization;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.MalformedJsonException;
import io.lionweb.serialization.data.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Reads a serialization chunk incrementally from a character stream, without building the JSON tree
 * of the chunk nor, unless {@link #readChunk()} is used, keeping all its nodes in memory.
 *
 * <p>The nodes are returned one at a time, as they are read, through the {@link Iterator} interface
 * or through {@link #stream()}. The reader must be closed when it is not consumed completely: it
 * owns the underlying {@link Reader} (unless it was created with {@link #inside(JsonReader)}).
 *
 * <pre>{@code
 * try (SerializationChunkReader reader = SerializationChunkReader.open(inputStream)) {
 *   while (reader.hasNext()) {
 *     SerializedClassifierInstance node = reader.next();
 *     ...
 *   }
 * }
 * }</pre>
 *
 * <p>The members of the chunk ({@code serializationFormatVersion}, {@code languages} and {@code
 * nodes}) can appear in any order. The members appearing before {@code nodes} are read when the
 * reader is created; the ones appearing after {@code nodes} are read only once all the nodes have
 * been returned: until then {@link #getSerializationFormatVersion()} and {@link #getLanguages()}
 * may not report them. The checks on the presence of the members are performed at the end of the
 * chunk, so a chunk without {@code serializationFormatVersion} is reported only after its nodes.
 *
 * <p>The checks performed are the same ones performed by {@link
 * LowLevelJsonSerialization#deserializeSerializationBlock(com.google.gson.JsonElement)}: members
 * not expected in the chunk or in a language are rejected, while members not expected in a node are
 * ignored. The problems found are reported as {@link DeserializationException}s, while problems
 * reading the underlying stream are reported as {@link UncheckedIOException}s.
 *
 * <p>Instances are not thread-safe.
 */
public final class SerializationChunkReader
    implements Iterator<SerializedClassifierInstance>, Closeable {

  private static final String SERIALIZATION_FORMAT_VERSION = "serializationFormatVersion";
  private static final String LANGUAGES = "languages";
  private static final String NODES = "nodes";
  private static final List<String> TOP_LEVEL_KEYS =
      Arrays.asList(NODES, SERIALIZATION_FORMAT_VERSION, LANGUAGES);
  private static final List<String> LANGUAGE_KEYS = Arrays.asList("key", "version");

  private final JsonReader in;

  /** Whether the reader is responsible for the underlying stream: only then it closes it. */
  private final boolean ownsStream;

  private @Nullable String serializationFormatVersion;
  private boolean serializationFormatVersionRead = false;
  private final List<LanguageVersion> languages = new ArrayList<>();
  private boolean languagesRead = false;
  private boolean nodesRead = false;

  /** True while the reader is positioned inside the nodes array. */
  private boolean inNodes = false;

  /** True once the whole chunk has been read. */
  private boolean completed = false;

  private boolean closed = false;

  private SerializationChunkReader(@Nonnull JsonReader in, boolean ownsStream) {
    this.in = in;
    this.ownsStream = ownsStream;
    try {
      if (in.peek() != JsonToken.BEGIN_OBJECT) {
        throw new IllegalArgumentException(
            "We expected a Json Object, we got instead: " + in.peek() + " at " + in.getPath());
      }
      in.beginObject();
    } catch (IOException e) {
      throw fail(e);
    } catch (RuntimeException e) {
      closeQuietly();
      throw e;
    }
    readMembersUntilNodes();
  }

  /**
   * Reads a chunk from the given reader. The returned instance owns the reader and closes it when
   * closed or when the chunk has been read completely.
   */
  public static @Nonnull SerializationChunkReader open(@Nonnull Reader reader) {
    Objects.requireNonNull(reader, "reader should not be null");
    JsonReader jsonReader = new JsonReader(reader);
    // Accept what JsonParser accepts, so that this reader can replace it
    jsonReader.setStrictness(Strictness.LENIENT);
    return new SerializationChunkReader(jsonReader, true);
  }

  /**
   * Reads a chunk from the given stream, encoded in UTF-8. The returned instance owns the stream
   * and closes it when closed or when the chunk has been read completely.
   */
  public static @Nonnull SerializationChunkReader open(@Nonnull InputStream inputStream) {
    Objects.requireNonNull(inputStream, "inputStream should not be null");
    return open(
        // No BufferedReader: JsonReader buffers already, an extra buffer only adds allocations
        new InputStreamReader(inputStream, StandardCharsets.UTF_8));
  }

  /**
   * Reads a chunk which is part of a larger JSON document (e.g., the response of a repository),
   * from a {@link JsonReader} positioned on the chunk object. Once all the nodes have been
   * returned, the given reader is positioned just after the chunk object, so that the rest of the
   * document can be read. The given reader is not closed by the returned instance.
   */
  public static @Nonnull SerializationChunkReader inside(@Nonnull JsonReader jsonReader) {
    Objects.requireNonNull(jsonReader, "jsonReader should not be null");
    return new SerializationChunkReader(jsonReader, false);
  }

  /**
   * The serialization format version of the chunk, if it has been read already (see the class
   * documentation).
   */
  public @Nullable String getSerializationFormatVersion() {
    return serializationFormatVersion;
  }

  /** The languages declared by the chunk read so far (see the class documentation). */
  public @Nonnull List<LanguageVersion> getLanguages() {
    return Collections.unmodifiableList(languages);
  }

  /** True once the whole chunk has been read. */
  public boolean isCompleted() {
    return completed;
  }

  @Override
  public boolean hasNext() {
    if (!inNodes) {
      return false;
    }
    try {
      if (in.hasNext()) {
        return true;
      }
      in.endArray();
      inNodes = false;
      readMembersUntilNodes();
      return false;
    } catch (IOException e) {
      throw fail(e);
    } catch (RuntimeException e) {
      closeQuietly();
      throw e;
    }
  }

  @Override
  public @Nonnull SerializedClassifierInstance next() {
    if (!hasNext()) {
      throw new NoSuchElementException();
    }
    String path = in.getPath();
    try {
      return readNode();
    } catch (DeserializationException e) {
      closeQuietly();
      throw new DeserializationException("Issue while deserializing node at " + path, e);
    } catch (IOException e) {
      throw fail(e);
    } catch (RuntimeException e) {
      closeQuietly();
      throw new DeserializationException("Issue while deserializing node at " + path, e);
    }
  }

  /**
   * The nodes not read yet, as a sequential stream. Closing the stream closes this reader. The
   * stream must be closed if it is not consumed completely.
   */
  public @Nonnull Stream<SerializedClassifierInstance> stream() {
    return StreamSupport.stream(
            Spliterators.spliteratorUnknownSize(this, Spliterator.ORDERED | Spliterator.NONNULL),
            false)
        .onClose(this::close);
  }

  /**
   * Reads the rest of the chunk and returns it as a {@link SerializationChunk}. The declared
   * languages precede the languages used by the nodes, as in {@link
   * LowLevelJsonSerialization#deserializeSerializationBlock(com.google.gson.JsonElement)},
   * independently from the order in which they appear in the JSON.
   */
  public @Nonnull SerializationChunk readChunk() {
    try {
      List<SerializedClassifierInstance> nodes = new ArrayList<>();
      while (hasNext()) {
        nodes.add(next());
      }
      SerializationChunk chunk = new SerializationChunk(Math.max(16, nodes.size()));
      chunk.setSerializationFormatVersion(serializationFormatVersion);
      for (LanguageVersion language : languages) {
        chunk.addLanguage(language);
      }
      for (int i = 0, size = nodes.size(); i < size; i++) {
        chunk.addClassifierInstance(nodes.get(i));
      }
      return chunk;
    } finally {
      close();
    }
  }

  @Override
  public void close() {
    if (closed) {
      return;
    }
    closed = true;
    inNodes = false;
    if (ownsStream) {
      try {
        in.close();
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }

  //
  // Private methods
  //

  private void closeQuietly() {
    try {
      close();
    } catch (RuntimeException e) {
      // We are already reporting another problem
    }
  }

  private RuntimeException fail(IOException e) {
    closeQuietly();
    if (e instanceof MalformedJsonException || e instanceof EOFException) {
      return new DeserializationException("Malformed JSON: " + e.getMessage(), e);
    }
    return new UncheckedIOException(e);
  }

  /**
   * Reads the members of the chunk until the nodes array (positioning the reader inside it) or the
   * end of the chunk.
   */
  private void readMembersUntilNodes() {
    try {
      while (in.hasNext()) {
        String name = in.nextName();
        switch (name) {
          case SERIALIZATION_FORMAT_VERSION:
            serializationFormatVersion = requireString(SERIALIZATION_FORMAT_VERSION);
            serializationFormatVersionRead = true;
            break;
          case LANGUAGES:
            readLanguages();
            languagesRead = true;
            break;
          case NODES:
            if (in.peek() != JsonToken.BEGIN_ARRAY) {
              throw new IllegalArgumentException(
                  "We expected a Json Array, we got instead: " + in.peek() + " at " + in.getPath());
            }
            in.beginArray();
            nodesRead = true;
            inNodes = true;
            return;
          default:
            throw new DeserializationException(
                "Extra keys found: [" + name + "]. Expected keys: " + TOP_LEVEL_KEYS);
        }
      }
      in.endObject();
      completed = true;
      if (!serializationFormatVersionRead) {
        throw new IllegalArgumentException("serializationFormatVersion not specified");
      }
      if (!languagesRead) {
        throw new IllegalArgumentException("languages not specified");
      }
      if (!nodesRead) {
        throw new IllegalArgumentException("nodes not specified");
      }
      if (ownsStream) {
        if (in.peek() != JsonToken.END_DOCUMENT) {
          throw new DeserializationException("Unexpected content after the chunk");
        }
        close();
      }
    } catch (IOException e) {
      throw fail(e);
    } catch (RuntimeException e) {
      closeQuietly();
      throw e;
    }
  }

  private void readLanguages() throws IOException {
    if (in.peek() != JsonToken.BEGIN_ARRAY) {
      throw new IllegalArgumentException(
          "We expected a Json Array, we got instead: " + in.peek() + " at " + in.getPath());
    }
    in.beginArray();
    while (in.hasNext()) {
      String path = in.getPath();
      try {
        languages.add(readLanguage());
      } catch (DeserializationException | IllegalArgumentException | IllegalStateException e) {
        throw new DeserializationException("Issue while deserializing language at " + path, e);
      }
    }
    in.endArray();
  }

  private LanguageVersion readLanguage() throws IOException {
    if (in.peek() != JsonToken.BEGIN_OBJECT) {
      throw new IllegalArgumentException("Language should be an object. Found: " + in.peek());
    }
    in.beginObject();
    String key = null;
    String version = null;
    boolean keyRead = false;
    boolean versionRead = false;
    while (in.hasNext()) {
      String name = in.nextName();
      switch (name) {
        case "key":
          key = requireString("key");
          keyRead = true;
          break;
        case "version":
          version = requireString("version");
          versionRead = true;
          break;
        default:
          throw new DeserializationException(
              "Extra keys found: [" + name + "]. Expected keys: " + LANGUAGE_KEYS);
      }
    }
    in.endObject();
    if (!keyRead || !versionRead) {
      throw new IllegalArgumentException("Language should have keys key and version");
    }
    return LanguageVersion.of(key, version);
  }

  private String requireString(String desc) throws IOException {
    if (in.peek() != JsonToken.STRING) {
      throw new DeserializationException(desc + " should be present and be a string value");
    }
    return in.nextString();
  }

  private SerializedClassifierInstance readNode() throws IOException {
    if (in.peek() != JsonToken.BEGIN_OBJECT) {
      throw new IllegalArgumentException("Malformed JSON. Object expected but found " + in.peek());
    }
    in.beginObject();
    SerializedClassifierInstance node = new SerializedClassifierInstance();
    boolean propertiesRead = false;
    boolean containmentsRead = false;
    boolean referencesRead = false;
    while (in.hasNext()) {
      String name = in.nextName();
      switch (name) {
        case "id":
          node.setID(stringOrNull("id"));
          break;
        case "classifier":
          node.setClassifier(metaPointerOrNull());
          break;
        case "parent":
          node.setParentNodeID(stringOrNull("parent"));
          break;
        case "properties":
          readProperties(node);
          propertiesRead = true;
          break;
        case "containments":
        case "children":
          readContainments(node);
          containmentsRead = true;
          break;
        case "references":
          readReferences(node);
          referencesRead = true;
          break;
        case "annotations":
          readAnnotations(node);
          break;
        default:
          in.skipValue();
      }
    }
    in.endObject();
    if (!propertiesRead) {
      throw new DeserializationException("Node is missing properties entry");
    }
    if (!containmentsRead) {
      throw new DeserializationException("Node is missing containments entry");
    }
    if (!referencesRead) {
      throw new DeserializationException("Node is missing references entry");
    }
    return node;
  }

  private void readProperties(SerializedClassifierInstance node) throws IOException {
    in.beginArray();
    while (in.hasNext()) {
      in.beginObject();
      MetaPointer property = null;
      String value = null;
      while (in.hasNext()) {
        String name = in.nextName();
        switch (name) {
          case "property":
            property = metaPointerOrNull();
            break;
          case "value":
            value = stringOrNull("value");
            break;
          default:
            in.skipValue();
        }
      }
      in.endObject();
      node.unsafeAppendPropertyValue(SerializedPropertyValue.get(property, value));
    }
    in.endArray();
  }

  private void readContainments(SerializedClassifierInstance node) throws IOException {
    in.beginArray();
    while (in.hasNext()) {
      in.beginObject();
      MetaPointer containment = null;
      List<String> children = null;
      while (in.hasNext()) {
        String name = in.nextName();
        switch (name) {
          case "containment":
            containment = metaPointerOrNull();
            break;
          case "children":
            children = idsOrNull();
            break;
          default:
            in.skipValue();
        }
      }
      in.endObject();
      node.unsafeAppendContainmentValue(new SerializedContainmentValue(containment, children));
    }
    in.endArray();
  }

  private void readReferences(SerializedClassifierInstance node) throws IOException {
    in.beginArray();
    while (in.hasNext()) {
      in.beginObject();
      MetaPointer reference = null;
      List<SerializedReferenceValue.Entry> targets = null;
      while (in.hasNext()) {
        String name = in.nextName();
        switch (name) {
          case "reference":
            reference = metaPointerOrNull();
            break;
          case "targets":
            targets = referenceEntriesOrNull();
            break;
          default:
            in.skipValue();
        }
      }
      in.endObject();
      node.unsafeAppendReferenceValue(new SerializedReferenceValue(reference, targets));
    }
    in.endArray();
  }

  private void readAnnotations(SerializedClassifierInstance node) throws IOException {
    in.beginArray();
    if (!in.hasNext()) {
      in.endArray();
      return;
    }
    List<String> annotationIDs = new ArrayList<>(2);
    while (in.hasNext()) {
      if (in.peek() != JsonToken.STRING) {
        throw new DeserializationException("Annotation IDs should be strings");
      }
      annotationIDs.add(in.nextString());
    }
    in.endArray();
    node.setAnnotations(annotationIDs);
  }

  /** A string or null. A missing member is not considered here: it is null by default. */
  private @Nullable String stringOrNull(String desc) throws IOException {
    JsonToken token = in.peek();
    if (token == JsonToken.STRING) {
      return in.nextString();
    }
    if (token == JsonToken.NULL) {
      in.nextNull();
      return null;
    }
    throw new DeserializationException(
        "Expected " + desc + " to be a string or null, but found " + token + " at " + in.getPath());
  }

  /** The meta-pointer at the current position, or null if the value is not an object. */
  private @Nullable MetaPointer metaPointerOrNull() throws IOException {
    if (in.peek() != JsonToken.BEGIN_OBJECT) {
      in.skipValue();
      return null;
    }
    in.beginObject();
    String language = null;
    String version = null;
    String key = null;
    while (in.hasNext()) {
      String name = in.nextName();
      switch (name) {
        case "language":
          language = stringOrNull("language");
          break;
        case "version":
          version = stringOrNull("version");
          break;
        case "key":
          key = stringOrNull("key");
          break;
        default:
          in.skipValue();
      }
    }
    in.endObject();
    return MetaPointer.get(language, version, key);
  }

  /** The IDs at the current position, or null if the value is not an array. */
  private @Nullable List<String> idsOrNull() throws IOException {
    if (in.peek() != JsonToken.BEGIN_ARRAY) {
      in.skipValue();
      return null;
    }
    in.beginArray();
    List<String> ids = new ArrayList<>(4);
    while (in.hasNext()) {
      JsonToken token = in.peek();
      if (token == JsonToken.NULL) {
        throw new DeserializationException("Unable to deserialize child identified by Null ID");
      }
      // nextString accepts also numbers, as JsonElement.getAsString does
      ids.add(in.nextString());
    }
    in.endArray();
    return ids;
  }

  /** The reference entries at the current position, or null if the value is not an array. */
  private @Nullable List<SerializedReferenceValue.Entry> referenceEntriesOrNull()
      throws IOException {
    if (in.peek() != JsonToken.BEGIN_ARRAY) {
      in.skipValue();
      return null;
    }
    in.beginArray();
    List<SerializedReferenceValue.Entry> entries = new ArrayList<>(2);
    while (in.hasNext()) {
      in.beginObject();
      String reference = null;
      String resolveInfo = null;
      while (in.hasNext()) {
        String name = in.nextName();
        switch (name) {
          case "reference":
            reference = stringOrNull("reference");
            break;
          case "resolveInfo":
            resolveInfo = stringOrNull("resolveInfo");
            break;
          default:
            in.skipValue();
        }
      }
      in.endObject();
      entries.add(new SerializedReferenceValue.Entry(reference, resolveInfo));
    }
    in.endArray();
    return entries;
  }
}
