package io.lionweb.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.GeneralCodingRules;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Architecture rules for the core module.
 *
 * <p>Rules that the code base already satisfies are enforced strictly. The dependencies between
 * packages are checked against an explicit allow-list ({@link #ALLOWED_PACKAGE_DEPENDENCIES}).
 * Rules that are currently violated (generic exceptions) are frozen: existing violations are
 * recorded in {@code src/test/resources/archunit_store} and only new violations make the build
 * fail. When a frozen violation is fixed, it is automatically removed from the store.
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
  // Package dependencies
  // ---------------------------------------------------------------------------------------------

  /**
   * The dependencies currently allowed between the packages of core. Some of them form cycles
   * (e.g., language and model depend on each other): this list documents them and prevents new ones
   * from appearing. Moving code between classes never breaks this rule, while any new dependency
   * between packages does. When a new dependency is intended, add it here; when one is removed,
   * remove it from here too.
   */
  static final Map<String, Set<String>> ALLOWED_PACKAGE_DEPENDENCIES = new HashMap<>();

  static {
    allow("io.lionweb");
    allow("io.lionweb.api", "io.lionweb.model", "io.lionweb.model.impl");
    allow(
        "io.lionweb.language",
        "io.lionweb",
        "io.lionweb.lioncore",
        "io.lionweb.model",
        "io.lionweb.model.impl",
        "io.lionweb.serialization.data",
        "io.lionweb.utils");
    allow(
        "io.lionweb.language.assigners",
        "io.lionweb.language",
        "io.lionweb.model",
        "io.lionweb.utils");
    allow(
        "io.lionweb.lioncore",
        "io.lionweb",
        "io.lionweb.language",
        "io.lionweb.model.impl",
        "io.lionweb.utils");
    allow(
        "io.lionweb.model",
        "io.lionweb",
        "io.lionweb.language",
        "io.lionweb.model.impl",
        "io.lionweb.serialization.data",
        "io.lionweb.utils");
    allow("io.lionweb.model.impl", "io.lionweb", "io.lionweb.language", "io.lionweb.model");
    allow(
        "io.lionweb.serialization",
        "io.lionweb",
        "io.lionweb.api",
        "io.lionweb.language",
        "io.lionweb.lioncore",
        "io.lionweb.model",
        "io.lionweb.model.impl",
        "io.lionweb.serialization.data",
        "io.lionweb.utils");
    allow("io.lionweb.serialization.data", "io.lionweb", "io.lionweb.language");
    allow(
        "io.lionweb.utils",
        "io.lionweb",
        "io.lionweb.language",
        "io.lionweb.lioncore",
        "io.lionweb.model",
        "io.lionweb.model.impl",
        "io.lionweb.serialization.data");
  }

  private static void allow(String origin, String... targets) {
    ALLOWED_PACKAGE_DEPENDENCIES.put(
        origin, Collections.unmodifiableSet(new HashSet<>(Arrays.asList(targets))));
  }

  @ArchTest
  static final ArchRule onlyAllowedPackageDependencies =
      classes()
          .that()
          .resideInAPackage("io.lionweb..")
          .should(onlyHaveAllowedPackageDependencies())
          .because(
              "dependencies between packages must be listed in"
                  + " ArchitectureTest.ALLOWED_PACKAGE_DEPENDENCIES");

  private static ArchCondition<JavaClass> onlyHaveAllowedPackageDependencies() {
    return new ArchCondition<JavaClass>("only depend on allowed io.lionweb packages") {
      @Override
      public void check(JavaClass javaClass, ConditionEvents events) {
        String origin = javaClass.getPackageName();
        Set<String> allowed = ALLOWED_PACKAGE_DEPENDENCIES.get(origin);
        if (allowed == null) {
          events.add(
              SimpleConditionEvent.violated(
                  javaClass,
                  "Package "
                      + origin
                      + " of "
                      + javaClass.getName()
                      + " is not listed in ALLOWED_PACKAGE_DEPENDENCIES"));
          return;
        }
        for (Dependency dependency : javaClass.getDirectDependenciesFromSelf()) {
          String target = dependency.getTargetClass().getPackageName();
          if ((target.equals("io.lionweb") || target.startsWith("io.lionweb."))
              && !target.equals(origin)
              && !allowed.contains(target)) {
            events.add(
                SimpleConditionEvent.violated(
                    dependency,
                    "Dependency "
                        + origin
                        + " -> "
                        + target
                        + " is not allowed: "
                        + dependency.getDescription()));
          }
        }
      }
    };
  }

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
