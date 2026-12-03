package io.lionweb.gradleplugin.generators;

import static io.lionweb.gradleplugin.generators.NamingUtils.*;

import com.palantir.javapoet.*;
import io.lionweb.language.*;
import io.lionweb.language.Enumeration;
import io.lionweb.model.*;
import io.lionweb.model.impl.AbstractAnnotationInstance;
import io.lionweb.model.impl.AbstractNode;
import java.io.File;
import java.io.IOException;
import java.util.*;
import javax.annotation.Nonnull;
import javax.lang.model.element.Modifier;
import org.gradle.api.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The NodeClassesJavaCodeGenerator class is responsible for generating Java code for node classes
 * based on provided models, languages, and configurations.
 */
public class NodeClassesJavaCodeGenerator extends AbstractJavaCodeGenerator {

  private static final ClassName CONTAINMENT = ClassName.get(Containment.class);
  private static final ClassName NODE = ClassName.get(Node.class);
  private static final ClassName REFERENCE = ClassName.get(Reference.class);
  private static final ClassName REFERENCE_VALUE = ClassName.get(ReferenceValue.class);

  // List<? extends ReferenceValue>
  private static final TypeName LIST_OF_WILDCARD_REF_VALUE =
      ParameterizedTypeName.get(
          ClassName.get(List.class), WildcardTypeName.subtypeOf(REFERENCE_VALUE));

  private @Nullable Logger logger = null;

  /**
   * Constructs a NodeClassesJavaCodeGenerator with a specified destination directory.
   *
   * @param destinationDir the directory where the generated code will be stored; must not be null
   * @throws NullPointerException if the destinationDir is null
   */
  public NodeClassesJavaCodeGenerator(@NotNull File destinationDir) {
    this(destinationDir, Collections.emptyMap());
  }

  /**
   * Constructs a NodeClassesJavaCodeGenerator with a specified destination directory.
   *
   * @param destinationDir the directory where the generated code will be stored; must not be null
   * @throws NullPointerException if the destinationDir is null
   */
  public NodeClassesJavaCodeGenerator(
      @NotNull File destinationDir, @NotNull Map<String, String> mappings) {
    super(destinationDir, mappings);
  }

  public void generate(@Nonnull Language language, @Nonnull String packageName) {
    generate(
        language,
        new GenerationContext(
            language, packageName, Collections.emptyMap(), Collections.emptyMap(), mappings));
  }

  public void setLogger(@Nullable Logger logger) {
    this.logger = logger;
  }

  public void generate(
      @Nonnull Collection<Language> languages, @Nullable String defaultPackageName) {
    generate(
        languages,
        defaultPackageName,
        Collections.emptyMap(),
        Collections.emptyMap(),
        Collections.emptyMap());
  }

  public void generate(
      @Nonnull Collection<Language> languages,
      @Nullable String defaultPackageName,
      @Nonnull Map<String, String> specificPackages,
      @Nonnull Map<String, String> primitiveTypes,
      @Nonnull Map<String, String> languageClassNames) {
    Objects.requireNonNull(languages, "languages should not be null");
    Objects.requireNonNull(specificPackages, "specificPackages should not be null");

    if (languages.isEmpty()) {
      return;
    }
    Set<GenerationContext.LanguageGenerationConfiguration> languageConfs = new HashSet<>();
    for (Language language : languages) {
      String specificPackage = specificPackages.get(language.getID());
      if (specificPackage != null) {
        languageConfs.add(
            new GenerationContext.LanguageGenerationConfiguration(language, specificPackage));
      } else if (defaultPackageName != null) {
        languageConfs.add(
            new GenerationContext.LanguageGenerationConfiguration(language, defaultPackageName));
      } else {
        throw new IllegalArgumentException(
            "No default package name and no specific package name for language "
                + language.getID());
      }
    }
    GenerationContext languageContext =
        new GenerationContext(languageConfs, primitiveTypes, mappings, languageClassNames);
    languages.forEach(
        language -> {
          generate(language, languageContext);
        });
  }

  private void generate(@Nonnull Language language, @Nonnull GenerationContext generationContext) {
    Objects.requireNonNull(language, "language should not be null");
    Objects.requireNonNull(generationContext, "languageContext should not be null");
    List<Concept> generatedConcepts = new ArrayList<>();
    language
        .getConcepts()
        .forEach(
            concept -> {
              try {
                generateConcept(concept, generationContext);
                generatedConcepts.add(concept);
              } catch (Throwable t) {
                if (logger != null) {
                  logger.error("Failed to generate concept " + concept.getName(), t);
                }
              }
            });
    List<Annotation> generatedAnnotations = new ArrayList<>();
    language
        .getAnnotationDefinitions()
        .forEach(
            annotation -> {
              try {
                generateAnnotation(annotation, generationContext);
                generatedAnnotations.add(annotation);
              } catch (Throwable t) {
                if (logger != null) {
                  logger.error("Failed to generate annotation " + annotation.getName(), t);
                }
              }
            });
    language.getInterfaces().forEach(interf -> generateInterface(interf, generationContext));
    // No class is generated for structured data types: their values are represented as
    // StructuredDataTypeInstance, as the serialization produces and consumes them
    language
        .getEnumerations()
        .forEach(enumeration -> generateEnumeration(enumeration, generationContext));
    new SerializationRegistrationGenerator(destinationDir)
        .generate(language, generatedConcepts, generatedAnnotations, generationContext);
  }

  private void generateEnumeration(
      @Nonnull Enumeration enumeration, @Nonnull GenerationContext generationContext) {
    String className = generationContext.getGeneratedName(enumeration);

    TypeSpec.Builder enumClass = TypeSpec.enumBuilder(className).addModifiers(Modifier.PUBLIC);

    enumeration
        .getLiterals()
        .forEach(literal -> enumClass.addEnumConstant(toVariableName(literal.getName())));

    String packageName = generationContext.generationPackage(enumeration.getLanguage());
    JavaFile javaFile = JavaFile.builder(packageName, enumClass.build()).build();
    try {
      javaFile.writeTo(destinationDir.toPath());
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  private void generateConcept(
      @Nonnull Concept concept, @Nonnull GenerationContext generationContext) {
    generateClassifierClass(concept, generationContext);
  }

  /**
   * Generates the class for an annotation. It works as the classes generated for concepts: the root
   * of a hierarchy of annotations extends {@link AbstractAnnotationInstance}, which keeps track of
   * the annotated node, and the features are stored in fields.
   */
  private void generateAnnotation(
      @Nonnull Annotation annotation, @Nonnull GenerationContext generationContext) {
    generateClassifierClass(annotation, generationContext);
  }

  /**
   * Generates the class for a concept or an annotation: typed accessors for each feature and the
   * reflective API implemented by dispatching on the feature key, with direct access to the fields.
   */
  private void generateClassifierClass(
      @Nonnull Classifier<?> classifier, @Nonnull GenerationContext generationContext) {
    boolean isAnnotation = classifier instanceof Annotation;
    Concept concept = isAnnotation ? null : (Concept) classifier;
    Annotation annotation = isAnnotation ? (Annotation) classifier : null;
    Classifier<?> extended =
        isAnnotation ? annotation.getExtendedAnnotation() : concept.getExtendedConcept();

    TypeSpec.Builder conceptClass;
    try {
      String className =
          isAnnotation
              ? generationContext.getGeneratedName(annotation)
              : generationContext.getGeneratedName(concept);

      TypeName classifierInstanceOfUnknown =
          ParameterizedTypeName.get(
              ClassName.get(ClassifierInstance.class),
              WildcardTypeName.subtypeOf(Object.class) // "?"
              );

      conceptClass = TypeSpec.classBuilder(className).addModifiers(Modifier.PUBLIC);

      if (isAnnotation) {
        if (extended == null) {
          conceptClass.superclass(ClassName.get(AbstractAnnotationInstance.class));
        } else {
          conceptClass.superclass(generationContext.getAnnotationType((Annotation) extended));
        }
        // The Java interfaces generated for LionWeb interfaces extend Node, so they cannot be
        // implemented by annotation instances: only the features of these interfaces are
        // generated. INamed is not specific to nodes, so it is implemented
        annotation.getImplemented().stream()
            .filter(ii -> ii.equals(LionCoreBuiltins.getINamed(ii.getLionWebVersion())))
            .forEach(ii -> conceptClass.addSuperinterface(generationContext.typeNameFor(ii)));
      } else {
        if (extended == null) {
          conceptClass
              .superclass(ClassName.get(AbstractNode.class))
              .addSuperinterface(ClassName.get(HasSettableParent.class));
        } else {
          conceptClass.superclass(generationContext.getConceptType((Concept) extended));
        }
        concept
            .getImplemented()
            .forEach(ii -> conceptClass.addSuperinterface(generationContext.typeNameFor(ii)));
        if (concept.isAbstract()) {
          conceptClass.addModifiers(Modifier.ABSTRACT);
        }
      }

      MethodSpec.Builder constructor =
          MethodSpec.constructorBuilder()
              .addModifiers(Modifier.PUBLIC)
              .addParameter(
                  ParameterSpec.builder(ClassName.get(String.class), "id")
                      .addAnnotation(NotNull.class)
                      .build());
      if (isAnnotation) {
        // The ID and the annotated node are held by AbstractAnnotationInstance
        constructor.addStatement("super(id)");
        conceptClass.addMethod(constructor.build());
      } else if (extended == null) {
        conceptClass.addField(
            FieldSpec.builder(ClassName.get(String.class), "id")
                .addAnnotation(NotNull.class)
                .addModifiers(Modifier.PRIVATE)
                .build());
        conceptClass.addField(
            FieldSpec.builder(
                    ParameterizedTypeName.get(
                        ClassName.get(ClassifierInstance.class),
                        WildcardTypeName.subtypeOf(Object.class)),
                    "parent")
                .addAnnotation(Nullable.class)
                .addModifiers(Modifier.PRIVATE)
                .build());
        constructor
            .addStatement("$T.requireNonNull(id, $S)", Objects.class, "id must not be null")
            .addStatement("this.id = id");
        conceptClass.addMethod(constructor.build());
        conceptClass.addMethod(
            MethodSpec.methodBuilder("getID")
                .returns(TypeName.get(String.class))
                .addAnnotation(NotNull.class)
                .addModifiers(Modifier.PUBLIC)
                .addStatement("return this.id")
                .build());
        conceptClass.addMethod(
            MethodSpec.methodBuilder("getParent")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(classifierInstanceOfUnknown)
                .addStatement("return this.parent")
                .build());
        conceptClass.addMethod(
            MethodSpec.methodBuilder("setParent")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(ClassName.get(ClassifierInstance.class))
                .addParameter(
                    ParameterSpec.builder(classifierInstanceOfUnknown, "parent")
                        .addAnnotation(ClassName.get(Nullable.class))
                        .build())
                .addStatement("this.parent = parent")
                // As for dynamic nodes, a node added to (or removed from) an observed partition
                // starts (or stops) notifying the observer of the partition
                .addStatement(
                    "this.partitionObserverRegistered(parent == null ? null :"
                        + " parent.registeredPartitionObserver())")
                .addStatement("return this")
                .build());
      } else {
        constructor.addStatement("super(id)");
        conceptClass.addMethod(constructor.build());
      }
      if (isAnnotation) {
        conceptClass.addMethod(
            MethodSpec.methodBuilder("getAnnotationDefinition")
                .addAnnotation(Override.class)
                .addAnnotation(NotNull.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(ClassName.get(Annotation.class))
                .addStatement(
                    "return $L.$L()",
                    generationContext.resolveLanguage(annotation.getLanguage(), null),
                    getterName(annotation.getName()))
                .build());
        MethodSpec typedGetAnnotated =
            generateTypedGetAnnotated(annotation, (Annotation) extended, generationContext);
        if (typedGetAnnotated != null) {
          conceptClass.addMethod(typedGetAnnotated);
        }
      } else {
        conceptClass.addMethod(
            MethodSpec.methodBuilder("getClassifier")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(ClassName.get(Concept.class))
                .addStatement(
                    "return $L.$L()",
                    generationContext.resolveLanguage(concept.getLanguage(), null),
                    getterName(generationContext.getGeneratedName(concept, false)))
                .build());
      }
      MethodSpec.Builder getPropertyValue =
          MethodSpec.methodBuilder("getPropertyValue")
              .addAnnotation(Override.class)
              .addModifiers(Modifier.PUBLIC)
              .returns(Object.class)
              .addParameter(ClassName.get(Property.class), "property");

      MethodSpec.Builder setPropertyValue =
          MethodSpec.methodBuilder("setPropertyValue")
              .addAnnotation(Override.class)
              .addModifiers(Modifier.PUBLIC)
              .returns(void.class)
              .addParameter(ClassName.get(Property.class), "property")
              .addParameter(ClassName.get(Object.class), "value")
              .addStatement("Objects.requireNonNull(property, \"Property should not be null\");")
              .addStatement(
                  "Objects.requireNonNull(property.getKey(), \"Cannot assign a property with no Key specified\");");
      MethodSpec.Builder getChildren =
          MethodSpec.methodBuilder("getChildren")
              .addAnnotation(Override.class)
              .addModifiers(Modifier.PUBLIC)
              .returns(
                  ParameterizedTypeName.get(
                      ClassName.get(List.class), WildcardTypeName.subtypeOf(Node.class)))
              .addParameter(Containment.class, "containment");
      MethodSpec.Builder addChild1 =
          MethodSpec.methodBuilder("addChild")
              .addAnnotation(Override.class)
              .addModifiers(Modifier.PUBLIC)
              .returns(void.class)
              .addParameter(
                  ParameterSpec.builder(Containment.class, "containment")
                      .addAnnotation(NotNull.class)
                      .build())
              .addParameter(
                  ParameterSpec.builder(Node.class, "child").addAnnotation(NotNull.class).build())
              .addStatement(
                  "$T.requireNonNull(containment, $S)",
                  Objects.class,
                  "Containment should not be null")
              .addStatement(
                  "$T.requireNonNull(child, $S)", Objects.class, "Child should not be null");
      // @Override
      // public void addChild(Containment containment, Node child, int index) { ... }
      MethodSpec.Builder addChild2 =
          MethodSpec.methodBuilder("addChild")
              .addAnnotation(Override.class)
              .addModifiers(Modifier.PUBLIC)
              .returns(void.class)
              .addParameter(
                  ParameterSpec.builder(CONTAINMENT, "containment")
                      .addAnnotation(NotNull.class)
                      .build())
              .addParameter(
                  ParameterSpec.builder(NODE, "child").addAnnotation(NotNull.class).build())
              .addParameter(int.class, "index")
              .addStatement(
                  "$T.requireNonNull(containment, $S)",
                  Objects.class,
                  "containment must not be null")
              .addStatement("$T.requireNonNull(child, $S)", Objects.class, "child must not be null")
              .addStatement(
                  "if (index < 0) throw new IllegalArgumentException($S);",
                  "index should be non-negative");

      // Features inherited from the extended concept (or annotation) are already handled by its
      // class: we consider only the features declared by this classifier and the ones coming from
      // the interfaces it implements, which are not already implemented by the extended one
      Set<Feature<?>> inheritedFeatures =
          extended == null ? Collections.emptySet() : new HashSet<>(extended.allFeatures());
      List<Feature<?>> features = new ArrayList<>(classifier.getFeatures());
      List<Interface> implemented =
          isAnnotation ? annotation.getImplemented() : concept.getImplemented();
      implemented.forEach(
          i ->
              i.allFeatures().stream()
                  .filter(f -> !features.contains(f) && !inheritedFeatures.contains(f))
                  .forEach(features::add));

      // @Override
      // public List<ReferenceValue> getReferenceValues(Reference reference) { ... }
      MethodSpec.Builder getReferenceValues =
          MethodSpec.methodBuilder("getReferenceValues")
              .addAnnotation(Override.class)
              .addModifiers(Modifier.PUBLIC)
              .returns(ParameterizedTypeName.get(ClassName.get(List.class), REFERENCE_VALUE))
              .addParameter(
                  ParameterSpec.builder(REFERENCE, "reference")
                      .addAnnotation(NotNull.class)
                      .build())
              .addStatement(
                  "$T.requireNonNull(reference, \"reference should not be null\");", Objects.class);

      // @Override
      // public int addReferenceValue(Reference reference, ReferenceValue referredNode) { ... }
      MethodSpec.Builder addReferenceValue1 =
          MethodSpec.methodBuilder("addReferenceValue")
              .addAnnotation(Override.class)
              .addModifiers(Modifier.PUBLIC)
              .returns(int.class)
              .addParameter(REFERENCE, "reference")
              .addParameter(REFERENCE_VALUE, "referredNode");

      // @Override
      // public int addReferenceValue(Reference reference, int index, ReferenceValue referredNode) {
      // ... }
      MethodSpec.Builder addReferenceValue2 =
          MethodSpec.methodBuilder("addReferenceValue")
              .addAnnotation(Override.class)
              .addModifiers(Modifier.PUBLIC)
              .returns(int.class)
              .addParameter(REFERENCE, "reference")
              .addParameter(int.class, "index")
              .addParameter(REFERENCE_VALUE, "referredNode");

      for (int featureIndex = 0; featureIndex < features.size(); featureIndex++) {
        Feature<?> feature = features.get(featureIndex);
        if (feature instanceof Property) {
          considerConceptProperty(
              (Property) feature,
              generationContext,
              conceptClass,
              getPropertyValue,
              setPropertyValue);
        } else if (feature instanceof Containment) {
          considerConceptContainment(
              featureIndex,
              (Containment) feature,
              generationContext,
              conceptClass,
              getChildren,
              addChild1,
              addChild2);
        } else if (feature instanceof Reference) {
          considerConceptReference(
              (Reference) feature,
              generationContext,
              conceptClass,
              getReferenceValues,
              addReferenceValue1,
              addReferenceValue2);
        } else {
          throw new IllegalStateException("Unknown feature type: " + feature.getClass());
        }
      }
      if (extended == null) {
        getPropertyValue.addStatement(
            "throw new $T($S + property + $S)",
            IllegalStateException.class,
            "Property ",
            " not found.");
        setPropertyValue.addStatement(
            "throw new $T($S + property + $S)",
            IllegalStateException.class,
            "Property ",
            " not found.");
        getChildren.addStatement(
            "throw new $T($S + containment + $S)",
            IllegalStateException.class,
            "Containment ",
            " not found.");
        addChild1.addStatement(
            "throw new $T($S + containment + $S)",
            IllegalStateException.class,
            "Containment ",
            " not found.");
        addChild2.addStatement(
            "throw new $T($S + containment + $S)",
            IllegalStateException.class,
            "Containment ",
            " not found.");

        getReferenceValues.addStatement(
            "throw new $T($S + reference + $S)",
            IllegalStateException.class,
            "Reference ",
            " not found.");
        addReferenceValue1.addStatement(
            "throw new $T($S + reference + $S)",
            IllegalStateException.class,
            "Reference ",
            " not found.");
        addReferenceValue2.addStatement(
            "throw new $T($S + reference + $S)",
            IllegalStateException.class,
            "Reference ",
            " not found.");
      } else {
        getPropertyValue.addStatement("return super.getPropertyValue(property)");
        setPropertyValue.addStatement("super.setPropertyValue(property, value)");
        getChildren.addStatement("return super.getChildren(containment)");
        addChild1.addStatement("super.addChild(containment, child)");
        addChild2.addStatement("super.addChild(containment, child, index)");

        getReferenceValues.addStatement("return super.getReferenceValues(reference)");

        addReferenceValue1.addStatement("return super.addReferenceValue(reference, referredNode)");
        addReferenceValue2.addStatement(
            "return super.addReferenceValue(reference, index, referredNode)");
      }
      conceptClass.addMethod(getPropertyValue.build());
      conceptClass.addMethod(setPropertyValue.build());

      conceptClass.addMethod(getChildren.build());
      conceptClass.addMethod(addChild1.build());
      conceptClass.addMethod(addChild2.build());

      conceptClass.addMethod(getReferenceValues.build());

      conceptClass.addMethod(addReferenceValue1.build());
      conceptClass.addMethod(addReferenceValue2.build());

      // @Override
      // public void setReferenceValues(Reference reference, List<? extends ReferenceValue> values)
      // {
      // ... }
      List<Reference> ownReferences =
          features.stream()
              .filter(f -> f instanceof Reference)
              .map(f -> (Reference) f)
              .collect(java.util.stream.Collectors.toList());
      boolean hasExtendedConcept = extended != null;

      conceptClass.addMethod(generateSetReferenceValues(ownReferences, hasExtendedConcept));
      conceptClass.addMethod(generateSetReferred(ownReferences, hasExtendedConcept));
      conceptClass.addMethod(generateSetResolveInfo(ownReferences, hasExtendedConcept));

      List<Containment> ownContainments =
          features.stream()
              .filter(f -> f instanceof Containment)
              .map(f -> (Containment) f)
              .collect(java.util.stream.Collectors.toList());
      conceptClass.addMethod(generateRemoveChild(ownContainments, hasExtendedConcept));
      conceptClass.addMethod(generateRemoveChildAtIndex(ownContainments, hasExtendedConcept));
      conceptClass.addMethod(
          generateRemoveReferenceValueAtIndex(ownReferences, hasExtendedConcept));
      conceptClass.addMethod(generateRemoveReferenceValue(ownReferences, hasExtendedConcept));
    } catch (Exception e) {
      throw new RuntimeException(
          "Failed to generate class for "
              + (isAnnotation ? "annotation " : "concept ")
              + classifier.qualifiedName(),
          e);
    }

    String packageName = generationContext.generationPackage(classifier.getLanguage());
    JavaFile javaFile = JavaFile.builder(packageName, conceptClass.build()).build();
    try {
      javaFile.writeTo(destinationDir.toPath());
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  /**
   * Generates {@code getAnnotated()} returning the type of the nodes the annotation annotates,
   * overriding the one of {@link AbstractAnnotationInstance} (or of the class of the extended
   * annotation). It is not generated when the annotated classifier is not represented by a node
   * class or interface, or when it is the same of the extended annotation, which already declares
   * it.
   */
  private static @Nullable MethodSpec generateTypedGetAnnotated(
      @Nonnull Annotation annotation,
      @Nullable Annotation extended,
      @Nonnull GenerationContext generationContext) {
    Classifier<?> annotates = annotation.getEffectivelyAnnotated();
    Classifier<?> inheritedAnnotates = extended == null ? null : extended.getEffectivelyAnnotated();
    if (annotates == null
        || annotates instanceof Annotation
        || annotates.equals(inheritedAnnotates)
        || (inheritedAnnotates != null && !annotates.allAncestors().contains(inheritedAnnotates))) {
      return null;
    }
    TypeName annotatedType;
    try {
      annotatedType = generationContext.typeNameFor(annotates);
    } catch (RuntimeException e) {
      // e.g., INamed or a classifier of a language not generated nor mapped: the untyped
      // getAnnotated() is inherited
      return null;
    }
    return MethodSpec.methodBuilder("getAnnotated")
        .addJavadoc(
            "The node this annotation instance is attached to, or null if it is not attached.\n")
        .addAnnotation(Override.class)
        .addAnnotation(Nullable.class)
        .addModifiers(Modifier.PUBLIC)
        .returns(annotatedType)
        .addStatement("return ($T) super.getAnnotated()", annotatedType)
        .build();
  }

  private static @Nonnull MethodSpec generateSetReferenceValues(
      @Nonnull List<Reference> ownReferences, boolean hasExtendedConcept) {
    MethodSpec.Builder setReferenceValues =
        MethodSpec.methodBuilder("setReferenceValues")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(
                ParameterSpec.builder(REFERENCE, "reference").addAnnotation(NotNull.class).build())
            .addParameter(
                ParameterSpec.builder(LIST_OF_WILDCARD_REF_VALUE, "values")
                    .addAnnotation(NotNull.class)
                    .build());
    setReferenceValues.addStatement(
        "$T.requireNonNull(reference, $S)", Objects.class, "reference cannot be null");
    setReferenceValues.addStatement(
        "$T.requireNonNull(values, $S)", Objects.class, "values cannot be null");
    ownReferences.forEach(
        reference -> {
          setReferenceValues.beginControlFlow(
              "if ($T.equals(reference.getKey(), $S))", Objects.class, reference.getKey());
          if (reference.isMultiple()) {
            setReferenceValues.addStatement("set$N(values)", pascalCase(reference.getName()));
          } else {
            setReferenceValues.addStatement(
                "if (values.size() > 1) throw new IllegalArgumentException($S)",
                "Cannot specify more than one value for a single-valued reference");
            setReferenceValues.addStatement(
                "set$N(values.isEmpty() ? null : values.get(0))", pascalCase(reference.getName()));
          }
          setReferenceValues.addStatement("return");
          setReferenceValues.endControlFlow();
        });
    if (hasExtendedConcept) {
      setReferenceValues.addStatement("super.setReferenceValues(reference, values)");
    } else {
      setReferenceValues.addStatement(
          "throw new $T($S + reference + $S)",
          IllegalStateException.class,
          "Reference ",
          " not found.");
    }
    return setReferenceValues.build();
  }

  /**
   * Generates {@code removeChild(Node)}, looking for the child among the values of the containments
   * declared by this class, and delegating to the superclass otherwise.
   */
  private static @Nonnull MethodSpec generateRemoveChild(
      @Nonnull List<Containment> ownContainments, boolean hasExtendedConcept) {
    MethodSpec.Builder method =
        MethodSpec.methodBuilder("removeChild")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(ParameterSpec.builder(NODE, "child").addAnnotation(NotNull.class).build())
            .addStatement(
                "$T.requireNonNull(child, $S)", Objects.class, "child should not be null");
    for (int i = 0; i < ownContainments.size(); i++) {
      Containment containment = ownContainments.get(i);
      String fieldName = camelCase(containment.getName());
      String capitalizedName = pascalCase(containment.getName());
      if (containment.isMultiple()) {
        String indexVar = "index_" + i;
        method.addStatement("int $N = $N.indexOf(child)", indexVar, fieldName);
        method
            .beginControlFlow("if ($N != -1)", indexVar)
            .addStatement("removeFrom$N($N)", capitalizedName, indexVar)
            .addStatement("return")
            .endControlFlow();
      } else {
        method
            .beginControlFlow("if ($N != null && $N == child)", fieldName, fieldName)
            .addStatement("set$N(null)", capitalizedName)
            .addStatement("return")
            .endControlFlow();
      }
    }
    if (hasExtendedConcept) {
      method.addStatement("super.removeChild(child)");
    } else {
      method.addStatement(
          "throw new $T($S)",
          IllegalArgumentException.class,
          "The given node is not a child of this node");
    }
    return method.build();
  }

  /** Generates {@code removeChild(Containment, int)}. */
  private static @Nonnull MethodSpec generateRemoveChildAtIndex(
      @Nonnull List<Containment> ownContainments, boolean hasExtendedConcept) {
    MethodSpec.Builder method =
        MethodSpec.methodBuilder("removeChild")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(
                ParameterSpec.builder(CONTAINMENT, "containment")
                    .addAnnotation(NotNull.class)
                    .build())
            .addParameter(int.class, "index")
            .addStatement(
                "$T.requireNonNull(containment, $S)",
                Objects.class,
                "containment should not be null");
    for (Containment containment : ownContainments) {
      String fieldName = camelCase(containment.getName());
      String capitalizedName = pascalCase(containment.getName());
      method.beginControlFlow(
          "if ($T.equals(containment.getKey(), $S))", Objects.class, containment.getKey());
      if (containment.isMultiple()) {
        method.addStatement("removeFrom$N(index)", capitalizedName);
      } else {
        method
            .beginControlFlow("if (index != 0 || $N == null)", fieldName)
            .addStatement(
                "throw new $T($S + index + $S + ($N == null ? 0 : 1))",
                IllegalArgumentException.class,
                "Invalid index ",
                " when children are ",
                fieldName)
            .endControlFlow()
            .addStatement("set$N(null)", capitalizedName);
      }
      method.addStatement("return").endControlFlow();
    }
    if (hasExtendedConcept) {
      method.addStatement("super.removeChild(containment, index)");
    } else {
      method.addStatement(
          "throw new $T($S + containment + $S)",
          IllegalStateException.class,
          "Containment ",
          " not found.");
    }
    return method.build();
  }

  /** Generates {@code removeReferenceValue(Reference, int)}. */
  private static @Nonnull MethodSpec generateRemoveReferenceValueAtIndex(
      @Nonnull List<Reference> ownReferences, boolean hasExtendedConcept) {
    MethodSpec.Builder method =
        MethodSpec.methodBuilder("removeReferenceValue")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(
                ParameterSpec.builder(REFERENCE, "reference").addAnnotation(NotNull.class).build())
            .addParameter(int.class, "index")
            .addStatement(
                "$T.requireNonNull(reference, $S)", Objects.class, "reference should not be null");
    for (Reference reference : ownReferences) {
      String fieldName = camelCase(reference.getName());
      String capitalizedName = pascalCase(reference.getName());
      method.beginControlFlow(
          "if ($T.equals(reference.getKey(), $S))", Objects.class, reference.getKey());
      if (reference.isMultiple()) {
        method.addStatement("removeFrom$N(index)", capitalizedName);
      } else {
        method
            .beginControlFlow("if (index != 0 || $N == null)", fieldName)
            .addStatement(
                "throw new $T($S + index + $S + ($N == null ? 0 : 1))",
                IllegalArgumentException.class,
                "Invalid index ",
                " when reference values are ",
                fieldName)
            .endControlFlow()
            .addStatement("set$N(null)", capitalizedName);
      }
      method.addStatement("return").endControlFlow();
    }
    if (hasExtendedConcept) {
      method.addStatement("super.removeReferenceValue(reference, index)");
    } else {
      method.addStatement(
          "throw new $T($S + reference + $S)",
          IllegalStateException.class,
          "Reference ",
          " not found.");
    }
    return method.build();
  }

  /** Generates {@code removeReferenceValue(Reference, ReferenceValue)}. */
  private static @Nonnull MethodSpec generateRemoveReferenceValue(
      @Nonnull List<Reference> ownReferences, boolean hasExtendedConcept) {
    MethodSpec.Builder method =
        MethodSpec.methodBuilder("removeReferenceValue")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(
                ParameterSpec.builder(REFERENCE, "reference").addAnnotation(NotNull.class).build())
            .addParameter(
                ParameterSpec.builder(REFERENCE_VALUE, "referenceValue")
                    .addAnnotation(Nullable.class)
                    .build())
            .addStatement(
                "$T.requireNonNull(reference, $S)", Objects.class, "reference should not be null");
    for (Reference reference : ownReferences) {
      String fieldName = camelCase(reference.getName());
      String capitalizedName = pascalCase(reference.getName());
      method.beginControlFlow(
          "if ($T.equals(reference.getKey(), $S))", Objects.class, reference.getKey());
      if (reference.isMultiple()) {
        method
            .addStatement("int index = $N.indexOf(referenceValue)", fieldName)
            .beginControlFlow("if (index != -1)")
            .addStatement("removeFrom$N(index)", capitalizedName)
            .addStatement("return")
            .endControlFlow();
      } else {
        method
            .beginControlFlow("if ($N != null && $N.equals(referenceValue))", fieldName, fieldName)
            .addStatement("set$N(null)", capitalizedName)
            .addStatement("return")
            .endControlFlow();
      }
      method
          .addStatement(
              "throw new $T($S)",
              IllegalArgumentException.class,
              "The given reference value could not be found under reference " + reference.getName())
          .endControlFlow();
    }
    if (hasExtendedConcept) {
      method.addStatement("super.removeReferenceValue(reference, referenceValue)");
    } else {
      method.addStatement(
          "throw new $T($S + reference + $S)",
          IllegalStateException.class,
          "Reference ",
          " not found.");
    }
    return method.build();
  }

  private static @Nonnull MethodSpec generateSetReferred(
      @Nonnull List<Reference> ownReferences, boolean hasExtendedConcept) {
    MethodSpec.Builder setReferred =
        MethodSpec.methodBuilder("setReferred")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(
                ParameterSpec.builder(REFERENCE, "reference").addAnnotation(NotNull.class).build())
            .addParameter(int.class, "index")
            .addParameter(
                ParameterSpec.builder(NODE, "referredNode").addAnnotation(Nullable.class).build());
    setReferred.addStatement(
        "$T.requireNonNull(reference, $S)", Objects.class, "reference cannot be null");
    setReferred.addStatement(
        "if (index < 0) throw new IllegalArgumentException($S);", "index should be non-negative");
    ownReferences.forEach(
        reference -> {
          setReferred.beginControlFlow(
              "if ($T.equals(reference.getKey(), $S))", Objects.class, reference.getKey());
          if (reference.isMultiple()) {
            setReferred.addStatement(
                "if (index >= $N.size()) throw new IllegalArgumentException($S);",
                camelCase(reference.getName()),
                "index should be less than the size of the list");
            setReferred.addStatement(
                "ReferenceValue original = $N.get(index)", camelCase(reference.getName()));
            setReferred.addStatement(
                "$N.set(index, original.withReferred(referredNode))",
                camelCase(reference.getName()));
          } else {
            setReferred.addStatement(
                "if (index >= 1 || $N == null) throw new IllegalArgumentException($S);",
                camelCase(reference.getName()),
                "index should be less than the size of the list");
            setReferred.addStatement(
                "ReferenceValue original = $N", camelCase(reference.getName()));
            setReferred.addStatement(
                "$N = $N.withReferred(referredNode)",
                camelCase(reference.getName()),
                camelCase(reference.getName()));
          }
          setReferred
              .beginControlFlow("if (partitionObserverCache != null)")
              .addStatement(
                  "partitionObserverCache.referenceValueChanged(this,"
                      + " getClassifier().requireReferenceByName($S), index,"
                      + " original.getReferredID(), original.getResolveInfo(),"
                      + " referredNode == null ? null : referredNode.getID(),"
                      + " original.getResolveInfo())",
                  reference.getName())
              .endControlFlow();
          setReferred.addStatement("return");
          setReferred.endControlFlow();
        });
    if (hasExtendedConcept) {
      setReferred.addStatement("super.setReferred(reference, index, referredNode)");
    } else {
      setReferred.addStatement(
          "throw new $T($S + reference + $S)",
          IllegalStateException.class,
          "Reference ",
          " not found.");
    }
    return setReferred.build();
  }

  private static @Nonnull MethodSpec generateSetResolveInfo(
      @Nonnull List<Reference> ownReferences, boolean hasExtendedConcept) {
    MethodSpec.Builder setResolveInfo =
        MethodSpec.methodBuilder("setResolveInfo")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(void.class)
            .addParameter(
                ParameterSpec.builder(REFERENCE, "reference").addAnnotation(NotNull.class).build())
            .addParameter(int.class, "index")
            .addParameter(
                ParameterSpec.builder(TypeName.get(String.class), "resolveInfo")
                    .addAnnotation(Nullable.class)
                    .build());
    setResolveInfo.addStatement(
        "$T.requireNonNull(reference, $S)", Objects.class, "reference cannot be null");
    setResolveInfo.addStatement(
        "if (index < 0) throw new IllegalArgumentException($S);", "index should be non-negative");
    ownReferences.forEach(
        reference -> {
          setResolveInfo.beginControlFlow(
              "if ($T.equals(reference.getKey(), $S))", Objects.class, reference.getKey());
          if (reference.isMultiple()) {
            setResolveInfo.addStatement(
                "if (index >= $N.size()) throw new IllegalArgumentException($S);",
                camelCase(reference.getName()),
                "index should be less than the size of the list");
            setResolveInfo.addStatement(
                "ReferenceValue original = $N.get(index)", camelCase(reference.getName()));
            setResolveInfo.addStatement(
                "$N.set(index, original.withResolveInfo(resolveInfo))",
                camelCase(reference.getName()));
          } else {
            setResolveInfo.addStatement(
                "if (index >= 1 || $N == null) throw new IllegalArgumentException($S);",
                camelCase(reference.getName()),
                "index should be less than the size of the list");
            setResolveInfo.addStatement(
                "ReferenceValue original = $N", camelCase(reference.getName()));
            setResolveInfo.addStatement(
                "$N = $N.withResolveInfo(resolveInfo)",
                camelCase(reference.getName()),
                camelCase(reference.getName()));
          }
          setResolveInfo
              .beginControlFlow("if (partitionObserverCache != null)")
              .addStatement(
                  "partitionObserverCache.referenceValueChanged(this,"
                      + " getClassifier().requireReferenceByName($S), index,"
                      + " original.getReferredID(), original.getResolveInfo(),"
                      + " original.getReferredID(), resolveInfo)",
                  reference.getName())
              .endControlFlow();
          setResolveInfo.addStatement("return");
          setResolveInfo.endControlFlow();
        });
    if (hasExtendedConcept) {
      setResolveInfo.addStatement("super.setResolveInfo(reference, index, resolveInfo)");
    } else {
      setResolveInfo.addStatement(
          "throw new $T($S + reference + $S)",
          IllegalStateException.class,
          "Reference ",
          " not found.");
    }
    return setResolveInfo.build();
  }

  /**
   * The type used for the field, getter and setter of a property. Optional properties of types
   * mapped to Java primitive types (e.g., Integer and Boolean) use the corresponding boxed type, so
   * that they can be null.
   */
  static @Nonnull TypeName propertyTypeName(
      @Nonnull Property property, @Nonnull GenerationContext generationContext) {
    TypeName type = generationContext.typeNameFor(property.getType());
    if (type.isPrimitive() && !property.isRequired()) {
      return type.box();
    }
    return type;
  }

  private static void considerConceptProperty(
      @Nonnull Property property,
      @NotNull GenerationContext generationContext,
      TypeSpec.Builder conceptClass,
      MethodSpec.Builder getPropertyValue,
      MethodSpec.Builder setPropertyValue) {
    String fieldName = camelCase(property.getName());
    String getterName = getterName(property.getName());
    String setterName = "set" + pascalCase(property.getName());
    TypeName fieldType = propertyTypeName(property, generationContext);
    conceptClass.addField(FieldSpec.builder(fieldType, fieldName, Modifier.PROTECTED).build());
    getPropertyValue
        .beginControlFlow(
            "if ($T.equals(property.getKey(), $S))",
            ClassName.get(Objects.class),
            property.getKey())
        .addStatement("return $L", fieldName)
        .endControlFlow();
    setPropertyValue.beginControlFlow(
        "if ($T.equals(property.getKey(), $S))", ClassName.get(Objects.class), property.getKey());
    if (fieldType.isPrimitive()) {
      // Required properties of primitive types are stored in primitive fields, which cannot be
      // null
      setPropertyValue
          .beginControlFlow("if (value == null)")
          .addStatement(
              "throw new $T($S)",
              IllegalArgumentException.class,
              "Property " + property.getName() + " is required and cannot be set to null")
          .endControlFlow()
          .addStatement("$L(($T) value)", setterName, fieldType.box());
    } else {
      setPropertyValue.addStatement("$L(($T) value)", setterName, fieldType);
    }
    setPropertyValue.addStatement("return").endControlFlow();
    MethodSpec getter =
        MethodSpec.methodBuilder(getterName)
            .returns(fieldType)
            .addModifiers(Modifier.PUBLIC)
            .addStatement("return $L", camelCase(property.getName()))
            .build();
    conceptClass.addMethod(getter);
    MethodSpec setter =
        MethodSpec.methodBuilder(setterName)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(ParameterSpec.builder(fieldType, "value").build())
            .addCode(
                "if (partitionObserverCache != null) {\n"
                    + "      partitionObserverCache.propertyChanged(\n"
                    + "          this, this.getClassifier().requirePropertyByName($S), $L(), value);\n"
                    + "    }\n",
                property.getName(),
                getterName)
            .addStatement("this.$L = value", fieldName)
            .build();
    conceptClass.addMethod(setter);
  }

  private static void considerConceptContainment(
      int featureIndex,
      @Nonnull Containment containment,
      @NotNull GenerationContext generationContext,
      TypeSpec.Builder conceptClass,
      MethodSpec.Builder getChildren,
      MethodSpec.Builder addChild1,
      MethodSpec.Builder addChild2) {
    String fieldName = camelCase(containment.getName());
    TypeName baseFieldType = generationContext.typeNameFor(containment.getType());
    TypeName fieldType = baseFieldType;
    if (containment.isMultiple()) {
      fieldType = ParameterizedTypeName.get(ClassName.get(List.class), baseFieldType);
    }
    FieldSpec.Builder fieldBuilder = FieldSpec.builder(fieldType, fieldName, Modifier.PROTECTED);
    if (containment.isMultiple()) {
      fieldBuilder.initializer("new $T<>()", ArrayList.class);
    } else {
      fieldBuilder.initializer("null");
    }
    conceptClass.addField(fieldBuilder.build());
    if (containment.isMultiple()) {
      String capitalizedName = pascalCase(containment.getName());
      TypeName listType =
          ParameterizedTypeName.get(ClassName.get(List.class), baseFieldType)
              .annotated(AnnotationSpec.builder(NotNull.class).build());
      MethodSpec getter =
          MethodSpec.methodBuilder(getterName(containment.getName()))
              .addModifiers(Modifier.PUBLIC)
              .returns(listType)
              .addStatement("return $T.unmodifiableList($L)", Collections.class, fieldName)
              .build();
      conceptClass.addMethod(getter);
      conceptClass.addMethod(
          MethodSpec.methodBuilder("clear" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addStatement(
                  "while (!$N.isEmpty()) {\n" + "    removeFrom$N(0);\n" + "}",
                  fieldName,
                  capitalizedName)
              .build());
      conceptClass.addMethod(
          MethodSpec.methodBuilder("addTo" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(
                  ParameterSpec.builder(baseFieldType, "child")
                      .addAnnotation(NotNull.class)
                      .build())
              .returns(TypeName.INT)
              .addStatement("return addTo$N(child, $N.size())", capitalizedName, fieldName)
              .build());
      conceptClass.addMethod(
          MethodSpec.methodBuilder("addTo" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(
                  ParameterSpec.builder(baseFieldType, "child")
                      .addAnnotation(NotNull.class)
                      .build())
              .addParameter(TypeName.INT, "index")
              .returns(TypeName.INT)
              .addCode(
                  CodeBlock.builder()
                      .beginControlFlow("if ($N instanceof $T)", "child", HasSettableParent.class)
                      .addStatement("(($T) $N).setParent(this)", HasSettableParent.class, "child")
                      .endControlFlow()
                      .addStatement("$L.add(index, ($T)$N)", fieldName, baseFieldType, "child")
                      .beginControlFlow("if ($N != null)", "partitionObserverCache")
                      .addStatement(
                          "$N.childAdded(this, this.getClassifier().requireContainmentByName($S), index, $N)",
                          "partitionObserverCache",
                          containment.getName(),
                          "child")
                      .endControlFlow()
                      .addStatement("return index")
                      .build())
              .build());
      conceptClass.addMethod(
          MethodSpec.methodBuilder("removeFrom" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(
                  ParameterSpec.builder(baseFieldType, "child")
                      .addAnnotation(NotNull.class)
                      .build())
              .addStatement(
                  CodeBlock.builder()
                      .add(
                          "int index = $N.indexOf(child);\n"
                              + "     if (index == -1) {\n"
                              + "         throw new IllegalArgumentException(\"Child not found: \" + child);\n"
                              + "     }\n"
                              + "     removeFrom$N(index);",
                          fieldName,
                          capitalizedName)
                      .build())
              .build());
      String removedVar = "removed_" + featureIndex;
      conceptClass.addMethod(
          MethodSpec.methodBuilder("removeFrom" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(TypeName.INT, "index")
              .addCode(
                  CodeBlock.builder()
                      .addStatement(
                          "if ($N.size() > index) {\n"
                              + "        Node $N = $N.remove(index);\n"
                              + "        if ($N instanceof $T) { (($T) removed_"
                              + featureIndex
                              + ").setParent(null); }\n"
                              + "        if (partitionObserverCache != null) {\n"
                              + "          partitionObserverCache.childRemoved(this, this.getClassifier().requireContainmentByName($S), index, $N);\n"
                              + "        }\n"
                              + "      } else {\n"
                              + "        throw new IllegalArgumentException(\n"
                              + "            \"Invalid index \" + index + \" when children are \" + $N.size());\n"
                              + "      }",
                          fieldName,
                          removedVar,
                          fieldName,
                          removedVar,
                          HasSettableParent.class,
                          HasSettableParent.class,
                          containment.getName(),
                          removedVar,
                          fieldName)
                      .build())
              .build());
      conceptClass.addMethod(
          MethodSpec.methodBuilder("set" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(listType, "newValue")
              .addCode(
                  CodeBlock.builder()
                      .addStatement(
                          "clear$N();\n" + "      for ($T child : newValue) { addTo$N(child); }",
                          capitalizedName,
                          baseFieldType,
                          capitalizedName)
                      .build())
              .build());
    } else {
      conceptClass.addMethod(
          MethodSpec.methodBuilder(getterName(containment.getName()))
              .addModifiers(Modifier.PUBLIC)
              .addAnnotation(Nullable.class)
              .returns(baseFieldType)
              .addStatement("return $L", fieldName)
              .build());
      conceptClass.addMethod(
          MethodSpec.methodBuilder("set" + pascalCase(containment.getName()))
              .addModifiers(Modifier.PUBLIC)
              .addParameter(
                  ParameterSpec.builder(baseFieldType, "newValue")
                      .addAnnotation(Nullable.class)
                      .build())
              .addCode(
                  CodeBlock.builder()
                      .addNamed(
                          "$node:T prevValue = $field:N;\n"
                              + "if (prevValue == newValue) {\n"
                              + "  return;\n"
                              + "}\n"
                              + "if (prevValue != null) {\n"
                              + "  $field:N = null;\n"
                              + "  if (prevValue instanceof $hsp:T) {\n"
                              + "    (($hsp:T) prevValue).setParent(null);\n"
                              + "  }\n"
                              + "  if (partitionObserverCache != null) {\n"
                              + "    partitionObserverCache.childRemoved(\n"
                              + "        this, getClassifier().requireContainmentByName($name:S), 0, prevValue);\n"
                              + "  }\n"
                              + "}\n"
                              + "if (newValue != null) {\n"
                              + "  if (newValue instanceof $hsp:T) {\n"
                              + "    (($hsp:T) newValue).setParent(this);\n"
                              + "  }\n"
                              + "  $field:N = newValue;\n"
                              + "  if (partitionObserverCache != null) {\n"
                              + "    partitionObserverCache.childAdded(\n"
                              + "        this, getClassifier().requireContainmentByName($name:S), 0, newValue);\n"
                              + "  }\n"
                              + "}\n",
                          Map.of(
                              "node",
                              NODE,
                              "field",
                              fieldName,
                              "hsp",
                              ClassName.get(HasSettableParent.class),
                              "name",
                              containment.getName()))
                      .build())
              .build());
    }
    if (containment.isMultiple()) {
      getChildren
          .beginControlFlow(
              "if ($T.equals(containment.getKey(), $S))",
              ClassName.get(Objects.class),
              containment.getKey())
          .addStatement("return $L", fieldName)
          .endControlFlow();
    } else {
      getChildren
          .beginControlFlow(
              "if ($T.equals(containment.getKey(), $S))",
              ClassName.get(Objects.class),
              containment.getKey())
          .beginControlFlow("if ($L == null)", fieldName)
          .addStatement("return $T.emptyList()", ClassName.get(Collections.class))
          .nextControlFlow("else")
          .addStatement("return $T.singletonList($L)", ClassName.get(Collections.class), fieldName)
          .endControlFlow()
          .endControlFlow();
    }

    if (containment.isMultiple()) {
      addChild1.addCode(
          CodeBlock.builder()
              .beginControlFlow(
                  "if ($T.equals(containment.getKey(), $S))", Objects.class, containment.getKey())
              .addStatement(
                  "addTo$N(($T) child)",
                  pascalCase(containment.getName()),
                  generationContext.typeNameFor(containment.getType()))
              .addStatement("return")
              .endControlFlow()
              .build());
      addChild2.addCode(
          CodeBlock.builder()
              .beginControlFlow(
                  "if ($T.equals(containment.getKey(), $S))", Objects.class, containment.getKey())
              .addStatement(
                  "addTo$N(($T) child, index)",
                  pascalCase(containment.getName()),
                  generationContext.typeNameFor(containment.getType()))
              .addStatement("return")
              .endControlFlow()
              .build());
    } else {
      // As for dynamic nodes, adding a child to a single containment replaces the current one
      addChild1.addCode(
          CodeBlock.builder()
              .beginControlFlow(
                  "if ($T.equals(containment.getKey(), $S))", Objects.class, containment.getKey())
              .addStatement("set$N(($T) child)", pascalCase(containment.getName()), fieldType)
              .addStatement("return")
              .endControlFlow()
              .build());
      addChild2.addCode(
          CodeBlock.builder()
              .beginControlFlow(
                  "if ($T.equals(containment.getKey(), $S))", Objects.class, containment.getKey())
              .addStatement(
                  "if (index > 0) throw new IllegalArgumentException($S);",
                  "index should at most zero for a non-multiple containment")
              .addStatement(
                  "set$N(($T) child)",
                  pascalCase(containment.getName()),
                  generationContext.typeNameFor(containment.getType()))
              .addStatement("return")
              .endControlFlow()
              .build());
    }

    // TODO generate set entire containment
    // TODO generate get entire containment
    // TODO generate addTo with index
    // TODO generate removeFrom with index
    // TODO generate addTo without index
    // TODO generate removeFrom without index
  }

  private static void considerConceptReference(
      @Nonnull Reference reference,
      @NotNull GenerationContext generationContext,
      TypeSpec.Builder conceptClass,
      MethodSpec.Builder getReferenceValues,
      MethodSpec.Builder addReferenceValue1,
      MethodSpec.Builder addReferenceValue2) {
    String fieldName = camelCase(reference.getName());
    String capitalizedName = pascalCase(reference.getName());
    String getterName = getterName(reference.getName());
    String setterName = "set" + pascalCase(reference.getName());
    TypeName baseFieldType = ClassName.get(ReferenceValue.class);
    TypeName referredType = generationContext.typeNameFor(reference.getType());
    TypeName fieldType = baseFieldType;
    if (reference.isMultiple()) {
      fieldType = ParameterizedTypeName.get(ClassName.get(List.class), baseFieldType);
    }
    FieldSpec.Builder fieldBuilder = FieldSpec.builder(fieldType, fieldName, Modifier.PROTECTED);
    if (reference.isMultiple()) {
      fieldBuilder.initializer("new $T<>()", ArrayList.class);
    } else {
      fieldBuilder.initializer("null");
    }
    conceptClass.addField(fieldBuilder.build());
    if (reference.isMultiple()) {
      String adderName = "addTo" + pascalCase(reference.getName());
      MethodSpec.Builder adder =
          MethodSpec.methodBuilder(adderName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(TypeName.get(ReferenceValue.class), "referenceValue")
              .addParameter(TypeName.INT, "index")
              .returns(TypeName.INT);
      adder.addCode(
          CodeBlock.builder()
              .beginControlFlow("if (index > $L.size())", fieldName)
              .addStatement(
                  "throw new IllegalArgumentException($S)",
                  "Index must be less than or equal to size")
              .endControlFlow()
              .addStatement("$L.add(index, referenceValue)", fieldName)
              .beginControlFlow("if (partitionObserverCache != null)")
              .addStatement(
                  "partitionObserverCache.referenceValueAdded(this, this.getClassifier().requireReferenceByName($S), index, referenceValue)",
                  reference.getName())
              .endControlFlow()
              .addStatement("return index")
              .build());
      conceptClass.addMethod(adder.build());
      MethodSpec getter =
          MethodSpec.methodBuilder(getterName)
              .returns(ParameterizedTypeName.get(ClassName.get(List.class), baseFieldType))
              .addModifiers(Modifier.PUBLIC)
              .addStatement("return $L", fieldName)
              .build();
      conceptClass.addMethod(getter);

      MethodSpec.Builder adderTakingNode =
          MethodSpec.methodBuilder(adderName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(referredType, "referred")
              .returns(TypeName.INT);
      if (reference
          .getType()
          .allAncestors()
          .contains(LionCoreBuiltins.getINamed(reference.getType().getLionWebVersion()))) {
        adderTakingNode.addCode(
            CodeBlock.builder()
                .add(
                    "return $N(new ReferenceValue(referred, referred.getName()), $N.size());",
                    adderName,
                    fieldName)
                .build());
      } else {
        adderTakingNode.addCode(
            CodeBlock.builder()
                .add(
                    "return $N(new ReferenceValue(referred, null), $N.size());",
                    adderName,
                    fieldName)
                .build());
      }
      conceptClass.addMethod(adderTakingNode.build());

      MethodSpec.Builder adderTakingNodeAndIndex =
          MethodSpec.methodBuilder(adderName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(referredType, "referred")
              .addParameter(TypeName.INT, "index")
              .returns(TypeName.INT);
      if (reference
          .getType()
          .allAncestors()
          .contains(LionCoreBuiltins.getINamed(reference.getType().getLionWebVersion()))) {
        adderTakingNodeAndIndex.addCode(
            CodeBlock.builder()
                .add(
                    "return $N(new ReferenceValue(referred, referred.getName()), index);",
                    adderName)
                .build());
      } else {
        adderTakingNodeAndIndex.addCode(
            CodeBlock.builder()
                .add("return $N(new ReferenceValue(referred, null), index);", adderName)
                .build());
      }
      conceptClass.addMethod(adderTakingNodeAndIndex.build());

      conceptClass.addMethod(
          MethodSpec.methodBuilder("clear" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addStatement(
                  "while (!$N.isEmpty()) {\n" + "    removeFrom$N(0);\n" + "}",
                  fieldName,
                  capitalizedName)
              .build());

      conceptClass.addMethod(
          MethodSpec.methodBuilder("removeFrom" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(
                  ParameterSpec.builder(baseFieldType, "child")
                      .addAnnotation(NotNull.class)
                      .build())
              .addStatement(
                  CodeBlock.builder()
                      .add(
                          "int index = $N.indexOf(child);\n"
                              + "     if (index == -1) {\n"
                              + "         throw new IllegalArgumentException(\"Child not found: \" + child);\n"
                              + "     }\n"
                              + "     removeFrom$N(index);",
                          fieldName,
                          capitalizedName)
                      .build())
              .build());

      conceptClass.addMethod(
          MethodSpec.methodBuilder("removeFrom" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(ParameterSpec.builder(TypeName.INT, "index").build())
              .addCode(
                  CodeBlock.builder()
                      .add(
                          "if ($N.size() > index) {\n"
                              + "\n"
                              + "        ReferenceValue removed = $N.remove(index);\n"
                              + "        if (partitionObserverCache != null) {\n"
                              + "          partitionObserverCache.referenceValueRemoved(this, getClassifier().requireReferenceByName($S), index, removed);\n"
                              + "        }\n"
                              + "      } else {\n"
                              + "        throw new IllegalArgumentException(\n"
                              + "            \"Invalid index \"\n"
                              + "                + index\n"
                              + "                + \" when reference values are \"\n"
                              + "                + $N.size());\n"
                              + "      }",
                          fieldName,
                          fieldName,
                          reference.getName(),
                          fieldName)
                      .build())
              .build());
    } else {
      MethodSpec.Builder setter =
          MethodSpec.methodBuilder(setterName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(TypeName.get(ReferenceValue.class), "value")
              .returns(TypeName.VOID);
      setter.addCode(
          CodeBlock.builder()
              .beginControlFlow("if ($N == null)", "value")
              .beginControlFlow(
                  "if ($N != null && $N != null)", "partitionObserverCache", fieldName)
              .addStatement(
                  "$N.referenceValueRemoved(this, this.getClassifier().requireReferenceByName($S), $L, $N)",
                  "partitionObserverCache",
                  reference.getName(),
                  0,
                  fieldName)
              .endControlFlow()
              .addStatement("$N = null", fieldName)
              .nextControlFlow("else")
              .beginControlFlow("if ($N != null)", "partitionObserverCache")
              .beginControlFlow("if ($N != null)", fieldName)
              .addStatement("$T oldValue = $N", ReferenceValue.class, fieldName)
              .addStatement(
                  "$N.referenceValueChanged("
                      + "this, "
                      + "this.getClassifier().requireReferenceByName($S), 0, "
                      + "oldValue.getReferredID(), "
                      + "oldValue.getResolveInfo(), "
                      + "$N.getReferredID(), "
                      + "$N.getResolveInfo()"
                      + ")",
                  "partitionObserverCache",
                  reference.getName(),
                  "value",
                  "value")
              .nextControlFlow("else")
              .addStatement(
                  "$N.referenceValueAdded(this, this.getClassifier().requireReferenceByName($S), $L, $N)",
                  "partitionObserverCache",
                  reference.getName(),
                  0,
                  "value")
              .endControlFlow()
              .endControlFlow()
              .addStatement("this.$N = $N", fieldName, "value")
              .endControlFlow()
              .build());
      conceptClass.addMethod(setter.build());
      MethodSpec getter =
          MethodSpec.methodBuilder(getterName)
              .returns(baseFieldType)
              .addModifiers(Modifier.PUBLIC)
              .addStatement("return $L", fieldName)
              .build();
      conceptClass.addMethod(getter);
    }

    if (reference.isMultiple()) {
      getReferenceValues
          .beginControlFlow(
              "if ($T.equals(reference.getKey(), $S))",
              ClassName.get(Objects.class),
              reference.getKey())
          .addStatement("return $N", fieldName)
          .endControlFlow();
      // As for dynamic nodes, null values are ignored by multiple references
      addReferenceValue1
          .beginControlFlow(
              "if ($T.equals(reference.getKey(), $S))",
              ClassName.get(Objects.class),
              reference.getKey())
          .addStatement("if (referredNode == null) return -1")
          .addStatement(
              "return addTo$N(referredNode, $N.size())", pascalCase(reference.getName()), fieldName)
          .endControlFlow();
      addReferenceValue2
          .beginControlFlow(
              "if ($T.equals(reference.getKey(), $S))",
              ClassName.get(Objects.class),
              reference.getKey())
          .addStatement("if (referredNode == null) return -1")
          .addStatement("return addTo$N(referredNode, index)", pascalCase(reference.getName()))
          .endControlFlow();
    } else {
      getReferenceValues
          .beginControlFlow(
              "if ($T.equals(reference.getKey(), $S))",
              ClassName.get(Objects.class),
              reference.getKey())
          .addStatement(
              "return $N == null ? $T.emptyList() : $T.singletonList($N)",
              fieldName,
              Collections.class,
              Collections.class,
              fieldName)
          .endControlFlow();
      // As for dynamic nodes, adding a value to a single reference replaces the current one
      addReferenceValue1
          .beginControlFlow(
              "if ($T.equals(reference.getKey(), $S))",
              ClassName.get(Objects.class),
              reference.getKey())
          .addStatement("$N(referredNode)", setterName)
          .addStatement("return 0")
          .endControlFlow();
      addReferenceValue2
          .beginControlFlow(
              "if ($T.equals(reference.getKey(), $S))",
              ClassName.get(Objects.class),
              reference.getKey())
          .addStatement(
              "if (index != 0) throw new $T($S + index)",
              IllegalArgumentException.class,
              "Index 0 was expected, while we got ")
          .addStatement("$N(referredNode)", setterName)
          .addStatement("return 0")
          .endControlFlow();
    }

    if (reference.isMultiple()) {
      TypeName listRefType =
          ParameterizedTypeName.get(ClassName.get(List.class), TypeName.get(ReferenceValue.class));
      conceptClass.addMethod(
          MethodSpec.methodBuilder("set" + capitalizedName)
              .addModifiers(Modifier.PUBLIC)
              .addParameter(
                  ParameterSpec.builder(LIST_OF_WILDCARD_REF_VALUE, "newValue")
                      .addAnnotation(NotNull.class)
                      .build())
              .addCode(
                  CodeBlock.of(
                      "clear$N();\n"
                          + "      for (ReferenceValue referenceValue : newValue) {\n"
                          + "          addTo$N(referenceValue, $N.size());\n"
                          + "      }",
                      capitalizedName,
                      capitalizedName,
                      fieldName))
              .build());
    }
  }

  private void generateInterface(
      @Nonnull Interface interf, @Nonnull GenerationContext generationContext) {
    String interfName = generationContext.getGeneratedName(interf);
    TypeSpec.Builder interfClass =
        TypeSpec.interfaceBuilder(interfName)
            .addSuperinterface(ClassName.get(Node.class))
            .addModifiers(Modifier.PUBLIC);
    interf
        .getExtendedInterfaces()
        .forEach(ii -> interfClass.addSuperinterface(generationContext.typeNameFor(ii)));

    interf
        .getFeatures()
        .forEach(
            feature -> {
              if (feature instanceof Property) {
                // Getter
                interfClass.addMethod(
                    MethodSpec.methodBuilder(getterName(feature.getName()))
                        .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                        .returns(propertyTypeName((Property) feature, generationContext))
                        .build());
                // Setter
                interfClass.addMethod(
                    MethodSpec.methodBuilder("set" + pascalCase(feature.getName()))
                        .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                        .addParameter(
                            ParameterSpec.builder(
                                    propertyTypeName((Property) feature, generationContext),
                                    "value")
                                .build())
                        .build());
              } else if (feature instanceof Containment) {
                Containment containment = (Containment) feature;
                if (containment.isMultiple()) {
                  String adderName = "addTo" + pascalCase(containment.getName());
                  MethodSpec.Builder adder =
                      MethodSpec.methodBuilder(adderName)
                          .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                          .addParameter(
                              generationContext.typeNameFor(containment.getType()), "child")
                          .addParameter(TypeName.INT, "index")
                          .returns(TypeName.INT);
                  interfClass.addMethod(adder.build());
                } else {
                  MethodSpec.Builder setter =
                      MethodSpec.methodBuilder("set" + pascalCase(containment.getName()))
                          .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                          .addParameter(
                              generationContext.typeNameFor(containment.getType()), "child")
                          .returns(TypeName.VOID);
                  interfClass.addMethod(setter.build());
                  MethodSpec getter =
                      MethodSpec.methodBuilder(getterName(containment.getName()))
                          .returns(generationContext.typeNameFor(containment.getType()))
                          .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                          .build();
                  interfClass.addMethod(getter);
                }
              } else if (feature instanceof Reference) {
                Reference reference = (Reference) feature;
                if (reference.isMultiple()) {
                  String adderName = "addTo" + pascalCase(reference.getName());
                  MethodSpec.Builder adder =
                      MethodSpec.methodBuilder(adderName)
                          .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                          .addParameter(TypeName.get(ReferenceValue.class), "referenceValue")
                          .addParameter(TypeName.INT, "index")
                          .returns(TypeName.INT);
                  interfClass.addMethod(adder.build());
                } else {
                  MethodSpec.Builder setter =
                      MethodSpec.methodBuilder("set" + pascalCase(reference.getName()))
                          .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                          .addParameter(TypeName.get(ReferenceValue.class), "value")
                          .returns(TypeName.VOID);
                  interfClass.addMethod(setter.build());
                  MethodSpec getter =
                      MethodSpec.methodBuilder(getterName(reference.getName()))
                          .returns(ClassName.get(ReferenceValue.class))
                          .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                          .build();
                  interfClass.addMethod(getter);
                }
              } else {
                throw new IllegalStateException("Unknown feature type: " + feature.getClass());
              }
            });

    String packageName = generationContext.generationPackage(interf.getLanguage());
    JavaFile javaFile = JavaFile.builder(packageName, interfClass.build()).build();
    try {
      javaFile.writeTo(destinationDir.toPath());
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }
}
