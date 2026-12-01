package io.lionweb.language;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.lioncore.LionCore;
import io.lionweb.model.ReferenceValue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Verifies that the caches of {@link Classifier#allFeatures()} and related methods are invalidated
 * when the features of ancestors or the inheritance hierarchy change. See issue #312.
 */
public class FeaturesCacheInvalidationTest {

  private static Set<String> names(List<? extends Feature<?>> features) {
    return features.stream().map(Feature::getName).collect(Collectors.toSet());
  }

  private static Set<String> set(String... names) {
    return new HashSet<>(Arrays.asList(names));
  }

  private static Property prop(String name) {
    Property property = Property.createRequired(name, LionCoreBuiltins.getString(), name + "-id");
    property.setKey(name + "-key");
    return property;
  }

  private Language language() {
    return new Language("MyLanguage", "l-id", "l-key", "1");
  }

  @Test
  public void conceptCachesAreReusedWhenNothingChanges() {
    Language l = language();
    Concept c2 = new Concept(l, "C2", "c2-id", "c2-key");
    c2.addFeature(prop("p2"));
    Concept c1 = new Concept(l, "C1", "c1-id", "c1-key");
    c1.setExtendedConcept(c2);

    List<Feature<?>> features = c1.allFeatures();
    List<Property> properties = c1.allProperties();
    List<Containment> containments = c1.allContainments();
    List<Reference> references = c1.allReferences();
    List<Link<?>> links = c1.allLinks();

    // Reading and changes not affecting features (e.g., names) do not invalidate caches
    c1.getName();
    c2.getFeatures();
    c1.setName("C1-renamed");
    c2.setAbstract(true);

    assertSame(features, c1.allFeatures());
    assertSame(properties, c1.allProperties());
    assertSame(containments, c1.allContainments());
    assertSame(references, c1.allReferences());
    assertSame(links, c1.allLinks());
  }

  @Test
  public void conceptCachesAreInvalidatedWhenSettingExtendedConcept() {
    Language l = language();
    Concept c2 = new Concept(l, "C2", "c2-id", "c2-key");
    c2.addFeature(prop("p2"));
    Concept c1 = new Concept(l, "C1", "c1-id", "c1-key");
    c1.addFeature(prop("p1"));

    assertEquals(set("p1"), names(c1.allFeatures()));
    assertEquals(set("p1"), names(c1.allProperties()));

    c1.setExtendedConcept(c2);
    assertEquals(set("p1", "p2"), names(c1.allFeatures()));
    assertEquals(set("p1", "p2"), names(c1.allProperties()));

    c1.setExtendedConcept(null);
    assertEquals(set("p1"), names(c1.allFeatures()));
    assertEquals(set("p1"), names(c1.allProperties()));
  }

  @Test
  public void conceptCachesAreInvalidatedWhenAddingFeatureToAncestor() {
    Language l = language();
    Concept c3 = new Concept(l, "C3", "c3-id", "c3-key");
    Concept c2 = new Concept(l, "C2", "c2-id", "c2-key");
    c2.setExtendedConcept(c3);
    Concept c1 = new Concept(l, "C1", "c1-id", "c1-key");
    c1.setExtendedConcept(c2);

    assertEquals(set(), names(c1.allFeatures()));
    assertEquals(set(), names(c1.allContainments()));
    assertEquals(set(), names(c1.allReferences()));
    assertEquals(set(), names(c1.allLinks()));

    Containment c = new Containment("c", "c-id");
    c.setKey("c-key");
    c.setType(c3);
    c.setMultiple(true);
    c2.addFeature(c);
    Reference r = new Reference("r", "r-id");
    r.setKey("r-key");
    r.setType(c3);
    c3.addFeature(r);

    assertEquals(set("c", "r"), names(c1.allFeatures()));
    assertEquals(set("c"), names(c1.allContainments()));
    assertEquals(set("r"), names(c1.allReferences()));
    assertEquals(set("c", "r"), names(c1.allLinks()));
  }

  @Test
  public void conceptCachesAreInvalidatedWhenRemovingFeatureFromAncestor() {
    Language l = language();
    Concept c2 = new Concept(l, "C2", "c2-id", "c2-key");
    Property p2 = prop("p2");
    c2.addFeature(p2);
    Concept c1 = new Concept(l, "C1", "c1-id", "c1-key");
    c1.setExtendedConcept(c2);

    assertEquals(set("p2"), names(c1.allProperties()));
    c2.removeFeature(p2);
    assertEquals(set(), names(c1.allProperties()));
    assertEquals(set(), names(c2.allProperties()));
  }

  @Test
  public void conceptCachesAreInvalidatedWhenImplementingInterface() {
    Language l = language();
    Interface i2 = new Interface(l, "I2", "i2-id", "i2-key");
    i2.addFeature(prop("pi2"));
    Interface i1 = new Interface(l, "I1", "i1-id", "i1-key");
    i1.addFeature(prop("pi1"));
    Concept c1 = new Concept(l, "C1", "c1-id", "c1-key");

    assertEquals(set(), names(c1.allFeatures()));

    c1.addImplementedInterface(i1);
    assertEquals(set("pi1"), names(c1.allFeatures()));

    // Changing the hierarchy of an ancestor also affects the descendants
    i1.addExtendedInterface(i2);
    assertEquals(set("pi1", "pi2"), names(c1.allFeatures()));
  }

  @Test
  public void conceptCachesAreInvalidatedWhenUsingReflectiveSetters() {
    Language l = language();
    Concept c2 = new Concept(l, "C2", "c2-id", "c2-key");
    c2.addFeature(prop("p2"));
    Interface i1 = new Interface(l, "I1", "i1-id", "i1-key");
    i1.addFeature(prop("pi1"));
    Concept c1 = new Concept(l, "C1", "c1-id", "c1-key");

    assertEquals(set(), names(c1.allFeatures()));

    Concept conceptConcept = LionCore.getConcept(l.getLionWebVersion());
    c1.addReferenceValue(
        conceptConcept.getReferenceByName("extends"), new ReferenceValue(c2, "C2"));
    assertEquals(set("p2"), names(c1.allFeatures()));

    c1.setReferenceValues(
        conceptConcept.getReferenceByName("implements"),
        new ArrayList<>(Collections.singletonList(new ReferenceValue(i1, "I1"))));
    assertEquals(set("p2", "pi1"), names(c1.allFeatures()));

    c1.removeReferenceValue(conceptConcept.getReferenceByName("implements"), 0);
    assertEquals(set("p2"), names(c1.allFeatures()));

    c1.setReferred(conceptConcept.getReferenceByName("extends"), 0, null);
    assertEquals(set(), names(c1.allFeatures()));

    Property p3 = prop("p3");
    c2.addChild(conceptConcept.getContainmentByName("features"), p3);
    c1.setExtendedConcept(c2);
    assertEquals(set("p2", "p3"), names(c1.allFeatures()));

    c2.removeChild(conceptConcept.getContainmentByName("features"), 1);
    assertEquals(set("p2"), names(c1.allFeatures()));
  }

  @Test
  public void interfaceCachesAreInvalidatedWhenInheritanceOrAncestorFeaturesChange() {
    Language l = language();
    Interface i3 = new Interface(l, "I3", "i3-id", "i3-key");
    Interface i2 = new Interface(l, "I2", "i2-id", "i2-key");
    i2.addFeature(prop("p2"));
    Interface i1 = new Interface(l, "I1", "i1-id", "i1-key");
    i1.addFeature(prop("p1"));

    assertEquals(set("p1"), names(i1.allFeatures()));
    assertEquals(set("p2"), names(i2.allFeatures()));

    i1.addExtendedInterface(i2);
    assertEquals(set("p1", "p2"), names(i1.allFeatures()));

    i2.addExtendedInterface(i3);
    assertEquals(set("p1", "p2"), names(i1.allFeatures()));

    i3.addFeature(prop("p3"));
    assertEquals(set("p1", "p2", "p3"), names(i1.allFeatures()));
    assertEquals(set("p1", "p2", "p3"), names(i1.allProperties()));
    assertEquals(set("p2", "p3"), names(i2.allFeatures()));
  }

  @Test
  public void annotationCachesAreInvalidatedWhenInheritanceOrAncestorFeaturesChange() {
    Language l = language();
    Annotation a2 = new Annotation(l, "A2", "a2-id", "a2-key");
    a2.addFeature(prop("p2"));
    Annotation a3 = new Annotation(l, "A3", "a3-id", "a3-key");
    a3.addFeature(prop("p3"));
    Interface i1 = new Interface(l, "I1", "i1-id", "i1-key");
    Annotation a1 = new Annotation(l, "A1", "a1-id", "a1-key");
    a1.addFeature(prop("p1"));

    assertEquals(set("p1"), names(a1.allFeatures()));

    a1.setExtendedAnnotation(a2);
    assertEquals(set("p1", "p2"), names(a1.allFeatures()));

    a1.setExtendedAnnotation(a3);
    assertEquals(set("p1", "p3"), names(a1.allFeatures()));

    a1.addImplementedInterface(i1);
    assertEquals(set("p1", "p3"), names(a1.allFeatures()));

    i1.addFeature(prop("pi1"));
    assertEquals(set("p1", "p3", "pi1"), names(a1.allFeatures()));

    a3.addFeature(prop("p3b"));
    assertEquals(set("p1", "p3", "p3b", "pi1"), names(a1.allProperties()));
  }

  @Test
  public void lionCoreCachesAreNotInvalidatedByChangesToOtherLanguages() {
    Concept conceptConcept = LionCore.getConcept();
    List<Feature<?>> features = conceptConcept.allFeatures();
    List<Reference> references = conceptConcept.allReferences();

    Language l = language();
    Concept c2 = new Concept(l, "C2", "c2-id", "c2-key");
    Concept c1 = new Concept(l, "C1", "c1-id", "c1-key");
    c1.setExtendedConcept(c2);
    c2.addFeature(prop("p2"));

    assertSame(features, conceptConcept.allFeatures());
    assertSame(references, conceptConcept.allReferences());
    assertEquals(set("p2"), names(c1.allFeatures()));
  }
}
