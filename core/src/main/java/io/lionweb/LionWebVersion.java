package io.lionweb;

import java.util.Objects;
import javax.annotation.Nonnull;

/**
 * A LionWeb Version. Note that the version is used to refer to the specifications but also to the
 * versions of LionCore and LionCore Builtins, as they should always be aligned.
 */
public enum LionWebVersion {
  v2023_1("2023.1"),
  v2024_1("2024.1"),
  v2026_1("2026.1");
  public static final LionWebVersion currentVersion = LionWebVersion.v2024_1;
  private final @Nonnull String versionString;

  LionWebVersion(@Nonnull String versionString) {
    Objects.requireNonNull(versionString, "versionString should not be null");
    this.versionString = versionString;
  }

  public static @Nonnull LionWebVersion fromValue(@Nonnull String serializationFormatVersion) {
    Objects.requireNonNull(
        serializationFormatVersion, "serializationFormatVersion should not be null");
    for (LionWebVersion lionWebVersion : values()) {
      if (lionWebVersion.getVersionString().equals(serializationFormatVersion)) {
        return lionWebVersion;
      }
    }
    throw new IllegalArgumentException(
        "Invalid serializationFormatVersion: " + serializationFormatVersion);
  }

  public @Nonnull String getVersionString() {
    return versionString;
  }

  /**
   * Return true if this version is the same as, or more recent than, the given version. Versions
   * are declared in chronological order, so this is a single ordinal comparison and it is cheap
   * enough to be used in hot paths.
   *
   * @param other the version to compare with
   * @return true if this version is equal to or follows {@code other}
   */
  public boolean isAtLeast(@Nonnull LionWebVersion other) {
    return this.ordinal() >= other.ordinal();
  }
}
