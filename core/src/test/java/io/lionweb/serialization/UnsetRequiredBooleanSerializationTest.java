package io.lionweb.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.lionweb.LionWebVersion;
import io.lionweb.language.Concept;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.language.Property;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import io.lionweb.serialization.data.SerializedPropertyValue;
import org.junit.jupiter.api.Test;

/**
 * A required boolean property of a dynamic node which was never set is read as false, but it must
 * not be serialized as false: other implementations would consider it as explicitly set.
 */
public class UnsetRequiredBooleanSerializationTest {

  private static String serializedFlag(DynamicNode node) {
    JsonSerialization serialization =
        SerializationProvider.getStandardJsonSerialization(LionWebVersion.v2024_1);
    SerializedClassifierInstance serialized =
        serialization.serializeNodesToSerializationChunk(node).getClassifierInstances().get(0);
    for (SerializedPropertyValue propertyValue : serialized.getProperties()) {
      if ("flag-key".equals(propertyValue.getMetaPointer().getKey())) {
        return propertyValue.getValue();
      }
    }
    return null;
  }

  @Test
  public void unsetRequiredBooleanIsNotSerializedAsFalse() {
    Language language = new Language("MyLanguage", "my-language", "my-language-key", "1");
    Concept concept = new Concept(language, "MyConcept", "my-concept", "my-concept-key");
    Property flag =
        Property.createRequired("flag", LionCoreBuiltins.getBoolean(LionWebVersion.v2024_1))
            .setID("flag-id")
            .setKey("flag-key");
    concept.addFeature(flag);

    DynamicNode node = new DynamicNode("n1", concept);
    assertEquals(false, node.getPropertyValue(flag));
    assertFalse(node.hasPropertyValue(flag));
    assertNull(serializedFlag(node));

    node.setPropertyValue(flag, false);
    assertTrue(node.hasPropertyValue(flag));
    assertEquals("false", serializedFlag(node));

    node.setPropertyValue(flag, true);
    assertEquals("true", serializedFlag(node));
  }
}
