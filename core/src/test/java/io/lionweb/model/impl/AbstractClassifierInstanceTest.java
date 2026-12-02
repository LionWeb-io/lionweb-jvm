package io.lionweb.model.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.lionweb.language.Annotation;
import io.lionweb.language.Concept;
import io.lionweb.language.Containment;
import io.lionweb.language.Language;
import io.lionweb.language.Property;
import io.lionweb.language.Reference;
import io.lionweb.model.AnnotationInstance;
import io.lionweb.model.ClassifierInstance;
import io.lionweb.model.HasSettableParent;
import io.lionweb.model.MockPartitionObserver;
import io.lionweb.model.Node;
import io.lionweb.model.PartitionObserver;
import io.lionweb.model.ReferenceValue;
import io.lionweb.serialization.SimpleNode;
import io.lionweb.serialization.simplemath.IntLiteral;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.junit.jupiter.api.Test;

public class AbstractClassifierInstanceTest {

  @Test
  public void addAnnotation() {
    Annotation annotation = new Annotation();
    annotation.setID("annotation-A");

    SimpleNode n1 = new IntLiteral(1);
    AnnotationInstance ann1 = new DynamicAnnotationInstance("ann1", annotation);
    AnnotationInstance ann2 = new DynamicAnnotationInstance("ann2", annotation);
    AnnotationInstance ann1b = new DynamicAnnotationInstance("ann1", annotation);

    assertEquals(0, n1.getAnnotations().size());

    assertEquals(true, n1.addAnnotation(ann1));
    assertEquals(1, n1.getAnnotations().size());

    assertEquals(true, n1.addAnnotation(ann2));
    assertEquals(2, n1.getAnnotations().size());

    assertEquals(false, n1.addAnnotation(ann1b));
    assertEquals(2, n1.getAnnotations().size());

    assertEquals(false, n1.addAnnotation(ann1));
    assertEquals(2, n1.getAnnotations().size());
  }

  @Test
  public void addAnnotationAtIndex() {
    Annotation annotation = new Annotation();
    annotation.setID("annotation-A");
    Concept concept = new Concept();
    concept.setID("concept-A");
    concept.setPartition(true);

    DynamicNode n1 = new DynamicNode("n1", concept);
    MockPartitionObserver observer = new MockPartitionObserver();
    n1.registerPartitionObserver(observer);
    DynamicAnnotationInstance ann1 = new DynamicAnnotationInstance("ann1", annotation);
    DynamicAnnotationInstance ann2 = new DynamicAnnotationInstance("ann2", annotation);
    DynamicAnnotationInstance ann3 = new DynamicAnnotationInstance("ann3", annotation);

    n1.addAnnotation(0, ann1);
    n1.addAnnotation(0, ann2);
    n1.addAnnotation(1, ann3);
    assertEquals(Arrays.asList(ann2, ann3, ann1), n1.getAnnotations());
    assertSame(n1, ann1.getParent());
    assertSame(n1, ann3.getParent());
    assertEquals(
        Arrays.asList(
            new MockPartitionObserver.AnnotationAddedRecord(n1, 0, ann1),
            new MockPartitionObserver.AnnotationAddedRecord(n1, 0, ann2),
            new MockPartitionObserver.AnnotationAddedRecord(n1, 1, ann3)),
        observer.getRecords());

    assertThrows(IndexOutOfBoundsException.class, () -> n1.addAnnotation(4, ann1));
    assertThrows(IndexOutOfBoundsException.class, () -> n1.addAnnotation(-1, ann1));
    assertThrows(IllegalArgumentException.class, () -> n1.addAnnotation(0, ann1));
    assertEquals(Arrays.asList(ann2, ann3, ann1), n1.getAnnotations());

    // An annotation attached to another node is moved
    DynamicNode n2 = new DynamicNode("n2", concept);
    DynamicAnnotationInstance ann4 = new DynamicAnnotationInstance("ann4", annotation);
    n2.addAnnotation(ann4);
    n1.addAnnotation(3, ann4);
    assertEquals(Arrays.asList(ann2, ann3, ann1, ann4), n1.getAnnotations());
    assertEquals(Collections.emptyList(), n2.getAnnotations());
    assertSame(n1, ann4.getParent());
  }

  @Test
  public void removeAnnotation() {
    Annotation annotation = new Annotation();
    annotation.setID("annotation-A");

    SimpleNode n1 = new IntLiteral(1);
    AnnotationInstance ann1 = new DynamicAnnotationInstance("ann1", annotation);
    AnnotationInstance ann2 = new DynamicAnnotationInstance("ann2", annotation);
    AnnotationInstance ann3 = new DynamicAnnotationInstance("ann3", annotation);
    AnnotationInstance ann4 = new DynamicAnnotationInstance("ann4", annotation);
    AnnotationInstance ann5 = new DynamicAnnotationInstance("ann5", annotation);
    n1.addAnnotation(ann1);
    n1.addAnnotation(ann2);
    n1.addAnnotation(ann3);
    n1.addAnnotation(ann4);
    n1.addAnnotation(ann5);

    assertEquals(3, n1.removeAnnotation(ann4));
    assertEquals(3, n1.removeAnnotation(ann5));
    assertEquals(0, n1.removeAnnotation(ann1));
    assertEquals(1, n1.removeAnnotation(ann3));
    assertEquals(0, n1.removeAnnotation(ann2));

    assertThrows(IllegalArgumentException.class, () -> n1.removeAnnotation(ann1));
    assertThrows(IllegalArgumentException.class, () -> n1.removeAnnotation(ann2));
    assertThrows(IllegalArgumentException.class, () -> n1.removeAnnotation(ann3));
    assertThrows(IllegalArgumentException.class, () -> n1.removeAnnotation(ann4));
    assertThrows(IllegalArgumentException.class, () -> n1.removeAnnotation(ann5));
  }

  @Test
  public void addAndRemoveObservers() {
    SimpleNode n1 = new IntLiteral(1);

    PartitionObserver observer1 = new MockPartitionObserver();
    n1.registerPartitionObserver(observer1);
    assertEquals(false, n1.registerPartitionObserver(observer1));
    n1.unregisterPartitionObserver(observer1);
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer1));
  }

  @Test
  public void addAndRemoveManyObservers() {
    SimpleNode n1 = new IntLiteral(1);

    PartitionObserver observer1 = new MockPartitionObserver();
    PartitionObserver observer2 = new MockPartitionObserver();
    PartitionObserver observer3 = new MockPartitionObserver();
    PartitionObserver observer4 = new MockPartitionObserver();
    PartitionObserver observer5 = new MockPartitionObserver();
    n1.registerPartitionObserver(observer1);
    n1.registerPartitionObserver(observer2);
    n1.registerPartitionObserver(observer3);
    n1.registerPartitionObserver(observer4);
    n1.registerPartitionObserver(observer5);
    n1.unregisterPartitionObserver(observer1);
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer1));
    n1.unregisterPartitionObserver(observer2);
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer1));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer2));
    n1.unregisterPartitionObserver(observer3);
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer1));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer2));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer3));
    n1.unregisterPartitionObserver(observer4);
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer1));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer2));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer3));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer4));
    n1.unregisterPartitionObserver(observer5);
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer1));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer2));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer3));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer4));
    assertThrows(IllegalArgumentException.class, () -> n1.unregisterPartitionObserver(observer5));
  }

  @Test
  public void referenceObservabilityForReferred() {
    Annotation annotation = new Annotation();
    annotation.setID("annotation-A");

    Language language = new Language();
    language.setID("language-A");

    Concept c1 = new Concept();
    c1.setName("c1");
    c1.setID("c1-id");

    language.addElement(c1);

    Reference r1 = new Reference();
    r1.setName("r1");
    r1.setID("r1-id");
    r1.setKey("r1-key");
    c1.addFeature(r1);

    DynamicNode n1 = new DynamicNode("id-1", c1);
    DynamicNode n2 = new DynamicNode("id-2", c1);
    ReferenceValue rv1 = new ReferenceValue(null, "foo");
    int rv1Index = n1.addReferenceValue(r1, rv1);
    MockPartitionObserver observer1 = new MockPartitionObserver();
    n1.registerPartitionObserver(observer1);

    n1.setReferred(r1, rv1Index, n2);
    assertEquals(
        Arrays.asList(
            new MockPartitionObserver.ReferenceChangedRecord(
                n1, r1, 0, null, "foo", "id-2", "foo")),
        observer1.getRecords());

    n1.unregisterPartitionObserver(observer1);
    n1.setReferred(r1, rv1Index, n1);
    assertEquals(
        Arrays.asList(
            new MockPartitionObserver.ReferenceChangedRecord(
                n1, r1, 0, null, "foo", "id-2", "foo")),
        observer1.getRecords());

    n1.registerPartitionObserver(observer1);
    n1.setReferred(r1, rv1Index, n2);
    assertEquals(
        Arrays.asList(
            new MockPartitionObserver.ReferenceChangedRecord(n1, r1, 0, null, "foo", "id-2", "foo"),
            new MockPartitionObserver.ReferenceChangedRecord(
                n1, r1, 0, "id-1", "foo", "id-2", "foo")),
        observer1.getRecords());
  }

  @Test
  public void referenceObservabilityForResolveInfo() {
    Annotation annotation = new Annotation();
    annotation.setID("annotation-A");

    Language language = new Language();
    language.setID("language-A");

    Concept c1 = new Concept();
    c1.setName("c1");
    c1.setID("c1-id");

    language.addElement(c1);

    Reference r1 = new Reference();
    r1.setName("r1");
    r1.setID("r1-id");
    r1.setKey("r1-key");
    c1.addFeature(r1);

    DynamicNode n1 = new DynamicNode("id-1", c1);
    ReferenceValue rv1 = new ReferenceValue(null, "foo");
    int rv1Index = n1.addReferenceValue(r1, rv1);
    MockPartitionObserver observer1 = new MockPartitionObserver();
    n1.registerPartitionObserver(observer1);

    n1.setResolveInfo(r1, rv1Index, "B");
    assertEquals(
        Arrays.asList(
            new MockPartitionObserver.ReferenceChangedRecord(n1, r1, 0, null, "foo", null, "B")),
        observer1.getRecords());

    n1.unregisterPartitionObserver(observer1);
    n1.setResolveInfo(r1, rv1Index, "A");
    assertEquals(
        Arrays.asList(
            new MockPartitionObserver.ReferenceChangedRecord(n1, r1, 0, null, "foo", null, "B")),
        observer1.getRecords());

    n1.registerPartitionObserver(observer1);
    n1.setResolveInfo(r1, rv1Index, "B");
    assertEquals(
        Arrays.asList(
            new MockPartitionObserver.ReferenceChangedRecord(n1, r1, 0, null, "foo", null, "B"),
            new MockPartitionObserver.ReferenceChangedRecord(n1, r1, 0, null, "A", null, "B")),
        observer1.getRecords());
  }

  /**
   * A minimal node relying on the default implementations of {@link AbstractClassifierInstance} for
   * removing children and reference values.
   */
  private static class ListBackedNode extends AbstractNode implements HasSettableParent {
    private final String id;
    private final Concept concept;
    private ClassifierInstance<?> parent;
    final List<Node> children = new ArrayList<>();
    final List<ReferenceValue> refs = new ArrayList<>();

    ListBackedNode(String id, Concept concept) {
      this.id = id;
      this.concept = concept;
    }

    @Override
    public String getID() {
      return id;
    }

    @Override
    public Concept getClassifier() {
      return concept;
    }

    @Override
    public ClassifierInstance<?> getParent() {
      return parent;
    }

    @Override
    public ClassifierInstance<?> setParent(@Nullable ClassifierInstance<?> parent) {
      this.parent = parent;
      return this;
    }

    @Override
    public Object getPropertyValue(@Nonnull Property property) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void setPropertyValue(@Nonnull Property property, @Nullable Object value) {
      throw new UnsupportedOperationException();
    }

    @Override
    public List<? extends Node> getChildren(@Nonnull Containment containment) {
      return children;
    }

    @Override
    public void addChild(@Nonnull Containment containment, @Nonnull Node child) {
      children.add(child);
      ((HasSettableParent) child).setParent(this);
    }

    @Override
    public void addChild(@Nonnull Containment containment, @Nonnull Node child, int index) {
      throw new UnsupportedOperationException();
    }

    @Nonnull
    @Override
    public List<ReferenceValue> getReferenceValues(@Nonnull Reference reference) {
      return refs;
    }

    @Override
    public int addReferenceValue(@Nonnull Reference reference, @Nullable ReferenceValue value) {
      refs.add(value);
      return refs.size() - 1;
    }

    @Override
    public int addReferenceValue(
        @Nonnull Reference reference, int index, @Nullable ReferenceValue value) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void setReferenceValues(
        @Nonnull Reference reference, @Nonnull List<? extends ReferenceValue> values) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void setReferred(@Nonnull Reference reference, int index, @Nullable Node referredNode) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void setResolveInfo(
        @Nonnull Reference reference, int index, @Nullable String resolveInfo) {
      throw new UnsupportedOperationException();
    }
  }

  private static Concept conceptWithReferenceAndContainment() {
    Language language = new Language();
    language.setID("language-A");
    Concept c1 = new Concept();
    c1.setName("c1");
    c1.setID("c1-id");
    language.addElement(c1);
    Reference r1 = new Reference();
    r1.setName("r1");
    r1.setID("r1-id");
    r1.setKey("r1-key");
    r1.setMultiple(true);
    c1.addFeature(r1);
    Containment cont1 = new Containment();
    cont1.setName("cont1");
    cont1.setID("cont1-id");
    cont1.setKey("cont1-key");
    cont1.setMultiple(true);
    c1.addFeature(cont1);
    return c1;
  }

  @Test
  public void removeReferenceValueByValueRemovesIt() {
    Concept c1 = conceptWithReferenceAndContainment();
    Reference r1 = c1.getReferenceByName("r1");
    ListBackedNode n1 = new ListBackedNode("id-1", c1);
    ReferenceValue rvA = new ReferenceValue(null, "A");
    ReferenceValue rvB = new ReferenceValue(null, "B");
    n1.addReferenceValue(r1, rvA);
    n1.addReferenceValue(r1, rvB);
    MockPartitionObserver observer = new MockPartitionObserver();
    n1.registerPartitionObserver(observer);

    n1.removeReferenceValue(r1, new ReferenceValue(null, "B"));
    assertEquals(Collections.singletonList(rvA), n1.getReferenceValues(r1));
    assertEquals(
        Collections.singletonList(
            new MockPartitionObserver.ReferenceRemovedRecord(n1, r1, 1, null, "B")),
        observer.getRecords());

    n1.removeReferenceValue(r1, rvA);
    assertEquals(Collections.emptyList(), n1.getReferenceValues(r1));
    assertThrows(IllegalArgumentException.class, () -> n1.removeReferenceValue(r1, rvA));
  }

  @Test
  public void removeChildByIndexClearsParent() {
    Concept c1 = conceptWithReferenceAndContainment();
    Containment cont1 = c1.getContainmentByName("cont1");
    ListBackedNode n1 = new ListBackedNode("id-1", c1);
    ListBackedNode n2 = new ListBackedNode("id-2", c1);
    n1.addChild(cont1, n2);
    assertSame(n1, n2.getParent());

    n1.removeChild(cont1, 0);
    assertEquals(Collections.emptyList(), n1.getChildren(cont1));
    assertNull(n2.getParent());
  }
}
