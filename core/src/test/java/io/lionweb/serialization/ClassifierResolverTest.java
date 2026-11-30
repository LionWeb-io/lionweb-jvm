package io.lionweb.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.lionweb.serialization.data.MetaPointer;
import org.junit.jupiter.api.Test;

public class ClassifierResolverTest {

  private final MetaPointer unknown = MetaPointer.get("my-language", "1", "my-concept");

  @Test
  public void resolveClassifierThrowsUnresolvedClassifierException() {
    UnresolvedClassifierException e =
        assertThrows(
            UnresolvedClassifierException.class,
            () -> new ClassifierResolver().resolveClassifier(unknown));
    assertEquals(unknown, e.getMetaPointer());
  }

  @Test
  public void resolveConceptThrowsUnresolvedClassifierException() {
    UnresolvedClassifierException e =
        assertThrows(
            UnresolvedClassifierException.class,
            () -> new ClassifierResolver().resolveConcept(unknown));
    assertEquals(unknown, e.getMetaPointer());
  }

  @Test
  public void resolveAnnotationThrowsUnresolvedClassifierException() {
    UnresolvedClassifierException e =
        assertThrows(
            UnresolvedClassifierException.class,
            () -> new ClassifierResolver().resolveAnnotation(unknown));
    assertEquals(unknown, e.getMetaPointer());
  }
}
