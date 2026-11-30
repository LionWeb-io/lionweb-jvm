package io.lionweb.language;

import io.lionweb.serialization.data.MetaPointer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Utilities to compute the {@link MetaPointer}s identifying elements of a {@link Language}. */
public final class MetaPointers {
  private MetaPointers() {}

  /**
   * Compute the {@link MetaPointer} of an element with a key, considering it as part of the given
   * language. When the language is null, the language and version of the resulting MetaPointer are
   * null.
   */
  public static @Nonnull MetaPointer of(
      @Nonnull IKeyed<?> elementWithKey, @Nullable Language language) {
    return MetaPointer.get(
        language == null ? null : language.getKey(),
        language == null ? null : language.getVersion(),
        elementWithKey.getKey());
  }
}
