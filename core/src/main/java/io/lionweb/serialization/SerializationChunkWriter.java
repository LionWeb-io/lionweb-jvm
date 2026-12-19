package io.lionweb.serialization;

import com.google.gson.stream.JsonWriter;
import io.lionweb.serialization.data.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Writes a serialization chunk incrementally to a character stream, one node at a time, without
 * building the JSON tree of the chunk nor keeping its nodes in memory.
 *
 * <p>Since the languages used by the nodes are known only once all the nodes have been written, the
 * {@code languages} member is written after the {@code nodes} member. The order of the members of a
 * JSON object is not significant, and {@link SerializationChunkReader} accepts any order. The
 * languages written are the ones explicitly added through {@link #addLanguage(LanguageVersion)},
 * followed by the ones used by the nodes written, as for {@link
 * SerializationChunk#addClassifierInstance(SerializedClassifierInstance)}.
 *
 * <pre>{@code
 * try (SerializationChunkWriter writer = SerializationChunkWriter.open(outputStream, "2023.1")) {
 *   nodes.forEach(writer::writeNode);
 *   writer.finish();
 * }
 * }</pre>
 *
 * <p>The chunk is completed only by {@link #finish()}: closing the writer without finishing it
 * (e.g., because producing the nodes failed) leaves the output incomplete, so that it cannot be
 * mistaken for a valid chunk. Instances are not thread-safe.
 */
public final class SerializationChunkWriter implements Closeable, Flushable {
  private final JsonWriter out;

  /** The stream JsonWriter writes to: closed directly when the chunk is incomplete. */
  private final Writer writer;

  private final List<LanguageVersion> languages = new ArrayList<>();

  /** Languages are interned, so identity can be used. */
  private final Set<LanguageVersion> languagesSet =
      Collections.newSetFromMap(new IdentityHashMap<>());

  /** The language of the last meta-pointer considered, to skip most lookups in languagesSet. */
  private @Nullable LanguageVersion lastLanguage;

  private boolean finished = false;

  private SerializationChunkWriter(
      @Nonnull Writer writer, @Nullable String serializationFormatVersion) {
    this.writer = writer;
    this.out = new JsonWriter(writer);
    out.setSerializeNulls(true);
    try {
      out.beginObject();
      out.name("serializationFormatVersion").value(serializationFormatVersion);
      out.name("nodes").beginArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Writes a chunk to the given writer. Closing the returned instance closes the writer. */
  public static @Nonnull SerializationChunkWriter open(
      @Nonnull Writer writer, @Nullable String serializationFormatVersion) {
    Objects.requireNonNull(writer, "writer should not be null");
    return new SerializationChunkWriter(writer, serializationFormatVersion);
  }

  /**
   * Writes a chunk to the given stream, encoded in UTF-8. Closing the returned instance closes the
   * stream.
   */
  public static @Nonnull SerializationChunkWriter open(
      @Nonnull OutputStream outputStream, @Nullable String serializationFormatVersion) {
    Objects.requireNonNull(outputStream, "outputStream should not be null");
    return open(
        // JsonWriter emits many tiny writes, so a buffer is needed; 1K chars is as fast as larger
        // ones and keeps the allocations low for small chunks
        new BufferedWriter(new OutputStreamWriter(outputStream, StandardCharsets.UTF_8), 1024),
        serializationFormatVersion);
  }

  /** Declares a language, even if no node written uses it. */
  public @Nonnull SerializationChunkWriter addLanguage(@Nonnull LanguageVersion language) {
    Objects.requireNonNull(language, "language should not be null");
    if (languagesSet.add(language)) {
      languages.add(language);
    }
    return this;
  }

  /** Writes a node. */
  public @Nonnull SerializationChunkWriter writeNode(@Nonnull SerializedClassifierInstance node) {
    Objects.requireNonNull(node, "node should not be null");
    if (finished) {
      throw new IllegalStateException("The chunk has been completed already");
    }
    try {
      JsonWriter out = this.out;
      out.beginObject();
      out.name("id").value(node.getID());
      out.name("classifier");
      writeMetaPointer(node.getClassifier());

      out.name("properties").beginArray();
      List<SerializedPropertyValue> properties = node.getProperties();
      for (int i = 0, size = properties.size(); i < size; i++) {
        SerializedPropertyValue property = properties.get(i);
        out.beginObject();
        out.name("property");
        writeMetaPointer(property.getMetaPointer());
        out.name("value").value(property.getValue());
        out.endObject();
      }
      out.endArray();

      out.name("containments").beginArray();
      List<SerializedContainmentValue> containments = node.getContainments();
      for (int i = 0, size = containments.size(); i < size; i++) {
        SerializedContainmentValue containment = containments.get(i);
        out.beginObject();
        out.name("containment");
        writeMetaPointer(containment.getMetaPointer());
        out.name("children").beginArray();
        List<String> children = containment.getChildrenIds();
        for (int j = 0, n = children.size(); j < n; j++) {
          out.value(children.get(j));
        }
        out.endArray();
        out.endObject();
      }
      out.endArray();

      out.name("references").beginArray();
      List<SerializedReferenceValue> references = node.getReferences();
      for (int i = 0, size = references.size(); i < size; i++) {
        SerializedReferenceValue reference = references.get(i);
        out.beginObject();
        out.name("reference");
        writeMetaPointer(reference.getMetaPointer());
        out.name("targets").beginArray();
        List<SerializedReferenceValue.Entry> targets = reference.getValue();
        for (int j = 0, n = targets.size(); j < n; j++) {
          SerializedReferenceValue.Entry target = targets.get(j);
          out.beginObject();
          out.name("resolveInfo").value(target.getResolveInfo());
          out.name("reference").value(target.getReference());
          out.endObject();
        }
        out.endArray();
        out.endObject();
      }
      out.endArray();

      out.name("annotations").beginArray();
      List<String> annotations = node.getAnnotations();
      for (int i = 0, size = annotations.size(); i < size; i++) {
        out.value(annotations.get(i));
      }
      out.endArray();

      out.name("parent").value(node.getParentNodeID());
      out.endObject();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return this;
  }

  /** Writes all the given nodes. */
  public @Nonnull SerializationChunkWriter writeNodes(
      @Nonnull Iterable<SerializedClassifierInstance> nodes) {
    for (SerializedClassifierInstance node : nodes) {
      writeNode(node);
    }
    return this;
  }

  /**
   * Completes the chunk, writing the languages, without closing the underlying stream. Further
   * nodes cannot be written afterwards. Invoking it more than once has no effect.
   */
  public void finish() {
    if (finished) {
      return;
    }
    finished = true;
    try {
      out.endArray();
      out.name("languages").beginArray();
      for (LanguageVersion language : languages) {
        out.beginObject();
        out.name("key").value(language.getKey());
        out.name("version").value(language.getVersion());
        out.endObject();
      }
      out.endArray();
      out.endObject();
      out.flush();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public void flush() {
    try {
      out.flush();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Closes the underlying stream. It does not complete the chunk: {@link #finish()} must be invoked
   * before, otherwise the output is left incomplete.
   */
  @Override
  public void close() {
    try {
      if (finished) {
        out.close();
      } else {
        // JsonWriter refuses to close an incomplete document
        writer.close();
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private void writeMetaPointer(@Nullable MetaPointer metaPointer) throws IOException {
    if (metaPointer == null) {
      out.nullValue();
      return;
    }
    out.beginObject();
    out.name("language").value(metaPointer.getLanguage());
    out.name("version").value(metaPointer.getVersion());
    out.name("key").value(metaPointer.getKey());
    out.endObject();
    considerLanguage(metaPointer);
  }

  // Identity is only a fast path: the set of languages compares by value
  @SuppressWarnings("ReferenceEquality")
  private void considerLanguage(MetaPointer metaPointer) {
    if (metaPointer.getLanguage() == null || metaPointer.getVersion() == null) {
      return;
    }
    LanguageVersion language = LanguageVersion.fromMetaPointer(metaPointer);
    if (language != lastLanguage) {
      lastLanguage = language;
      if (languagesSet.add(language)) {
        languages.add(language);
      }
    }
  }
}
