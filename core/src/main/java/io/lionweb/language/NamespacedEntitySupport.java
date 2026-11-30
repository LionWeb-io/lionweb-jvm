package io.lionweb.language;

import io.lionweb.model.impl.M3Node;
import javax.annotation.Nullable;

/**
 * Logic shared by the M3 elements implementing {@link NamespacedEntity}, currently {@link Feature}
 * and {@link LanguageEntity}.
 *
 * <p>This is a package-private implementation detail, used only to avoid duplicating code between
 * those classes. It is deliberately not a method of a common ancestor:
 *
 * <ul>
 *   <li>the only common ancestor is {@link io.lionweb.model.impl.M3Node}, the base of every M3
 *       element: the logic makes sense only for namespaced entities, and {@code M3Node} would have
 *       to depend on {@link NamespaceProvider};
 *   <li>{@link Feature} and {@link LanguageEntity} belong to separate hierarchies, and introducing
 *       a new intermediate ancestor would change the public type hierarchy just to share a few
 *       lines.
 * </ul>
 */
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
