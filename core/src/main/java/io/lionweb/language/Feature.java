package io.lionweb.language;

import io.lionweb.LionWebVersion;
import io.lionweb.model.impl.M3Node;
import io.lionweb.serialization.data.MetaPointer;
import java.util.Objects;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.jspecify.annotations.NonNull;

/**
 * A Feature represents a characteristic or some form of data associated with a particular concept.
 *
 * <p>For example, an Invoice can have an associated date, a number, a connection with a customer,
 * and it can contain InvoiceLines. All of this information is represented by features.
 *
 * @see org.eclipse.emf.ecore.EStructuralFeature Ecore equivalent <i>EStructuralFeature</i>
 * @see <a href="https://www.jetbrains.com/help/mps/structure.html#conceptmembers">MPS equivalent
 *     <i>Concept members</i> in documentation</a>
 * @see org.jetbrains.mps.openapi.language.SConceptFeature MPS equivalent <i>SConceptFeature</i> in
 *     SModel
 */
// The raw bound of T is part of the public API: making it M3Node<?> would break subclasses
// declared with a raw bound.
@SuppressWarnings("rawtypes")
public abstract class Feature<T extends M3Node> extends M3Node<T>
    implements NamespacedEntity, IKeyed<T> {

  public Feature() {
    super();
    setOptional(false);
  }

  public Feature(@Nonnull LionWebVersion lionWebVersion) {
    super(lionWebVersion);
    setOptional(false);
  }

  public Feature(
      @Nonnull LionWebVersion lionWebVersion, @Nullable String name, @Nonnull String id) {
    this(lionWebVersion);
    setName(name);
    setID(id);
    setOptional(false);
  }

  public Feature(@Nullable String name, @Nonnull String id) {
    this(name, null, id);
    setOptional(false);
  }

  public Feature(@Nullable String name, @Nullable Classifier<?> container, @Nonnull String id) {
    super(
        (container != null && container.getLionWebVersion() != null)
            ? container.getLionWebVersion()
            : LionWebVersion.currentVersion);
    setOptional(false);
    Objects.requireNonNull(id, "id should not be null");
    this.setID(id);
    // TODO enforce uniqueness of the name within the FeauturesContainer
    setName(name);
    if (container != null) {
      container.addFeature(this);
    }
  }

  public boolean isOptional() {
    return this.getPropertyValue("optional", Boolean.class, false);
  }

  public boolean isRequired() {
    return !isOptional();
  }

  public T setOptional(boolean optional) {
    setPropertyValue("optional", optional);
    return self();
  }

  @Override
  public @Nullable String getName() {
    return getPropertyValue("name", String.class);
  }

  public T setName(@Nullable String name) {
    this.setPropertyValue("name", name);
    return self();
  }

  /** The container is always the parent. It is just casted for convenience. */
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

  public Language getDeclaringLanguage() {
    return (Language) ((Classifier<?>) this.getContainer()).getContainer();
  }

  /**
   * The {@link MetaPointer} identifying this feature, based on the language declaring it.
   *
   * @throws NullPointerException if the declaring language is not available
   */
  public MetaPointer toMetaPointer() {
    return MetaPointers.of(this, getDeclaringLanguage());
  }

  @SuppressWarnings("unchecked")
  private T self() {
    return (T) this;
  }
}
