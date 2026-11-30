package io.lionweb.serialization;

import io.lionweb.language.Classifier;
import io.lionweb.language.Property;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.serialization.data.MetaPointer;
import java.util.Objects;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Operations on nodes based on {@link MetaPointer}s, for example when applying changes expressed
 * with the serialization format (as in delta messages).
 *
 * <p>These operations live here, and not in {@code io.lionweb.model}, so that the model does not
 * depend on the serialization data classes.
 */
public final class MetaPointerUtils {

  private MetaPointerUtils() {}

  /**
   * Resolves the property identified by the given {@link MetaPointer} in the classifier of the
   * instance, and sets its value.
   *
   * @throws NullPointerException if instance or propertyMetaPointer is null.
   * @throws IllegalStateException if the classifier associated with the instance is null.
   * @throws IllegalArgumentException if the classifier has no property with the given {@link
   *     MetaPointer}.
   */
  public static void setPropertyValueByMetaPointer(
      @Nonnull ClassifierInstance<?> instance,
      @Nonnull MetaPointer propertyMetaPointer,
      @Nullable Object value) {
    Objects.requireNonNull(instance, "instance should not be null");
    Objects.requireNonNull(propertyMetaPointer, "propertyMetaPointer should not be null");
    Classifier<?> classifier = instance.getClassifier();
    if (classifier == null) {
      throw new IllegalStateException(
          "Classifier should not be null for "
              + instance
              + " (class "
              + instance.getClass().getCanonicalName()
              + ")");
    }
    Property property = classifier.getPropertyByMetaPointer(propertyMetaPointer);
    if (property == null) {
      throw new IllegalArgumentException(
          "Concept "
              + classifier.qualifiedName()
              + " does not contained a property with MetaPointer "
              + propertyMetaPointer);
    }
    instance.setPropertyValue(property, value);
  }
}
