package io.lionweb.client.delta;

import io.lionweb.language.Classifier;
import io.lionweb.language.Property;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.serialization.data.MetaPointer;
import java.util.Objects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Sets property values identified by a {@link MetaPointer}, as received in delta messages.
 *
 * <p>This is a package-private implementation detail of the delta client. It used to be part of
 * {@code ClassifierInstanceUtils} in core, but it was removed from there so that the model does not
 * depend on the serialization data classes.
 */
final class PropertyValueSetter {

  private PropertyValueSetter() {}

  /**
   * Resolves the property identified by the given {@link MetaPointer} in the classifier of the
   * instance, and sets its value.
   *
   * @throws NullPointerException if instance or propertyMetaPointer is null.
   * @throws IllegalStateException if the classifier associated with the instance is null.
   * @throws IllegalArgumentException if the classifier has no property with the given {@link
   *     MetaPointer}.
   */
  static void setPropertyValueByMetaPointer(
      @NotNull ClassifierInstance<?> instance,
      @NotNull MetaPointer propertyMetaPointer,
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
