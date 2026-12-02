package io.lionweb.client.api;

import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The result of a read operation, together with the version of the repository the result was read
 * from, as reported by the repository in the {@code RepoVersion} message of its response.
 *
 * <p>It supports the retrieve → modify → store workflow: the caller retrieves some nodes, learns
 * which version of the repository they reflect, modifies them and stores them back. Comparing the
 * version read with the one returned by the store tells whether other changes may have happened in
 * between. The client does not perform any check by itself: storing is not conditional on the
 * version read.
 *
 * @param <T> the type of the value read
 */
public final class VersionedResult<T> {
  private final T value;
  private final @Nullable RepositoryVersionToken repoVersion;

  public VersionedResult(T value, @Nullable RepositoryVersionToken repoVersion) {
    this.value = value;
    this.repoVersion = repoVersion;
  }

  /** The value read. */
  public T getValue() {
    return value;
  }

  /**
   * The version of the repository the value was read from, or null if the repository did not report
   * it (the response contained no {@code RepoVersion} message).
   */
  public @Nullable RepositoryVersionToken getRepoVersion() {
    return repoVersion;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) return true;
    if (!(o instanceof VersionedResult)) return false;
    VersionedResult<?> that = (VersionedResult<?>) o;
    return Objects.equals(value, that.value) && Objects.equals(repoVersion, that.repoVersion);
  }

  @Override
  public int hashCode() {
    return Objects.hash(value, repoVersion);
  }

  @Override
  public @NotNull String toString() {
    return "VersionedResult{value="
        + value
        + ", repoVersion="
        + (repoVersion == null ? null : repoVersion.getToken())
        + "}";
  }
}
