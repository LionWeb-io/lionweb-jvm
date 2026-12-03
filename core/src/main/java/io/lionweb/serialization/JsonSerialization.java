package io.lionweb.serialization;

import static io.lionweb.serialization.SerializationProvider.getStandardJsonSerialization;

import com.google.gson.JsonElement;
import io.lionweb.LionWebVersion;
import io.lionweb.language.*;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.Node;
import io.lionweb.serialization.data.*;
import io.lionweb.utils.NetworkUtils;
import java.io.*;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;
import javax.annotation.Nonnull;

/**
 * This class is responsible for deserializing models.
 *
 * <p>The deserialization of each node _requires_ the deserializer to be able to resolve the Concept
 * used. If this requirement is not satisfied the deserialization will fail. The actual class
 * implementing Node being instantiated will depend on the configuration. Specific classes for
 * specific Concepts can be registered, and the usage of DynamicNode for all others can be enabled.
 *
 * <p>Note that by default JsonSerialization will require specific Node subclasses to be specified.
 * For example, it will need to know that the concept with id 'foo-library' can be deserialized to
 * instances of the class Library. If you want serialization to instantiate DynamicNodes for
 * concepts for which you do not have a corresponding Node subclass, then you need to enable that
 * behavior explicitly by calling getNodeInstantiator().enableDynamicNodes().
 */
public class JsonSerialization extends AbstractSerialization {

  /** Saves the language to the file, with LF line separators and two-space indentation. */
  public static void saveLanguageToFile(Language language, File file, Charset charset)
      throws IOException {
    saveLanguageToFile(language, file, charset, JsonFormatting.DEFAULT);
  }

  /** Saves the language to the file as UTF-8, with LF line separators and two-space indentation. */
  public static void saveLanguageToFile(Language language, File file) throws IOException {
    saveLanguageToFile(language, file, StandardCharsets.UTF_8);
  }

  /** Saves the language to the file as UTF-8, using the given formatting. */
  public static void saveLanguageToFile(Language language, File file, JsonFormatting formatting)
      throws IOException {
    saveLanguageToFile(language, file, StandardCharsets.UTF_8, formatting);
  }

  /** Saves the language to the file using the given charset and formatting. */
  public static void saveLanguageToFile(
      Language language, File file, Charset charset, JsonFormatting formatting) throws IOException {
    Objects.requireNonNull(formatting, "formatting should not be null");
    JsonSerialization jsonSerialization =
        getStandardJsonSerialization(language.getLionWebVersion());
    jsonSerialization.setFormatting(formatting);
    String content = jsonSerialization.serializeTreesToJsonString(language);
    File parent = file.getAbsoluteFile().getParentFile();
    if (parent != null) {
      parent.mkdirs();
    }
    try (BufferedWriter writer =
        new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), charset))) {
      writer.write(content);
    }
  }

  /**
   * Load a single Language from a file. If the file contains more than one language an exception is
   * thrown.
   */
  public Language loadLanguage(File file) throws IOException {
    FileInputStream fileInputStream = new FileInputStream(file);
    Language language = loadLanguage(fileInputStream);
    fileInputStream.close();
    return language;
  }

  /**
   * Load a single Language from an InputStream. If the InputStream contains more than one language
   * an exception is thrown.
   */
  public Language loadLanguage(InputStream inputStream) {
    List<Node> lNodes = deserializeToNodes(inputStream);
    List<Language> languages =
        lNodes.stream()
            .filter(n -> n instanceof Language)
            .map(n -> (Language) n)
            .collect(Collectors.toList());
    if (languages.size() != 1) {
      throw new IllegalStateException();
    }
    return languages.get(0);
  }

  /**
   * Load a single Language from a string. If the file contains more than one language an exception
   * is thrown.
   */
  public Language loadLanguage(String json) {
    InputStream inputStream = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
    return loadLanguage(inputStream);
  }

  /**
   * We want to protect this from access, as the default constructor would not add the lioncore and
   * lioncore builtins support which most users may expect.
   */
  JsonSerialization() {
    // prevent public access
    super();
  }

  /**
   * We want to protect this from access, as the default constructor would not add the lioncore and
   * lioncore builtins support which most users may expect.
   */
  JsonSerialization(@Nonnull LionWebVersion lionWebVersion) {
    // prevent public access
    super(lionWebVersion);
  }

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

  //
  // Serialization
  //

  public String serializeToJsonString(SerializationChunk serializationChunk) {
    LowLevelJsonSerialization lowLevelJsonSerialization = new LowLevelJsonSerialization();
    lowLevelJsonSerialization.setFormatting(formatting);
    return lowLevelJsonSerialization.serializeToJsonString(serializationChunk);
  }

  public JsonElement serializeTreeToJsonElement(ClassifierInstance<?> classifierInstance) {
    if (classifierInstance.isProxy()) {
      throw new IllegalArgumentException("Proxy nodes cannot be serialized");
    }
    List<ClassifierInstance<?>> classifierInstances = new ArrayList<>();
    ClassifierInstance.collectSelfAndDescendants(classifierInstance, true, classifierInstances);

    return serializeNodesToJsonElement(
        classifierInstances.stream().filter(n -> !n.isProxy()).collect(Collectors.toList()));
  }

  public JsonElement serializeTreesToJsonElement(ClassifierInstance<?>... roots) {
    Set<String> nodesIDs = new HashSet<>();
    List<ClassifierInstance<?>> allNodes = new ArrayList<>();
    for (ClassifierInstance<?> root : roots) {
      List<ClassifierInstance<?>> classifierInstances = new ArrayList<>();
      ClassifierInstance.collectSelfAndDescendants(root, true, classifierInstances);
      classifierInstances.forEach(
          n -> {
            // We support serialization of incorrect nodes, so we allow nodes without ID to be
            // serialized
            if (n.getID() != null) {
              if (!nodesIDs.contains(n.getID())) {
                allNodes.add(n);
                nodesIDs.add(n.getID());
              }
            } else {
              allNodes.add(n);
            }
          });
    }
    return serializeNodesToJsonElement(
        allNodes.stream().filter(n -> !n.isProxy()).collect(Collectors.toList()));
  }

  public JsonElement serializeNodesToJsonElement(List<ClassifierInstance<?>> classifierInstances) {
    if (classifierInstances.stream().anyMatch(n -> n.isProxy())) {
      throw new IllegalArgumentException("Proxy nodes cannot be serialized");
    }
    SerializationChunk serializationChunk = serializeNodesToSerializationChunk(classifierInstances);
    return new LowLevelJsonSerialization().serializeToJsonElement(serializationChunk);
  }

  public JsonElement serializeNodesToJsonElement(ClassifierInstance<?>... classifierInstances) {
    return serializeNodesToJsonElement(Arrays.asList(classifierInstances));
  }

  public String serializeTreeToJsonString(ClassifierInstance<?> classifierInstance) {
    return jsonElementToString(serializeTreeToJsonElement(classifierInstance));
  }

  public String serializeTreesToJsonString(ClassifierInstance<?>... classifierInstances) {
    return jsonElementToString(serializeTreesToJsonElement(classifierInstances));
  }

  public String serializeNodesToJsonString(List<ClassifierInstance<?>> classifierInstances) {
    return jsonElementToString(serializeNodesToJsonElement(classifierInstances));
  }

  public String serializeNodesToJsonString(ClassifierInstance<?>... classifierInstances) {
    return jsonElementToString(serializeNodesToJsonElement(classifierInstances));
  }

  //
  // Serialization - Private
  //

  private String jsonElementToString(JsonElement element) {
    return SerializationUtils.createPrettyPrintingGson(
            formatting.getLineSeparator(), formatting.getIndentationStyle())
        .toJson(element);
  }

  //
  // Deserialization
  //

  public List<Node> deserializeToNodes(File file) throws FileNotFoundException {
    try (InputStream inputStream = new FileInputStream(file)) {
      return deserializeToNodes(inputStream);
    } catch (FileNotFoundException e) {
      throw e;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public List<Node> deserializeToNodes(JsonElement jsonElement) {
    return deserializeToClassifierInstances(jsonElement).stream()
        .filter(ci -> ci instanceof Node)
        .map(ci -> (Node) ci)
        .collect(Collectors.toList());
  }

  public List<ClassifierInstance<?>> deserializeToClassifierInstances(JsonElement jsonElement) {
    return deserializeToClassifierInstances(
        new LowLevelJsonSerialization().deserializeSerializationBlock(jsonElement));
  }

  private List<ClassifierInstance<?>> deserializeToClassifierInstances(
      SerializationChunk serializationBlock) {
    validateSerializationBlock(serializationBlock);
    return deserializeSerializationChunk(serializationBlock);
  }

  /**
   * Reads the chunk directly from the text, without building the JSON tree first, which is faster
   * and allocates less memory.
   */
  private List<Node> deserializeToNodes(Reader reader) {
    return deserializeToClassifierInstances(
            new LowLevelJsonSerialization().deserializeSerializationBlock(reader))
        .stream()
        .filter(ci -> ci instanceof Node)
        .map(ci -> (Node) ci)
        .collect(Collectors.toList());
  }

  public List<Node> deserializeToNodes(URL url) throws IOException {
    String content = NetworkUtils.getStringFromUrl(url);
    return deserializeToNodes(content);
  }

  public List<Node> deserializeToNodes(String json) {
    return deserializeToNodes(new StringReader(json));
  }

  /** The stream is not closed. */
  public List<Node> deserializeToNodes(InputStream inputStream, Charset charset) {
    // No BufferedReader: JsonReader buffers already, an extra buffer only adds allocations
    Reader reader = new InputStreamReader(inputStream, charset);
    return deserializeToNodes(
        new FilterReader(reader) {
          @Override
          public void close() {
            // The stream belongs to the caller
          }
        });
  }

  public List<Node> deserializeToNodes(InputStream inputStream) {
    return deserializeToNodes(inputStream, StandardCharsets.UTF_8);
  }
}
