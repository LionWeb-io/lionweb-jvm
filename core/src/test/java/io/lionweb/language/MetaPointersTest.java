package io.lionweb.language;

import static org.junit.jupiter.api.Assertions.*;

import io.lionweb.serialization.data.LanguageVersion;
import io.lionweb.serialization.data.MetaPointer;
import org.junit.jupiter.api.Test;

public class MetaPointersTest {

  private Language language() {
    Language lang = new Language();
    lang.setKey("my-lang");
    lang.setVersion("2024.1");
    return lang;
  }

  @Test
  public void languageToLanguageVersionProducesInternedInstance() {
    LanguageVersion lv = language().toLanguageVersion();
    assertSame(LanguageVersion.of("my-lang", "2024.1"), lv);
    assertEquals("my-lang", lv.getKey());
    assertEquals("2024.1", lv.getVersion());
  }

  @Test
  public void languageToLanguageVersionRequiresKeyAndVersion() {
    Language noVersion = new Language();
    noVersion.setKey("k");
    assertThrows(NullPointerException.class, noVersion::toLanguageVersion);
    Language noKey = new Language();
    noKey.setVersion("1");
    assertThrows(NullPointerException.class, noKey::toLanguageVersion);
  }

  @Test
  public void entityAndFeatureMetaPointers() {
    Language lang = language();
    Concept concept = new Concept();
    concept.setName("C");
    concept.setKey("c-key");
    lang.addElement(concept);
    Property property = new Property();
    property.setName("p");
    property.setKey("p-key");
    concept.addFeature(property);

    assertSame(MetaPointer.get("my-lang", "2024.1", "c-key"), concept.toMetaPointer());
    assertSame(MetaPointer.get("my-lang", "2024.1", "p-key"), property.toMetaPointer());
  }

  @Test
  public void ofWithNullLanguage() {
    Property property = new Property();
    property.setKey("p-key");
    assertSame(MetaPointer.get(null, null, "p-key"), MetaPointers.of(property, null));
    assertSame(
        MetaPointer.get("my-lang", "2024.1", "p-key"), MetaPointers.of(property, language()));
  }
}
