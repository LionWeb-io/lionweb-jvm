package io.lionweb.language;

import io.lionweb.LionWebVersion;
import io.lionweb.model.impl.M3Node;
import io.lionweb.serialization.data.MetaPointer;
import java.util.*;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * This represents a group of elements that shares some characteristics.
 *
 * <p>For example, Dated and Invoice could be both AbstractConcepts, while having different levels
 * of tightness in the groups.
 *
 * @see org.eclipse.emf.ecore.EClass Ecore equivalent <i>EClass</i> (which is used both for classes
 *     and interfaces)
 * @see <a
 *     href="http://127.0.0.1:63320/node?ref=r%3A00000000-0000-4000-0000-011c89590292%28jetbrains.mps.lang.structure.structure%29%2F1169125787135">MPS
 *     equivalent <i>AbstractConceptDeclaration</i> in local MPS</a>
 * @see org.jetbrains.mps.openapi.language.SAbstractConcept MPS equivalent <i>SAbstractConcept</i>
 *     in SModel
 */
// The raw bound of T is part of the public API: making it M3Node<?> would break subclasses
// declared with a raw bound.
@SuppressWarnings("rawtypes")
public abstract class Classifier<T extends M3Node> extends LanguageEntity<T>
    implements NamespaceProvider {

  /*
   * Caches for allFeatures() and its filtered variants. They depend not only on this classifier
   * but also on its ancestors (and on the keys of the features and of their languages), so they
   * are validated against a global counter of M3 modifications (see
   * M3Node#m3ModificationCount()). When the counter differs from the one recorded when the caches
   * were filled, all of them are discarded.
   */
  private long cachesModificationCount = -1;
  private boolean featuresCacheFrozen = false;
  private List<Feature<?>> cachedAllFeatures = null;
  private List<Property> cachedAllProperties = null;
  private List<Containment> cachedAllContainments = null;
  private List<Reference> cachedAllReferences = null;
  private List<Link<?>> cachedAllLinks = null;

  public Classifier() {
    super();
  }

  public Classifier(@Nonnull LionWebVersion lionWebVersion) {
    super(lionWebVersion);
  }

  public Classifier(@Nullable Language language, @Nullable String name, @Nonnull String id) {
    super(language, name, id);
  }

  public @Nullable Feature getFeatureByName(@Nonnull String name) {
    Objects.requireNonNull(name, "name should not be null");
    for (Feature<?> feature : allFeatures()) {
      if (name.equals(feature.getName())) return feature;
    }
    return null;
  }

  public abstract @Nonnull List<Classifier<?>> directAncestors();

  /**
   * Finds all ancestors. Works even for invalid inheritance hierarchies (i.e. containing loops).
   *
   * @return All direct or indirect/transitive ancestors.
   */
  public @Nonnull Set<Classifier<?>> allAncestors() {
    Set<Classifier<?>> result = new LinkedHashSet<>();
    Set<Classifier<?>> ancestors = new HashSet<>(directAncestors());

    while (!ancestors.isEmpty()) {
      for (Classifier<?> a : new HashSet<>(ancestors)) {
        ancestors.remove(a);
        if (result.add(a)) {
          ancestors.addAll(a.directAncestors());
        }
      }
    }

    return result;
  }

  /**
   * Finds all interface ancestors. Works even for invalid inheritance hierarchies (i.e. containing
   * loops). Note that this method only consider the interface ancestors, it does not consider
   * extended concepts and their interface ancestors.
   */
  public @Nonnull Set<Interface> allInterfaceAncestors() {
    Set<Interface> result = new LinkedHashSet<>();
    Set<Interface> ancestors = new HashSet<>();
    for (Classifier<?> c : directAncestors()) {
      if (c instanceof Interface) {
        ancestors.add((Interface) c);
      }
    }

    while (!ancestors.isEmpty()) {
      for (Interface a : new HashSet<>(ancestors)) {
        ancestors.remove(a);
        if (result.add(a)) {
          ancestors.addAll(a.getExtendedInterfaces());
        }
      }
    }

    return result;
  }

  /**
   * Verify the caches are still valid, discarding them if any M3 element has been modified since
   * they were computed. On the hit path this costs a single long comparison.
   */
  private void validateCaches() {
    long current = m3ModificationCount();
    if (cachesModificationCount != current && !featuresCacheFrozen) {
      invalidateFeaturesCache();
      cachesModificationCount = current;
    }
  }

  public @Nonnull List<Feature<?>> allFeatures() {
    validateCaches();
    if (cachedAllFeatures == null) {
      // TODO Should this return features which are overriden?
      // TODO Should features be returned in a particular order?
      List<Feature<?>> result = new ArrayList<>(this.getFeatures());
      combineFeatures(result, this.inheritedFeatures());
      cachedAllFeatures = Collections.unmodifiableList(result);
    }

    return cachedAllFeatures;
  }

  public abstract @Nonnull List<Feature<?>> inheritedFeatures();

  /**
   * Declare that neither this classifier nor its ancestors will be modified anymore, so that the
   * results of {@link #allFeatures()} and related methods can be cached permanently, instead of
   * being recomputed after any modification to any M3 element. This is used for classifiers which
   * are effectively immutable, such as the ones of LionCore, whose features are accessed
   * continuously while building or deserializing languages.
   *
   * <p>Modifying a classifier with a frozen features cache, or one of its ancestors, leads to stale
   * results, unless {@link #invalidateFeaturesCache()} is called explicitly.
   */
  public void freezeFeaturesCache() {
    this.featuresCacheFrozen = true;
  }

  public @Nonnull List<Property> allProperties() {
    validateCaches();
    if (cachedAllProperties == null) {
      cachedAllProperties = filterFeatures(Property.class);
    }
    return cachedAllProperties;
  }

  public @Nonnull List<Containment> allContainments() {
    validateCaches();
    if (cachedAllContainments == null) {
      cachedAllContainments = filterFeatures(Containment.class);
    }
    return cachedAllContainments;
  }

  public @Nonnull List<Reference> allReferences() {
    validateCaches();
    if (cachedAllReferences == null) {
      cachedAllReferences = filterFeatures(Reference.class);
    }
    return cachedAllReferences;
  }

  public @Nonnull List<Link<?>> allLinks() {
    validateCaches();
    if (cachedAllLinks == null) {
      List<Link<?>> links = new ArrayList<>();
      for (Feature<?> f : allFeatures()) {
        if (f instanceof Link) {
          links.add((Link<?>) f);
        }
      }
      cachedAllLinks = Collections.unmodifiableList(links);
    }
    return cachedAllLinks;
  }

  // TODO should this expose an immutable list to force users to use methods on this class
  //      to modify the collection?
  public @Nonnull List<Feature<?>> getFeatures() {
    return this.getContainmentMultipleValue("features");
  }

  public T addFeature(@Nonnull Feature<?> feature) {
    Objects.requireNonNull(feature, "feature should not be null");
    this.addContainmentMultipleValue("features", feature);
    feature.setParent(this);
    return self();
  }

  /**
   * Adds a property to the classifier with the specified name, type, and multiplicity.
   *
   * <p>The method enforces that the multiplicity does not allow multiple values. If multiple values
   * are specified, an {@link IllegalArgumentException} is thrown. The new property is created with
   * the given parameters and added as a feature to the classifier.
   *
   * @param name the name of the property to add; must not be null
   * @param type the data type of the property to add; must not be null
   * @param multiplicity the multiplicity of the property, determining whether it is optional; must
   *     not be null and must not allow multiple values
   * @return the current instance of the classifier, allowing method chaining
   * @throws NullPointerException if any of the provided parameters are null
   * @throws IllegalArgumentException if the provided multiplicity allows multiple values
   */
  public T addProperty(
      @Nonnull String name, @Nonnull DataType<?> type, @Nonnull Multiplicity multiplicity) {
    Objects.requireNonNull(name, "name should not be null");
    Objects.requireNonNull(type, "type should not be null");
    Objects.requireNonNull(multiplicity, "multiplicity should not be null");
    if (multiplicity.isMultiple()) {
      throw new IllegalArgumentException("Multiple values are not supported for properties");
    }

    Property property = new Property(this.getLionWebVersion(), name);
    property.setType(type);
    property.setOptional(multiplicity.isOptional());
    addFeature(property);
    return self();
  }

  /**
   * Adds a property to the classifier with the specified name and type. The property is added with
   * a default multiplicity of {@code Multiplicity.REQUIRED}.
   *
   * @param name the name of the property to add; must not be null
   * @param type the data type of the property to add; must not be null
   * @return the current instance of the classifier, allowing method chaining
   */
  public T addProperty(@Nonnull String name, @Nonnull DataType<?> type) {
    return addProperty(name, type, Multiplicity.REQUIRED);
  }

  /**
   * Adds a containment feature to the classifier with the specified name, type, and multiplicity.
   *
   * @param name the name of the containment feature to add; must not be null
   * @param type the type of the containment feature to add; must not be null
   * @param multiplicity the multiplicity of the containment feature to add, determining whether it
   *     is optional and/or allows multiple values; must not be null
   * @return the current instance of the classifier, allowing method chaining
   */
  public T addContainment(
      @Nonnull String name, @Nonnull Classifier<?> type, @Nonnull Multiplicity multiplicity) {
    Objects.requireNonNull(name, "name should not be null");
    Objects.requireNonNull(type, "type should not be null");
    Objects.requireNonNull(multiplicity, "multiplicity should not be null");
    Containment containment = new Containment(this.getLionWebVersion(), name);
    containment.setType(type);
    containment.setOptional(multiplicity.isOptional());
    containment.setMultiple(multiplicity.isMultiple());
    addFeature(containment);
    return self();
  }

  /**
   * Adds a containment feature to the classifier with the specified name and type. The containment
   * feature is added with a default multiplicity of {@code Multiplicity.REQUIRED}.
   *
   * @param name the name of the containment feature to add; must not be null
   * @param type the type of the containment feature to add; must not be null
   * @return the current instance of the classifier, allowing method chaining
   */
  public T addContainment(@Nonnull String name, @Nonnull Classifier<?> type) {
    return addContainment(name, type, Multiplicity.REQUIRED);
  }

  /**
   * Adds a reference feature to the classifier with the specified name, type, and multiplicity.
   *
   * @param name the name of the reference to add; must not be null
   * @param type the classifier defining the type of the reference; must not be null
   * @param multiplicity the multiplicity of the reference, determining whether it is optional
   *     and/or allows multiple values; must not be null
   * @return the current instance of the classifier, allowing method chaining
   * @throws NullPointerException if any of the provided parameters are null
   */
  public T addReference(
      @Nonnull String name, @Nonnull Classifier<?> type, @Nonnull Multiplicity multiplicity) {
    Objects.requireNonNull(name, "name should not be null");
    Objects.requireNonNull(type, "type should not be null");
    Objects.requireNonNull(multiplicity, "multiplicity should not be null");
    Reference reference = new Reference(this.getLionWebVersion(), name);
    reference.setType(type);
    reference.setOptional(multiplicity.isOptional());
    reference.setMultiple(multiplicity.isMultiple());
    addFeature(reference);
    return self();
  }

  /**
   * Adds a reference feature to the classifier with the specified name and type. The reference is
   * added with a default multiplicity of {@code Multiplicity.REQUIRED}.
   *
   * @param name the name of the reference to add; must not be null
   * @param type the classifier defining the type of the reference; must not be null
   * @return the current instance of the classifier, allowing method chaining
   * @throws NullPointerException if any of the provided parameters are null
   */
  public T addReference(@Nonnull String name, @Nonnull Classifier<?> type) {
    return addReference(name, type, Multiplicity.REQUIRED);
  }

  public void removeFeature(@Nonnull Feature<?> feature) {
    Objects.requireNonNull(feature, "feature should not be null");
    if (!getFeatures().contains(feature)) {
      throw new IllegalArgumentException("The given feature does not belong to this concept");
    }
    this.removeChild(feature);
  }

  @Override
  public String namespaceQualifier() {
    return this.qualifiedName();
  }

  public @Nullable Property getPropertyByID(@Nonnull String propertyId) {
    Objects.requireNonNull(propertyId, "propertyId should not be null");
    for (Feature<?> f : allFeatures()) {
      if (f instanceof Property && propertyId.equals(f.getID())) return (Property) f;
    }
    return null;
  }

  public @Nullable Property getPropertyByName(@Nonnull String propertyName) {
    Objects.requireNonNull(propertyName, "propertyName should not be null");
    for (Feature<?> f : allFeatures()) {
      if (f instanceof Property && propertyName.equals(f.getName())) return (Property) f;
    }
    return null;
  }

  public @Nullable Containment getContainmentByID(@Nonnull String containmentID) {
    Objects.requireNonNull(containmentID, "containmentID should not be null");
    for (Feature<?> f : allFeatures()) {
      if (f instanceof Containment && containmentID.equals(f.getID())) return (Containment) f;
    }
    return null;
  }

  /**
   * Retrieves a {@link Containment} object from the list of features based on a specified key. It
   * considers also inherited features.
   *
   * @param containmentKey the key of the desired Containment; it must not be null
   * @return the {@link Containment} object with the specified key if found, or null if no matching
   *     Containment is found
   */
  public @Nullable Containment getContainmentByKey(@Nonnull String containmentKey) {
    Objects.requireNonNull(containmentKey, "containmentKey should not be null");
    for (Feature<?> f : allFeatures()) {
      if (f instanceof Containment && containmentKey.equals(((Containment) f).getKey()))
        return (Containment) f;
    }
    return null;
  }

  public @Nullable Containment getContainmentByName(@Nonnull String containmentName) {
    Objects.requireNonNull(containmentName, "containmentName should not be null");
    for (Feature<?> f : allFeatures()) {
      if (f instanceof Containment && containmentName.equals(f.getName())) return (Containment) f;
    }
    return null;
  }

  public @Nullable Reference getReferenceByID(@Nonnull String referenceID) {
    Objects.requireNonNull(referenceID, "referenceID should not be null");
    for (Feature<?> f : allFeatures()) {
      if (f instanceof Reference && referenceID.equals(f.getID())) return (Reference) f;
    }
    return null;
  }

  public @Nullable Reference getReferenceByName(@Nonnull String referenceName) {
    Objects.requireNonNull(referenceName, "referenceName should not be null");
    for (Feature<?> f : allFeatures()) {
      if (f instanceof Reference && referenceName.equals(f.getName())) return (Reference) f;
    }
    return null;
  }

  /**
   * This method retrieves a {@link Property} object by its name from the list of features. It
   * considers also inherited features. If the property with the given name is not found, an {@link
   * IllegalArgumentException} is thrown.
   *
   * @param propertyName the name of the property to retrieve; must not be null
   * @return the {@link Property} object with the specified name if it exists; never null
   * @throws IllegalArgumentException if no property with the given name is found
   * @throws NullPointerException if the provided property name is null
   */
  public @Nonnull Property requirePropertyByName(@Nonnull String propertyName) {
    Property property = getPropertyByName(propertyName);
    if (property == null) {
      throw new IllegalArgumentException(
          "Property " + propertyName + " not found in Classifier " + getName());
    }
    return property;
  }

  public @Nonnull Containment requireContainmentByName(@Nonnull String containmentName) {
    Containment containment = getContainmentByName(containmentName);
    if (containment == null) {
      throw new IllegalArgumentException(
          "Containment " + containmentName + " not found in Classifier " + getName());
    }
    return containment;
  }

  public @Nonnull Reference requireReferenceByName(@Nonnull String referenceName) {
    Reference reference = getReferenceByName(referenceName);
    if (reference == null) {
      throw new IllegalArgumentException(
          "Reference " + referenceName + " not found in Classifier " + getName());
    }
    return reference;
  }

  public @Nullable Link getLinkByName(@Nonnull String linkName) {
    Objects.requireNonNull(linkName, "linkName should not be null");
    for (Feature<?> f : allFeatures()) {
      if (f instanceof Link && linkName.equals(f.getName())) return (Link) f;
    }
    return null;
  }

  public @Nullable Property getPropertyByMetaPointer(MetaPointer metaPointer) {

    return this.allProperties().stream()
        .filter(p -> p.toMetaPointer().equals(metaPointer))
        .findFirst()
        .orElse(null);
  }

  public @Nullable Containment getContainmentByMetaPointer(MetaPointer metaPointer) {
    return this.allContainments().stream()
        .filter(p -> p.toMetaPointer().equals(metaPointer))
        .findFirst()
        .orElse(null);
  }

  public @Nullable Reference getReferenceByMetaPointer(MetaPointer metaPointer) {
    return this.allReferences().stream()
        .filter(p -> p.toMetaPointer().equals(metaPointer))
        .findFirst()
        .orElse(null);
  }

  protected void combineFeatures(List<Feature<?>> featuresA, List<Feature<?>> featuresB) {
    Set<MetaPointer> existingMetapointers = new HashSet<>();
    for (Feature<?> f : featuresA) {
      existingMetapointers.add(f.toMetaPointer());
    }
    for (Feature<?> f : featuresB) {
      MetaPointer metaPointer = f.toMetaPointer();
      if (!existingMetapointers.contains(metaPointer)) {
        existingMetapointers.add(metaPointer);
        featuresA.add(f);
      }
    }
  }

  /**
   * Discard the cached features of this classifier. Note that it is normally not necessary to call
   * this method, as caches are automatically invalidated whenever any M3 element is modified
   * through the M3Node API.
   */
  protected void invalidateFeaturesCache() {
    this.cachedAllFeatures = null;
    this.cachedAllProperties = null;
    this.cachedAllContainments = null;
    this.cachedAllReferences = null;
    this.cachedAllLinks = null;
  }

  private <F extends Feature<?>> List<F> filterFeatures(Class<F> featureClass) {
    List<F> result = new ArrayList<>();
    for (Feature<?> f : allFeatures()) {
      if (featureClass.isInstance(f)) {
        result.add(featureClass.cast(f));
      }
    }
    return Collections.unmodifiableList(result);
  }

  @SuppressWarnings("unchecked")
  private T self() {
    return (T) this;
  }
}
