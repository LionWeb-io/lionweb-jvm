package io.lionweb.gradleplugin;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.LionWebVersion;
import io.lionweb.gradleplugin.generators.LanguageJavaCodeGenerator;
import io.lionweb.gradleplugin.generators.NodeClassesJavaCodeGenerator;
import io.lionweb.language.*;
import io.lionweb.language.Enumeration;
import io.lionweb.language.assigners.CommonIDAssigners;
import io.lionweb.language.assigners.CommonKeyAssigners;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.Node;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.model.impl.EnumerationValueImpl;
import io.lionweb.serialization.AbstractSerialization;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.SerializationProvider;
import io.lionweb.serialization.SerializedJsonComparisonUtils;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Tests the generation of the {@code <Language>Serialization} registration class. */
public class SerializationRegistrationGenerationTest extends AbstractGeneratorTest {

  private static final String PACK = "test.gen";
  private static final LionWebVersion LW_VERSION = LionWebVersion.v2023_1;

  private Language language;
  private Concept item;
  private Concept book;
  private Concept library;
  private Enumeration genre;

  private void buildLibraryLanguage() {
    language = new Language(LW_VERSION, "my.Library");
    language.setVersion("1");

    genre = new Enumeration(LW_VERSION, "Genre");
    // The names of the generated enum constants (fiction, nonFiction) differ from the literal
    // names: the generated serializers must map them to the literal keys anyway
    genre.addLiteral(new EnumerationLiteral(LW_VERSION, "Fiction"));
    genre.addLiteral(new EnumerationLiteral(LW_VERSION, "NonFiction"));
    language.addElement(genre);

    item = new Concept(LW_VERSION, "Item");
    item.setAbstract(true);
    item.addProperty("title", LionCoreBuiltins.getString(LW_VERSION), Multiplicity.REQUIRED);
    language.addElement(item);

    book = new Concept(LW_VERSION, "Book");
    book.setExtendedConcept(item);
    book.addProperty("pages", LionCoreBuiltins.getInteger(LW_VERSION), Multiplicity.REQUIRED);
    book.addProperty("genre", genre, Multiplicity.OPTIONAL);
    language.addElement(book);

    library = new Concept(LW_VERSION, "Library");
    library.setPartition(true);
    library.addContainment("books", book, Multiplicity.ZERO_OR_MORE);
    language.addElement(library);

    CommonIDAssigners.qualifiedIDAssigner.assignIDs(language);
    CommonKeyAssigners.qualifiedKeyAssigner.assignKeys(language);
  }

  private File generate() throws IOException {
    buildLibraryLanguage();
    File dir = Files.createTempDirectory("gen-serialization").toFile();
    new LanguageJavaCodeGenerator(dir).generate(language, PACK);
    new NodeClassesJavaCodeGenerator(dir).generate(language, PACK);
    return dir;
  }

  private String readGenerated(File dir, String className) throws IOException {
    File file = new File(dir, PACK.replace('.', '/') + "/" + className + ".java");
    assertTrue(file.exists(), "Expected generated file: " + file.getPath());
    return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
  }

  @Test
  public void registrationClassIsGenerated() throws IOException {
    File dir = generate();
    String src = readGenerated(dir, "LibrarySerialization");

    assertTrue(src.contains("public final class LibrarySerialization"));
    assertTrue(src.contains("public static void register(@NotNull AbstractSerialization"));
    assertTrue(src.contains("serialization.registerLanguage(LibraryLanguage.getInstance())"));
    assertTrue(src.contains("\"" + book.getID() + "\""), "Book must be registered");
    assertTrue(src.contains("new Book(serializedInstance.getID())"));
    assertTrue(src.contains("\"" + library.getID() + "\""), "Library must be registered");
    assertFalse(src.contains("\"" + item.getID() + "\""), "Abstract Item must not be registered");
    assertTrue(src.contains("registerSerializer("), "Genre serializer must be registered");
    assertTrue(src.contains("registerDeserializer("), "Genre deserializer must be registered");
    for (EnumerationLiteral literal : genre.getLiterals()) {
      assertTrue(src.contains("\"" + literal.getKey() + "\""), "Missing key " + literal.getKey());
    }
  }

  @Test
  public void generatedCodeCompiles() throws IOException {
    assertTrue(compileAllJavaFiles(generate()));
  }

  @Test
  public void deserializationUsesGeneratedClassesThroughGeneratedRegistration() throws Exception {
    File dir = generate();
    assertTrue(compileAllJavaFiles(dir));

    // Build a model with dynamic nodes and serialize it
    DynamicNode lib = new DynamicNode("lib-1", library);
    DynamicNode b1 = new DynamicNode("book-1", book);
    b1.setPropertyValue(item.getPropertyByName("title"), "Dune");
    b1.setPropertyValue(book.getPropertyByName("pages"), 412);
    b1.setPropertyValue(
        book.getPropertyByName("genre"),
        new EnumerationValueImpl(genre.getLiterals().get(0))); // Fiction
    DynamicNode b2 = new DynamicNode("book-2", book);
    b2.setPropertyValue(item.getPropertyByName("title"), "Cosmos");
    b2.setPropertyValue(book.getPropertyByName("pages"), 365);
    b2.setPropertyValue(
        book.getPropertyByName("genre"),
        new EnumerationValueImpl(genre.getLiterals().get(1))); // NonFiction
    lib.addChild(library.getContainmentByName("books"), b1);
    lib.addChild(library.getContainmentByName("books"), b2);
    JsonSerialization dynamicSerialization =
        SerializationProvider.getStandardJsonSerialization(LW_VERSION);
    dynamicSerialization.registerLanguage(language);
    String json = dynamicSerialization.serializeTreesToJsonString(lib);

    try (URLClassLoader classLoader =
        new URLClassLoader(new URL[] {dir.toURI().toURL()}, getClass().getClassLoader())) {
      // Deserialize relying only on the generated registration
      JsonSerialization serialization =
          SerializationProvider.getStandardJsonSerialization(LW_VERSION);
      Class<?> registrationClass = classLoader.loadClass(PACK + ".LibrarySerialization");
      registrationClass
          .getMethod("register", AbstractSerialization.class)
          .invoke(null, serialization);

      List<Node> nodes = serialization.deserializeToNodes(json);
      Node root = nodes.stream().filter(n -> n.getParent() == null).findFirst().get();
      Class<?> libraryClass = classLoader.loadClass(PACK + ".Library");
      Class<?> bookClass = classLoader.loadClass(PACK + ".Book");
      Class<?> genreClass = classLoader.loadClass(PACK + ".Genre");
      assertSame(libraryClass, root.getClass());

      List<?> books = (List<?>) libraryClass.getMethod("getBooks").invoke(root);
      assertEquals(2, books.size());
      Object first = books.get(0);
      Object second = books.get(1);
      assertSame(bookClass, first.getClass());
      assertSame(bookClass, second.getClass());
      assertSame(root, ((ClassifierInstance<?>) first).getParent());
      assertEquals("Dune", bookClass.getMethod("getTitle").invoke(first));
      assertEquals(412, bookClass.getMethod("getPages").invoke(first));
      Object fiction = bookClass.getMethod("getGenre").invoke(first);
      Object nonFiction = bookClass.getMethod("getGenre").invoke(second);
      assertSame(genreClass, fiction.getClass());
      assertEquals("fiction", ((Enum<?>) fiction).name());
      assertEquals("nonFiction", ((Enum<?>) nonFiction).name());

      // Serializing the generated classes produces the original JSON
      String reserialized = serialization.serializeTreesToJsonString((ClassifierInstance<?>) root);
      SerializedJsonComparisonUtils.assertEquivalentLionWebJson(
          com.google.gson.JsonParser.parseString(json).getAsJsonObject(),
          com.google.gson.JsonParser.parseString(reserialized).getAsJsonObject());
    }
  }
}
