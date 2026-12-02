package io.lionweb.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.lionweb.LionWebVersion;
import io.lionweb.validation.LanguageValidator;
import io.lionweb.validation.ValidationResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

public class LionCoreBuiltinsTest {

  @Test
  public void stringPrimitiveType() {
    PrimitiveType string =
        (PrimitiveType) LionCoreBuiltins.getInstance().getElementByName("String");
    assertEquals("String", string.getName());
    assertEquals("LionCore_builtins.String", string.qualifiedName());
  }

  @Test
  public void primitiveTypesHaveAgreedIDsv2023() {
    assertEquals(
        "LionCore-builtins-String", LionCoreBuiltins.getString(LionWebVersion.v2023_1).getID());
    assertEquals(
        "LionCore-builtins-Boolean", LionCoreBuiltins.getBoolean(LionWebVersion.v2023_1).getID());
    assertEquals(
        "LionCore-builtins-Integer", LionCoreBuiltins.getInteger(LionWebVersion.v2023_1).getID());
    assertEquals(
        "LionCore-builtins-JSON", LionCoreBuiltins.getJSON(LionWebVersion.v2023_1).getID());
  }

  @ParameterizedTest
  @EnumSource(
      value = LionWebVersion.class,
      names = {"v2024_1", "v2026_1"})
  public void primitiveTypesHaveAgreedIDsFrom2024_1(LionWebVersion version) {
    String suffix = "-" + version.getVersionString().replace('.', '-');
    assertEquals("LionCore-builtins-String" + suffix, LionCoreBuiltins.getString(version).getID());
    assertEquals(
        "LionCore-builtins-Boolean" + suffix, LionCoreBuiltins.getBoolean(version).getID());
    assertEquals(
        "LionCore-builtins-Integer" + suffix, LionCoreBuiltins.getInteger(version).getID());
    assertThrows(IllegalArgumentException.class, () -> LionCoreBuiltins.getJSON(version));
  }

  @ParameterizedTest
  @EnumSource(LionWebVersion.class)
  public void lionCoreBuiltinsIsValid(LionWebVersion version) {
    ValidationResult vr = new LanguageValidator().validate(LionCoreBuiltins.getInstance(version));
    if (!vr.isSuccessful()) {
      throw new RuntimeException("LionCoreBuiltins Language is not valid: " + vr);
    }
  }
}
