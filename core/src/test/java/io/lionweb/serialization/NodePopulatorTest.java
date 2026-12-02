package io.lionweb.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import io.lionweb.LionWebVersion;
import io.lionweb.language.LionCoreBuiltins;
import io.lionweb.lioncore.LionCore;
import io.lionweb.model.ClassifierInstanceUtils;
import io.lionweb.model.impl.DynamicNode;
import io.lionweb.serialization.data.SerializationChunk;
import io.lionweb.serialization.data.SerializedClassifierInstance;
import java.util.Collections;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

public class NodePopulatorTest {

  private static String suffix(LionWebVersion version) {
    return "-" + version.getVersionString().replace('.', '-');
  }

  @ParameterizedTest
  @EnumSource(
      value = LionWebVersion.class,
      names = {"v2024_1", "v2026_1"})
  public void populateReferenceToBuiltinsValueWithCorrectID(LionWebVersion version) {
    AbstractSerialization serialization =
        SerializationProvider.getStandardJsonSerialization(version);
    DeserializationStatus deserializationStatus =
        new DeserializationStatus(
            Collections.emptyList(),
            serialization.getInstanceResolver(),
            serialization.dataTypesValuesSerialization);
    NodePopulator nodePopulator =
        new NodePopulator(
            serialization, serialization.getInstanceResolver(), deserializationStatus);

    SerializationChunk chunk =
        new LowLevelJsonSerialization()
            .deserializeSerializationBlock(
                "{\n"
                    + "  \"serializationFormatVersion\": \""
                    + version.getVersionString()
                    + "\",\n"
                    + "  \"languages\": [],\n"
                    + "  \"nodes\": [\n"
                    + "    {\n"
                    + "      \"id\": \"my-node\",\n"
                    + "      \"classifier\": {\n"
                    + "        \"language\": \"LionCore-M3\",\n"
                    + "        \"version\": \""
                    + version.getVersionString()
                    + "\",\n"
                    + "        \"key\": \"Property\"\n"
                    + "      },\n"
                    + "      \"properties\": [],\n"
                    + "      \"containments\": [],\n"
                    + "      \"references\": [\n"
                    + "        {\n"
                    + "          \"reference\": {\n"
                    + "            \"language\": \"LionCore-M3\",\n"
                    + "            \"version\": \""
                    + version.getVersionString()
                    + "\",\n"
                    + "            \"key\": \"Property-type\"\n"
                    + "          },\n"
                    + "          \"targets\": [\n"
                    + "            {\n"
                    + "              \"resolveInfo\": \"LionWeb.LionCore_builtins.Boolean\",\n"
                    + "              \"reference\": \"LionCore-builtins-Boolean"
                    + suffix(version)
                    + "\"\n"
                    + "            }\n"
                    + "          ]\n"
                    + "        }\n"
                    + "      ],\n"
                    + "      \"parent\": \"io-lionweb-Properties-BooleanValue\"\n"
                    + "    }\n"
                    + "  ]\n"
                    + "}");
    SerializedClassifierInstance serializedNode = chunk.getClassifierInstances().get(0);

    DynamicNode node = new DynamicNode("my-node", LionCore.getProperty(version));
    nodePopulator.populateClassifierInstance(node, serializedNode);

    assertEquals(
        LionCoreBuiltins.getBoolean(version),
        ClassifierInstanceUtils.getOnlyReferenceValueByReferenceName(node, "type").getReferred());
  }

  @ParameterizedTest
  @EnumSource(
      value = LionWebVersion.class,
      names = {"v2024_1", "v2026_1"})
  public void populateReferenceToBuiltinsValueWithIncorrectID(LionWebVersion version) {
    AbstractSerialization serialization =
        SerializationProvider.getStandardJsonSerialization(version);
    DeserializationStatus deserializationStatus =
        new DeserializationStatus(
            Collections.emptyList(),
            serialization.getInstanceResolver(),
            serialization.dataTypesValuesSerialization);
    NodePopulator nodePopulator =
        new NodePopulator(
            serialization, serialization.getInstanceResolver(), deserializationStatus);

    SerializationChunk chunk =
        new LowLevelJsonSerialization()
            .deserializeSerializationBlock(
                "{\n"
                    + "  \"serializationFormatVersion\": \""
                    + version.getVersionString()
                    + "\",\n"
                    + "  \"languages\": [],\n"
                    + "  \"nodes\": [\n"
                    + "    {\n"
                    + "      \"id\": \"my-node\",\n"
                    + "      \"classifier\": {\n"
                    + "        \"language\": \"LionCore-M3\",\n"
                    + "        \"version\": \""
                    + version.getVersionString()
                    + "\",\n"
                    + "        \"key\": \"Property\"\n"
                    + "      },\n"
                    + "      \"properties\": [],\n"
                    + "      \"containments\": [],\n"
                    + "      \"references\": [\n"
                    + "        {\n"
                    + "          \"reference\": {\n"
                    + "            \"language\": \"LionCore-M3\",\n"
                    + "            \"version\": \""
                    + version.getVersionString()
                    + "\",\n"
                    + "            \"key\": \"Property-type\"\n"
                    + "          },\n"
                    + "          \"targets\": [\n"
                    + "            {\n"
                    + "              \"resolveInfo\": \"LionWeb.LionCore_builtins.Boolean\",\n"
                    + "              \"reference\": \""
                    + LionCoreBuiltins.getInstance(LionWebVersion.v2023_1)
                    + "\"\n"
                    + "            }\n"
                    + "          ]\n"
                    + "        }\n"
                    + "      ],\n"
                    + "      \"parent\": \"io-lionweb-Properties-BooleanValue\"\n"
                    + "    }\n"
                    + "  ]\n"
                    + "}");
    SerializedClassifierInstance serializedNode = chunk.getClassifierInstances().get(0);

    try {
      DynamicNode node = new DynamicNode("my-node", LionCore.getProperty(version));
      nodePopulator.populateClassifierInstance(node, serializedNode);
      fail("Exception was expected");
    } catch (DeserializationException t) {
      t.printStackTrace();
    }
  }

  @ParameterizedTest
  @EnumSource(
      value = LionWebVersion.class,
      names = {"v2024_1", "v2026_1"})
  public void populateReferenceToBuiltinsValueWithNoID(LionWebVersion version) {
    AbstractSerialization serialization =
        SerializationProvider.getStandardJsonSerialization(version);
    DeserializationStatus deserializationStatus =
        new DeserializationStatus(
            Collections.emptyList(),
            serialization.getInstanceResolver(),
            serialization.dataTypesValuesSerialization);
    NodePopulator nodePopulator =
        new NodePopulator(
            serialization, serialization.getInstanceResolver(), deserializationStatus, version);

    SerializationChunk chunk =
        new LowLevelJsonSerialization()
            .deserializeSerializationBlock(
                "{\n"
                    + "  \"serializationFormatVersion\": \""
                    + version.getVersionString()
                    + "\",\n"
                    + "  \"languages\": [],\n"
                    + "  \"nodes\": [\n"
                    + "    {\n"
                    + "      \"id\": \"my-node\",\n"
                    + "      \"classifier\": {\n"
                    + "        \"language\": \"LionCore-M3\",\n"
                    + "        \"version\": \""
                    + version.getVersionString()
                    + "\",\n"
                    + "        \"key\": \"Property\"\n"
                    + "      },\n"
                    + "      \"properties\": [],\n"
                    + "      \"containments\": [],\n"
                    + "      \"references\": [\n"
                    + "        {\n"
                    + "          \"reference\": {\n"
                    + "            \"language\": \"LionCore-M3\",\n"
                    + "            \"version\": \""
                    + version.getVersionString()
                    + "\",\n"
                    + "            \"key\": \"Property-type\"\n"
                    + "          },\n"
                    + "          \"targets\": [\n"
                    + "            {\n"
                    + "              \"resolveInfo\": \"LionWeb.LionCore_builtins.Boolean\",\n"
                    + "              \"reference\": null\n"
                    + "            }\n"
                    + "          ]\n"
                    + "        }\n"
                    + "      ],\n"
                    + "      \"parent\": \"io-lionweb-Properties-BooleanValue\"\n"
                    + "    }\n"
                    + "  ]\n"
                    + "}");
    SerializedClassifierInstance serializedNode = chunk.getClassifierInstances().get(0);

    DynamicNode node = new DynamicNode("my-node", LionCore.getProperty(version));
    nodePopulator.populateClassifierInstance(node, serializedNode);

    assertEquals(
        LionCoreBuiltins.getBoolean(version),
        ClassifierInstanceUtils.getOnlyReferenceValueByReferenceName(node, "type").getReferred());
  }
}
