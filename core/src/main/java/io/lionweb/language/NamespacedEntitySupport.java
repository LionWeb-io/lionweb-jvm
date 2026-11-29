package io.lionweb.language;

import io.lionweb.model.impl.M3Node;
import javax.annotation.Nullable;

/** Logic shared by the M3 elements implementing {@link NamespacedEntity}. */
final class NamespacedEntitySupport {

  private NamespacedEntitySupport() {}

  /** The container of a namespaced entity is always its parent, casted for convenience. */
  static @Nullable NamespaceProvider containerOf(M3Node<?> entity) {
    if (entity.getParent() == null) {
      return null;
    }
    if (entity.getParent() instanceof NamespaceProvider) {
      return (NamespaceProvider) entity.getParent();
    } else {
      throw new IllegalStateException("The parent is not a NamespaceProvider");
    }
  }
}
