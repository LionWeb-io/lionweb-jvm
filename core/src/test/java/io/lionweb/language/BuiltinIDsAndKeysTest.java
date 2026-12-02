package io.lionweb.language;

import static io.lionweb.LionWebVersion.v2023_1;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.lionweb.LionWebVersion;
import io.lionweb.lioncore.LionCore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

public class BuiltinIDsAndKeysTest {

  @Test
  public void M3ElementsHasExpectedIDsIn2023_1() {
    assertEquals("-id-Concept", LionCore.getConcept(v2023_1).getID());
    assertEquals(
        "-id-Concept-abstract", LionCore.getConcept(v2023_1).getPropertyByName("abstract").getID());
    assertEquals(
        "-id-Concept-extends", LionCore.getConcept(v2023_1).getReferenceByName("extends").getID());
    assertEquals(
        "-id-Concept-implements",
        LionCore.getConcept(v2023_1).getReferenceByName("implements").getID());

    assertEquals("-id-Interface", LionCore.getInterface(v2023_1).getID());
    assertEquals(
        "-id-Interface-extends",
        LionCore.getInterface(v2023_1).getReferenceByName("extends").getID());

    assertEquals("-id-Containment", LionCore.getContainment(v2023_1).getID());

    assertEquals("-id-DataType", LionCore.getDataType(v2023_1).getID());

    assertEquals("-id-Enumeration", LionCore.getEnumeration(v2023_1).getID());
    assertEquals(
        "-id-Enumeration-literals",
        LionCore.getEnumeration(v2023_1).getContainmentByName("literals").getID());

    assertEquals("-id-EnumerationLiteral", LionCore.getEnumerationLiteral(v2023_1).getID());

    assertEquals("-id-Feature", LionCore.getFeature(v2023_1).getID());
    assertEquals(
        "-id-Feature-optional", LionCore.getFeature(v2023_1).getPropertyByName("optional").getID());

    assertEquals("-id-Classifier", LionCore.getClassifier(v2023_1).getID());
    assertEquals(
        "-id-Classifier-features",
        LionCore.getClassifier(v2023_1).getContainmentByName("features").getID());

    assertEquals("-id-Link", LionCore.getLink(v2023_1).getID());
    assertEquals(
        "-id-Link-multiple", LionCore.getLink(v2023_1).getPropertyByName("multiple").getID());
    assertEquals("-id-Link-type", LionCore.getLink(v2023_1).getReferenceByName("type").getID());

    assertEquals("-id-Language", LionCore.getLanguage(v2023_1).getID());
    assertEquals(
        "LionCore-builtins-INamed-name",
        LionCore.getLanguage(v2023_1).getPropertyByName("name").getID());
    assertEquals("-id-IKeyed-key", LionCore.getLanguage(v2023_1).getPropertyByName("key").getID());
    assertEquals(
        "-id-Language-dependsOn",
        LionCore.getLanguage(v2023_1).getReferenceByName("dependsOn").getID());
    assertEquals(
        "-id-Language-entities",
        LionCore.getLanguage(v2023_1).getContainmentByName("entities").getID());

    assertEquals("-id-LanguageEntity", LionCore.getLanguageEntity(v2023_1).getID());

    assertEquals("-id-PrimitiveType", LionCore.getPrimitiveType(v2023_1).getID());

    assertEquals("-id-Property", LionCore.getProperty(v2023_1).getID());
    assertEquals(
        "-id-Property-type", LionCore.getProperty(v2023_1).getReferenceByName("type").getID());

    assertEquals("-id-Reference", LionCore.getReference(v2023_1).getID());
  }

  @ParameterizedTest
  @EnumSource(
      value = LionWebVersion.class,
      names = {"v2024_1", "v2026_1"})
  public void M3ElementsHasExpectedIDsFrom2024_1(LionWebVersion version) {
    String suffix = "-" + version.getVersionString().replace('.', '-');
    assertEquals("-id-Concept" + suffix, LionCore.getConcept(version).getID());
    assertEquals(
        "-id-Concept-abstract" + suffix,
        LionCore.getConcept(version).getPropertyByName("abstract").getID());
    assertEquals(
        "-id-Concept-extends" + suffix,
        LionCore.getConcept(version).getReferenceByName("extends").getID());
    assertEquals(
        "-id-Concept-implements" + suffix,
        LionCore.getConcept(version).getReferenceByName("implements").getID());

    assertEquals("-id-Interface" + suffix, LionCore.getInterface(version).getID());
    assertEquals(
        "-id-Interface-extends" + suffix,
        LionCore.getInterface(version).getReferenceByName("extends").getID());

    assertEquals("-id-Containment" + suffix, LionCore.getContainment(version).getID());

    assertEquals("-id-DataType" + suffix, LionCore.getDataType(version).getID());

    assertEquals("-id-Enumeration" + suffix, LionCore.getEnumeration(version).getID());
    assertEquals(
        "-id-Enumeration-literals" + suffix,
        LionCore.getEnumeration(version).getContainmentByName("literals").getID());

    assertEquals(
        "-id-EnumerationLiteral" + suffix, LionCore.getEnumerationLiteral(version).getID());

    assertEquals("-id-Feature" + suffix, LionCore.getFeature(version).getID());
    assertEquals(
        "-id-Feature-optional" + suffix,
        LionCore.getFeature(version).getPropertyByName("optional").getID());

    assertEquals("-id-Classifier" + suffix, LionCore.getClassifier(version).getID());
    assertEquals(
        "-id-Classifier-features" + suffix,
        LionCore.getClassifier(version).getContainmentByName("features").getID());

    assertEquals("-id-Link" + suffix, LionCore.getLink(version).getID());
    assertEquals(
        "-id-Link-multiple" + suffix,
        LionCore.getLink(version).getPropertyByName("multiple").getID());
    assertEquals(
        "-id-Link-type" + suffix, LionCore.getLink(version).getReferenceByName("type").getID());

    assertEquals("-id-Language" + suffix, LionCore.getLanguage(version).getID());
    assertEquals(
        "LionCore-builtins-INamed-name" + suffix,
        LionCore.getLanguage(version).getPropertyByName("name").getID());
    assertEquals(
        "-id-IKeyed-key" + suffix, LionCore.getLanguage(version).getPropertyByName("key").getID());
    assertEquals(
        "-id-Language-dependsOn" + suffix,
        LionCore.getLanguage(version).getReferenceByName("dependsOn").getID());
    assertEquals(
        "-id-Language-entities" + suffix,
        LionCore.getLanguage(version).getContainmentByName("entities").getID());

    assertEquals("-id-LanguageEntity" + suffix, LionCore.getLanguageEntity(version).getID());

    assertEquals("-id-PrimitiveType" + suffix, LionCore.getPrimitiveType(version).getID());

    assertEquals("-id-Property" + suffix, LionCore.getProperty(version).getID());
    assertEquals(
        "-id-Property-type" + suffix,
        LionCore.getProperty(version).getReferenceByName("type").getID());

    assertEquals("-id-Reference" + suffix, LionCore.getReference(version).getID());
  }

  @ParameterizedTest
  @EnumSource(LionWebVersion.class)
  public void M3ElementsHasExpectedKeys(LionWebVersion version) {
    assertEquals("Concept", LionCore.getConcept(version).getKey());
    assertEquals(
        "Concept-abstract", LionCore.getConcept(version).getPropertyByName("abstract").getKey());
    assertEquals(
        "Concept-extends", LionCore.getConcept(version).getReferenceByName("extends").getKey());
    assertEquals(
        "Concept-implements",
        LionCore.getConcept(version).getReferenceByName("implements").getKey());

    assertEquals("Interface", LionCore.getInterface(version).getKey());
    assertEquals(
        "Interface-extends", LionCore.getInterface(version).getReferenceByName("extends").getKey());

    assertEquals("Containment", LionCore.getContainment(version).getKey());

    assertEquals("DataType", LionCore.getDataType(version).getKey());

    assertEquals("Enumeration", LionCore.getEnumeration(version).getKey());
    assertEquals(
        "Enumeration-literals",
        LionCore.getEnumeration(version).getContainmentByName("literals").getKey());

    assertEquals("EnumerationLiteral", LionCore.getEnumerationLiteral(version).getKey());

    assertEquals("Feature", LionCore.getFeature(version).getKey());
    assertEquals(
        "Feature-optional", LionCore.getFeature(version).getPropertyByName("optional").getKey());

    assertEquals("Classifier", LionCore.getClassifier(version).getKey());
    assertEquals(
        "Classifier-features",
        LionCore.getClassifier(version).getContainmentByName("features").getKey());

    assertEquals("Link", LionCore.getLink(version).getKey());
    assertEquals("Link-multiple", LionCore.getLink(version).getPropertyByName("multiple").getKey());
    assertEquals("Link-type", LionCore.getLink(version).getReferenceByName("type").getKey());

    assertEquals("Language", LionCore.getLanguage(version).getKey());
    assertEquals(
        "LionCore-builtins-INamed-name",
        LionCore.getLanguage(version).getPropertyByName("name").getKey());
    assertEquals("IKeyed-key", LionCore.getLanguage(version).getPropertyByName("key").getKey());
    assertEquals(
        "Language-dependsOn",
        LionCore.getLanguage(version).getReferenceByName("dependsOn").getKey());
    assertEquals(
        "Language-entities",
        LionCore.getLanguage(version).getContainmentByName("entities").getKey());

    assertEquals("LanguageEntity", LionCore.getLanguageEntity(version).getKey());

    assertEquals("PrimitiveType", LionCore.getPrimitiveType(version).getKey());

    assertEquals("Property", LionCore.getProperty(version).getKey());
    assertEquals(
        "Property-type", LionCore.getProperty(version).getReferenceByName("type").getKey());

    assertEquals("Reference", LionCore.getReference(version).getKey());
  }
}
