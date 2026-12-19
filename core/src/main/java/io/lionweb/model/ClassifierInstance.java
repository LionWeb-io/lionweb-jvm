package io.lionweb.model;

import io.lionweb.language.Annotation;
import io.lionweb.language.Classifier;
import java.util.Collection;
import java.util.List;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Represents an instance of a {@link Classifier} — either a {@link Node} or an {@link
 * AnnotationInstance}. Provides access to the node's ID, classifier type, parent, annotations, and
 * all feature values (properties, containments, references) inherited from {@link
 * HasFeatureValues}.
 *
 * @param <T> the concrete {@link Classifier} type that describes this instance
 */
public interface ClassifierInstance<T extends Classifier<T>> extends HasFeatureValues {
  /** Return all the annotations associated to this ClassifierInstance. */
  @Nonnull
  List<AnnotationInstance> getAnnotations();

  /**
   * Given a specific Annotation type it returns either the list of instances of that Annotation
   * associated to the Node.
   */
  @Nonnull
  List<AnnotationInstance> getAnnotations(@Nonnull Annotation annotation);

  /**
   * Add the annotation. Note that we can always have multiple annotation instances of the same
   * annotation type attached to a node, so this will never replace an existing annotation instance.
   *
   * @throws IllegalArgumentException In case the specified Annotation link cannot be used on Nodes
   *     of this Concept.
   * @return true if the annotation has been actually added, false if it was already present
   */
  boolean addAnnotation(@Nonnull AnnotationInstance instance);

  /**
   * Remove the given annotation from this classifier instance.
   *
   * @param instance annotation to be removed
   * @return index of the removed annotation
   * @throws IllegalArgumentException if the annotation is not present
   */
  int removeAnnotation(@Nonnull AnnotationInstance instance);

  /**
   * Add the annotation at the given position among the annotations of this classifier instance. The
   * annotations at positions greater than or equal to {@code index} are shifted by one.
   *
   * <p>The default implementation only supports appending (i.e., {@code index} equal to the number
   * of annotations): implementations able to insert annotations at arbitrary positions should
   * override it.
   *
   * @param index the position at which the annotation is inserted, between 0 and the number of
   *     annotations (inclusive)
   * @param instance the annotation to add
   * @throws IndexOutOfBoundsException if the index is out of range
   * @throws IllegalArgumentException if the annotation is already present
   * @throws UnsupportedOperationException if the implementation does not support inserting the
   *     annotation at the given position
   */
  default void addAnnotation(int index, @Nonnull AnnotationInstance instance) {
    int size = getAnnotations().size();
    if (index < 0 || index > size) {
      throw new IndexOutOfBoundsException("Index " + index + " out of range [0, " + size + "]");
    }
    if (index != size) {
      throw new UnsupportedOperationException(
          "Inserting annotations at a given position is not supported by " + getClass().getName());
    }
    if (!addAnnotation(instance)) {
      throw new IllegalArgumentException("Annotation " + instance.getID() + " is already present");
    }
  }

  String getID();

  T getClassifier();

  /**
   * Returns true if this instance is a proxy, i.e., a placeholder for a node that has not been
   * loaded. Proxies know little more than their ID and most operations on them are not supported.
   * There may be several kinds of proxy nodes, so code must use this method instead of checking for
   * a specific class.
   */
  default boolean isProxy() {
    return false;
  }

  /** The immediate parent of the Node. This should be null only for root nodes. */
  @Nullable
  ClassifierInstance<?> getParent();

  /** Collects `self` and all its descendants into `result`. */
  @SuppressWarnings("unchecked")
  static <T extends ClassifierInstance<?>> void collectSelfAndDescendants(
      T self, boolean includeAnnotations, Collection<T> result) {
    result.add(self);
    if (includeAnnotations) {
      for (AnnotationInstance annotation : self.getAnnotations()) {
        collectSelfAndDescendants((T) annotation, includeAnnotations, result);
      }
    }
    for (Node child : ClassifierInstanceUtils.getChildren(self)) {
      if (!child.isProxy()) {
        collectSelfAndDescendants((T) child, includeAnnotations, result);
      }
    }
  }

  /**
   * Counts the number of elements in a tree-like structure, including the current element (`self`)
   * and optionally including annotations.
   *
   * @param self the root element for which the count of itself and its descendants will be
   *     calculated
   * @param includeAnnotations if true, annotations associated with the element and its descendants
   *     will also be included in the count
   * @return the total number of elements, including the current element, its descendants, and
   *     optionally its annotations. The return value is guaranteed to be greater or equal to 1
   */
  static int countSelfAndDescendants(ClassifierInstance<?> self, boolean includeAnnotations) {
    int res = 1;
    if (includeAnnotations) {
      for (AnnotationInstance annotation : self.getAnnotations()) {
        res += countSelfAndDescendants(annotation, includeAnnotations);
      }
    }
    for (Node child : ClassifierInstanceUtils.getChildren(self)) {
      if (!child.isProxy()) {
        res += countSelfAndDescendants(child, includeAnnotations);
      }
    }
    return res;
  }

  // Observer methods

  /**
   * This method should only be called by the ancestor of the node, when the observer is registered
   * on the partition.
   */
  void partitionObserverRegistered(@Nullable PartitionObserver observer);

  @Nullable
  PartitionObserver registeredPartitionObserver();
}
