package io.lionweb.model.impl;

import io.lionweb.language.Annotation;
import io.lionweb.language.Classifier;
import io.lionweb.language.Containment;
import io.lionweb.language.Reference;
import io.lionweb.model.*;
import java.util.*;
import java.util.stream.Collectors;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Skeletal implementation of {@link io.lionweb.model.ClassifierInstance} that manages annotations
 * and delegates feature access to subclasses.
 */
public abstract class AbstractClassifierInstance<T extends Classifier<T>>
    implements ClassifierInstance<T> {
  /**
   * Most nodes will have no annotations, so when holding millions of nodes in memory it is
   * convenient to avoid unnecessary allocations. Based on this, this field will be null when no
   * annotations are present, so that the memory footprint can be contained.
   */
  @Nullable protected List<AnnotationInstance> annotations = null;

  // Public methods for annotations

  @Override
  public @Nonnull List<AnnotationInstance> getAnnotations() {
    if (annotations == null) {
      return List.of();
    }
    return Collections.unmodifiableList(annotations);
  }

  /**
   * Given a specific Annotation type it returns either the list of instances of that Annotation
   * associated to the Node.
   */
  @Override
  public @Nonnull List<AnnotationInstance> getAnnotations(@Nonnull Annotation annotation) {
    if (annotations == null) {
      return List.of();
    }
    return annotations.stream()
        .filter(a -> a.getAnnotationDefinition() == annotation)
        .collect(Collectors.toList());
  }

  @Override
  public boolean addAnnotation(@Nonnull AnnotationInstance instance) {
    Objects.requireNonNull(instance, "instance should not be null");
    if (this.annotations == null) {
      this.annotations = new ArrayList<>();
    }
    String instanceID = instance.getID();
    if (containsAnnotation(instanceID, instance)) {
      return false;
    }
    if (instance instanceof DynamicAnnotationInstance) {
      ((DynamicAnnotationInstance) instance).setAnnotated(this);
    }
    // setAnnotated may trigger a recursive addAnnotation that already inserted the instance
    if (containsAnnotation(instanceID, instance)) {
      return true;
    }
    this.annotations.add(instance);
    if (partitionObserverCache != null) {
      partitionObserverCache.annotationAdded(this, this.annotations.size() - 1, instance);
    }
    return true;
  }

  private boolean containsAnnotation(String instanceID, AnnotationInstance instance) {
    for (AnnotationInstance existing : annotations) {
      if (instanceID != null
          ? Objects.equals(existing.getID(), instanceID)
          : existing == instance) {
        return true;
      }
    }
    return false;
  }

  @Override
  public int removeAnnotation(@Nonnull AnnotationInstance instance) {
    Objects.requireNonNull(instance, "instance should not be null");
    int index = -1;
    if (annotations != null) {
      index = this.annotations.indexOf(instance);
    }
    if (index == -1) {
      throw new IllegalArgumentException();
    }
    annotations.remove(index);
    if (instance instanceof DynamicAnnotationInstance) {
      ((DynamicAnnotationInstance) instance).setAnnotated(null);
    }
    if (partitionObserverCache != null) {
      partitionObserverCache.annotationRemoved(this, index, instance);
    }
    return index;
  }

  /**
   * Attempts to remove a specific {@link AnnotationInstance} from the list of annotations
   * associated with the current instance. If the specified annotation is removed successfully,
   * additional actions may be performed, such as updating observers or modifying the state of the
   * removed annotation.
   *
   * @param instance the {@link AnnotationInstance} to be removed; must not be null
   * @return the index at which the annotation was removed, or -1 if the annotation was not found
   */
  int tryToRemoveAnnotation(@Nonnull AnnotationInstance instance) {
    Objects.requireNonNull(instance, "instance should not be null");
    int index = -1;
    if (annotations != null) {
      index = this.annotations.indexOf(instance);
    }
    if (index == -1) {
      return -1;
    }
    annotations.remove(index);
    if (instance instanceof DynamicAnnotationInstance) {
      ((DynamicAnnotationInstance) instance).setAnnotated(null);
    }
    if (partitionObserverCache != null) {
      partitionObserverCache.annotationRemoved(this, index, instance);
    }
    return index;
  }

  @Override
  public void addAnnotation(int index, @Nonnull AnnotationInstance instance) {
    Objects.requireNonNull(instance, "instance should not be null");
    int size = annotations == null ? 0 : annotations.size();
    if (index < 0 || index > size) {
      throw new IndexOutOfBoundsException("Index " + index + " out of range [0, " + size + "]");
    }
    if (this.annotations == null) {
      this.annotations = new ArrayList<>();
    }
    if (containsAnnotation(instance.getID(), instance)) {
      throw new IllegalArgumentException("Annotation " + instance.getID() + " is already present");
    }
    // The instance is inserted before setting its parent: in this way the addAnnotation invoked by
    // setAnnotated finds it already present and does not append it a second time
    this.annotations.add(index, instance);
    if (instance instanceof DynamicAnnotationInstance) {
      ((DynamicAnnotationInstance) instance).setAnnotated(this);
    }
    if (partitionObserverCache != null) {
      partitionObserverCache.annotationAdded(this, index, instance);
    }
  }

  // Public methods for containments

  @Override
  public void removeChild(@Nonnull Node child) {
    Objects.requireNonNull(child, "child should not be null");
    for (Containment containment : this.getClassifier().allContainments()) {
      List<? extends Node> children = this.getChildren(containment);
      int index = children.indexOf(child);
      if (index != -1) {
        children.remove(index);
        if (partitionObserverCache != null) {
          partitionObserverCache.childRemoved(this, containment, index, child);
        }
        if (child instanceof HasSettableParent) {
          ((HasSettableParent) child).setParent(null);
        }
        return;
      }
    }
  }

  @Override
  public void removeChild(@Nonnull Containment containment, int index) {
    if (!getClassifier().allContainments().contains(containment)) {
      throw new IllegalArgumentException("Containment not belonging to this concept");
    }
    List<? extends Node> children = this.getChildren(containment);
    if (children.size() > index) {
      Node removed = children.remove(index);
      if (partitionObserverCache != null) {
        partitionObserverCache.childRemoved(this, containment, index, removed);
      }
      if (removed instanceof HasSettableParent) {
        ((HasSettableParent) removed).setParent(null);
      }
    } else {
      throw new IllegalArgumentException(
          "Invalid index " + index + " when children are " + children.size());
    }
  }

  // Public methods for references

  @Override
  public void removeReferenceValue(@Nonnull Reference reference, int index) {
    if (!getClassifier().allReferences().contains(reference)) {
      throw new IllegalArgumentException("Reference not belonging to this concept");
    }
    ReferenceValue removedReferenceValue = getReferenceValues(reference).remove(index);
    if (partitionObserverCache != null) {
      partitionObserverCache.referenceValueRemoved(this, reference, index, removedReferenceValue);
    }
  }

  @Override
  public void removeReferenceValue(
      @Nonnull Reference reference, @Nullable ReferenceValue referenceValue) {
    if (!getClassifier().allReferences().contains(reference)) {
      throw new IllegalArgumentException("Reference not belonging to this concept");
    }
    List<ReferenceValue> referenceValues = getReferenceValues(reference);
    int index = referenceValues.indexOf(referenceValue);
    if (index == -1) {
      throw new IllegalArgumentException(
          "The given reference value could not be found under reference " + reference.getName());
    } else {
      ReferenceValue removed = referenceValues.remove(index);
      if (partitionObserverCache != null) {
        partitionObserverCache.referenceValueRemoved(this, reference, index, removed);
      }
    }
  }

  @Override
  public void partitionObserverRegistered(@Nonnull PartitionObserver observer) {
    if (this.partitionObserverCache != observer) {
      this.partitionObserverCache = observer;
      ClassifierInstanceUtils.getChildren(this)
          .forEach(child -> child.partitionObserverRegistered(observer));
    }
  }

  @Override
  public @Nullable PartitionObserver registeredPartitionObserver() {
    return this.partitionObserverCache;
  }

  protected @Nullable PartitionObserver partitionObserverCache = null;

  /** Shared implementation of setReferred, used by subclasses in this package. */
  void doSetReferred(@Nonnull Reference reference, int index, @Nullable Node referredNode) {
    List<ReferenceValue> refValues = getReferenceValues(reference);
    if (index >= refValues.size()) {
      throw new IllegalArgumentException();
    }
    ReferenceValue rv = refValues.get(index);
    refValues.set(index, rv.withReferred(referredNode));
    if (partitionObserverCache != null) {
      partitionObserverCache.referenceValueChanged(
          this,
          reference,
          index,
          rv.getReferredID(),
          rv.getResolveInfo(),
          referredNode == null ? null : referredNode.getID(),
          rv.getResolveInfo());
    }
  }

  /** Shared implementation of setResolveInfo, used by subclasses in this package. */
  void doSetResolveInfo(@Nonnull Reference reference, int index, @Nullable String resolveInfo) {
    List<ReferenceValue> refValues = getReferenceValues(reference);
    if (index >= refValues.size()) {
      throw new IllegalArgumentException();
    }
    ReferenceValue rv = refValues.get(index);
    refValues.set(index, rv.withResolveInfo(resolveInfo));
    if (partitionObserverCache != null) {
      partitionObserverCache.referenceValueChanged(
          this,
          reference,
          index,
          rv.getReferredID(),
          rv.getResolveInfo(),
          rv.getReferredID(),
          resolveInfo);
    }
  }
}
