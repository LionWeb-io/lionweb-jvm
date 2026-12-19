package io.lionweb.kotlin

import io.lionweb.LionWebVersion
import io.lionweb.language.Annotation
import io.lionweb.language.Classifier
import io.lionweb.language.Concept
import io.lionweb.language.Containment
import io.lionweb.language.DataType
import io.lionweb.language.Enumeration
import io.lionweb.language.EnumerationLiteral
import io.lionweb.language.IKeyed
import io.lionweb.language.Interface
import io.lionweb.language.Language
import io.lionweb.language.PrimitiveType
import io.lionweb.language.Property
import io.lionweb.language.Reference
import io.lionweb.model.AnnotationInstance
import io.lionweb.model.ClassifierInstance
import io.lionweb.model.Node
import io.lionweb.model.ReferenceValue
import io.lionweb.serialization.DataTypesValuesSerialization.DataTypeDeserializer
import io.lionweb.serialization.DataTypesValuesSerialization.DataTypeSerializer
import io.lionweb.utils.IdUtils
import java.lang.IllegalStateException
import kotlin.reflect.KClass
import kotlin.reflect.KClassifier
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.superclasses

/**
 * Create a LionWeb Language with the given name.
 */
fun lwLanguage(
    name: String,
    vararg classes: KClass<*>,
    lionWebVersion: LionWebVersion = LionWebVersion.currentVersion,
): Language {
    val cleanedName = name.lowercase().replace('.', '_')
    val language = Language(lionWebVersion, name)
    language.setID("language-$cleanedName-id")
    language.key = "language-$cleanedName-key"
    language.version = "1"
    // We register first the primitive types, as concepts could use them
    language.createPrimitiveTypes(*classes.filter { !it.isSubclassOf(Node::class) }.toTypedArray())
    language.createConcepts(
        *classes.filter { it.isSubclassOf(Node::class) }.map { it.java.asSubclass(Node::class.java).kotlin }.toTypedArray(),
    )
    language.createAnnotations(
        *classes
            .filter {
                it.isSubclassOf(AnnotationInstance::class)
            }.map { it.java.asSubclass(AnnotationInstance::class.java).kotlin }
            .toTypedArray(),
    )
    return language
}

fun Language.createConcept(name: String): Concept {
    val concept =
        Concept(
            this,
            name,
            this.idForContainedElement(name),
            this.keyForContainedElement(name),
        )
    this.addElement(concept)
    return concept
}

fun Language.createInterface(name: String): Interface {
    val intf =
        Interface(
            this,
            name,
            this.idForContainedElement(name),
            this.keyForContainedElement(name),
        )
    this.addElement(intf)
    return intf
}

fun Language.createAnnotation(name: String): Annotation {
    val annotation =
        Annotation(
            this,
            name,
            "${this.id!!.removePrefix("language-").removeSuffix("-id")}-$name-id",
            "${this.key!!.removePrefix("language-").removeSuffix("-key")}-$name-key",
        )
    this.addElement(annotation)
    return annotation
}

fun Language.createPrimitiveType(name: String): PrimitiveType {
    val primitiveType =
        PrimitiveType(
            this,
            name,
            "${this.id!!.removePrefix("language-").removeSuffix("-id")}-$name-id",
        ).apply {
            key = "${this@createPrimitiveType.key!!.removePrefix("language-").removeSuffix("-key")}-$name-key"
        }

    this.addElement(primitiveType)
    return primitiveType
}

fun Language.createAnnotations(vararg annotationClasses: KClass<out AnnotationInstance>) {
    // First we create them all
    val annotationsByClasses = mutableMapOf<KClass<out AnnotationInstance>, Annotation>()
    annotationClasses.forEach { annotationClass ->
        val annotation =
            createAnnotation(
                annotationClass.simpleName
                    ?: throw IllegalArgumentException("Given annotationClass has no name"),
            )
        annotationsByClasses[annotationClass] = annotation
        DefaultMetamodelRegistry.registerMapping(annotationClass, annotation)
    }

    // Then we populate them all
    annotationsByClasses.forEach { (annotationClass, annotation) ->
        annotationClass.superclasses.forEach { superClass ->
            when {
                superClass == BaseAnnotation::class -> Unit // Nothing to do
                superClass.java.isInterface -> Unit
                else -> {
                    val extendedAnnotation = annotationsByClasses[superClass]
                    if (extendedAnnotation == null) {
                        throw IllegalStateException("Cannot handle superclass $superClass for annotation class $annotationClass")
                    } else {
                        annotation.extendedAnnotation = extendedAnnotation
                    }
                }
            }
        }
        populateFeaturesInClassifier(annotationClass, annotation)
    }
}

fun Language.createConcepts(vararg conceptClasses: KClass<out Node>) {
    // First we create them all
    val conceptsByClasses = mutableMapOf<KClass<out Node>, Concept>()
    conceptClasses.forEach { conceptClass ->
        val concept =
            createConcept(
                conceptClass.simpleName
                    ?: throw IllegalArgumentException("Given conceptClass has no name"),
            )
        concept.isAbstract = conceptClass.isAbstract
        conceptsByClasses[conceptClass] = concept
        DefaultMetamodelRegistry.registerMapping(conceptClass, concept)
    }

    // Then we populate them all
    conceptsByClasses.forEach { (conceptClass, concept) ->
        conceptClass.superclasses.forEach { superClass ->
            when {
                superClass == BaseNode::class -> Unit // Nothing to do
                superClass.java.isInterface -> Unit
                superClass.isSubclassOf(Node::class) -> {
                    val extendedConcept =
                        conceptsByClasses[superClass] ?: DefaultMetamodelRegistry.getConcept(superClass.asNodeClass(), lionWebVersion)
                    if (extendedConcept == null) {
                        throw IllegalStateException("Cannot handle superclass $superClass for concept class $conceptClass")
                    } else {
                        concept.extendedConcept = extendedConcept
                    }
                }
                else -> {
                    throw IllegalStateException("Superclass is not a node: $superClass for concept class $conceptClass")
                }
            }
        }

        populateFeaturesInClassifier(conceptClass, concept)
    }
}

private fun populateFeaturesInClassifier(
    classifierClass: KClass<out ClassifierInstance<*>>,
    classifier: Classifier<*>,
) {
    classifierClass.declaredMemberProperties.filter { it.annotations.none { it is Implementation } }.forEach { property ->
        when (property.returnType.classifier) {
            List::class -> {
                val elementClassifier =
                    property.returnType.arguments[0]
                        .type!!
                        .classifier!! as KClass<*>
                if (elementClassifier.isSubclassOf(ReferenceValue::class)) {
                    if (elementClassifier.isSubclassOf(SpecificReferenceValue::class)) {
                        val referenceType =
                            DefaultMetamodelRegistry.getClassifier(
                                property.returnType.arguments[0]
                                    .type!!
                                    .arguments[0]
                                    .type!!
                                    .classifier!!
                                    .asNodeClass(),
                                classifier.lionWebVersion,
                            ) as Classifier<*>
                        classifier.createReference(property.name, referenceType, Multiplicity.ZERO_TO_MANY)
                    } else {
                        throw RuntimeException(
                            "We cannot figure out the Classifier hold by the Reference when a ReferenceValue is used",
                        )
                    }
                } else {
                    val containmentType =
                        elementClassifier
                            .takeIf { it.isSubclassOf(Node::class) }
                            ?.let { DefaultMetamodelRegistry.getConcept(it.asNodeClass(), classifier.lionWebVersion) }
                            ?: throw IllegalStateException("Cannot find concept for $elementClassifier")
                    classifier.createContainment(property.name, containmentType, Multiplicity.ZERO_TO_MANY)
                }
            }

            else -> {
                val kClass = property.returnType.classifier as KClass<*>
                if (kClass.isSubclassOf(Node::class)) {
                    val containmentType =
                        DefaultMetamodelRegistry.getConcept(
                            kClass.asNodeClass(),
                            classifier.lionWebVersion,
                        ) ?: throw IllegalStateException("Cannot find concept for $kClass")
                    classifier.createContainment(property.name, containmentType, Multiplicity.SINGLE)
                } else if (kClass.isSubclassOf(ReferenceValue::class)) {
                    if (kClass.isSubclassOf(SpecificReferenceValue::class)) {
                        val referenceType =
                            DefaultMetamodelRegistry.getClassifier(
                                property.returnType.arguments[0]
                                    .type!!
                                    .classifier!!
                                    .asNodeClass(),
                                classifier.lionWebVersion,
                            ) as Classifier<*>
                        classifier.createReference(property.name, referenceType, Multiplicity.OPTIONAL)
                    } else {
                        throw RuntimeException(
                            "We cannot figure out the Classifier hold by the Reference when a ReferenceValue is used",
                        )
                    }
                } else {
                    val primitiveType =
                        DefaultMetamodelRegistry.getPrimitiveType(kClass, classifier.lionWebVersion)
                            ?: throw IllegalStateException("Cannot find primitive type for $kClass")
                    classifier.createProperty(property.name, primitiveType, Multiplicity.SINGLE)
                }
            }
        }
    }
}

fun Language.createPrimitiveTypes(vararg primitiveTypeClasses: KClass<*>): List<PrimitiveType> =
    primitiveTypeClasses.map { primitiveTypeClass ->
        createPrimitiveType(primitiveTypeClass)
    }

fun <T : Any> Language.addSerializerAndDeserializer(
    primitiveTypeClass: KClass<T>,
    serializer: DataTypeSerializer<T?>,
    deserializer: DataTypeDeserializer<T?>,
    lionWebVersion: LionWebVersion = LionWebVersion.currentVersion,
    metamodelRegistry: MetamodelRegistry = DefaultMetamodelRegistry,
) {
    val primitiveType =
        metamodelRegistry.getPrimitiveType(primitiveTypeClass, lionWebVersion)
            ?: throw IllegalStateException("Unknown primitive type class $primitiveTypeClass")
    metamodelRegistry.addSerializerAndDeserializer(primitiveType, serializer, deserializer)
}

fun Language.createPrimitiveType(
    primitiveTypeClass: KClass<*>,
    serializer: DataTypeSerializer<*>? = null,
    deserializer: DataTypeDeserializer<*>? = null,
    metamodelRegistry: MetamodelRegistry = DefaultMetamodelRegistry,
): PrimitiveType {
    require(!primitiveTypeClass.isSubclassOf(Node::class))
    val primitiveType =
        createPrimitiveType(
            primitiveTypeClass.simpleName
                ?: throw IllegalArgumentException("Given primitiveTypeClass has no name"),
        )
    metamodelRegistry.registerMapping(primitiveTypeClass, primitiveType, serializer, deserializer)
    return primitiveType
}

enum class Multiplicity(
    val optional: Boolean,
    val multiple: Boolean,
) {
    OPTIONAL(true, false),
    SINGLE(false, false),
    ZERO_TO_MANY(true, true),
    ONE_TO_MANY(false, true),
}

fun Classifier<*>.createContainment(
    name: String,
    containedClassifier: Classifier<*>,
    multiplicity: Multiplicity = Multiplicity.SINGLE,
): Containment {
    val containment =
        Containment(lionWebVersion).apply {
            this.name = name
            this.setID(this@createContainment.idForContainedElement(name))
            this.key = this@createContainment.keyForContainedElement(name)
            this.type = containedClassifier
            this.setOptional(multiplicity.optional)
            this.setMultiple(multiplicity.multiple)
        }
    this.addFeature(containment)
    return containment
}

fun Classifier<*>.createReference(
    name: String,
    containedClassifier: Classifier<*>,
    multiplicity: Multiplicity = Multiplicity.SINGLE,
): Reference {
    val reference =
        Reference(lionWebVersion).apply {
            this.name = name
            this.setID(this@createReference.idForContainedElement(name))
            this.key = this@createReference.keyForContainedElement(name)
            this.type = containedClassifier
            this.setOptional(multiplicity.optional)
            this.setMultiple(multiplicity.multiple)
        }
    this.addFeature(reference)
    return reference
}

fun Classifier<*>.createProperty(
    name: String,
    type: DataType<*>,
    multiplicity: Multiplicity = Multiplicity.SINGLE,
): Property {
    require(!multiplicity.multiple)
    val property =
        Property(lionWebVersion).apply {
            this.setName(name)
            this.setID(this@createProperty.idForContainedElement(name))
            this.key = this@createProperty.keyForContainedElement(name)
            this.type = type
            this.setOptional(multiplicity.optional)
        }
    this.addFeature(property)
    return property
}

private fun Node.idPrefixForContainedElements(): String = this.id!!.removePrefix("language-").removeSuffix("-id")

private fun IKeyed<*>.keyPrefixForContainedElements(): String = this.key!!.removePrefix("language-").removeSuffix("-key")

fun Node.idForContainedElement(containedElementName: String): String =
    "${this.idPrefixForContainedElements()}-${containedElementName.lwIDCleanedVersion()}-id"

fun IKeyed<*>.keyForContainedElement(containedElementName: String): String =
    "${this.keyPrefixForContainedElements()}-${containedElementName.lwIDCleanedVersion()}-key"

fun String.lwIDCleanedVersion(): String = IdUtils.cleanString(this)

fun Enumeration.addLiteral(literalName: String): EnumerationLiteral {
    val enumerationLiteral =
        EnumerationLiteral(this, literalName, "${this@addLiteral.id!!.removeSuffix("-id")}-${literalName.lwIDCleanedVersion()}-id").apply {
            this.key = "${this@addLiteral.id!!.removeSuffix("-key")}-${literalName.lwIDCleanedVersion()}-key"
        }
    this.addLiteral(enumerationLiteral)
    return enumerationLiteral
}

/**
 * Views a classifier known to represent a Node class as a KClass of Node. Unlike a plain cast, this is checked:
 * it fails with a ClassCastException if the classifier is not a Node class.
 */
private fun KClassifier.asNodeClass(): KClass<out Node> = (this as KClass<*>).java.asSubclass(Node::class.java).kotlin
