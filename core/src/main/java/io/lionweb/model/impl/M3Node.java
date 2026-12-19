package io.lionweb.model.impl;

import static io.lionweb.model.ClassifierInstanceUtils.*;

import io.lionweb.LionWebVersion;
import io.lionweb.language.*;
import io.lionweb.model.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Base class to help implements Node in the language package.
 *
 * <p>Other libraries could implement Node differently, for example based on reflection. However,
 * this is outside the scope of this library. This library should provide a solid, basic dependency
 * to be used by other implementation and it should be as reusable, basic, and unopinionated as
 * possible.
 *
 * <p>Each M3Node is connected to a specific version of lionWebVersion, as these elements may behave
 * differently depending on the version of LionWeb they are representing.
 */
// The raw bound of T is part of the public API: making it M3Node<?> would break subclasses
// declared with a raw bound.
@SuppressWarnings("rawtypes")
public abstract class M3Node<T extends M3Node> extends AbstractNode
    implements Node, HasSettableParent, HasSettableID {
  private final @Nonnull LionWebVersion lionWebVersion;
  private @Nullable String id;
  private @Nullable ClassifierInstance<?> parent;

  // We use as keys of these maps the name of the features and not the IDs.
  // The reason why we do that, is to avoid a circular dependency as the classes for defining
  // language
  // elements are inheriting from this class.
  private final Map<String, Object> propertyValues = new HashMap<>();
  private final Map<String, List<Node>> containmentValues = new HashMap<>();
  private final Map<String, List<ReferenceValue>> referenceValues = new HashMap<>();

  /**
   * Global counter of the modifications to M3 elements which could affect derived information
   * computed from them, such as the features of a Classifier, including the inherited ones (see
   * {@link Classifier#allFeatures()}). Such derived information depends on other M3 elements (e.g.,
   * ancestors), so it is cached together with the value of this counter at the time of computation,
   * and considered stale as soon as the counter changes. Checking a cache therefore costs only a
   * single comparison, and no observers or back-references need to be maintained.
   *
   * <p>Any change to containments or references of an M3 element, or to the properties which
   * contribute to the identity of features (key and version), increments the counter. Other changes
   * (e.g., names) do not.
   */
  private static final AtomicLong M3_MODIFICATION_COUNT = new AtomicLong();

  /**
   * Return the current value of the global M3 modification counter. Internal API: it is meant to be
   * used to validate caches of information derived from M3 elements.
   */
  protected static long m3ModificationCount() {
    return M3_MODIFICATION_COUNT.get();
  }

  /** Signal that an M3 element has been modified, invalidating all derived caches. */
  protected static void m3Modified() {
    M3_MODIFICATION_COUNT.incrementAndGet();
  }

  private static boolean isPropertyRelevantForCaches(String propertyName) {
    return "key".equals(propertyName) || "version".equals(propertyName);
  }

  protected M3Node() {
    this.lionWebVersion = LionWebVersion.currentVersion;
  }

  protected M3Node(@Nonnull LionWebVersion lionWebVersion) {
    Objects.requireNonNull(lionWebVersion, "lionWebVersion should not be null");
    this.lionWebVersion = lionWebVersion;
  }

  /**
   * The ID can be _temporarily_ left to null, but _eventually_ it should be not null, so we are
   * preventing assigning null to it (see https://github.com/LionWeb-io/lionweb-jvm/pull/234).
   */
  @Override
  public @Nonnull T setID(@Nonnull String id) {
    Objects.requireNonNull(id, "id should not be null");
    this.id = id;
    return self();
  }

  @Override
  public T setParent(ClassifierInstance<?> parent) {
    this.parent = parent;
    this.partitionObserverRegistered(
        this.parent == null ? null : this.parent.registeredPartitionObserver());
    return self();
  }

  @Override
  @Nullable
  public ClassifierInstance<?> getParent() {
    return parent;
  }

  @Override
  public @Nullable Object getPropertyValue(@Nonnull Property property) {
    Objects.requireNonNull(property, "property should not be null");
    if (!getClassifier().allProperties().contains(property)) {
      throw new IllegalArgumentException("Property not belonging to this concept: " + property);
    }
    return propertyValues.get(property.getName());
  }

  /**
   * This internal method uses a property name and not a property or the property id because of a
   * circular dependency problem present for nodes representing M3 elements.
   */
  protected <V> @Nullable V getPropertyValue(
      @Nonnull String propertyName, @Nonnull Class<V> clazz, @Nullable V defaultValue) {
    Object value = propertyValues.get(propertyName);
    if (value == null) {
      return defaultValue;
    } else {
      return clazz.cast(value);
    }
  }

  protected <V> V getPropertyValue(String propertyName, Class<V> clazz) {
    return getPropertyValue(propertyName, clazz, null);
  }

  @Override
  public void setPropertyValue(@Nonnull Property property, @Nullable Object value) {
    Objects.requireNonNull(property, "property should not be null");
    if (!getClassifier().allProperties().contains(property)) {
      throw new IllegalArgumentException("Property not belonging to this concept");
    }
    setPropertyValue(property.getName(), value);
  }

  protected void setPropertyValue(String propertyName, Object value) {
    Object oldValue = null;
    if (partitionObserverCache != null) {
      oldValue = getPropertyValue(getClassifier().getPropertyByName(propertyName));
    }
    propertyValues.put(propertyName, value);
    if (isPropertyRelevantForCaches(propertyName)) {
      m3Modified();
    }
    if (partitionObserverCache != null && !Objects.equals(oldValue, value)) {
      partitionObserverCache.propertyChanged(
          this, getClassifier().getPropertyByName(propertyName), oldValue, value);
    }
  }

  @Override
  public @Nonnull List<Node> getChildren(@Nonnull Containment containment) {
    Objects.requireNonNull(containment, "containment should not be null");
    if (!getClassifier().allContainments().contains(containment)) {
      throw new IllegalArgumentException("Containment not belonging to this concept");
    }
    return containmentValues.getOrDefault(containment.getName(), List.of());
  }

  @Override
  public void addChild(@Nonnull Containment containment, @Nonnull Node child) {
    Objects.requireNonNull(containment, "containment should not be null");
    Objects.requireNonNull(child, "child should not be null");
    if (!getClassifier().allContainments().contains(containment)) {
      throw new IllegalArgumentException("Containment not belonging to this concept");
    }
    if (containment.isMultiple()) {
      addContainmentMultipleValue(containment.getName(), child);
    } else {
      throw new UnsupportedOperationException(
          "There are not containments which are not multiple in LionCore, so this "
              + "is not supported at the moment");
    }
  }

  @Override
  public void addChild(@Nonnull Containment containment, @Nonnull Node child, int index) {
    Objects.requireNonNull(containment, "containment should not be null");
    Objects.requireNonNull(child, "child should not be null");
    if (index < 0) {
      throw new IllegalArgumentException("Index cannot be negative");
    }
    if (!getClassifier().allContainments().contains(containment)) {
      throw new IllegalArgumentException("Containment not belonging to this concept");
    }
    if (containment.isMultiple()) {
      addContainmentMultipleValue(containment.getName(), child, index);
    } else {
      throw new UnsupportedOperationException(
          "There are not containments which are not multiple in LionCore, so this "
              + "is not supported at the moment");
    }
  }

  @Override
  @SuppressWarnings("ReferenceEquality")
  public void removeChild(@Nonnull Node child) {
    Objects.requireNonNull(child, "child should not be null");
    if (child.getParent() != this) {
      throw new IllegalArgumentException(
          "Cannot remove the given child, as this node it is not its parent");
    }
    /*
     * Note that, if the parent of the child is equal to this, it means the parent
     * is not null, and therefore child.getContainmentFeature should not be null.
     * Most implementation of the method (including the default one in Node) would
     * either return a proper value or throw an exception to signal the inconsistency,
     * so the extra check for containment not to be null is out of caution and to report
     * the inconsistency, if somehow this has not been done by getContainmentFeature
     */
    Containment containment = child.getContainmentFeature();
    if (containment == null) {
      throw new IllegalStateException(
          "If the parent is not null, the containment containment should not be null");
    }

    List<Node> children = containmentValues.get(containment.getName());
    int index = children.indexOf(child);
    children.remove(child);
    m3Modified();
    if (child instanceof HasSettableParent) {
      ((HasSettableParent) child).setParent(null);
    }
    if (partitionObserverCache != null) {
      partitionObserverCache.childRemoved(this, containment, index, child);
    }
  }

  @Nonnull
  @Override
  public List<ReferenceValue> getReferenceValues(@Nonnull Reference reference) {
    Objects.requireNonNull(reference, "reference should not be null");
    if (!getClassifier().allReferences().contains(reference)) {
      throw new IllegalArgumentException("Reference not belonging to this concept");
    }
    return referenceValues.getOrDefault(reference.getName(), List.of());
  }

  /**
   * Adds a {@link ReferenceValue} to the specified {@link Reference}. If the reference is multiple,
   * the value is appended to the existing values. Otherwise, it sets the single reference value,
   * replacing any previous value.
   *
   * @param reference the reference to which the {@link ReferenceValue} will be added; must not be
   *     null
   * @param referenceValue the value to add to the reference; can be null
   * @return an integer indicating the index of the newly added value if the reference is multiple,
   *     which is always 0 if the reference is single
   * @throws NullPointerException if the reference is null
   * @throws IllegalArgumentException if the reference does not belong to the concept associated
   *     with the node
   */
  @Override
  public int addReferenceValue(
      @Nonnull Reference reference, @Nullable ReferenceValue referenceValue) {
    Objects.requireNonNull(reference, "reference should not be null");
    if (!getClassifier().allReferences().contains(reference)) {
      throw new IllegalArgumentException("Reference not belonging to this concept: " + reference);
    }
    if (reference.isMultiple()) {
      return addReferenceMultipleValue(reference.getName(), referenceValue);
    } else {
      setReferenceSingleValue(reference.getName(), referenceValue);
      return 0;
    }
  }

  @Override
  public int addReferenceValue(
      @Nonnull Reference reference, int index, @Nullable ReferenceValue referenceValue) {
    Objects.requireNonNull(reference, "reference should not be null");
    if (!getClassifier().allReferences().contains(reference)) {
      throw new IllegalArgumentException("Reference not belonging to this concept: " + reference);
    }
    if (reference.isMultiple()) {
      return addReferenceMultipleValue(reference.getName(), index, referenceValue);
    } else {
      if (index != 0) {
        throw new IllegalArgumentException("Index must be 0 for single references");
      }
      setReferenceSingleValue(reference.getName(), referenceValue);
      return 0;
    }
  }

  @Override
  public void setReferenceValues(
      @Nonnull Reference reference, @Nonnull List<? extends ReferenceValue> values) {
    Objects.requireNonNull(reference, "reference should not be null");
    if (!getClassifier().allReferences().contains(reference)) {
      throw new IllegalArgumentException("Reference not belonging to this concept");
    }
    if (partitionObserverCache != null) {
      List<ReferenceValue> current = referenceValues.getOrDefault(reference.getName(), List.of());
      for (int i = 0; i < current.size(); i++) {
        partitionObserverCache.referenceValueRemoved(this, reference, i, current.get(i));
      }
    }
    // The list is stored as given, without copying it, as it has always been
    @SuppressWarnings("unchecked")
    List<ReferenceValue> valuesToStore = (List<ReferenceValue>) values;
    referenceValues.put(reference.getName(), valuesToStore);
    m3Modified();
    if (partitionObserverCache != null) {
      int i = 0;
      for (ReferenceValue value : values) {
        partitionObserverCache.referenceValueAdded(this, reference, i, value);
        i++;
      }
    }
  }

  /**
   * Sets the referred node for a specific reference at a given index. Updates the reference values
   * and notifies observers if the referred node changes.
   *
   * @param reference the reference for which the node is being set; must not be null
   * @param index the index in the reference's list of values to update
   * @param referredNode the new node to be referred; can be null
   * @throws IllegalArgumentException if the index is out of bounds
   */
  @Override
  public void setReferred(@Nonnull Reference reference, int index, @Nullable Node referredNode) {
    doSetReferred(reference, index, referredNode);
    m3Modified();
  }

  @Override
  public void removeChild(@Nonnull Containment containment, int index) {
    super.removeChild(containment, index);
    m3Modified();
  }

  @Override
  public void removeReferenceValue(@Nonnull Reference reference, int index) {
    super.removeReferenceValue(reference, index);
    m3Modified();
  }

  @Override
  public void removeReferenceValue(
      @Nonnull Reference reference, @Nullable ReferenceValue referenceValue) {
    super.removeReferenceValue(reference, referenceValue);
    m3Modified();
  }

  /**
   * Updates the resolve information for a specific reference at a given index. Notifies observers
   * of changes if applicable.
   *
   * @param reference the reference for which the resolve information is being set; must not be null
   * @param index the index in the reference's list of values to update
   * @param resolveInfo the new resolve information to be set; can be null
   * @throws IllegalArgumentException if the index is out of bounds
   */
  @Override
  public void setResolveInfo(
      @Nonnull Reference reference, int index, @Nullable String resolveInfo) {
    doSetResolveInfo(reference, index, resolveInfo);
  }

  @Nullable
  @Override
  public String getID() {
    return id;
  }

  @Override
  public String toString() {
    return this.getClass().getSimpleName() + "[" + this.getID() + "]";
  }

  // The type parameter lets subclasses avoid a cast; removing it would change this protected API.
  @SuppressWarnings({"TypeParameterUnusedInFormals", "unchecked"})
  protected <V extends Node> V getReferenceSingleValue(String linkName) {
    if (referenceValues.containsKey(linkName)) {
      List<ReferenceValue> values = referenceValues.get(linkName);
      if (values.isEmpty()) {
        return null;
      } else if (values.size() == 1) {
        return (V) (values.get(0).getReferred());
      } else {
        throw new IllegalStateException();
      }
    } else {
      return null;
    }
  }

  @SuppressWarnings("unchecked")
  protected <V extends Node> List<V> getContainmentMultipleValue(String linkName) {
    if (containmentValues.containsKey(linkName)) {
      List<V> values = (List<V>) containmentValues.get(linkName);
      return values;
    } else {
      return List.of();
    }
  }

  @SuppressWarnings("unchecked")
  protected <V extends Node> List<V> getReferenceMultipleValue(String linkName) {
    if (referenceValues.containsKey(linkName)) {
      List<V> values =
          (List<V>)
              referenceValues.get(linkName).stream()
                  .map(rv -> rv.getReferred())
                  .collect(Collectors.toList());
      return values;
    } else {
      return List.of();
    }
  }

  /*
   * This method could be invoked by the language elements classes before the LionCore language
   * has been built, therefore we cannot look for the definition of the features to verify they
   * exist. We instead just trust a link with that name to exist.
   */
  protected void setReferenceSingleValue(@Nonnull String linkName, @Nullable ReferenceValue value) {
    if (value == null) {
      if (partitionObserverCache != null) {
        List<ReferenceValue> removed = referenceValues.get(linkName);
        if (removed.size() > 1) {
          throw new IllegalStateException();
        }
        if (removed.size() == 1) {
          partitionObserverCache.referenceValueRemoved(
              this, getClassifier().getReferenceByName(linkName), 0, removed.get(0));
        }
      }
      referenceValues.remove(linkName);
      m3Modified();
    } else {
      referenceValues.put(linkName, new ArrayList<>(Arrays.asList(value)));
      m3Modified();
      if (partitionObserverCache != null) {
        partitionObserverCache.referenceValueAdded(
            this, getClassifier().getReferenceByName(linkName), 0, value);
      }
    }
  }

  /**
   * Adding a null value or a value already contained, do not produce any change.
   *
   * @return return true if the addition produced a change
   */
  // A node can be contained only once: we look for the very same instance
  @SuppressWarnings("ReferenceEquality")
  protected boolean addContainmentMultipleValue(@Nonnull String linkName, Node value) {
    if (value == null) {
      return false;
    }
    if (getContainmentMultipleValue(linkName).stream().anyMatch(e -> e == value)) {
      return false;
    }
    ((M3Node<?>) value).setParent(this);
    if (containmentValues.containsKey(linkName)) {
      containmentValues.get(linkName).add(value);
    } else {
      containmentValues.put(linkName, new ArrayList<>(Arrays.asList(value)));
    }
    m3Modified();
    if (partitionObserverCache != null) {
      partitionObserverCache.childAdded(
          this,
          getClassifier().getContainmentByName(linkName),
          getChildrenByContainmentName(this, linkName).size() - 1,
          value);
    }
    return true;
  }

  /**
   * Adding a null value or a value already contained, do not produce any change.
   *
   * @return return true if the addition produced a change
   */
  // A node can be contained only once: we look for the very same instance
  @SuppressWarnings("ReferenceEquality")
  protected boolean addContainmentMultipleValue(@Nonnull String linkName, Node value, int index) {
    if (value == null) {
      return false;
    }
    if (getContainmentMultipleValue(linkName).stream().anyMatch(e -> e == value)) {
      return false;
    }
    ((M3Node<?>) value).setParent(this);
    if (containmentValues.containsKey(linkName)) {
      containmentValues.get(linkName).add(index, value);
    } else {
      containmentValues.put(linkName, new ArrayList<>(Arrays.asList(value)));
    }
    m3Modified();
    if (partitionObserverCache != null) {
      partitionObserverCache.childAdded(
          this, getClassifier().getContainmentByName(linkName), index, value);
    }
    return true;
  }

  protected int addReferenceMultipleValue(String linkName, ReferenceValue value) {
    if (value == null) {
      return -1;
    }
    int index;
    if (referenceValues.containsKey(linkName)) {
      List<ReferenceValue> values = referenceValues.get(linkName);
      values.add(value);
      index = values.size() - 1;
    } else {
      referenceValues.put(linkName, new ArrayList<>(Arrays.asList(value)));
      index = 0;
    }
    m3Modified();
    if (partitionObserverCache != null) {
      Reference reference = getClassifier().getReferenceByName(linkName);
      partitionObserverCache.referenceValueAdded(this, reference, index, value);
    }
    return index;
  }

  protected int addReferenceMultipleValue(String linkName, int index, ReferenceValue value) {
    if (value == null) {
      return -1;
    }
    if (index < 0) {
      throw new IllegalArgumentException("Index cannot be negative");
    }
    if (referenceValues.containsKey(linkName)) {
      List<ReferenceValue> values = referenceValues.get(linkName);
      if (index > values.size()) {
        throw new IllegalArgumentException(
            "Index cannot be greater than the number of elements in the reference");
      }
      values.add(index, value);
      index = values.size() - 1;
    } else {
      if (index > 0) {
        throw new IllegalArgumentException(
            "Index cannot be greater than the number of elements in the reference");
      }
      referenceValues.put(linkName, new ArrayList<>(Arrays.asList(value)));
    }
    m3Modified();
    if (partitionObserverCache != null) {
      Reference reference = getClassifier().getReferenceByName(linkName);
      partitionObserverCache.referenceValueAdded(this, reference, index, value);
    }
    return index;
  }

  @Nonnull
  public LionWebVersion getLionWebVersion() {
    return lionWebVersion;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) return true;
    if (!(o instanceof Node)) return false;
    Node other = (Node) o;
    return Objects.equals(getID(), other.getID())
        && shallowClassifierInstanceEquality(parent, other.getParent())
        && shallowClassifierInstanceEquality(getClassifier(), other.getClassifier())
        && propertiesEqual(other)
        && containmentsEqual(other)
        && referencesEqual(other)
        && shallowAnnotationsEquality(annotations, other.getAnnotations());
  }

  private boolean propertiesEqual(Node other) {
    List<Property> props = getClassifier().allProperties();
    for (int i = 0, n = props.size(); i < n; i++) {
      Property p = props.get(i);
      if (!Objects.equals(getPropertyValue(p), other.getPropertyValue(p))) return false;
    }
    return true;
  }

  private boolean containmentsEqual(Node other) {
    List<Containment> conts = getClassifier().allContainments();
    for (int i = 0, n = conts.size(); i < n; i++) {
      Containment c = conts.get(i);
      if (!shallowContainmentEquality(getChildren(c), other.getChildren(c))) return false;
    }
    return true;
  }

  private boolean referencesEqual(Node other) {
    List<Reference> refs = getClassifier().allReferences();
    for (int i = 0, n = refs.size(); i < n; i++) {
      Reference r = refs.get(i);
      if (!shallowReferenceEquality(getReferenceValues(r), other.getReferenceValues(r)))
        return false;
    }
    return true;
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(id);
  }

  @SuppressWarnings("unchecked")
  private T self() {
    return (T) this;
  }
}
