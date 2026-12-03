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
import io.lionweb.model.AnnotationInstance;
import io.lionweb.model.Node;
import io.lionweb.model.PartitionObserver;
import io.lionweb.model.ReferenceValue;
import io.lionweb.model.StructuredDataTypeInstance;
import io.lionweb.model.impl.AbstractAnnotationInstance;
import io.lionweb.model.impl.DynamicAnnotationInstance;
import io.lionweb.model.impl.DynamicStructuredDataTypeInstance;
import io.lionweb.serialization.AbstractSerialization;
import io.lionweb.serialization.JsonSerialization;
import io.lionweb.serialization.SerializationProvider;
import io.lionweb.serialization.SerializedJsonComparisonUtils;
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
    Annotation review;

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
    Containment remarks;
    Containment summary;
    Reference seeAlso;
    Reference owner;
    Property stars;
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
    s.tag.addImplementedInterface(LionCoreBuiltins.getINamed(v));
    s.tag.addContainment("remarks", s.text, Multiplicity.ZERO_OR_MORE);
    s.tag.addContainment("summary", s.text, Multiplicity.OPTIONAL);
    s.tag.addReference("seeAlso", s.product, Multiplicity.ZERO_OR_MORE);
    s.tag.addReference("owner", s.supplier, Multiplicity.OPTIONAL);
    s.language.addElement(s.tag);

    // An annotation extending another one, annotating a more specific concept and implementing
    // an interface of the language
    s.review = new Annotation(v);
    s.review.setName("Review");
    s.review.setExtendedAnnotation(s.tag);
    s.review.setAnnotates(s.book);
    s.review.addImplementedInterface(s.priced);
    s.review.addProperty("stars", LionCoreBuiltins.getInteger(v), Multiplicity.REQUIRED);
    s.language.addElement(s.review);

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
    s.remarks = s.tag.getContainmentByName("remarks");
    s.summary = s.tag.getContainmentByName("summary");
    s.seeAlso = s.tag.getReferenceByName("seeAlso");
    s.owner = s.tag.getReferenceByName("owner");
    s.stars = s.review.getPropertyByName("stars");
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

  private static AnnotationInstance newAnnotation(ClassLoader cl, String simpleName, String id)
      throws Exception {
    Constructor<?> ctor = cl.loadClass(PACK + "." + simpleName).getConstructor(String.class);
    return (AnnotationInstance) ctor.newInstance(id);
  }

  /** A partition observer recording the name of each event, its features and its integers. */
  private PartitionObserver recordingObserver(List<String> events) {
    return (PartitionObserver)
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
      shop.registerPartitionObserver(recordingObserver(events));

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

  @ParameterizedTest
  @EnumSource(LionWebVersion.class)
  public void generatedAnnotationClassesWorkEndToEnd(LionWebVersion v) throws Exception {
    Shop s = buildLanguage(v);
    File dir = generate(s);
    assertTrue(compileAllJavaFiles(dir), "The generated code should compile");

    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {dir.toURI().toURL()}, getClass().getClassLoader())) {
      Class<?> tagClass = cl.loadClass(PACK + ".Tag");
      Class<?> reviewClass = cl.loadClass(PACK + ".Review");
      Class<?> productClass = cl.loadClass(PACK + ".Product");
      Class<?> bookClass = cl.loadClass(PACK + ".Book");
      Class<?> textClass = cl.loadClass(PACK + ".Text");

      // Class hierarchy
      assertSame(AbstractAnnotationInstance.class, tagClass.getSuperclass());
      assertSame(tagClass, reviewClass.getSuperclass());
      assertTrue(INamed.class.isAssignableFrom(tagClass));
      // getAnnotated() is typed with the annotated concept
      assertSame(productClass, tagClass.getMethod("getAnnotated").getReturnType());
      assertSame(bookClass, reviewClass.getMethod("getAnnotated").getReturnType());
      // The features of the implemented interface are generated
      assertEquals(Integer.class, reviewClass.getMethod("getPrice").getReturnType());
      assertEquals(int.class, reviewClass.getMethod("getStars").getReturnType());

      Node shop = newNode(cl, "Shop", "shop");
      Node eur = newNode(cl, "Currency", "eur");
      eur.setPropertyValue(s.name, "EUR");
      shop.addChild(s.currencies, eur);
      Node acme = newNode(cl, "Supplier", "acme");
      acme.setPropertyValue(s.name, "ACME");
      shop.addChild(s.suppliers, acme);
      Node book1 = newNode(cl, "Book", "book1");
      book1.setPropertyValue(s.name, "Dune");
      shop.addChild(s.products, book1);
      Node book2 = newNode(cl, "Book", "book2");
      book2.setPropertyValue(s.name, "Cosmos");
      shop.addChild(s.products, book2);

      // Typed API
      AnnotationInstance review = newAnnotation(cl, "Review", "review1");
      assertEquals("review1", review.getID());
      assertEquals(s.review.getID(), review.getAnnotationDefinition().getID());
      assertSame(review.getAnnotationDefinition(), review.getClassifier());
      assertNull(review.getParent());
      reviewClass.getMethod("setName", String.class).invoke(review, "My review");
      reviewClass.getMethod("setLabel", String.class).invoke(review, "top");
      reviewClass.getMethod("setStars", int.class).invoke(review, 5);
      reviewClass.getMethod("setPrice", Integer.class).invoke(review, 10);
      Node remark1 = newNode(cl, "Text", "remark1");
      remark1.setPropertyValue(s.content, "Remarkable");
      reviewClass.getMethod("addToRemarks", textClass).invoke(review, remark1);
      reviewClass
          .getMethod("setOwner", ReferenceValue.class)
          .invoke(review, new ReferenceValue(acme, "ACME"));
      reviewClass.getMethod("addToSeeAlso", productClass).invoke(review, book2);
      assertSame(review, remark1.getParent());

      assertTrue(book1.addAnnotation(review));
      assertEquals(Collections.singletonList(review), book1.getAnnotations());
      assertSame(book1, review.getParent());
      assertSame(book1, reviewClass.getMethod("getAnnotated").invoke(review));
      // Adding it again has no effect
      assertFalse(book1.addAnnotation(review));
      assertEquals(Collections.singletonList(review), book1.getAnnotations());

      // Reflective reads
      assertEquals("My review", review.getPropertyValue(s.name));
      assertEquals("top", review.getPropertyValue(s.label));
      assertEquals(5, review.getPropertyValue(s.stars));
      assertEquals(10, review.getPropertyValue(s.price));
      assertEquals(Collections.singletonList(remark1), review.getChildren(s.remarks));
      assertEquals(Collections.emptyList(), review.getChildren(s.summary));
      assertEquals(
          Collections.singletonList(new ReferenceValue(acme, "ACME")),
          review.getReferenceValues(s.owner));
      assertEquals(
          Collections.singletonList(new ReferenceValue(book2, "Cosmos")),
          review.getReferenceValues(s.seeAlso));
      assertEquals(Collections.emptyList(), review.getReferenceValues(s.priceCurrency));
      // A feature of another classifier is rejected
      assertThrows(Exception.class, () -> review.getPropertyValue(s.content));

      // Reflective writes
      review.setPropertyValue(s.stars, 4);
      assertEquals(4, reviewClass.getMethod("getStars").invoke(review));
      assertThrows(IllegalArgumentException.class, () -> review.setPropertyValue(s.stars, null));
      review.setPropertyValue(s.price, null);
      assertNull(review.getPropertyValue(s.price));
      Node summary = newNode(cl, "Text", "summary");
      review.addChild(s.summary, summary);
      assertSame(summary, reviewClass.getMethod("getSummary").invoke(review));
      assertSame(review, summary.getParent());
      Node remark2 = newNode(cl, "Text", "remark2");
      review.addChild(s.remarks, remark2, 0);
      assertEquals(Arrays.asList(remark2, remark1), review.getChildren(s.remarks));
      review.removeChild(remark2);
      assertNull(remark2.getParent());
      review.removeChild(summary);
      assertNull(summary.getParent());
      assertEquals(Collections.emptyList(), review.getChildren(s.summary));
      review.addReferenceValue(s.priceCurrency, new ReferenceValue(eur, "EUR"));
      review.addReferenceValue(s.seeAlso, new ReferenceValue(book1, "Dune"));
      assertEquals(2, review.getReferenceValues(s.seeAlso).size());
      review.removeReferenceValue(s.seeAlso, new ReferenceValue(book1, "Dune"));
      assertEquals(
          Collections.singletonList(new ReferenceValue(book2, "Cosmos")),
          review.getReferenceValues(s.seeAlso));
      review.setReferenceValues(s.owner, Collections.emptyList());
      assertEquals(Collections.emptyList(), review.getReferenceValues(s.owner));
      review.setReferenceValues(
          s.owner, Collections.singletonList(new ReferenceValue(acme, "ACME")));

      // A root annotation, moved from a node to another one
      AnnotationInstance tag = newAnnotation(cl, "Tag", "tag1");
      tag.setPropertyValue(s.label, "classic");
      book2.addAnnotation(tag);
      assertSame(book2, tag.getParent());
      tag.setAnnotated(book1);
      assertEquals(Collections.emptyList(), book2.getAnnotations());
      assertEquals(Arrays.asList(review, tag), book1.getAnnotations());
      assertSame(book1, tag.getParent());
      assertEquals(1, book1.removeAnnotation(tag));
      assertNull(tag.getParent());
      assertEquals(Collections.singletonList(review), book1.getAnnotations());
      book2.addAnnotation(tag);

      // Annotations of annotations
      AnnotationInstance tagOfReview = newAnnotation(cl, "Tag", "tagOfReview");
      review.addAnnotation(tagOfReview);
      assertSame(review, tagOfReview.getParent());

      // Serialization round-trip through the generated registration
      JsonSerialization serialization = SerializationProvider.getStandardJsonSerialization(v);
      cl.loadClass(PACK + ".ShopSerialization")
          .getMethod("register", AbstractSerialization.class)
          .invoke(null, serialization);
      String json = serialization.serializeTreesToJsonString(shop);
      List<Node> nodes = serialization.deserializeToNodes(json);
      Node shop2 = nodes.stream().filter(n -> n.getParent() == null).findFirst().get();
      Node book1b = shop2.getChildren(s.products).get(0);
      Node book2b = shop2.getChildren(s.products).get(1);
      assertEquals(1, book1b.getAnnotations().size());
      AnnotationInstance reviewb = book1b.getAnnotations().get(0);
      assertSame(reviewClass, reviewb.getClass());
      assertSame(book1b, reviewb.getParent());
      assertSame(book1b, reviewClass.getMethod("getAnnotated").invoke(reviewb));
      assertEquals("My review", reviewClass.getMethod("getName").invoke(reviewb));
      assertEquals("top", reviewb.getPropertyValue(s.label));
      assertEquals(4, reviewb.getPropertyValue(s.stars));
      assertNull(reviewb.getPropertyValue(s.price));
      Node remark1b = reviewb.getChildren(s.remarks).get(0);
      assertSame(textClass, remark1b.getClass());
      assertSame(reviewb, remark1b.getParent());
      assertEquals("Remarkable", remark1b.getPropertyValue(s.content));
      assertSame(
          shop2.getChildren(s.suppliers).get(0),
          reviewb.getReferenceValues(s.owner).get(0).getReferred());
      assertSame(book2b, reviewb.getReferenceValues(s.seeAlso).get(0).getReferred());
      assertSame(
          shop2.getChildren(s.currencies).get(0),
          reviewb.getReferenceValues(s.priceCurrency).get(0).getReferred());
      assertEquals(1, reviewb.getAnnotations().size());
      assertSame(tagClass, reviewb.getAnnotations().get(0).getClass());
      assertSame(reviewb, reviewb.getAnnotations().get(0).getParent());
      assertEquals(1, book2b.getAnnotations().size());
      assertSame(tagClass, book2b.getAnnotations().get(0).getClass());
      assertEquals("classic", book2b.getAnnotations().get(0).getPropertyValue(s.label));
      String reserialized = serialization.serializeTreesToJsonString(shop2);
      SerializedJsonComparisonUtils.assertEquivalentLionWebJson(
          JsonParser.parseString(json).getAsJsonObject(),
          JsonParser.parseString(reserialized).getAsJsonObject());
      // The order of nodes, features and values is preserved
      assertEquals(JsonParser.parseString(json), JsonParser.parseString(reserialized));
    }
  }

  @ParameterizedTest
  @EnumSource(LionWebVersion.class)
  public void changesToAnnotationsNotifyThePartitionObserver(LionWebVersion v) throws Exception {
    Shop s = buildLanguage(v);
    File dir = generate(s);
    assertTrue(compileAllJavaFiles(dir), "The generated code should compile");

    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {dir.toURI().toURL()}, getClass().getClassLoader())) {
      Node shop = newNode(cl, "Shop", "shop");
      Node book1 = newNode(cl, "Book", "book1");
      shop.addChild(s.products, book1);
      // An annotation attached before its node is added to the observed partition
      Node book2 = newNode(cl, "Book", "book2");
      AnnotationInstance tag = newAnnotation(cl, "Tag", "tag");
      book2.addAnnotation(tag);
      List<String> events = new ArrayList<>();
      shop.registerPartitionObserver(recordingObserver(events));

      AnnotationInstance review = newAnnotation(cl, "Review", "review");
      book1.addAnnotation(review);
      review.setPropertyValue(s.label, "top");
      review.setPropertyValue(s.stars, 3);
      Node remark = newNode(cl, "Text", "remark");
      review.addChild(s.remarks, remark);
      // Children of annotations are observed too
      remark.setPropertyValue(s.content, "Good");
      review.addChild(s.summary, newNode(cl, "Text", "summary"));
      review.addReferenceValue(s.seeAlso, new ReferenceValue(null, "a"));
      review.addReferenceValue(s.seeAlso, 0, new ReferenceValue(null, "b"));
      review.setResolveInfo(s.seeAlso, 1, "c");
      review.addReferenceValue(s.owner, new ReferenceValue(null, "o"));
      review.setReferred(s.owner, 0, null);
      review.removeReferenceValue(s.seeAlso, 0);
      review.removeReferenceValue(s.owner, 0);
      review.removeChild(remark);
      review.removeChild(s.summary, 0);
      book1.removeAnnotation(review);
      // Once detached, the annotation is no longer observed
      review.setPropertyValue(s.label, "ignored");
      shop.addChild(s.products, book2);
      tag.setPropertyValue(s.label, "classic");

      assertEquals(
          Arrays.asList(
              "annotationAdded 0",
              "propertyChanged label",
              "propertyChanged stars 0 3",
              "childAdded remarks 0",
              "propertyChanged content",
              "childAdded summary 0",
              "referenceValueAdded seeAlso 0",
              "referenceValueAdded seeAlso 0",
              "referenceValueChanged seeAlso 1",
              "referenceValueAdded owner 0",
              "referenceValueChanged owner 0",
              "referenceValueRemoved seeAlso 0",
              "referenceValueRemoved owner 0",
              "childRemoved remarks 0",
              "childRemoved summary 0",
              "annotationRemoved 0",
              "childAdded products 1",
              "propertyChanged label"),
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

    Annotation digitalTag = new Annotation(v);
    digitalTag.setName("DigitalTag");
    digitalTag.setExtendedAnnotation(s.tag);
    digitalTag.setAnnotates(ebook);
    digitalTag.addProperty("format", LionCoreBuiltins.getString(v), Multiplicity.OPTIONAL);
    ext.addElement(digitalTag);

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

      // An annotation extending an annotation of the other language
      Annotation digitalTag = ext.getAnnotationDefinitions().get(0);
      Class<?> digitalTagClass = cl.loadClass(PACK + ".ext.DigitalTag");
      assertSame(cl.loadClass(PACK + ".Tag"), digitalTagClass.getSuperclass());
      assertSame(ebookClass, digitalTagClass.getMethod("getAnnotated").getReturnType());
      AnnotationInstance dt =
          (AnnotationInstance) digitalTagClass.getConstructor(String.class).newInstance("dt");
      dt.setPropertyValue(digitalTag.getPropertyByName("format"), "epub");
      dt.setPropertyValue(s.label, "digital");
      eb.addAnnotation(dt);
      assertSame(eb, digitalTagClass.getMethod("getAnnotated").invoke(dt));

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
      AnnotationInstance dt2 = eb2.getAnnotations().get(0);
      assertSame(digitalTagClass, dt2.getClass());
      assertSame(eb2, dt2.getParent());
      assertEquals("epub", dt2.getPropertyValue(digitalTag.getPropertyByName("format")));
      assertEquals("digital", dt2.getPropertyValue(s.label));
      assertEquals(
          JsonParser.parseString(json),
          JsonParser.parseString(serialization.serializeTreesToJsonString(shop2)));
    }
  }
}
