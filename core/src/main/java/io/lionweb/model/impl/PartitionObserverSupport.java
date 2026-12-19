package io.lionweb.model.impl;

import io.lionweb.model.*;
import java.util.Objects;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Shared logic to register and unregister {@link PartitionObserver}s, used by node implementations
 * which cannot share a common base class.
 */
final class PartitionObserverSupport {

  private PartitionObserverSupport() {}

  /**
   * Register {@code observer} on a node whose current observer is {@code current}.
   *
   * @param isRoot whether the node is a root
   * @param update invoked with the new observer when it changes
   * @return {@code false} if the observer was already registered, {@code true} otherwise
   */
  static boolean register(
      boolean isRoot,
      @Nullable PartitionObserver current,
      @Nonnull PartitionObserver observer,
      @Nonnull Consumer<PartitionObserver> update) {
    Objects.requireNonNull(observer, "observer should not be null");
    if (!isRoot) {
      throw new UnsupportedOperationException(
          "Cannot register a partition observer on a node which is not root");
    }
    if (AbstractNode.contains(current, observer)) {
      return false;
    }
    update.accept(
        current == null ? observer : CompositePartitionObserver.combine(current, observer));
    return true;
  }

  /**
   * Unregister {@code observer} from a node whose current observer is {@code current}.
   *
   * @param isRoot whether the node is a root
   * @param update invoked with the new observer (possibly null)
   * @throws IllegalArgumentException if the observer was not registered
   */
  @SuppressWarnings("ReferenceEquality")
  static void unregister(
      boolean isRoot,
      @Nullable PartitionObserver current,
      @Nonnull PartitionObserver observer,
      @Nonnull Consumer<PartitionObserver> update) {
    if (!isRoot) {
      throw new UnsupportedOperationException(
          "Cannot unregister a partition observer on a node which is not root");
    }
    if (current == observer) {
      update.accept(null);
    } else if (current instanceof CompositePartitionObserver) {
      update.accept(((CompositePartitionObserver) current).remove(observer));
    } else {
      throw new IllegalArgumentException("Observer not registered: " + observer);
    }
  }
}
