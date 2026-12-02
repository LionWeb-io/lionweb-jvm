package io.lionweb.client.delta;

import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Represents various versions of the Delta protocol. Each version is associated with a specific
 * year and minor version, denoted as major.minor (e.g., 2026.1).
 *
 * <p>The enum provides methods to convert between the wire-format string representation and the
 * corresponding enum constant.
 */
public enum DeltaProtocolVersion {
  v2026_1("2026.1");

  private final @NotNull String wireString;

  DeltaProtocolVersion(@NotNull String wireString) {
    this.wireString = wireString;
  }

  /** Returns the wire-format string for this version (e.g. {@code "2026.1"}). */
  public @NotNull String toWireString() {
    return wireString;
  }

  /**
   * Parses a wire-format string (e.g. {@code "2026.1"}) to the corresponding enum constant.
   *
   * @throws IllegalArgumentException if the version is not supported
   * @see #lookupWireString(String) for a non-throwing variant
   */
  public static @NotNull DeltaProtocolVersion fromWireString(@NotNull String wire) {
    Objects.requireNonNull(wire, "wire must not be null");
    DeltaProtocolVersion version = lookupWireString(wire);
    if (version == null) {
      throw new IllegalArgumentException("Unsupported delta protocol version: " + wire);
    }
    return version;
  }

  /**
   * Returns the enum constant for the given wire-format string, or {@code null} if the version is
   * unknown (or {@code wire} is null). Unlike {@link #fromWireString(String)} it never throws, so
   * that a repository can answer an unknown version with an {@code unsupportedProtocolVersion}
   * error instead of failing to parse the message.
   */
  public static @Nullable DeltaProtocolVersion lookupWireString(@Nullable String wire) {
    if (wire == null) {
      return null;
    }
    for (DeltaProtocolVersion version : values()) {
      if (version.wireString.equals(wire)) {
        return version;
      }
    }
    return null;
  }
}
