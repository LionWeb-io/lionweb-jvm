package io.lionweb.serialization.data;

import com.google.gson.annotations.SerializedName;
import java.util.Objects;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * This represents the serialization of the value of a property in a Node. This class is immutable.
 * Instances with the same values are often shared (see {@link #get(MetaPointer, String)}), but this
 * is not guaranteed: identity must never be used in place of {@link #equals(Object)}.
 */
public class SerializedPropertyValue {
  /** Values of this length or longer are never cached, as they are expected to be rarely reused. */
  private static final int THRESHOLD = 128;

  /** Number of entries of the cache: a power of two, so that the slot is computed with a mask. */
  static final int CACHE_SIZE = 1 << 14;

  private static final int CACHE_MASK = CACHE_SIZE - 1;

  /**
   * A bounded, lossy cache of instances, used to avoid allocating many instances for very common
   * values (e.g., "true", "false", "0", enumeration literals) when deserializing large models.
   *
   * <p>It is direct-mapped: each (MetaPointer, value) pair can only be stored in the slot given by
   * its hash, replacing whatever was there. This way the memory used is bounded (unlike an
   * unbounded interning map, which would retain every value ever seen by a long-running process)
   * and lookups do not allocate nor lock. Frequent values tend to stay in the cache, as they are
   * written back as soon as they are evicted.
   *
   * <p>It is thread-safe without synchronization: reads and writes of references are atomic and
   * instances are immutable (all fields are final), so a thread can only see fully initialized
   * instances. Concurrent writes to the same slot can only cause an entry to be lost, which is
   * acceptable for a cache.
   */
  private static final SerializedPropertyValue[] CACHE = new SerializedPropertyValue[CACHE_SIZE];

  /** This will avoid most unnecessary duplicate instantiations, but this is not guaranteed. */
  @SuppressWarnings("ReferenceEquality")
  public static @Nonnull SerializedPropertyValue get(
      @Nullable MetaPointer metaPointer, @Nullable String value) {
    // Large values are expected to be more rarely reused, therefore we do not prevent their
    // duplication. We are interested in preventing the duplication of very common values like
    // "false", "true", "0", "1", etc.
    if (value == null || value.length() >= THRESHOLD) {
      return new SerializedPropertyValue(metaPointer, value);
    }
    // MetaPointer instances are canonical, so their identity hash code is consistent with equality
    int h = value.hashCode() * 31 + System.identityHashCode(metaPointer);
    int slot = (h ^ (h >>> 16)) & CACHE_MASK;
    SerializedPropertyValue cached = CACHE[slot];
    if (cached != null && cached.metaPointer == metaPointer && value.equals(cached.value)) {
      return cached;
    }
    SerializedPropertyValue instance = new SerializedPropertyValue(metaPointer, value);
    CACHE[slot] = instance;
    return instance;
  }

  /** Number of instances currently retained by the cache. Intended for testing. */
  static int cachedInstancesCount() {
    int count = 0;
    for (SerializedPropertyValue instance : CACHE) {
      if (instance != null) {
        count++;
      }
    }
    return count;
  }

  @SerializedName("property")
  private final MetaPointer metaPointer;

  private final String value;

  private SerializedPropertyValue(MetaPointer metaPointer, String value) {
    this.metaPointer = metaPointer;
    this.value = value;
  }

  public @Nullable MetaPointer getMetaPointer() {
    return metaPointer;
  }

  public @Nullable String getValue() {
    return value;
  }

  @Override
  public String toString() {
    return "SerializedPropertyValue{"
        + "metaPointer="
        + metaPointer
        + ", value='"
        + value
        + '\''
        + '}';
  }

  @Override
  public boolean equals(Object o) {
    // Note that Identity will correspond to Equality for common values but not for all values,
    // so we need to inspect the actual values
    if (this == o) return true;
    if (!(o instanceof SerializedPropertyValue)) return false;
    SerializedPropertyValue that = (SerializedPropertyValue) o;
    return Objects.equals(metaPointer, that.metaPointer) && Objects.equals(value, that.value);
  }

  @Override
  public int hashCode() {
    // Note that Identity will correspond to Equality for common values but not for all values,
    // therefore we cannot use System.identityHashCode()
    return Objects.hash(metaPointer, value);
  }
}
