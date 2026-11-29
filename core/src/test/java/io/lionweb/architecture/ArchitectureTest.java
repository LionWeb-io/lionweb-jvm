package io.lionweb.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;
import com.tngtech.archunit.library.freeze.FreezingArchRule;

/**
 * Architecture rules for the core module.
 *
 * <p>Rules that the code base already satisfies are enforced strictly. Rules that are currently
 * violated (such as package cycles) are frozen: existing violations are recorded in {@code
 * src/test/resources/archunit_store} and only new violations make the build fail. When a frozen
 * violation is fixed, it is automatically removed from the store.
 */
@AnalyzeClasses(
    packages = "io.lionweb",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
public class ArchitectureTest {

  // ---------------------------------------------------------------------------------------------
  // Layering
  // ---------------------------------------------------------------------------------------------

  /** Serialization sits on top of the model: the model must not know how it is serialized. */
  @ArchTest
  static final ArchRule serializationIsNotUsedByLowerLayers =
      noClasses()
          .that()
          .resideInAnyPackage(
              "io.lionweb",
              "io.lionweb.api..",
              "io.lionweb.language..",
              "io.lionweb.lioncore..",
              "io.lionweb.model..",
              "io.lionweb.serialization.data..",
              "io.lionweb.utils..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("io.lionweb.serialization")
          .because("the serialization layer must be built on top of the model, not the other way");

  /** The serialization data classes are plain data structures, independent of the node model. */
  @ArchTest
  static final ArchRule serializationDataIsIndependentFromTheModel =
      noClasses()
          .that()
          .resideInAPackage("io.lionweb.serialization.data..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "io.lionweb.api..",
              "io.lionweb.model..",
              "io.lionweb.lioncore..",
              "io.lionweb.utils..")
          .because("serialization data classes should be usable without the node model");

  /** The repository API is used only by serialization, and only uses the model. */
  @ArchTest
  static final ArchRule apiIsOnlyUsedBySerialization =
      noClasses()
          .that()
          .resideOutsideOfPackages("io.lionweb.api..", "io.lionweb.serialization")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("io.lionweb.api..");

  @ArchTest
  static final ArchRule apiOnlyDependsOnTheModel =
      noClasses()
          .that()
          .resideInAPackage("io.lionweb.api..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "io.lionweb.language..",
              "io.lionweb.lioncore..",
              "io.lionweb.serialization..",
              "io.lionweb.utils..");

  // ---------------------------------------------------------------------------------------------
  // Cycles
  // ---------------------------------------------------------------------------------------------

  /** Existing cycles are frozen; new ones are not allowed. */
  @ArchTest
  static final ArchRule noNewPackageCycles =
      FreezingArchRule.freeze(
          slices().matching("io.lionweb.(**)").should().beFreeOfCycles().allowEmptyShould(true));

  // ---------------------------------------------------------------------------------------------
  // General coding rules
  // ---------------------------------------------------------------------------------------------

  @ArchTest
  static final ArchRule noStandardStreams =
      GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

  @ArchTest
  static final ArchRule noGenericExceptions =
      FreezingArchRule.freeze(GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS);

  @ArchTest
  static final ArchRule noJavaUtilLogging =
      GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

  @ArchTest static final ArchRule noJodaTime = GeneralCodingRules.NO_CLASSES_SHOULD_USE_JODATIME;

  @ArchTest
  static final ArchRule noFieldInjection = GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

  @ArchTest
  static final ArchRule noTestFrameworksInMainCode =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.junit..", "junit..", "org.hamcrest..", "org.mockito..")
          .because("test libraries must not leak into production code");

  @ArchTest
  static final ArchRule noJdkInternals =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("sun..", "com.sun..", "jdk.internal..");
}
