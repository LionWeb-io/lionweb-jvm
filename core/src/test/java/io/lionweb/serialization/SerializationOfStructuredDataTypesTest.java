package io.lionweb.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.lionweb.LionWebVersion;
import io.lionweb.language.Field;
import io.lionweb.language.Language;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.language.StructuredDataType;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedReferenceValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

public class SerializationOfStructuredDataTypesTest extends SerializationTest {

  @Test
  public void serializeAndDeserializeLanguageWithSDTs() {
    JsonSerialization jsonSerialization = SerializationProvider.getStandardJsonSerialization();
    String serialized =
        jsonSerialization.serializeTreesToJsonString(MyNodeWithStructuredDataType.LANGUAGE);
    Language deserialized = (Language) jsonSerialization.deserializeToNodes(serialized).get(0);

    Language expected = MyNodeWithStructuredDataType.LANGUAGE;
    assertEquals(expected.getName(), deserialized.getName());
    assertEquals(expected.getID(), deserialized.getID());
    assertEquals(expected.getKey(), deserialized.getKey());
    assertEquals(expected.getElements().size(), deserialized.getElements().size());
    assertEquals(2, deserialized.getStructuredDataTypes().size());
  }

  /**
   * A language with a StructuredDataType must be deserializable with every LionWeb version that
   * supports StructuredDataTypes, independently of {@link LionWebVersion#currentVersion}.
   */
  @ParameterizedTest
  @EnumSource(
      value = LionWebVersion.class,
      names = {"v2024_1", "v2026_1"})
  public void serializeAndDeserializeLanguageWithSDTsForEachVersion(LionWebVersion version) {
    Language language =
        new Language(version, "MyLanguage").setID("l-id").setKey("l-key").setVersion("1");
    StructuredDataType sdt = new StructuredDataType(version, "sdt-id");
    sdt.setName("Point");
    sdt.setKey("sdt-key");
    language.addElement(sdt);
    Field field = new Field(version, "f-id");
    field.setName("x");
    field.setKey("f-key");
    field.setType(LionCoreBuiltins.getInteger(version));
    sdt.addField(field);

    JsonSerialization jsonSerialization =
        SerializationProvider.getStandardJsonSerialization(version);
    SerializationChunk chunk = jsonSerialization.serializeTreeToSerializationChunk(language);
    assertEquals(version.getVersionString(), chunk.getSerializationFormatVersion());
    // The reference to the builtin Integer is serialized without target id (spec section 3.4)
    SerializedReferenceValue.Entry typeEntry =
        chunk.getClassifierInstancesByID().get("f-id").getReferences().stream()
            .filter(r -> "Field-type".equals(r.getMetaPointer().getKey()))
            .findFirst()
            .get()
            .getValue()
            .get(0);
    assertNull(typeEntry.getReference());
    assertEquals("LionWeb.LionCore_builtins.Integer", typeEntry.getResolveInfo());

    String serialized = jsonSerialization.serializeTreesToJsonString(language);
    Language deserialized = (Language) jsonSerialization.deserializeToNodes(serialized).get(0);

    assertEquals(version, deserialized.getLionWebVersion());
    assertEquals(1, deserialized.getStructuredDataTypes().size());
    StructuredDataType deserializedSDT = deserialized.getStructuredDataTypes().get(0);
    assertEquals(version, deserializedSDT.getLionWebVersion());
    assertEquals("sdt-id", deserializedSDT.getID());
    assertEquals("Point", deserializedSDT.getName());
    assertEquals(1, deserializedSDT.getFields().size());
    Field deserializedField = deserializedSDT.getFields().get(0);
    assertEquals(version, deserializedField.getLionWebVersion());
    assertEquals("f-id", deserializedField.getID());
    assertEquals("x", deserializedField.getName());
    assertEquals(LionCoreBuiltins.getInteger(version), deserializedField.getType());
  }
}
