package io.lionweb.client.delta;

import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A custom exception that represents an error event received with a specific code and corresponding
 * error message.
 */
public class ErrorEventReceivedException extends RuntimeException {
  private final @NotNull String code;
  private final @Nullable String errorMessage;

  public ErrorEventReceivedException(@NotNull String code, @Nullable String errorMessage) {
    super("code=" + code + " message=" + errorMessage);
    Objects.requireNonNull(code, "code must not be null");
    this.code = code;
    this.errorMessage = errorMessage;
  }

  public @NotNull String getCode() {
    return code;
  }

  public @Nullable String getErrorMessage() {
    return errorMessage;
  }
}
