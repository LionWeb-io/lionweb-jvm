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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Architecture rules for the core module.
 *
 * <p>The dependencies between packages are checked against an explicit allow-list ({@link
 * #ALLOWED_PACKAGE_DEPENDENCIES}).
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
              "io.lionweb.utils..",
              "io.lionweb.validation..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("io.lionweb.serialization")
          .because("the serialization layer must be built on top of the model, not the other way");

  /**
   * The serialization data classes are plain data structures, independent of the metamodel and of
   * the node model.
   */
  @ArchTest
  static final ArchRule serializationDataIsIndependentFromTheModel =
      noClasses()
          .that()
          .resideInAPackage("io.lionweb.serialization.data..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "io.lionweb.api..",
              "io.lionweb.language..",
              "io.lionweb.lioncore..",
              "io.lionweb.model..",
              "io.lionweb.utils..",
              "io.lionweb.validation..")
          .because(
              "serialization data classes should be usable without the metamodel and the node model");

  /** The model interfaces do not depend on their implementations. */
  @ArchTest
  static final ArchRule modelDoesNotDependOnItsImplementation =
      noClasses()
          .that()
          .resideInAPackage("io.lionweb.model")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("io.lionweb.model.impl..", "io.lionweb.serialization..");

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
   * The dependencies currently allowed between the packages of core. Moving code between classes
   * never breaks this rule, while any new dependency between packages does. When a new dependency
   * is intended, add it here; when one is removed, remove it from here too.
   *
   * <p>The packages {@code utils}, {@code serialization.data}, {@code api}, {@code validation} and
   * {@code serialization} are not part of any cycle: {@code utils} and {@code serialization.data}
   * depend on no other package (except {@code io.lionweb} for the latter), and nothing below {@code
   * validation} and {@code serialization} depends on them.
   *
   * <p>The remaining cycles all involve {@code language}, {@code lioncore}, {@code model} and
   * {@code model.impl}. They come from the fact that LionWeb is metacircular: the metamodel
   * elements are themselves nodes, and they are defined by LionCore, which is a language.
   *
   * <ul>
   *   <li><b>{@code language} &harr; {@code lioncore}: tolerated, intrinsic.</b> {@code LionCore}
   *       defines the M3 concepts using the classes of {@code language} (e.g., {@code Concept},
   *       {@code Property}), and every element of {@code language} returns its concept from {@code
   *       LionCore} in {@code getClassifier()}. LionCore is the definition of the metamodel itself,
   *       so this cannot be avoided.
   *   <li><b>{@code language} &harr; {@code model}: tolerated, intrinsic.</b> The metamodel
   *       elements are nodes ({@code Classifier}, {@code Concept} and the others implement {@code
   *       Node} and use {@code ReferenceValue}), and every node has a classifier ({@code
   *       ClassifierInstance.getClassifier()} returns a {@code Classifier}). The model and the
   *       metamodel are defined in terms of each other by the LionWeb specification.
   *   <li><b>{@code language} &harr; {@code model.impl}, {@code lioncore} &rarr; {@code
   *       model.impl}: tolerated, intrinsic.</b> All the metamodel elements extend {@code M3Node},
   *       which reuses the node implementation ({@code M3Node} &rarr; {@code AbstractNode} &rarr;
   *       {@code AbstractClassifierInstance}), while that implementation uses {@code Classifier},
   *       {@code Concept}, {@code Containment}, etc. This is the same metacircularity as {@code
   *       language} &harr; {@code model}, at the level of the implementation. Removing it would
   *       mean either moving the base classes of all nodes to {@code language}, or duplicating the
   *       node logic in {@code M3Node} (see issue #563).
   * </ul>
   *
   * <p>{@code model.impl} &rarr; {@code model} and {@code language.assigners} &rarr; {@code
   * language}/{@code model} are not cycles on their own: implementations depend on their
   * interfaces, and the assigners work on languages and nodes.
   */
  static final Map<String, Set<String>> ALLOWED_PACKAGE_DEPENDENCIES = new HashMap<>();

  static {
    allow("io.lionweb");
    allow("io.lionweb.api", "io.lionweb.model", "io.lionweb.model.impl");
    allow(
        "io.lionweb.language",
        "io.lionweb",
        // Cycle, intrinsic: LionCore defines the metamodel with the classes of language
        "io.lionweb.lioncore",
        // Cycle, intrinsic: metamodel elements are nodes, and nodes have a classifier
        "io.lionweb.model",
        // Cycle, intrinsic: metamodel elements extend M3Node, reusing the node implementation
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
        // Cycle, intrinsic: LionCore defines the metamodel with the classes of language
        "io.lionweb.language",
        // LionCore and ImplicitDependencies use M3Node, like the other metamodel elements
        "io.lionweb.model.impl",
        "io.lionweb.utils");
    allow(
        "io.lionweb.model",
        "io.lionweb",
        // Cycle, intrinsic: nodes have a classifier, and metamodel elements are nodes
        "io.lionweb.language",
        "io.lionweb.utils");
    allow(
        "io.lionweb.model.impl",
        "io.lionweb",
        // Cycle, intrinsic: the node implementation uses Classifier, Concept, Containment, etc.
        "io.lionweb.language",
        "io.lionweb.model");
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
    allow("io.lionweb.serialization.data", "io.lionweb");
    allow("io.lionweb.utils");
    allow(
        "io.lionweb.validation",
        "io.lionweb",
        "io.lionweb.language",
        "io.lionweb.lioncore",
        "io.lionweb.model",
        "io.lionweb.model.impl",
        "io.lionweb.serialization.data",
        "io.lionweb.utils");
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
      GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;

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
