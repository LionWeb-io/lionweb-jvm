package io.lionweb.model.impl;

import io.lionweb.language.*;
import io.lionweb.model.*;
import java.util.*;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Abstract base for dynamically-typed classifier instances that store feature values in maps rather
 * than statically-typed fields.
 */
public abstract class DynamicClassifierInstance<T extends Classifier<T>>
    extends AbstractClassifierInstance<T> implements ClassifierInstance<T>, HasSettableID {
  /** The ID should _eventually_ be not null. */
  protected @Nullable String id;

  protected final Map<String, Object> propertyValues = new HashMap<>();

  /**
   * If the tree is wide, most nodes will have no children, so when holding millions of nodes in
   * memory it is convenient to avoid unnecessary allocations. Based on this, this field will be
   * null when no containments are present, so that the memory footprint can be contained.
   */
  protected @Nullable Map<String, List<Node>> containmentValues;

  /*
   * Most nodes will have no references, so when holding millions of nodes in memory
   * it is convenient to avoid unnecessary allocations.
   * Based on this, this field will be null when no references are present, so that the memory footprint
   * can be contained.
   */
  protected @Nullable Map<String, List<ReferenceValue>> referenceValues;

  @Nullable
  public String getID() {
    return id;
  }

  /**
   * The ID can be _temporarily_ left to null, but _eventually_ it should be not null, so we are
   * preventing assigning null to it (see https://github.com/LionWeb-io/lionweb-jvm/pull/234).
   */
  public @Nonnull DynamicClassifierInstance<T> setID(@Nonnull String id) {
    Objects.requireNonNull(id, "id should not be null");
    this.id = id;
    return this;
  }

  // Public methods for properties

  @Override
  public Object getPropertyValue(@Nonnull Property property) {
    Objects.requireNonNull(property, "Property should not be null");
    Objects.requireNonNull(
        property.getKey(), () -> "Property.key should not be null (property: " + property + ")");

    ensureHaveProperty(property);

    Object storedValue = propertyValues.get(property.getKey());
    if (storedValue == null
        && property.getType()
            == LionCoreBuiltins.getBoolean(this.getClassifier().getLionWebVersion())
        && property.isRequired()) {
      return false;
    }
    return storedValue;
  }

  /**
   * Tells whether a value was set for the given property. For a required boolean property without a
   * value {@link #getPropertyValue(Property)} returns false, while this method tells that no value
   * was set.
   */
  public boolean hasPropertyValue(@Nonnull Property property) {
    Objects.requireNonNull(property, "Property should not be null");
    return propertyValues.get(property.getKey()) != null;
  }

  @Override
  public void setPropertyValue(@Nonnull Property property, @Nullable Object value) {
    Objects.requireNonNull(property, "Property should not be null");
    Objects.requireNonNull(property.getKey(), "Cannot assign a property with no Key specified");

    ensureHaveProperty(property);

    if (partitionObserverCache != null) {
      partitionObserverCache.propertyChanged(
          this, property, propertyValues.get(property.getKey()), value);
    }
    if (value == null && property.isRequired()) {
      // We do not keep track of missing values, so that comparisons of instances of DynamicNode
      // can be simplified. A required boolean property explicitly set to false is kept instead, as
      // it is serialized as false, while a value which was never set is serialized as missing
      propertyValues.remove(property.getKey());
    } else {
      propertyValues.put(property.getKey(), value);
    }
  }

  // Public methods for containments

  @Override
  public List<Node> getChildren(@Nonnull Containment containment) {
    Objects.requireNonNull(containment, "Containment should not be null");
    Objects.requireNonNull(containment.getKey(), "Containment.key should not be null");

    ensureHaveContainment(containment);

    if (containmentValues != null && containmentValues.containsKey(containment.getKey())) {
      return containmentValues.get(containment.getKey());
    } else {
      return List.of();
    }
  }

  @Override
  public void addChild(@Nonnull Containment containment, @Nonnull Node child) {
    Objects.requireNonNull(containment, "Containment should not be null");
    Objects.requireNonNull(child, "Child should not be null");

    ensureHaveContainment(containment);

    if (containment.isMultiple()) {
      addContainment(containment, child);
    } else {
      setContainmentSingleValue(containment, child);
    }
  }

  @Override
  public void addChild(@Nonnull Containment containment, @Nonnull Node child, int index) {
    if (index < 0) {
      throw new IllegalArgumentException("Index must be non-negative");
    }
    Objects.requireNonNull(containment, "Containment should not be null");
    Objects.requireNonNull(child, "Child should not be null");

    ensureHaveContainment(containment);

    if (containment.isMultiple()) {
      addContainment(containment, child, index);
    } else {
      if (index != 0) {
        throw new IllegalArgumentException("Index 0 was expected, while we got " + index);
      }
      setContainmentSingleValue(containment, child);
    }
  }

  @Override
  public void removeChild(@Nonnull Node node) {
    Objects.requireNonNull(node, "node should not be null");
    if (containmentValues != null) {
      for (Map.Entry<String, List<Node>> entry : containmentValues.entrySet()) {
        int index = entry.getValue().indexOf(node);
        if (index != -1) {
          if (entry.getValue().size() == 1) {
            containmentValues.remove(entry.getKey());
          }
          entry.getValue().remove(node);
          if (node instanceof HasSettableParent) {
            ((HasSettableParent) node).setParent(null);
          }
          if (partitionObserverCache != null) {
            partitionObserverCache.childRemoved(
                this, getClassifier().getContainmentByKey(entry.getKey()), index, node);
          }
          return;
        }
      }
    }
    throw new IllegalArgumentException("The given node is not a child of this node");
  }

  @Override
  public void removeChild(@Nonnull Containment containment, int index) {
    Objects.requireNonNull(containment, "containment should not be null");
    Objects.requireNonNull(containment.getKey(), "containment.key should not be null");
    if (containmentValues == null) {
      throw new IllegalArgumentException("Invalid index " + index + " when children are 0");
    }

    ensureHaveContainment(containment);

    if (containmentValues.containsKey(containment.getKey())) {
      List<Node> children = containmentValues.get(containment.getKey());
      if (children.size() > index) {
        Node removed = children.remove(index);
        if (removed instanceof HasSettableParent) {
          ((HasSettableParent) removed).setParent(null);
        }
        if (partitionObserverCache != null) {
          partitionObserverCache.childRemoved(this, containment, index, removed);
        }
      } else {
        throw new IllegalArgumentException(
            "Invalid index " + index + " when children are " + children.size());
      }
    }
  }

  @Nonnull
  @Override
  public List<ReferenceValue> getReferenceValues(@Nonnull Reference reference) {
    Objects.requireNonNull(reference, "reference should not be null");
    Objects.requireNonNull(reference.getKey(), "reference.key should not be null");

    ensureHaveReference(reference);

    if (referenceValues != null && referenceValues.containsKey(reference.getKey())) {
      return referenceValues.get(reference.getKey());
    } else {
      return List.of();
    }
  }

  @Override
  public int addReferenceValue(@Nonnull Reference reference, @Nullable ReferenceValue value) {
    Objects.requireNonNull(reference, "Reference should not be null");
    if (reference.isMultiple()) {
      if (value != null) {
        return addReferenceMultipleValue(reference, value);
      } else {
        return -1;
      }
    } else {
      setReferenceSingleValue(reference, value);
      return 0;
    }
  }

  @Override
  public int addReferenceValue(
      @Nonnull Reference reference, int index, @Nullable ReferenceValue value) {
    Objects.requireNonNull(reference, "Reference should not be null");
    if (reference.isMultiple()) {
      if (value != null) {
        return addReferenceMultipleValue(reference, index, value);
      } else {
        return -1;
      }
    } else {
      if (index != 0) {
        throw new IllegalArgumentException("Index 0 was expected, while we got " + index);
      }
      setReferenceSingleValue(reference, value);
      return 0;
    }
  }

  @Override
  public void removeReferenceValue(
      @Nonnull Reference reference, @Nullable ReferenceValue referenceValue) {
    Objects.requireNonNull(reference, "Reference should not be null");
    Objects.requireNonNull(reference.getKey(), "Reference.key should not be null");

    ensureHaveReference(reference);

    if (referenceValues != null && referenceValues.containsKey(reference.getKey())) {
      List<ReferenceValue> referenceValuesOfInterest = referenceValues.get(reference.getKey());
      for (int i = 0; i < referenceValuesOfInterest.size(); i++) {
        ReferenceValue rv = referenceValuesOfInterest.get(i);
        if (referenceValue == null) {
          if (rv == null) {
            referenceValuesOfInterest.remove(i);
            return;
          }
        } else {
          if (referenceValue.equals(rv)) {
            referenceValuesOfInterest.remove(i);
            if (partitionObserverCache != null) {
              partitionObserverCache.referenceValueRemoved(this, reference, i, referenceValue);
            }
            return;
          }
        }
      }
    }
    throw new IllegalArgumentException(
        "The given reference value could not be found under reference " + reference.getName());
  }

  @Override
  public void removeReferenceValue(@Nonnull Reference reference, int index) {
    Objects.requireNonNull(reference, "Reference should not be null");
    Objects.requireNonNull(reference.getKey(), "Reference.key should not be null");

    ensureHaveReference(reference);

    if (referenceValues != null && referenceValues.containsKey(reference.getKey())) {
      List<ReferenceValue> referenceValuesOfInterest = referenceValues.get(reference.getKey());
      if (referenceValuesOfInterest.size() > index) {

        ReferenceValue removed = referenceValuesOfInterest.remove(index);
        if (partitionObserverCache != null) {
          partitionObserverCache.referenceValueRemoved(this, reference, index, removed);
        }
      } else {
        throw new IllegalArgumentException(
            "Invalid index "
                + index
                + " when reference values are "
                + referenceValuesOfInterest.size());
      }
    }
  }

  @Override
  public void setReferenceValues(
      @Nonnull Reference reference, @Nonnull List<? extends ReferenceValue> values) {
    Objects.requireNonNull(reference, "Reference should not be null");
    Objects.requireNonNull(reference.getKey(), "Reference.key should not be null");

    ensureHaveReference(reference);

    initReferences();
    if (partitionObserverCache != null) {
      List<ReferenceValue> current = referenceValues.get(reference.getKey());
      if (current != null) {
        // Removals are notified from the last value to the first, so that each index is the one
        // the value has when it is removed
        for (int i = current.size() - 1; i >= 0; i--) {
          partitionObserverCache.referenceValueRemoved(this, reference, i, current.get(i));
        }
      }
    }
    // The values are copied: the list received may be immutable, or changed later by the caller
    referenceValues.put(reference.getKey(), new ArrayList<>(values));
    if (partitionObserverCache != null) {
      for (int i = 0; i < values.size(); i++) {
        partitionObserverCache.referenceValueAdded(this, reference, i, values.get(i));
      }
    }
  }

  @Override
  public void setReferred(@Nonnull Reference reference, int index, @Nullable Node referredNode) {
    doSetReferred(reference, index, referredNode);
  }

  @Override
  public void setResolveInfo(
      @Nonnull Reference reference, int index, @Nullable String resolveInfo) {
    doSetResolveInfo(reference, index, resolveInfo);
  }

  // Private methods for containments

  private void initContainments() {
    if (containmentValues == null) {
      containmentValues = new HashMap<>();
    }
  }

  private void addContainment(Containment link, Node value) {
    assert link.isMultiple();
    if (value instanceof HasSettableParent) {
      ((HasSettableParent) value).setParent(this);
    }
    initContainments();
    if (containmentValues.containsKey(link.getKey())) {
      List<Node> children = containmentValues.get(link.getKey());
      children.add(value);
      if (partitionObserverCache != null) {
        partitionObserverCache.childAdded(this, link, children.size() - 1, value);
      }
    } else {
      containmentValues.put(link.getKey(), new ArrayList(Arrays.asList(value)));
      if (partitionObserverCache != null) {
        partitionObserverCache.childAdded(this, link, 0, value);
      }
    }
  }

  private void addContainment(Containment link, Node value, int index) {
    assert link.isMultiple();
    if (value instanceof HasSettableParent) {
      ((HasSettableParent) value).setParent(this);
    }
    initContainments();
    if (containmentValues.containsKey(link.getKey())) {
      List<Node> children = containmentValues.get(link.getKey());
      if (index > children.size()) {
        throw new IllegalArgumentException("Index must be less than or equal to size");
      }
      children.add(index, value);
      if (partitionObserverCache != null) {
        partitionObserverCache.childAdded(this, link, index, value);
      }
    } else {
      if (index != 0) {
        throw new IllegalArgumentException("Index 0 was expected, while we got " + index);
      }
      containmentValues.put(link.getKey(), new ArrayList(Arrays.asList(value)));
      if (partitionObserverCache != null) {
        partitionObserverCache.childAdded(this, link, 0, value);
      }
    }
  }

  private void setContainmentSingleValue(Containment link, Node value) {
    initContainments();
    List<Node> prevValue = containmentValues.get(link.getKey());
    if (prevValue != null) {
      List<Node> copy = new LinkedList<>(prevValue);
      copy.forEach(c -> this.removeChild(c));
    }
    if (value == null) {
      List<Node> removed = containmentValues.remove(link.getKey());
      if (partitionObserverCache != null) {
        if (removed.size() > 1) {
          throw new IllegalStateException();
        }
        if (removed.size() == 1) {
          partitionObserverCache.childRemoved(this, link, 0, removed.get(0));
        }
      }
    } else {
      if (value instanceof HasSettableParent) {
        ((HasSettableParent) value).setParent(this);
      }
      containmentValues.put(link.getKey(), new ArrayList(Arrays.asList(value)));
      if (partitionObserverCache != null) {
        partitionObserverCache.childAdded(this, link, 0, value);
      }
    }
  }

  // Private methods for references

  private void initReferences() {
    if (referenceValues == null) {
      referenceValues = new HashMap<>();
    }
  }

  private void setReferenceSingleValue(Reference link, ReferenceValue value) {
    if (value == null) {
      if (referenceValues != null) {
        if (partitionObserverCache != null) {
          partitionObserverCache.referenceValueRemoved(
              this, link, 0, referenceValues.get(link.getKey()).get(0));
        }
        referenceValues.remove(link.getKey());
      }

    } else {
      initReferences();
      if (partitionObserverCache != null) {
        List<ReferenceValue> currentValues = referenceValues.get(link.getKey());
        if (currentValues != null && currentValues.size() > 0) {
          ReferenceValue oldValue = currentValues.get(0);
          partitionObserverCache.referenceValueChanged(
              this,
              link,
              0,
              oldValue.getReferredID(),
              oldValue.getResolveInfo(),
              value.getReferredID(),
              value.getResolveInfo());
        } else {
          partitionObserverCache.referenceValueAdded(this, link, 0, value);
        }
      }
      referenceValues.put(link.getKey(), new ArrayList(Arrays.asList(value)));
    }
  }

  private int addReferenceMultipleValue(Reference link, ReferenceValue referenceValue) {
    assert link.isMultiple();
    if (referenceValue == null) {
      return -1;
    }
    initReferences();
    if (partitionObserverCache != null) {
      int index =
          referenceValues.containsKey(link.getKey())
              ? referenceValues.get(link.getKey()).size()
              : 0;
      partitionObserverCache.referenceValueAdded(this, link, index, referenceValue);
    }
    if (referenceValues != null && referenceValues.containsKey(link.getKey())) {
      List<ReferenceValue> referenceValuesOfInterest = referenceValues.get(link.getKey());
      referenceValuesOfInterest.add(referenceValue);
      return referenceValuesOfInterest.size() - 1;
    } else {
      initReferences();
      referenceValues.put(link.getKey(), new ArrayList(Arrays.asList(referenceValue)));
      return 0;
    }
  }

  private int addReferenceMultipleValue(Reference link, int index, ReferenceValue referenceValue) {
    assert link.isMultiple();
    if (referenceValue == null) {
      return -1;
    }
    if (index < 0) {
      throw new IllegalArgumentException("Index must be non-negative");
    }

    if (referenceValues != null && referenceValues.containsKey(link.getKey())) {
      List<ReferenceValue> referenceValuesOfInterest = referenceValues.get(link.getKey());
      if (index > referenceValuesOfInterest.size()) {
        throw new IllegalArgumentException("Index must be less than or equal to size");
      }
      if (partitionObserverCache != null) {
        partitionObserverCache.referenceValueAdded(this, link, index, referenceValue);
      }
      referenceValuesOfInterest.add(index, referenceValue);
      return referenceValuesOfInterest.size() - 1;
    } else {
      initReferences();
      if (index > 0) {
        throw new IllegalArgumentException("Index must be less than or equal to size");
      }
      if (partitionObserverCache != null) {
        partitionObserverCache.referenceValueAdded(this, link, index, referenceValue);
      }
      referenceValues.put(link.getKey(), new ArrayList(Arrays.asList(referenceValue)));
      return 0;
    }
  }

  private void ensureHaveProperty(@Nonnull Property property) {
    boolean isValid = false;
    for (Property p : getClassifier().allProperties()) {
      if (Objects.equals(p.getKey(), property.getKey())) {
        isValid = true;
        break;
      }
    }

    if (!isValid) {
      throw new IllegalArgumentException("Property not belonging to this classifier");
    }
  }

  private void ensureHaveContainment(@Nonnull Containment containment) {
    boolean isValid = false;
    for (Containment c : getClassifier().allContainments()) {
      if (Objects.equals(c.getKey(), containment.getKey())) {
        isValid = true;
        break;
      }
    }

    if (!isValid) {
      throw new IllegalArgumentException("Containment not belonging to this concept");
    }
  }

  private void ensureHaveReference(@Nonnull Reference reference) {
    boolean isValid = false;
    for (Reference r : getClassifier().allReferences()) {
      if (Objects.equals(r.getKey(), reference.getKey())) {
        isValid = true;
        break;
      }
    }

    if (!isValid) {
      throw new IllegalArgumentException("Reference not belonging to this concept");
    }
  }
}
