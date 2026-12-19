package io.lionweb.language;

import io.lionweb.LionWebVersion;
import io.lionweb.model.impl.M3Node;
import io.lionweb.serialization.data.MetaPointer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.jspecify.annotations.NonNull;

/**
 * A LanguageEntity is an element with an identity within a {@link Language}.
 *
 * <p>For example, Invoice, Currency, Named, or String could be LanguageEntities.
 *
 * @see org.eclipse.emf.ecore.EClassifier Ecore equivalent <i>EClassifier</i>
 * @see <a
 *     href="http://127.0.0.1:63320/node?ref=r%3A00000000-0000-4000-0000-011c89590292%28jetbrains.mps.lang.structure.structure%29%2F1588368162880706270">MPS
 *     equivalent <i>IStructureElement</i> in local MPS</a>
 * @see org.jetbrains.mps.openapi.language.SElement MPS equivalent <i>SElement</i> in SModel
 */
// The raw bound of T is part of the public API: making it M3Node<?> would break subclasses
// declared with a raw bound.
@SuppressWarnings("rawtypes")
public abstract class LanguageEntity<T extends M3Node> extends M3Node<T>
    implements NamespacedEntity, IKeyed<T> {

  public LanguageEntity(@Nonnull LionWebVersion lionWebVersion) {
    super(lionWebVersion);
  }

  public LanguageEntity() {
    this(LionWebVersion.currentVersion);
  }

  public LanguageEntity(@Nullable Language language, @Nullable String name, @Nonnull String id) {
    this(language == null ? LionWebVersion.currentVersion : language.getLionWebVersion());
    this.setID(id);
    // TODO enforce uniqueness of the name within the Language
    this.setName(name);
    if (language != null) {
      language.addElement(this);
    }
  }

  /**
   * This method returns the Language containing this element. It is the parent, casted to Language.
   *
   * @return the containing Language, or null if this element has no parent
   */
  public @Nullable Language getLanguage() {
    if (getParent() == null) {
      return null;
    } else if (getParent() instanceof Language) {
      return (Language) getParent();
    } else {
      throw new IllegalStateException("The parent of this LanguageEntity is not a Language");
    }
  }

  @Override
  public @Nullable String getName() {
    return this.getPropertyValue("name", String.class);
  }

  public T setName(String name) {
    this.setPropertyValue("name", name);
    return self();
  }

  @Override
  public @Nullable NamespaceProvider getContainer() {
    return NamespacedEntitySupport.containerOf(this);
  }

  @Override
  public String getKey() {
    return this.getPropertyValue("key", String.class);
  }

  @Override
  public @NonNull T setKey(@Nullable String key) {
    setPropertyValue("key", key);
    return self();
  }

  @Override
  public String toString() {
    return super.toString() + "{" + "qualifiedName=" + DebugUtils.qualifiedName(this) + "}";
  }

  /**
   * The {@link MetaPointer} identifying this language entity.
   *
   * @throws NullPointerException if this entity does not belong to a language
   */
  public MetaPointer toMetaPointer() {
    return MetaPointer.get(getLanguage().getKey(), getLanguage().getVersion(), getKey());
  }

  @SuppressWarnings("unchecked")
  private T self() {
    return (T) this;
  }
}
