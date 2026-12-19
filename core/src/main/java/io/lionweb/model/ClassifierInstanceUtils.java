package io.lionweb.model;

import static io.lionweb.utils.Autoresolve.LIONCOREBUILTINS_AUTORESOLVE_PREFIX;
import static io.lionweb.utils.Autoresolve.LIONCORE_AUTORESOLVE_PREFIX;

import io.lionweb.LionWebVersion;
import io.lionweb.language.*;
import java.util.*;
import java.util.stream.Collectors;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Static utility methods that operate on {@link ClassifierInstance} objects. Covers property,
 * child, reference, and annotation access by name or meta-pointer, as well as common traversal
 * helpers.
 */
public class ClassifierInstanceUtils {

  private ClassifierInstanceUtils() {
    // Prevent instantiation
  }

  // Public methods about properties

  @Nullable
  public static Object getPropertyValueByName(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String propertyName) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(propertyName, "propertyName should not be null");
    Property property = _this.getClassifier().getPropertyByName(propertyName);
    if (property == null) {
      throw new IllegalArgumentException(
          "Concept "
              + _this.getClassifier().qualifiedName()
              + " does not contained a property named "
              + propertyName);
    }
    return _this.getPropertyValue(property);
  }

  public static void setPropertyValueByName(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String propertyName, @Nullable Object value) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(propertyName, "propertyName should not be null");
    Classifier<?> classifier = _this.getClassifier();
    if (classifier == null) {
      throw new IllegalStateException(
          "Classifier should not be null for "
              + _this
              + " (class "
              + _this.getClass().getCanonicalName()
              + ")");
    }
    Property property = classifier.getPropertyByName(propertyName);
    if (property == null) {
      throw new IllegalArgumentException(
          "Concept "
              + _this.getClassifier().qualifiedName()
              + " does not contained a property named "
              + propertyName);
    }
    _this.setPropertyValue(property, value);
  }

  @Nullable
  public static Object getPropertyValueByID(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String propertyID) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(propertyID, "propertyID should not be null");
    Property property = _this.getClassifier().getPropertyByID(propertyID);
    if (property == null) {
      throw new IllegalArgumentException(
          "Concept "
              + _this.getClassifier().qualifiedName()
              + " does not contained a property with ID "
              + propertyID);
    }
    return _this.getPropertyValue(property);
  }

  // Public methods about containments

  /** This return all the Nodes directly contained into this Node. */
  @Nonnull
  public static List<Node> getChildren(@Nonnull ClassifierInstance<?> _this) {
    Objects.requireNonNull(_this, "_this should not be null");
    List<Node> allChildren = new LinkedList<>();
    _this.getClassifier().allContainments().stream()
        .map(c -> _this.getChildren(c))
        .forEach(children -> allChildren.addAll(children));
    return allChildren;
  }

  @Nonnull
  public static List<? extends Node> getChildrenByContainmentName(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String containmentName) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(containmentName, "containmentName should not be null");
    return _this.getChildren(_this.getClassifier().requireContainmentByName(containmentName));
  }

  @Nullable
  public static Node getOnlyChildByContainmentName(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String containmentName) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(containmentName, "containmentName should not be null");
    List<? extends Node> children = getChildrenByContainmentName(_this, containmentName);
    if (children.size() > 1) {
      throw new IllegalStateException();
    } else if (children.isEmpty()) {
      return null;
    } else {
      return children.get(0);
    }
  }

  public static void setOnlyChildByContainmentName(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String containmentName, @Nullable Node child) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(containmentName, "containmentName should not be null");
    Containment containment = _this.getClassifier().requireContainmentByName(containmentName);
    if (containment.isMultiple()) {
      throw new IllegalArgumentException("Cannot invoke this method with a multiple containment");
    }
    List<? extends Node> children = _this.getChildren(containment);
    if (children.size() > 1) {
      throw new IllegalStateException(
          "The node should not have multiple children under containment " + containment);
    }
    if (!children.isEmpty()) {
      _this.removeChild(children.get(0));
    }
    if (child != null) {
      _this.addChild(containment, child);
    }
  }

  // Public methods about references

  @Nonnull
  public static List<ReferenceValue> getReferenceValues(@Nonnull ClassifierInstance<?> _this) {
    Objects.requireNonNull(_this, "_this should not be null");
    List<ReferenceValue> allReferredValues = new LinkedList<>();
    _this.getClassifier().allReferences().stream()
        .map(r -> _this.getReferenceValues(r))
        .forEach(referenceValues -> allReferredValues.addAll(referenceValues));
    return allReferredValues;
  }

  public static void setOnlyReferenceValue(
      @Nonnull ClassifierInstance<?> _this,
      @Nonnull Reference reference,
      @Nullable ReferenceValue value) {
    Objects.requireNonNull(_this, "_this should not be null");
    if (value == null) {
      _this.setReferenceValues(reference, List.of());
    } else {
      _this.setReferenceValues(reference, List.of(value));
    }
  }

  public static void setOnlyReferenceValueByName(
      @Nonnull ClassifierInstance<?> _this,
      @Nonnull String referenceName,
      @Nullable ReferenceValue value) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(referenceName, "referenceName should not be null");
    Reference reference = _this.getClassifier().requireReferenceByName(referenceName);
    setOnlyReferenceValue(_this, reference, value);
  }

  public static void setReferenceValuesByName(
      @Nonnull ClassifierInstance<?> _this,
      @Nonnull String referenceName,
      @Nonnull List<? extends ReferenceValue> values) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(referenceName, "referenceName should not be null");
    Objects.requireNonNull(values, "values should not be null");
    Reference reference = _this.getClassifier().requireReferenceByName(referenceName);
    _this.setReferenceValues(reference, values);
  }

  /**
   * Return the Nodes referred to under the specified Reference link. This returns an empty list if
   * no Node is associated with the specified Reference link.
   *
   * <p>The Node returned is guaranteed to be either part of this Node's Model or of Models imported
   * by this Node's Model.
   *
   * <p>Please note that it may contain null values in case of ReferenceValue with a null referred
   * field.
   */
  @Nonnull
  public static List<Node> getReferredNodes(
      @Nonnull ClassifierInstance<?> _this, @Nonnull Reference reference) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(reference, "reference should not be null");
    return _this.getReferenceValues(reference).stream()
        .map(v -> v.getReferred())
        .collect(Collectors.toList());
  }

  /**
   * Return the Nodes referred to under any Reference link. This returns an empty list if no Node is
   * referred by this Node.
   *
   * <p>The Node returned is guaranteed to be either part of this Node's Model or of Models imported
   * by this Node's Model.
   *
   * <p>Please note that this will not return null values, differently from the variant taking a
   * Reference. It may contain duplicates.
   */
  @Nonnull
  public static List<Node> getReferredNodes(@Nonnull ClassifierInstance<?> _this) {
    Objects.requireNonNull(_this, "_this should not be null");
    return getReferenceValues(_this).stream()
        .map(rv -> rv.getReferred())
        .filter(n -> n != null)
        .collect(Collectors.toList());
  }

  @Nonnull
  public static List<ReferenceValue> getReferenceValueByName(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String referenceName) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(referenceName, "referenceName should not be null");
    Classifier<?> classifier = _this.getClassifier();
    if (classifier == null) {
      throw new IllegalStateException(
          "Concept should not be null for "
              + _this
              + " (class "
              + _this.getClass().getCanonicalName()
              + ")");
    }
    Reference reference = classifier.getReferenceByName(referenceName);
    if (reference == null) {
      throw new IllegalArgumentException(
          "Concept "
              + _this.getClassifier().qualifiedName()
              + " does not contain a property named "
              + referenceName);
    }
    return _this.getReferenceValues(reference);
  }

  @Nullable
  public static ReferenceValue getOnlyReferenceValueByReferenceName(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String referenceName) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(referenceName, "referenceName should not be null");
    List<ReferenceValue> referenceValues = getReferenceValueByName(_this, referenceName);
    if (referenceValues.size() > 1) {
      throw new IllegalStateException();
    } else if (referenceValues.isEmpty()) {
      return null;
    } else {
      return referenceValues.get(0);
    }
  }

  /**
   * Adds a child node to the specified {@link ClassifierInstance} under a containment defined by
   * the given containment name.
   *
   * @param _this the {@link ClassifierInstance} to which the child node will be added. Must not be
   *     null.
   * @param containmentName the name of the containment under which the child will be added. Must
   *     not be null.
   * @param child the {@link Node} instance to be added as a child. Must not be null.
   * @throws NullPointerException if any of the parameters is null.
   * @throws IllegalArgumentException if the specified containment name is not found in the
   *     classifier.
   */
  public static void addChild(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String containmentName, @Nonnull Node child) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(containmentName, "containmentName should not be null");
    Objects.requireNonNull(child, "child should not be null");
    Containment containment = _this.getClassifier().getContainmentByName(containmentName);
    if (containment == null) {
      throw new IllegalArgumentException(
          "Concept "
              + _this.getClassifier().qualifiedName()
              + " does not contained a containment named "
              + containmentName);
    }
    _this.addChild(containment, child);
  }

  /**
   * Adds a reference to a target {@link Node} in the specified {@link ClassifierInstance} by
   * resolving the reference using its name.
   *
   * @param _this the {@link ClassifierInstance} to which the reference is to be added. Must not be
   *     null.
   * @param referenceName the name of the reference to resolve in the classifier associated with the
   *     specified {@link ClassifierInstance}. Must not be null.
   * @param target the target {@link Node} that the reference will point to. Must not be null.
   * @param <T> the type of the target node, which must extend {@link Node}.
   * @throws NullPointerException if any of the parameters is null.
   * @throws IllegalArgumentException if the reference name cannot be resolved within the classifier
   *     associated with the specified {@link ClassifierInstance}.
   */
  public static <T extends Node> void addReferenceByName(
      @Nonnull ClassifierInstance<?> _this, @Nonnull String referenceName, @Nonnull T target) {
    Objects.requireNonNull(_this, "_this should not be null");
    Objects.requireNonNull(referenceName, "referenceName should not be null");
    Reference reference = _this.getClassifier().requireReferenceByName(referenceName);
    _this.addReferenceValue(reference, referenceTo(target));
  }

  /**
   * Creates a {@link ReferenceValue} instance for the given {@link Node}. If the {@link Node}
   * implements {@link INamed}, the reference will include its name. Otherwise, it attempts to
   * retrieve the "name" property from the {@link Node}'s classifier and use its value in the
   * reference.
   *
   * @param _this the {@link Node} for which the {@link ReferenceValue} is to be created. Must not
   *     be null.
   * @return a {@link ReferenceValue} representing the given {@link Node}. The name in the reference
   *     will be null if the {@link Node} does not implement {@link INamed} and no "name" property
   *     is found.
   */
  public static ReferenceValue referenceTo(@Nonnull Node _this) {
    if (_this instanceof INamed) {
      return new ReferenceValue(_this, ((INamed) _this).getName());
    } else {
      Property nameProperty = _this.getClassifier().getPropertyByName("name");
      if (nameProperty == null) {
        return new ReferenceValue(_this, null);
      } else {
        return new ReferenceValue(_this, (String) _this.getPropertyValue(nameProperty));
      }
    }
  }

  public static ReferenceValue referenceTo(@Nonnull LanguageEntity<?> _this) {
    // Unfortunately we cannot refer to LionCore and LionCoreBuiltins as this method get called
    // during their initialization
    if (_this.getLanguage() != null
        && "LionCore_M3".equals(_this.getLanguage().getName())
        && _this.getLionWebVersion().isAtLeast(LionWebVersion.v2024_1)) {
      return new ReferenceValue(_this, LIONCORE_AUTORESOLVE_PREFIX + _this.getName());
    } else if (_this.getLanguage() != null
        && _this.getLanguage() instanceof LionCoreBuiltins
        && _this.getLionWebVersion().isAtLeast(LionWebVersion.v2024_1)) {
      return new ReferenceValue(_this, LIONCOREBUILTINS_AUTORESOLVE_PREFIX + _this.getName());
    } else {
      return new ReferenceValue(_this, _this.getName());
    }
  }

  public static boolean isBuiltinElement(@Nonnull Node _this) {
    if (_this instanceof LanguageEntity<?>) {
      return isBuiltinElement((LanguageEntity<?>) _this);
    } else if (_this instanceof Language) {
      String key = ((Language) _this).getKey();
      return Objects.equals(key, "LionCore-M3") || Objects.equals(key, "LionCore-builtins");
    } else {
      return false;
    }
  }

  public static boolean isBuiltinElement(@Nonnull LanguageEntity<?> _this) {
    Language language = _this.getLanguage();
    if (language == null) {
      return false;
    }
    if ("LionCore-M3".equals(language.getKey())) {
      return true;
    } else return "LionCore-builtins".equals(language.getKey());
  }

  // Identity is only a fast path
  @SuppressWarnings("ReferenceEquality")
  public static boolean shallowClassifierInstanceEquality(
      @Nullable ClassifierInstance<?> classifierInstance1,
      @Nullable ClassifierInstance<?> classifierInstance2) {
    if (classifierInstance1 == classifierInstance2) return true;
    if (classifierInstance1 == null || classifierInstance2 == null) return false;
    if (classifierInstance1.getID() != null) {
      return Objects.equals(classifierInstance1.getID(), classifierInstance2.getID());
    }
    return Objects.equals(classifierInstance1, classifierInstance2);
  }

  public static boolean shallowAnnotationsEquality(
      List<AnnotationInstance> annotations1, List<AnnotationInstance> annotations2) {
    int size1 = annotations1 == null ? 0 : annotations1.size();
    int size2 = annotations2 == null ? 0 : annotations2.size();
    if (size1 != size2) return false;
    for (int i = 0; i < size1; i++) {
      if (!shallowClassifierInstanceEquality(annotations1.get(i), annotations2.get(i)))
        return false;
    }
    return true;
  }

  public static boolean shallowContainmentEquality(
      List<? extends Node> childrenA, List<? extends Node> childrenB) {
    if (childrenA.size() != childrenB.size()) return false;
    for (int i = 0, n = childrenA.size(); i < n; i++) {
      if (!shallowClassifierInstanceEquality(childrenA.get(i), childrenB.get(i))) return false;
    }
    return true;
  }

  public static boolean shallowReferenceEquality(
      List<ReferenceValue> references1, List<ReferenceValue> references2) {
    if (references1.size() != references2.size()) return false;
    for (int i = 0, n = references1.size(); i < n; i++) {
      ReferenceValue rv1 = references1.get(i), rv2 = references2.get(i);
      String referredID1 = rv1.getReferredID();
      String referredID2 = rv2.getReferredID();
      if (referredID1 == null && referredID2 == null) {
        if (!Objects.equals(rv1.getResolveInfo(), rv2.getResolveInfo())) return false;
      } else {
        if (!Objects.equals(referredID1, referredID2)) return false;
      }
    }
    return true;
  }
}
