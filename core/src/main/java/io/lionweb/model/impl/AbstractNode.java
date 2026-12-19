package io.lionweb.model.impl;

import io.lionweb.language.Concept;
import io.lionweb.model.*;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Abstract base for all statically-typed {@link io.lionweb.model.Node} implementations, providing
 * observer wiring and common node operations.
 */
public abstract class AbstractNode extends AbstractClassifierInstance<Concept> implements Node {

  /**
   * Determines whether a given {@link PartitionObserver} is the other or contained within the
   * other. This includes checking if the two observers are the same instance or if the target
   * observer is part of a {@link CompositePartitionObserver}.
   *
   * @param current the current {@link PartitionObserver}, or null.
   * @param observer the {@link PartitionObserver} to search for, or null.
   * @return {@code true} if the observer is contained within the current observer, {@code false}
   *     otherwise.
   */
  @SuppressWarnings("ReferenceEquality")
  static boolean contains(
      @Nullable PartitionObserver current, @Nullable PartitionObserver observer) {
    if (current == null || observer == null) {
      return false;
    }
    if (current == observer) {
      return true;
    }
    if (current instanceof CompositePartitionObserver) {
      return ((CompositePartitionObserver) current)
          .getElements().stream().anyMatch(e -> contains(e, observer));
    }
    return false;
  }

  @Override
  public boolean registerPartitionObserver(@Nonnull PartitionObserver observer) {
    return PartitionObserverSupport.register(
        this.isRoot(),
        this.observer,
        observer,
        updated -> {
          this.observer = updated;
          this.partitionObserverRegistered(updated);
        });
  }

  @Override
  public void unregisterPartitionObserver(@Nonnull PartitionObserver observer) {
    PartitionObserverSupport.unregister(
        this.isRoot(),
        this.observer,
        observer,
        updated -> {
          this.observer = updated;
          this.partitionObserverRegistered(updated);
        });
  }

  /**
   * In most cases we will have no observers or one observer, shared across many nodes, so we avoid
   * instantiating lists. We Represent multiple observers with a CompositeObserver instead.
   */
  protected @Nullable PartitionObserver observer = null;
}
