package io.lionweb.validation;

import io.lionweb.language.Language;
import java.util.Objects;
import javax.annotation.Nonnull;

/**
 * Thrown when a {@link Language} is required to be valid but its validation reports errors. The
 * full {@link ValidationResult} is available through {@link #getValidationResult()}.
 */
public class InvalidLanguageException extends IllegalArgumentException {
  private final @Nonnull Language language;
  private final @Nonnull ValidationResult validationResult;

  public InvalidLanguageException(
      @Nonnull Language language, @Nonnull ValidationResult validationResult) {
    super("Invalid language: " + validationResult.getIssues());
    this.language = Objects.requireNonNull(language, "language cannot be null");
    this.validationResult =
        Objects.requireNonNull(validationResult, "validationResult cannot be null");
  }

  /** The language that is not valid. */
  public @Nonnull Language getLanguage() {
    return language;
  }

  /** The result of the validation, containing the issues found. */
  public @Nonnull ValidationResult getValidationResult() {
    return validationResult;
  }
}
