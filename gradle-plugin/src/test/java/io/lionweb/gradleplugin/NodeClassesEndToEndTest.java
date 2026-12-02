package io.lionweb.gradleplugin;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import io.lionweb.LionWebVersion;
import io.lionweb.gradleplugin.generators.LanguageJavaCodeGenerator;
import io.lionweb.gradleplugin.generators.NodeClassesJavaCodeGenerator;
import io.lionweb.language.*;
import io.lionweb.language.Enumeration;
import io.lionweb.language.assigners.CommonIDAssigners;
import io.lionweb.language.assigners.CommonKeyAssigners;
import io.lionweb.model.Node;
import io.lionweb.model.PartitionObserver;
import io.lionweb.model.ReferenceValue;
import io.lionweb.model.StructuredDataTypeInstance;
import io.lionweb.model.impl.DynamicAnnotationInstance;
import io.lionweb.model.impl.DynamicStructuredDataTypeInstance;
import io.lionweb.serialization.AbstractSerialization;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.SerializationProvider;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Generates the node classes for a non-trivial language, compiles them and exercises them: typed
 * API, reflective API (properties, containments, references, annotations) and a serialization
 * round-trip through the generated registration class.
 */
public class NodeClassesEndToEndTest extends AbstractGeneratorTest {

  private static final String PACK = "test.e2e";

  /** The language under test, with handles on all its elements. */
  private static class Shop {
    Language language;
    Enumeration color;
    Interface priced;
    Concept currency;
    Concept supplier;
    Concept text;
    Concept product;
    Concept book;
    Concept shop;
    Annotation tag;

    Property price;
    Reference priceCurrency;
    Property productColor;
    Property inStock;
    Containment description;
    Containment notes;
    Reference related;
    Reference productSupplier;
    Property pages;
    Containment chapters;
    Property content;
    Containment products;
    Containment suppliers;
    Containment currencies;
    Property label;
    Property name;
  }

  private static Shop buildLanguage(LionWebVersion v) {
    Shop s = new Shop();
    s.language = new Language(v, "my.Shop");
    s.language.setVersion("1");

    s.color = new Enumeration(v, "Color");
    s.color.addLiteral(new EnumerationLiteral(v, "Red"));
    s.color.addLiteral(new EnumerationLiteral(v, "DarkGreen"));
    s.language.addElement(s.color);

    s.currency = new Concept(v, "Currency");
    s.currency.addImplementedInterface(LionCoreBuiltins.getINamed(v));
    s.language.addElement(s.currency);

    s.supplier = new Concept(v, "Supplier");
    s.supplier.addImplementedInterface(LionCoreBuiltins.getINamed(v));
    s.language.addElement(s.supplier);

    s.priced = new Interface(v, "Priced");
    s.priced.addProperty("price", LionCoreBuiltins.getInteger(v), Multiplicity.OPTIONAL);
    s.priced.addReference("priceCurrency", s.currency, Multiplicity.OPTIONAL);
    s.language.addElement(s.priced);

    s.text = new Concept(v, "Text");
    s.text.addProperty("content", LionCoreBuiltins.getString(v), Multiplicity.OPTIONAL);
    s.language.addElement(s.text);

    s.product = new Concept(v, "Product");
    s.product.setAbstract(true);
    s.product.addImplementedInterface(LionCoreBuiltins.getINamed(v));
    s.product.addImplementedInterface(s.priced);
    s.product.addProperty("color", s.color, Multiplicity.OPTIONAL);
    s.product.addProperty("inStock", LionCoreBuiltins.getBoolean(v), Multiplicity.OPTIONAL);
    // Two single containments of the same type: the reflective API must not confuse them
    s.product.addContainment("description", s.text, Multiplicity.OPTIONAL);
    s.product.addContainment("notes", s.text, Multiplicity.OPTIONAL);
    s.product.addReference("related", s.product, Multiplicity.ZERO_OR_MORE);
    s.product.addReference("supplier", s.supplier, Multiplicity.OPTIONAL);
    s.language.addElement(s.product);

    s.book = new Concept(v, "Book");
    s.book.setExtendedConcept(s.product);
    s.book.addProperty("pages", LionCoreBuiltins.getInteger(v), Multiplicity.OPTIONAL);
    s.book.addContainment("chapters", s.text, Multiplicity.ZERO_OR_MORE);
    s.language.addElement(s.book);

    s.shop = new Concept(v, "Shop");
    s.shop.setPartition(true);
    s.shop.addContainment("products", s.product, Multiplicity.ZERO_OR_MORE);
    s.shop.addContainment("suppliers", s.supplier, Multiplicity.ZERO_OR_MORE);
    s.shop.addContainment("currencies", s.currency, Multiplicity.ZERO_OR_MORE);
    s.language.addElement(s.shop);

    s.tag = new Annotation(v);
    s.tag.setName("Tag");
    s.tag.setAnnotates(s.product);
    s.tag.addProperty("label", LionCoreBuiltins.getString(v), Multiplicity.OPTIONAL);
    s.language.addElement(s.tag);

    CommonIDAssigners.qualifiedIDAssigner.assignIDs(s.language);
    CommonKeyAssigners.qualifiedKeyAssigner.assignKeys(s.language);

    s.price = s.priced.getPropertyByName("price");
    s.priceCurrency = s.priced.getReferenceByName("priceCurrency");
    s.productColor = s.product.getPropertyByName("color");
    s.inStock = s.product.getPropertyByName("inStock");
    s.description = s.product.getContainmentByName("description");
    s.notes = s.product.getContainmentByName("notes");
    s.related = s.product.getReferenceByName("related");
    s.productSupplier = s.product.getReferenceByName("supplier");
    s.pages = s.book.getPropertyByName("pages");
    s.chapters = s.book.getContainmentByName("chapters");
    s.content = s.text.getPropertyByName("content");
    s.products = s.shop.getContainmentByName("products");
    s.suppliers = s.shop.getContainmentByName("suppliers");
    s.currencies = s.shop.getContainmentByName("currencies");
    s.label = s.tag.getPropertyByName("label");
    s.name = LionCoreBuiltins.getINamed(v).getPropertyByName("name");
    return s;
  }

  private static File generate(Shop s) throws Exception {
    File dir = Files.createTempDirectory("gen-e2e").toFile();
    new LanguageJavaCodeGenerator(dir).generate(s.language, PACK);
    new NodeClassesJavaCodeGenerator(dir).generate(s.language, PACK);
    return dir;
  }

  private static Node newNode(ClassLoader cl, String simpleName, String id) throws Exception {
    Constructor<?> ctor = cl.loadClass(PACK + "." + simpleName).getConstructor(String.class);
    return (Node) ctor.newInstance(id);
  }

  @ParameterizedTest
  @EnumSource(LionWebVersion.class)
  public void generatedClassesWorkEndToEnd(LionWebVersion v) throws Exception {
    Shop s = buildLanguage(v);
    File dir = generate(s);
    assertTrue(compileAllJavaFiles(dir), "The generated code should compile");

    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {dir.toURI().toURL()}, getClass().getClassLoader())) {
      // Build a model using only the reflective API
      Node shop = newNode(cl, "Shop", "shop");
      Node eur = newNode(cl, "Currency", "eur");
      eur.setPropertyValue(s.name, "EUR");
      shop.addChild(s.currencies, eur);
      Node acme = newNode(cl, "Supplier", "acme");
      acme.setPropertyValue(s.name, "ACME");
      shop.addChild(s.suppliers, acme);

      Node book1 = newNode(cl, "Book", "book1");
      book1.setPropertyValue(s.name, "Dune");
      book1.setPropertyValue(s.price, 20);
      book1.setPropertyValue(s.pages, 412);
      book1.setPropertyValue(s.inStock, true);
      book1.addReferenceValue(s.priceCurrency, new ReferenceValue(eur, "EUR"));
      book1.addReferenceValue(s.productSupplier, new ReferenceValue(acme, "ACME"));
      Node descr = newNode(cl, "Text", "descr");
      descr.setPropertyValue(s.content, "A desert planet");
      Node note = newNode(cl, "Text", "note");
      note.setPropertyValue(s.content, "Bestseller");
      book1.addChild(s.description, descr);
      book1.addChild(s.notes, note);
      Node ch1 = newNode(cl, "Text", "ch1");
      Node ch2 = newNode(cl, "Text", "ch2");
      book1.addChild(s.chapters, ch1);
      book1.addChild(s.chapters, ch2);
      shop.addChild(s.products, book1);

      Node book2 = newNode(cl, "Book", "book2");
      book2.setPropertyValue(s.name, "Cosmos");
      book2.addReferenceValue(s.related, new ReferenceValue(book1, "Dune"));
      shop.addChild(s.products, book2);
      book1.addReferenceValue(s.related, new ReferenceValue(book2, "Cosmos"));

      DynamicAnnotationInstance tag = new DynamicAnnotationInstance("tag1", s.tag);
      tag.setPropertyValue(s.label, "featured");
      book1.addAnnotation(tag);

      // Reflective reads
      assertEquals("Dune", book1.getPropertyValue(s.name));
      assertEquals(20, book1.getPropertyValue(s.price));
      assertEquals(412, book1.getPropertyValue(s.pages));
      assertEquals(true, book1.getPropertyValue(s.inStock));
      assertEquals(Collections.singletonList(descr), book1.getChildren(s.description));
      assertEquals(Collections.singletonList(note), book1.getChildren(s.notes));
      assertEquals(Arrays.asList(ch1, ch2), book1.getChildren(s.chapters));
      assertSame(book1, descr.getParent());
      assertSame(book1, note.getParent());
      assertSame(shop, book1.getParent());
      assertEquals(
          Collections.singletonList(new ReferenceValue(eur, "EUR")),
          book1.getReferenceValues(s.priceCurrency));
      assertEquals(
          Collections.singletonList(new ReferenceValue(acme, "ACME")),
          book1.getReferenceValues(s.productSupplier));
      assertEquals(
          Collections.singletonList(new ReferenceValue(book2, "Cosmos")),
          book1.getReferenceValues(s.related));
      assertEquals(Collections.emptyList(), book2.getReferenceValues(s.productSupplier));
      assertEquals(Collections.emptyList(), book2.getChildren(s.description));
      assertNull(book2.getPropertyValue(s.price));
      assertNull(book2.getPropertyValue(s.pages));
      assertNull(book2.getPropertyValue(s.productColor));

      // Typed reads
      Class<?> bookClass = cl.loadClass(PACK + ".Book");
      assertEquals("Dune", bookClass.getMethod("getName").invoke(book1));
      assertSame(descr, bookClass.getMethod("getDescription").invoke(book1));
      assertSame(note, bookClass.getMethod("getNotes").invoke(book1));

      // Serialization round-trip through the generated registration
      JsonSerialization serialization = SerializationProvider.getStandardJsonSerialization(v);
      cl.loadClass(PACK + ".ShopSerialization")
          .getMethod("register", AbstractSerialization.class)
          .invoke(null, serialization);
      // enum values set through the reflective API use the generated enum
      Object darkGreen =
          Arrays.stream(cl.loadClass(PACK + ".Color").getEnumConstants())
              .filter(c -> ((Enum<?>) c).name().equals("darkGreen"))
              .findFirst()
              .get();
      book2.setPropertyValue(s.productColor, darkGreen);
      String json = serialization.serializeTreesToJsonString(shop);
      List<Node> nodes = serialization.deserializeToNodes(json);
      Node shop2 = nodes.stream().filter(n -> n.getParent() == null).findFirst().get();
      assertSame(shop.getClass(), shop2.getClass());
      Node book1b = shop2.getChildren(s.products).get(0);
      Node book2b = shop2.getChildren(s.products).get(1);
      assertSame(bookClass, book1b.getClass());
      assertEquals(412, book1b.getPropertyValue(s.pages));
      assertSame(darkGreen, book2b.getPropertyValue(s.productColor));
      assertEquals(
          "A desert planet", book1b.getChildren(s.description).get(0).getPropertyValue(s.content));
      assertEquals("Bestseller", book1b.getChildren(s.notes).get(0).getPropertyValue(s.content));
      assertSame(book2b, book1b.getReferenceValues(s.related).get(0).getReferred());
      assertSame(
          shop2.getChildren(s.suppliers).get(0),
          book1b.getReferenceValues(s.productSupplier).get(0).getReferred());
      assertEquals(1, book1b.getAnnotations().size());
      assertEquals("featured", book1b.getAnnotations().get(0).getPropertyValue(s.label));
      String reserialized = serialization.serializeTreesToJsonString(shop2);
      // The order of nodes, features and values is preserved
      assertEquals(JsonParser.parseString(json), JsonParser.parseString(reserialized));

      // Removals through the reflective API
      book1.removeChild(s.description, 0);
      assertEquals(Collections.emptyList(), book1.getChildren(s.description));
      assertNull(descr.getParent());
      assertEquals(Collections.singletonList(note), book1.getChildren(s.notes));
      book1.removeChild(note);
      assertEquals(Collections.emptyList(), book1.getChildren(s.notes));
      assertNull(note.getParent());
      book1.removeChild(ch1);
      assertEquals(Collections.singletonList(ch2), book1.getChildren(s.chapters));
      assertNull(ch1.getParent());
      book1.removeChild(s.chapters, 0);
      assertEquals(Collections.emptyList(), book1.getChildren(s.chapters));
      assertNull(ch2.getParent());

      book1.removeReferenceValue(s.related, new ReferenceValue(book2, "Cosmos"));
      assertEquals(Collections.emptyList(), book1.getReferenceValues(s.related));
      book1.removeReferenceValue(s.productSupplier, 0);
      assertEquals(Collections.emptyList(), book1.getReferenceValues(s.productSupplier));
      book1.removeReferenceValue(s.priceCurrency, new ReferenceValue(eur, "EUR"));
      assertEquals(Collections.emptyList(), book1.getReferenceValues(s.priceCurrency));

      // setReferenceValues
      book1.setReferenceValues(
          s.related,
          Arrays.asList(new ReferenceValue(book2, "Cosmos"), new ReferenceValue(null, "x")));
      assertEquals(2, book1.getReferenceValues(s.related).size());
      book1.setReferenceValues(
          s.productSupplier, Collections.singletonList(new ReferenceValue(acme, "ACME")));
      assertEquals(
          Collections.singletonList(new ReferenceValue(acme, "ACME")),
          book1.getReferenceValues(s.productSupplier));
      book1.setReferenceValues(s.productSupplier, Collections.emptyList());
      assertEquals(Collections.emptyList(), book1.getReferenceValues(s.productSupplier));

      // Nulls on optional properties
      book1.setPropertyValue(s.price, null);
      assertNull(book1.getPropertyValue(s.price));
      book1.setPropertyValue(s.inStock, null);
      assertNull(book1.getPropertyValue(s.inStock));

      // A property of another classifier is rejected
      assertThrows(Exception.class, () -> book1.getPropertyValue(s.label));

      // Typed API: interfaces are implemented, optional primitive properties are boxed
      assertTrue(cl.loadClass(PACK + ".Priced").isInstance(book1));
      assertEquals(Integer.class, bookClass.getMethod("getPrice").getReturnType());
      assertEquals(Integer.class, bookClass.getMethod("getPages").getReturnType());
    }
  }

  @ParameterizedTest
  @EnumSource(LionWebVersion.class)
  public void reflectiveChangesNotifyThePartitionObserver(LionWebVersion v) throws Exception {
    Shop s = buildLanguage(v);
    File dir = generate(s);
    assertTrue(compileAllJavaFiles(dir), "The generated code should compile");

    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {dir.toURI().toURL()}, getClass().getClassLoader())) {
      Node shop = newNode(cl, "Shop", "shop");
      Node book = newNode(cl, "Book", "book");
      Node descr = newNode(cl, "Text", "descr");
      Node acme = newNode(cl, "Supplier", "acme");
      shop.addChild(s.suppliers, acme);
      List<String> events = new ArrayList<>();
      PartitionObserver observer =
          (PartitionObserver)
              Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {PartitionObserver.class},
                  (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                      switch (method.getName()) {
                        case "equals":
                          return proxy == args[0];
                        case "hashCode":
                          return System.identityHashCode(proxy);
                        default:
                          return "observer";
                      }
                    }
                    StringBuilder sb = new StringBuilder(method.getName());
                    for (Object arg : args) {
                      if (arg instanceof Feature) {
                        sb.append(" ").append(((Feature<?>) arg).getName());
                      } else if (arg instanceof Integer) {
                        sb.append(" ").append(arg);
                      }
                    }
                    events.add(sb.toString());
                    return null;
                  });
      shop.registerPartitionObserver(observer);

      shop.addChild(s.products, book);
      book.setPropertyValue(s.name, "Dune");
      book.addChild(s.description, descr);
      book.addChild(s.notes, newNode(cl, "Text", "note"));
      book.addReferenceValue(s.productSupplier, new ReferenceValue(acme, "ACME"));
      book.addReferenceValue(s.related, new ReferenceValue(null, "a"));
      book.addReferenceValue(s.related, 0, new ReferenceValue(null, "b"));
      book.setResolveInfo(s.related, 1, "c");
      book.setReferred(s.productSupplier, 0, null);
      book.removeReferenceValue(s.related, 0);
      book.removeReferenceValue(s.productSupplier, 0);
      book.removeChild(descr);
      book.removeChild(s.notes, 0);

      assertEquals(
          Arrays.asList(
              "childAdded products 0",
              "propertyChanged name",
              "childAdded description 0",
              "childAdded notes 0",
              "referenceValueAdded supplier 0",
              "referenceValueAdded related 0",
              "referenceValueAdded related 0",
              "referenceValueChanged related 1",
              "referenceValueChanged supplier 0",
              "referenceValueRemoved related 0",
              "referenceValueRemoved supplier 0",
              "childRemoved description 0",
              "childRemoved notes 0"),
          events);
    }
  }

  /**
   * A second language, depending on the first one: its concepts extend, contain and refer to
   * concepts of the first language, and use data types not used by the first one.
   */
  private static Language buildExtensionLanguage(LionWebVersion v, Shop s) {
    Language ext = new Language(v, "my.ShopExt");
    ext.setVersion("1");
    ext.addDependency(s.language);

    Concept ebook = new Concept(v, "EBook");
    ebook.setExtendedConcept(s.book);
    ebook.addProperty("url", LionCoreBuiltins.getString(v), Multiplicity.REQUIRED);
    ebook.addProperty("downloads", LionCoreBuiltins.getInteger(v), Multiplicity.REQUIRED);
    ebook.addReference("publisher", s.supplier, Multiplicity.OPTIONAL);
    ebook.addContainment("extras", s.text, Multiplicity.ZERO_OR_MORE);
    ext.addElement(ebook);

    if (v == LionWebVersion.v2023_1) {
      ebook.addProperty("metadata", LionCoreBuiltins.getJSON(v), Multiplicity.OPTIONAL);
    } else {
      StructuredDataType point = new StructuredDataType(ext, "Point", "my-ShopExt-Point");
      point.addField(new Field("x", LionCoreBuiltins.getInteger(v), "my-ShopExt-Point-x"));
      point.addField(new Field("y", LionCoreBuiltins.getInteger(v), "my-ShopExt-Point-y"));
      ebook.addProperty("location", point, Multiplicity.OPTIONAL);
    }

    CommonIDAssigners.qualifiedIDAssigner.assignIDs(ext);
    CommonKeyAssigners.qualifiedKeyAssigner.assignKeys(ext);
    return ext;
  }

  @ParameterizedTest
  @EnumSource(LionWebVersion.class)
  public void dependentLanguagesAndOtherDataTypes(LionWebVersion v) throws Exception {
    Shop s = buildLanguage(v);
    Language ext = buildExtensionLanguage(v, s);
    Concept ebook = ext.getConceptByName("EBook");
    File dir = Files.createTempDirectory("gen-e2e-ext").toFile();
    List<Language> languages = Arrays.asList(s.language, ext);
    // The second language is generated in a different package, as the plugin allows
    Map<String, String> specificPackages = new HashMap<>();
    specificPackages.put(ext.getID(), PACK + ".ext");
    new LanguageJavaCodeGenerator(dir)
        .generate(languages, PACK, specificPackages, Collections.emptyMap());
    new NodeClassesJavaCodeGenerator(dir)
        .generate(
            languages, PACK, specificPackages, Collections.emptyMap(), Collections.emptyMap());
    assertTrue(compileAllJavaFiles(dir), "The generated code should compile");

    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {dir.toURI().toURL()}, getClass().getClassLoader())) {
      Class<?> ebookClass = cl.loadClass(PACK + ".ext.EBook");
      assertSame(cl.loadClass(PACK + ".Book"), ebookClass.getSuperclass());
      assertEquals(int.class, ebookClass.getMethod("getDownloads").getReturnType());

      Node shop = newNode(cl, "Shop", "shop");
      Node acme = newNode(cl, "Supplier", "acme");
      acme.setPropertyValue(s.name, "ACME");
      shop.addChild(s.suppliers, acme);
      Node eb = (Node) ebookClass.getConstructor(String.class).newInstance("eb");
      shop.addChild(s.products, eb);
      // Features inherited from the first language
      eb.setPropertyValue(s.name, "Dune (digital)");
      eb.setPropertyValue(s.pages, 412);
      eb.addReferenceValue(s.productSupplier, new ReferenceValue(acme, "ACME"));
      eb.addChild(s.chapters, newNode(cl, "Text", "ch1"));
      // Own features
      eb.setPropertyValue(ebook.getPropertyByName("url"), "http://example.com/dune");
      eb.setPropertyValue(ebook.getPropertyByName("downloads"), 1000);
      assertThrows(
          IllegalArgumentException.class,
          () -> eb.setPropertyValue(ebook.getPropertyByName("downloads"), null));
      eb.addReferenceValue(ebook.getReferenceByName("publisher"), new ReferenceValue(acme, "ACME"));
      eb.addChild(ebook.getContainmentByName("extras"), newNode(cl, "Text", "extra1"));
      Object dataTypeValue;
      String dataTypeProperty;
      if (v == LionWebVersion.v2023_1) {
        dataTypeProperty = "metadata";
        dataTypeValue = JsonParser.parseString("{\"a\": [1, 2]}");
      } else {
        dataTypeProperty = "location";
        StructuredDataType point = ext.getStructuredDataTypes().get(0);
        DynamicStructuredDataTypeInstance location = new DynamicStructuredDataTypeInstance(point);
        location.setFieldValue(point.getFields().get(0), 3);
        location.setFieldValue(point.getFields().get(1), 4);
        dataTypeValue = location;
        assertEquals(
            StructuredDataTypeInstance.class, ebookClass.getMethod("getLocation").getReturnType());
      }
      eb.setPropertyValue(ebook.getPropertyByName(dataTypeProperty), dataTypeValue);

      JsonSerialization serialization = SerializationProvider.getStandardJsonSerialization(v);
      for (String registration : Arrays.asList(".ShopSerialization", ".ext.ShopExtSerialization")) {
        cl.loadClass(PACK + registration)
            .getMethod("register", AbstractSerialization.class)
            .invoke(null, serialization);
      }
      String json = serialization.serializeTreesToJsonString(shop);
      List<Node> nodes = serialization.deserializeToNodes(json);
      Node shop2 = nodes.stream().filter(n -> n.getParent() == null).findFirst().get();
      Node eb2 = shop2.getChildren(s.products).get(0);
      assertSame(ebookClass, eb2.getClass());
      assertEquals(412, eb2.getPropertyValue(s.pages));
      assertEquals(1000, eb2.getPropertyValue(ebook.getPropertyByName("downloads")));
      assertEquals("http://example.com/dune", eb2.getPropertyValue(ebook.getPropertyByName("url")));
      assertEquals(dataTypeValue, eb2.getPropertyValue(ebook.getPropertyByName(dataTypeProperty)));
      assertSame(
          shop2.getChildren(s.suppliers).get(0),
          eb2.getReferenceValues(ebook.getReferenceByName("publisher")).get(0).getReferred());
      assertEquals(1, eb2.getChildren(ebook.getContainmentByName("extras")).size());
      assertEquals(1, eb2.getChildren(s.chapters).size());
      assertEquals(
          JsonParser.parseString(json),
          JsonParser.parseString(serialization.serializeTreesToJsonString(shop2)));
    }
  }
}
