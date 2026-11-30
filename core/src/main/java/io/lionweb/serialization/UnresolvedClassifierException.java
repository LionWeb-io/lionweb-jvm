package io.lionweb.serialization;

import io.lionweb.serialization.data.MetaPointer;
import java.util.Objects;
import javax.annotation.Nonnull;

/**
 * Thrown during deserialization when the classifier (Concept or Annotation) referred to by a
 * MetaPointer is not known, typically because the language defining it has not been registered.
 */
public class UnresolvedClassifierException extends DeserializationException {
  private final @Nonnull MetaPointer metaPointer;

  public UnresolvedClassifierException(@Nonnull MetaPointer metaPointer, @Nonnull String message) {
    super(message);
    this.metaPointer = Objects.requireNonNull(metaPointer, "metaPointer cannot be null");
  }

  /** The MetaPointer that could not be resolved. */
  public @Nonnull MetaPointer getMetaPointer() {
    return metaPointer;
  }
}
