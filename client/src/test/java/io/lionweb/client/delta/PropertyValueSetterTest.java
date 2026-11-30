package io.lionweb.client.delta;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.language.Concept;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.language.Property;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.data.MetaPointer;
import org.junit.jupiter.api.Test;

public class PropertyValueSetterTest {

  private static Concept conceptWithProperty(Property property) {
    Language language = new Language("MyTestLanguage", "test-language-id", "test-language-key");
    language.setVersion("1.0");
    Concept concept = new Concept(language, "TestConcept", "test-concept-id", "test-concept-key");
    if (property != null) {
      concept.addFeature(property);
    }
    return concept;
  }

  @Test
  public void setsTheValueOfTheProperty() {
    Property property = Property.createRequired("testProp", LionCoreBuiltins.getString());
    property.setKey("test-prop-key");
    DynamicNode node = new DynamicNode("node1", conceptWithProperty(property));

    PropertyValueSetter.setPropertyValueByMetaPointer(
        node, MetaPointer.get("test-language-key", "1.0", "test-prop-key"), "test value");

    assertEquals("test value", node.getPropertyValue(property));
  }

  @Test
  public void setsANullValue() {
    Property property = Property.createOptional("optionalProp", LionCoreBuiltins.getString());
    property.setKey("optional-prop-key");
    DynamicNode node = new DynamicNode("node1", conceptWithProperty(property));
    node.setPropertyValue(property, "initial");

    PropertyValueSetter.setPropertyValueByMetaPointer(
        node, MetaPointer.get("test-language-key", "1.0", "optional-prop-key"), null);

    assertNull(node.getPropertyValue(property));
  }

  @Test
  public void nullInstanceIsRejected() {
    MetaPointer metaPointer = MetaPointer.get("test-language-key", "1.0", "test-prop-key");
    assertThrows(
        NullPointerException.class,
        () -> PropertyValueSetter.setPropertyValueByMetaPointer(null, metaPointer, "value"));
  }

  @Test
  public void nullMetaPointerIsRejected() {
    DynamicNode node = new DynamicNode("node1", conceptWithProperty(null));
    assertThrows(
        NullPointerException.class,
        () -> PropertyValueSetter.setPropertyValueByMetaPointer(node, null, "value"));
  }

  @Test
  public void nullClassifierIsReported() {
    DynamicNode node = new DynamicNode("node1", null);
    MetaPointer metaPointer = MetaPointer.get("test-language-key", "1.0", "test-prop-key");

    IllegalStateException exception =
        assertThrows(
            IllegalStateException.class,
            () -> PropertyValueSetter.setPropertyValueByMetaPointer(node, metaPointer, "value"));

    assertTrue(exception.getMessage().contains("Classifier should not be null"));
    assertTrue(exception.getMessage().contains("node1"));
  }

  @Test
  public void unknownPropertyIsReported() {
    DynamicNode node = new DynamicNode("node1", conceptWithProperty(null));
    MetaPointer metaPointer = MetaPointer.get("test-language-key", "1.0", "non-existent-prop-key");

    IllegalArgumentException exception =
        assertThrows(
            IllegalArgumentException.class,
            () -> PropertyValueSetter.setPropertyValueByMetaPointer(node, metaPointer, "value"));

    assertTrue(exception.getMessage().contains("does not contained a property with MetaPointer"));
    assertTrue(exception.getMessage().contains(metaPointer.toString()));
  }
}
