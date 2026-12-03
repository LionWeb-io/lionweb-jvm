package io.lionweb.gradleplugin.generators;

import static io.lionweb.gradleplugin.generators.NamingUtils.pascalCase;

import com.palantir.javapoet.*;
import io.lionweb.language.Annotation;
import io.lionweb.language.Concept;
import io.lionweb.language.Enumeration;
import io.lionweb.language.EnumerationLiteral;
import io.lionweb.language.Language;
import io.lionweb.model.impl.DynamicAnnotationInstance;
import io.lionweb.serialization.AbstractSerialization;
import io.lionweb.serialization.DataTypesValuesSerialization;
import io.lionweb.serialization.Instantiator;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import javax.annotation.Nonnull;
import javax.lang.model.element.Modifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Generates, for each language for which node classes are generated, a class named {@code
 * <Language>Serialization} that registers everything a serialization needs to deserialize nodes
 * into the generated classes: the language itself, an instantiator for each concrete concept class
 * and for each annotation class, and a serializer and deserializer for each generated enumeration.
 * Annotations for which no class could be generated are deserialized as {@link
 * DynamicAnnotationInstance}.
 *
 * <p>Example of generated code:
 *
 * <pre>{@code
 * public final class LibrarySerialization {
 *   public static void register(AbstractSerialization serialization) {
 *     serialization.registerLanguage(LibraryLanguage.getInstance());
 *     registerInstantiators(serialization.getInstantiator());
 *     registerDataTypes(serialization.getPrimitiveValuesSerialization());
 *   }
 *   ...
 * }
 * }</pre>
 */
class SerializationRegistrationGenerator extends AbstractJavaCodeGenerator {

  private static final ClassName ABSTRACT_SERIALIZATION =
      ClassName.get(AbstractSerialization.class);
  private static final ClassName INSTANTIATOR = ClassName.get(Instantiator.class);
  private static final ClassName DATA_TYPES_VALUES_SERIALIZATION =
      ClassName.get(DataTypesValuesSerialization.class);
  private static final ClassName DATA_TYPE_SERIALIZER =
      ClassName.get(DataTypesValuesSerialization.DataTypeSerializer.class);
  private static final ClassName DATA_TYPE_DESERIALIZER =
      ClassName.get(DataTypesValuesSerialization.DataTypeDeserializer.class);

  SerializationRegistrationGenerator(@Nonnull File destinationDir) {
    super(destinationDir, Collections.emptyMap());
  }

  /**
   * Generates the registration class for the given language.
   *
   * @param language the language whose node classes have been generated
   * @param generatedConcepts the concepts for which a class has been generated: only these are
   *     registered (abstract ones are skipped, as they cannot be instantiated)
   * @param generatedAnnotations the annotations for which a class has been generated
   * @param generationContext the context used to generate the node classes
   */
  void generate(
      @Nonnull Language language,
      @Nonnull Collection<Concept> generatedConcepts,
      @Nonnull Collection<Annotation> generatedAnnotations,
      @Nonnull GenerationContext generationContext) {
    Objects.requireNonNull(language, "language should not be null");
    Objects.requireNonNull(generatedConcepts, "generatedConcepts should not be null");
    Objects.requireNonNull(generatedAnnotations, "generatedAnnotations should not be null");
    Objects.requireNonNull(generationContext, "generationContext should not be null");

    String className = serializationClassName(language, generationContext);
    String packageName = generationContext.generationPackage(language);
    ClassName thisClass = ClassName.get(packageName, className);

    TypeSpec.Builder registrationClass =
        TypeSpec.classBuilder(className)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc(
                "Registers the classes generated for the language $S (version $S) on a LionWeb"
                    + " serialization,\n"
                    + "so that nodes of this language are deserialized into instances of the"
                    + " generated classes.\n"
                    + "\n"
                    + "<p>Languages this language depends on must be registered separately.\n",
                language.getName(),
                language.getVersion())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());

    registrationClass.addMethod(
        MethodSpec.methodBuilder("register")
            .addJavadoc(
                "Registers the language, the instantiators of the concept and annotation classes"
                    + " and the\n"
                    + "serializers of the enumerations on the given serialization.\n")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(
                ParameterSpec.builder(ABSTRACT_SERIALIZATION, "serialization")
                    .addAnnotation(NotNull.class)
                    .build())
            .addStatement(
                "$T.requireNonNull(serialization, $S)",
                Objects.class,
                "serialization should not be null")
            .addStatement(
                "serialization.registerLanguage($L)",
                generationContext.resolveLanguage(language, null))
            .addStatement("registerInstantiators(serialization.getInstantiator())")
            .addStatement("registerDataTypes(serialization.getPrimitiveValuesSerialization())")
            .build());

    MethodSpec.Builder registerInstantiators =
        MethodSpec.methodBuilder("registerInstantiators")
            .addJavadoc(
                "Registers an instantiator for each concrete concept class and each annotation"
                    + " class.\n")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(
                ParameterSpec.builder(INSTANTIATOR, "instantiator")
                    .addAnnotation(NotNull.class)
                    .build())
            .addStatement(
                "$T.requireNonNull(instantiator, $S)",
                Objects.class,
                "instantiator should not be null");
    for (Concept concept : generatedConcepts) {
      if (concept.isAbstract()) {
        continue;
      }
      registerInstantiators.addStatement(
          "instantiator.registerCustomDeserializer(\n$S,\n"
              + "(classifier, serializedInstance, deserializedInstancesByID, propertiesValues) ->"
              + "\nnew $T(serializedInstance.getID()))",
          concept.getID(),
          generationContext.getConceptType(concept));
    }
    for (Annotation annotation : language.getAnnotationDefinitions()) {
      if (generatedAnnotations.contains(annotation)) {
        registerInstantiators.addStatement(
            "instantiator.registerCustomDeserializer(\n$S,\n"
                + "(classifier, serializedInstance, deserializedInstancesByID, propertiesValues) ->"
                + "\nnew $T(serializedInstance.getID()))",
            annotation.getID(),
            generationContext.getAnnotationType(annotation));
        continue;
      }
      // No class could be generated for this annotation: its instances are deserialized as
      // DynamicAnnotationInstance
      registerInstantiators.addStatement(
          "instantiator.registerCustomDeserializer(\n$S,\n"
              + "(classifier, serializedInstance, deserializedInstancesByID, propertiesValues) ->"
              + "\nnew $T(serializedInstance.getID(), ($T) classifier))",
          annotation.getID(),
          DynamicAnnotationInstance.class,
          Annotation.class);
    }
    registrationClass.addMethod(registerInstantiators.build());

    MethodSpec.Builder registerDataTypes =
        MethodSpec.methodBuilder("registerDataTypes")
            .addJavadoc(
                "Registers a serializer and a deserializer for each generated enumeration, mapping"
                    + " each enum\n"
                    + "constant to the key of the corresponding enumeration literal.\n")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(
                ParameterSpec.builder(
                        DATA_TYPES_VALUES_SERIALIZATION, "dataTypesValuesSerialization")
                    .addAnnotation(NotNull.class)
                    .build())
            .addStatement(
                "$T.requireNonNull(dataTypesValuesSerialization, $S)",
                Objects.class,
                "dataTypesValuesSerialization should not be null");
    if (!language.getStructuredDataTypes().isEmpty()) {
      // No class is generated for structured data types: their values are represented as
      // DynamicStructuredDataTypeInstance
      registerDataTypes.addStatement(
          "dataTypesValuesSerialization.enableDynamicStructuredDataTypes()");
    }
    List<MethodSpec> enumConversionMethods = new ArrayList<>();
    for (Enumeration enumeration : language.getEnumerations()) {
      TypeName enumType = generationContext.typeNameFor(enumeration);
      String baseName = pascalCase(generationContext.getGeneratedName(enumeration));
      String serializerName = "serialize" + baseName;
      String deserializerName = "deserialize" + baseName;
      registerDataTypes.addStatement(
          "dataTypesValuesSerialization.registerSerializer(\n$S, ($T) $T::$N)",
          enumeration.getID(),
          ParameterizedTypeName.get(DATA_TYPE_SERIALIZER, enumType),
          thisClass,
          serializerName);
      registerDataTypes.addStatement(
          "dataTypesValuesSerialization.registerDeserializer(\n$S, ($T) $T::$N)",
          enumeration.getID(),
          ParameterizedTypeName.get(DATA_TYPE_DESERIALIZER, enumType),
          thisClass,
          deserializerName);
      enumConversionMethods.add(enumSerializer(enumeration, enumType, serializerName));
      enumConversionMethods.add(enumDeserializer(enumeration, enumType, deserializerName));
    }
    registrationClass.addMethod(registerDataTypes.build());
    registrationClass.addMethods(enumConversionMethods);

    JavaFile javaFile = JavaFile.builder(packageName, registrationClass.build()).build();
    try {
      javaFile.writeTo(destinationDir.toPath());
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  private MethodSpec enumSerializer(
      @Nonnull Enumeration enumeration, @Nonnull TypeName enumType, @Nonnull String methodName) {
    MethodSpec.Builder method =
        MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addAnnotation(Nullable.class)
            .returns(String.class)
            .addParameter(
                ParameterSpec.builder(enumType, "value").addAnnotation(Nullable.class).build())
            .beginControlFlow("if (value == null)")
            .addStatement("return null")
            .endControlFlow()
            .beginControlFlow("switch (value)");
    for (EnumerationLiteral literal : enumeration.getLiterals()) {
      method.addStatement(
          "case $L: return $S", toVariableName(literal.getName()), literal.getKey());
    }
    method
        .addStatement(
            "default: throw new $T($S + value)",
            IllegalArgumentException.class,
            "Unknown value for enumeration " + enumeration.getName() + ": ")
        .endControlFlow();
    return method.build();
  }

  private MethodSpec enumDeserializer(
      @Nonnull Enumeration enumeration, @Nonnull TypeName enumType, @Nonnull String methodName) {
    MethodSpec.Builder method =
        MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addAnnotation(Nullable.class)
            .returns(enumType)
            .addParameter(
                ParameterSpec.builder(String.class, "serializedValue")
                    .addAnnotation(Nullable.class)
                    .build())
            .beginControlFlow("if (serializedValue == null)")
            .addStatement("return null")
            .endControlFlow()
            .beginControlFlow("switch (serializedValue)");
    for (EnumerationLiteral literal : enumeration.getLiterals()) {
      method.addStatement(
          "case $S: return $T.$L", literal.getKey(), enumType, toVariableName(literal.getName()));
    }
    method
        .addStatement(
            "default: throw new $T($S + serializedValue)",
            IllegalArgumentException.class,
            "Unknown literal key for enumeration " + enumeration.getName() + ": ")
        .endControlFlow();
    return method.build();
  }

  /**
   * The name of the registration class: the last segment of the language name, capitalized,
   * followed by {@code Serialization} (e.g., {@code LibrarySerialization} for language {@code
   * my.Library}). When the same language is generated in multiple versions, the version is added,
   * as for the language class.
   */
  static @Nonnull String serializationClassName(
      @Nonnull Language language, @Nonnull GenerationContext generationContext) {
    Objects.requireNonNull(language, "language should not be null");
    Objects.requireNonNull(language.getName(), "language.getName() should not be null");
    String[] parts = language.getName().split("\\.");
    String s = NamingUtils.capitalize(parts[parts.length - 1]);
    if (generationContext.ambiguousLanguages().contains(language)) {
      s = s + "V" + language.getVersion();
    }
    s = s.replaceAll(" ", "");
    s = s.replaceAll("\\.", "_");
    return s + "Serialization";
  }
}
