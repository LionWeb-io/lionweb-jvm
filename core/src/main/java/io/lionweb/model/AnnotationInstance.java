package io.lionweb.model;

import io.lionweb.language.Annotation;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * While an AnnotationInstance implements HasFeatureValues, it is forbidden to hold any children, as
 * the Annotation should not have any containment link.
 */
public interface AnnotationInstance extends ClassifierInstance<Annotation> {
  @Nonnull
  Annotation getAnnotationDefinition();

  @Override
  default @Nonnull Annotation getClassifier() {
    return getAnnotationDefinition();
  }

  /**
   * Sets the node this annotation instance is attached to. It is invoked by {@link
   * io.lionweb.model.impl.AbstractClassifierInstance} when this instance is added to a node (with
   * that node) or removed from it (with null), so that implementations keeping track of the
   * annotated node can update it. Implementations doing so should also attach this instance to the
   * given node, when it is not attached already, so that this method can be called directly to move
   * an annotation instance from one node to another.
   *
   * <p>The default implementation does nothing, for implementations that do not keep track of the
   * annotated node.
   *
   * @param annotated the node this instance is attached to, or null when it is detached
   */
  default void setAnnotated(@Nullable ClassifierInstance<?> annotated) {}
}
