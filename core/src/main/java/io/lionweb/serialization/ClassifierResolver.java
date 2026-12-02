package io.lionweb.serialization;

import io.lionweb.language.Annotation;
import io.lionweb.language.Classifier;
import io.lionweb.language.Concept;
import io.lionweb.language.Language;
import io.lionweb.serialization.data.MetaPointer;
import java.util.HashMap;
import java.util.Map;
import javax.annotation.Nonnull;

/**
 * This class is responsible to resolve the Classifier associate with a given Classifier ID.
 *
 * <p>While initially just know classifiers which have been explicitly registered, in the future it
 * could adopt more advanced resolution strategies.
 */
public class ClassifierResolver {
  private final Map<MetaPointer, Concept> registeredConcepts = new HashMap<>();
  private final Map<MetaPointer, Annotation> registeredAnnotations = new HashMap<>();

  /**
   * Abstract concepts are kept apart from the ones that can be instantiated. Specification 2026.1,
   * section 4.4, requires the classifier of a node to be an Annotation or a non-abstract Concept.
   * Keeping them in a separate map makes this check free: resolving a concrete classifier is
   * exactly as before, and the abstract map is consulted only when the lookup fails, i.e., once per
   * failed resolution and never on the successful path taken for each node.
   */
  private final Map<MetaPointer, Concept> registeredAbstractConcepts = new HashMap<>();

  @Nonnull
  public Classifier<?> resolveClassifier(@Nonnull MetaPointer conceptMetaPointer) {
    if (registeredConcepts.containsKey(conceptMetaPointer)) {
      return registeredConcepts.get(conceptMetaPointer);
    } else if (registeredAnnotations.containsKey(conceptMetaPointer)) {
      return registeredAnnotations.get(conceptMetaPointer);
    } else {
      throw unresolved(conceptMetaPointer, "classifier");
    }
  }

  @Nonnull
  public Concept resolveConcept(@Nonnull MetaPointer conceptMetaPointer) {
    if (registeredConcepts.containsKey(conceptMetaPointer)) {
      return registeredConcepts.get(conceptMetaPointer);
    } else {
      throw unresolved(conceptMetaPointer, "concept");
    }
  }

  @Nonnull
  public Annotation resolveAnnotation(@Nonnull MetaPointer metaPointer) {
    if (registeredAnnotations.containsKey(metaPointer)) {
      return registeredAnnotations.get(metaPointer);
    } else {
      throw new UnresolvedClassifierException(
          metaPointer, "Unable to resolve annotation with metaPointer " + metaPointer);
    }
  }

  @Nonnull
  public ClassifierResolver registerLanguage(@Nonnull Language language) {
    language
        .getElements()
        .forEach(
            e -> {
              if (e instanceof Concept) {
                registerConcept((Concept) e);
              } else if (e instanceof Annotation) {
                registerAnnotation((Annotation) e);
              }
            });
    return this;
  }

  private UnresolvedClassifierException unresolved(MetaPointer metaPointer, String kind) {
    if (registeredAbstractConcepts.containsKey(metaPointer)) {
      return new UnresolvedClassifierException(
          metaPointer,
          "Cannot resolve "
              + kind
              + " with metaPointer "
              + metaPointer
              + ": it is an abstract concept, and nodes cannot be instances of abstract concepts");
    }
    return new UnresolvedClassifierException(
        metaPointer, "Unable to resolve " + kind + " with metaPointer " + metaPointer);
  }

  private void registerConcept(Concept concept) {
    MetaPointer metaPointer = concept.toMetaPointer();
    if (concept.isAbstract()) {
      registeredConcepts.remove(metaPointer);
      registeredAbstractConcepts.put(metaPointer, concept);
    } else {
      registeredAbstractConcepts.remove(metaPointer);
      registeredConcepts.put(metaPointer, concept);
    }
  }

  private void registerAnnotation(Annotation annotation) {
    registeredAnnotations.put(annotation.toMetaPointer(), annotation);
  }
}
