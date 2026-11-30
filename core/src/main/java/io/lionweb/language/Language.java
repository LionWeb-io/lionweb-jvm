package io.lionweb.language;

import io.lionweb.LionWebVersion;
import io.lionweb.lioncore.LionCore;
import io.lionweb.model.ClassifierInstanceUtils;
import io.lionweb.model.impl.M3Node;
import io.lionweb.serialization.data.LanguageVersion;
import io.lionweb.utils.LanguageValidator;
import io.lionweb.utils.ValidationResult;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.jspecify.annotations.NonNull;

/**
 * A Language will provide the {@link Concept}s necessary to describe data in a particular domain
 * together with supporting elements necessary for the definition of those Concepts.
 *
 * <p>It also represents the namespace within which Concepts and other supporting elements are
 * organized. For example, a Language for accounting could collect several Concepts such as Invoice,
 * Customer, InvoiceLine, Product. It could also contain related elements necessary for the
 * definitions of the concepts. For example, a {@link DataType} named Currency.
 *
 * @see org.eclipse.emf.ecore.EPackage Ecore equivalent <i>EPackage</i>
 * @see <a href="https://www.jetbrains.com/help/mps/structure.html">MPS equivalent <i>Language's
 *     structure aspect</i> in documentation</a>
 */
public class Language extends M3Node<Language> implements NamespaceProvider, IKeyed<Language> {

  /**
   * Lazy cache: element name → LanguageEntity. Nulled out whenever an element is added.
   *
   * <p><b>Assumption:</b> element names are treated as immutable after {@link #addElement} is
   * called. If a name is changed on an already-added element the cache will return stale results.
   * In that case, call {@link #invalidateElementsByNameCache()} explicitly to force a rebuild.
   */
  private Map<String, LanguageEntity<?>> elementsByNameCache = null;

  public Language(@Nonnull LionWebVersion lionWebVersion) {
    super(lionWebVersion);
  }

  public Language() {
    this(LionWebVersion.currentVersion);
  }

  public Language(@Nonnull LionWebVersion lionWebVersion, @Nonnull String name) {
    this(lionWebVersion);
    Objects.requireNonNull(name, "name should not be null");
    this.setName(name);
  }

  public Language(@Nonnull String name) {
    this(LionWebVersion.currentVersion);
    Objects.requireNonNull(name, "name should not be null");
    this.setName(name);
  }

  public Language(@Nonnull String name, @Nullable String id, @Nullable String key) {
    this(name);
    this.setID(id);
    this.setKey(key);
  }

  public Language(
      @Nonnull String name, @Nullable String id, @Nullable String key, @Nullable String version) {
    this(name, id, key);
    setVersion(version);
  }

  public Language(@Nonnull String name, @Nullable String id) {
    this(name);
    this.setID(id);
  }

  public Language setName(String name) {
    setPropertyValue("name", name);
    return this;
  }

  public Language setVersion(@Nullable String version) {
    setPropertyValue("version", version);
    return this;
  }

  @Override
  public @NonNull Language setKey(@Nullable String key) {
    setPropertyValue("key", key);
    return this;
  }

  @Override
  public String namespaceQualifier() {
    return getName();
  }

  public @Nonnull List<Language> dependsOn() {
    return this.getReferenceMultipleValue("dependsOn");
  }

  public @Nonnull List<LanguageEntity> getElements() {
    return this.getContainmentMultipleValue("entities");
  }

  public Language addDependency(@Nonnull Language dependency) {
    Objects.requireNonNull(dependency, "dependency should not be null");
    this.addReferenceMultipleValue("dependsOn", ClassifierInstanceUtils.referenceTo(dependency));
    return dependency;
  }

  public <T extends LanguageEntity> T addElement(@Nonnull T element) {
    Objects.requireNonNull(element, "element should not be null");
    this.addContainmentMultipleValue("entities", element);
    element.setParent(this);
    elementsByNameCache = null;
    return element;
  }

  /**
   * Drops the elements-by-name cache, forcing it to be rebuilt on the next lookup.
   *
   * <p>Call this if you rename a {@link LanguageEntity} that has already been added to this
   * language, to avoid stale results from {@link #getElementByName} and the {@code getXByName}
   * family of methods.
   */
  public void invalidateElementsByNameCache() {
    elementsByNameCache = null;
  }

  /**
   * Finds and returns a {@link Concept} by its name from the list of elements in the current
   * language.
   *
   * @param name the name of the desired {@link Concept}; may be null or empty, in which case null
   *     is returned
   * @return the {@link Concept} with the specified name if found, or null if no {@link Concept}
   *     with that name exists
   */
  public @Nullable Concept getConceptByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    LanguageEntity<?> element = getElementByName(name);
    return (element instanceof Concept) ? (Concept) element : null;
  }

  /**
   * Retrieves a {@link Classifier} object from the list of elements by its name.
   *
   * @param name the name of the desired {@link Classifier}; must not be null
   * @return the {@link Classifier} with the specified name if found, or null if no {@link
   *     Classifier} with that name exists
   */
  public @Nullable Classifier<?> getClassifierByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    LanguageEntity<?> element = getElementByName(name);
    return (element instanceof Classifier<?>) ? (Classifier<?>) element : null;
  }

  /**
   * Retrieves an Enumeration object with the specified name.
   *
   * @param name the name of the Enumeration to retrieve; must not be null
   * @return the Enumeration with the specified name, or null if no match is found
   */
  public @Nullable Enumeration getEnumerationByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    LanguageEntity<?> element = getElementByName(name);
    return (element instanceof Enumeration) ? (Enumeration) element : null;
  }

  /**
   * Retrieves a {@link Concept} by its name, ensuring it exists. If no {@link Concept} with the
   * specified name is found, an {@link IllegalArgumentException} is thrown.
   *
   * @param name the name of the desired {@link Concept}; must not be null
   * @return the {@link Concept} with the specified name
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if no {@link Concept} with the specified name is found
   */
  public @Nonnull Concept requireConceptByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    Concept concept = getConceptByName(name);
    if (concept == null) {
      throw new IllegalArgumentException("Concept named " + name + " was not found");
    } else {
      return concept;
    }
  }

  /**
   * Ensures the retrieval of a {@link Classifier} by its name. If no classifier with the specified
   * name exists, an {@link IllegalArgumentException} is thrown.
   *
   * @param name the name of the desired {@link Classifier}; must not be null
   * @return the {@link Classifier} with the specified name
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if no classifier with the specified name is found
   */
  public @Nonnull Classifier<?> requireClassifierByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    Classifier<?> classifier = getClassifierByName(name);
    if (classifier == null) {
      throw new IllegalArgumentException("Classifier named " + name + " was not found");
    } else {
      return classifier;
    }
  }

  /**
   * Ensures the retrieval of an {@link Interface} by its name. If no interface with the specified
   * name exists, an {@link IllegalArgumentException} is thrown.
   *
   * @param name the name of the desired {@link Interface}; must not be null
   * @return the {@link Interface} with the specified name
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if no interface with the specified name is found
   */
  public @Nonnull Interface requireInterfaceByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    Interface interf = getInterfaceByName(name);
    if (interf == null) {
      throw new IllegalArgumentException("Interface named " + name + " was not found");
    } else {
      return interf;
    }
  }

  /**
   * Ensures the retrieval of an {@link Annotation} by its name. If no annotation with the specified
   * name exists, an {@link IllegalArgumentException} is thrown.
   *
   * @param name the name of the desired {@link Annotation}; must not be null
   * @return the {@link Annotation} with the specified name
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if no annotation with the specified name is found
   */
  public @Nonnull Annotation requireAnnotationByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    Annotation annotation = getAnnotationByName(name);
    if (annotation == null) {
      throw new IllegalArgumentException("Annotation named " + name + " was not found");
    } else {
      return annotation;
    }
  }

  /**
   * Ensures the retrieval of a {@link PrimitiveType} by its name. If no primitive type with the
   * specified name exists, an {@link IllegalArgumentException} is thrown.
   *
   * @param name the name of the desired {@link PrimitiveType}; must not be null
   * @return the {@link PrimitiveType} with the specified name
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if no
   */
  public @Nonnull PrimitiveType requirePrimitiveTypeByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    PrimitiveType primitiveType = getPrimitiveTypeByName(name);
    if (primitiveType == null) {
      throw new IllegalArgumentException("PrimitiveType named " + name + " was not found");
    } else {
      return primitiveType;
    }
  }

  /**
   * Ensures the retrieval of a {@link DataType} by its name. If no {@link DataType} with the
   * specified name exists, an {@link IllegalArgumentException} is thrown.
   *
   * @param name the name of the desired {@link DataType}; must not be null
   * @return the {@link DataType} with the specified name
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if no {@link DataType} with the specified name is found
   */
  public @Nonnull DataType<?> requireDataTypeByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    DataType<?> dataType = getDataTypeByName(name);
    if (dataType == null) {
      throw new IllegalArgumentException("DataType named " + name + " was not found");
    } else {
      return dataType;
    }
  }

  /**
   * Ensures the retrieval of a {@link Enumeration} by its name. If no {@link Enumeration} with the
   * specified name exists, an {@link IllegalArgumentException} is thrown.
   *
   * @param name the name of the desired {@link Enumeration}; must not be null
   * @return the {@link Enumeration} with the specified name
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if no {@link Enumeration} with the specified name is found
   */
  public @Nonnull Enumeration requireEnumerationByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    Enumeration enumeration = getEnumerationByName(name);
    if (enumeration == null) {
      throw new IllegalArgumentException("Enumeration named " + name + " was not found");
    } else {
      return enumeration;
    }
  }

  public @Nullable Interface getInterfaceByName(String name) {
    LanguageEntity<?> element = getElementByName(name);
    return (element instanceof Interface) ? (Interface) element : null;
  }

  /**
   * Retrieves an {@link Annotation} object from the list of elements by its name.
   *
   * @param name the name of the desired {@link Annotation}; must not be null
   * @return the {@link Annotation} with the specified name if found, or null if no {@link
   *     Annotation} with that name exists
   */
  public @Nullable Annotation getAnnotationByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    LanguageEntity<?> element = getElementByName(name);
    return (element instanceof Annotation) ? (Annotation) element : null;
  }

  public @Nullable String getName() {
    return this.getPropertyValue("name", String.class);
  }

  @Override
  public @Nullable String getKey() {
    return this.getPropertyValue("key", String.class);
  }

  public @Nullable String getVersion() {
    return this.getPropertyValue("version", String.class);
  }

  public @Nullable LanguageEntity<?> getElementByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    if (elementsByNameCache == null) {
      Map<String, LanguageEntity<?>> cache = new HashMap<>();
      for (LanguageEntity<?> element : getElements()) {
        String n = element.getName();
        if (n != null) {
          cache.put(n, element);
        }
      }
      elementsByNameCache = cache;
    }
    return elementsByNameCache.get(name);
  }

  /**
   * Retrieves a {@link PrimitiveType} by its name from the list of elements.
   *
   * <p>If an element with the specified name exists and is an instance of {@link PrimitiveType}, it
   * is returned. Otherwise, an {@link IllegalArgumentException} is thrown if the element exists but
   * is not a {@link PrimitiveType}. If no element with the specified name exists, null is returned.
   *
   * @param name the name of the desired {@link PrimitiveType}; must not be null
   * @return the {@link PrimitiveType} with the specified name if found and valid, or null if no
   *     such element exists
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if an element with the specified name exists but is not a
   *     {@link PrimitiveType}
   */
  public @Nullable PrimitiveType getPrimitiveTypeByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    LanguageEntity<?> element = this.getElementByName(name);
    if (element == null) {
      return null;
    }
    if (element instanceof PrimitiveType) {
      return (PrimitiveType) element;
    } else {
      throw new IllegalArgumentException("Element " + name + " is not a PrimitiveType");
    }
  }

  /**
   * Retrieves a {@link DataType} by its name from the list of elements. If an element with the
   * specified name exists and is an instance of {@link DataType}, it is returned. If the element
   * exists but is not a {@link DataType}, an {@link IllegalArgumentException} is thrown. If no
   * element with the specified name exists, null is returned.
   *
   * @param name the name of the desired {@link DataType}; must not be null
   * @return the {@link DataType} with the specified name if found and valid, or null if no such
   *     element exists
   * @throws NullPointerException if the name is null
   * @throws IllegalArgumentException if an element with the specified name exists but is not a
   *     {@link DataType}
   */
  public @Nullable DataType<?> getDataTypeByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    LanguageEntity<?> element = this.getElementByName(name);
    if (element == null) {
      return null;
    }
    if (element instanceof DataType) {
      return (DataType<?>) element;
    } else {
      throw new IllegalArgumentException("Element " + name + " is not a DataType");
    }
  }

  @Override
  public Concept getClassifier() {
    return LionCore.getLanguage(getLionWebVersion());
  }

  @Override
  public String toString() {
    return super.toString() + "{" + "name=" + getName() + "}";
  }

  public List<PrimitiveType> getPrimitiveTypes() {
    return this.getElements().stream()
        .filter(e -> e instanceof PrimitiveType)
        .map(e -> (PrimitiveType) e)
        .collect(Collectors.toList());
  }

  public boolean isValid() {
    return new LanguageValidator().isValid(this);
  }

  public @Nonnull ValidationResult validate() {
    return new LanguageValidator().validate(this);
  }

  /**
   * Retrieves a list of all elements that are instances of StructuredDataType.
   *
   * @return a non-null list of StructuredDataType objects filtered from the available elements.
   */
  public @Nonnull List<StructuredDataType> getStructuredDataTypes() {
    return getElements().stream()
        .filter(e -> e instanceof StructuredDataType)
        .map(e -> (StructuredDataType) e)
        .collect(Collectors.toList());
  }

  /**
   * Retrieves a list of Concept objects from the underlying elements.
   *
   * @return a non-null list containing all elements filtered and cast as Concept objects
   */
  public @Nonnull List<Concept> getConcepts() {
    return getElements().stream()
        .filter(e -> e instanceof Concept)
        .map(e -> (Concept) e)
        .collect(Collectors.toList());
  }

  /**
   * Retrieves a list of elements filtered to include only instances of Interface.
   *
   * @return a non-null list of Interface objects extracted from the elements.
   */
  public @Nonnull List<Interface> getInterfaces() {
    return getElements().stream()
        .filter(e -> e instanceof Interface)
        .map(e -> (Interface) e)
        .collect(Collectors.toList());
  }

  /**
   * Retrieves a list of annotation definitions from the current elements.
   *
   * @return a list of {@link Annotation} objects collected from the elements
   */
  public @Nonnull List<Annotation> getAnnotationDefinitions() {
    return getElements().stream()
        .filter(e -> e instanceof Annotation)
        .map(e -> (Annotation) e)
        .collect(Collectors.toList());
  }

  /**
   * Retrieves a list of all Enumeration instances from the collection of elements.
   *
   * @return a non-null list of Enumeration objects extracted and filtered from the elements.
   */
  public @Nonnull List<Enumeration> getEnumerations() {
    return getElements().stream()
        .filter(e -> e instanceof Enumeration)
        .map(e -> (Enumeration) e)
        .collect(Collectors.toList());
  }

  /**
   * The {@link LanguageVersion} identifying this language.
   *
   * @throws NullPointerException if the key or the version of this language is null
   */
  public @Nonnull LanguageVersion toLanguageVersion() {
    Objects.requireNonNull(getVersion(), "Language version should not be null");
    Objects.requireNonNull(getKey(), "Language key should not be null");
    return LanguageVersion.of(getKey(), getVersion());
  }
}
