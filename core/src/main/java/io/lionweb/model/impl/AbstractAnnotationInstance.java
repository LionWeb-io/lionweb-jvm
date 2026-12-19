package io.lionweb.model.impl;

import io.lionweb.language.Annotation;
import io.lionweb.model.AnnotationInstance;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.HasSettableParent;
import io.lionweb.model.PartitionObserver;
import java.util.Objects;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Abstract base for statically-typed {@link AnnotationInstance} implementations, such as the
 * classes generated for annotations by the LionWeb Gradle plugin. It holds the ID and the annotated
 * node, keeping the latter consistent with the annotations of the node: subclasses only have to
 * provide the annotation definition and the access to the features.
 */
public abstract class AbstractAnnotationInstance extends AbstractClassifierInstance<Annotation>
    implements AnnotationInstance, HasSettableParent {
  private final @Nonnull String id;
  private @Nullable ClassifierInstance<?> annotated;

  protected AbstractAnnotationInstance(@Nonnull String id) {
    this.id = Objects.requireNonNull(id, "id must not be null");
  }

  @Override
  public @Nonnull String getID() {
    return id;
  }

  /** The node this annotation instance is attached to, or null if it is not attached. */
  public @Nullable ClassifierInstance<?> getAnnotated() {
    return annotated;
  }

  @Override
  public @Nullable ClassifierInstance<?> getParent() {
    return annotated;
  }

  /**
   * Attaches this annotation instance to the given node, detaching it from the node it was
   * previously attached to, if any. When attached to a node of an observed partition, this instance
   * notifies the changes to the observer of that partition.
   *
   * @param annotated the node to attach this instance to, or null to detach it
   */
  @Override
  // The annotated node and the observer are compared by identity: they are attached objects, not
  // values
  @SuppressWarnings("ReferenceEquality")
  public void setAnnotated(@Nullable ClassifierInstance<?> annotated) {
    ClassifierInstance<?> previous = this.annotated;
    if (annotated == previous) {
      // This happens also when the node invokes this method while adding this instance
      return;
    }
    if (previous != null) {
      // Cleared before detaching, so that the node calling back setAnnotated(null) has no effect
      this.annotated = null;
      if (previous instanceof AbstractClassifierInstance) {
        ((AbstractClassifierInstance<?>) previous).tryToRemoveAnnotation(this);
      }
    }
    this.annotated = annotated;
    PartitionObserver observer = annotated == null ? null : annotated.registeredPartitionObserver();
    if (observer != partitionObserverCache) {
      partitionObserverRegistered(observer);
    }
    if (annotated != null) {
      annotated.addAnnotation(this);
    }
  }

  @Override
  public @Nonnull ClassifierInstance<?> setParent(@Nullable ClassifierInstance<?> parent) {
    setAnnotated(parent);
    return this;
  }

  @Override
  public String toString() {
    return getClass().getSimpleName()
        + "{id="
        + id
        + ", annotated="
        + (annotated == null ? null : annotated.getID())
        + '}';
  }
}
