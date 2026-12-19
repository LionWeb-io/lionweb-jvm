package io.lionweb.kotlin

import io.lionweb.LionWebVersion
import io.lionweb.language.Annotation
import io.lionweb.model.Node
import io.lionweb.model.impl.DynamicAnnotationInstance
import kotlin.properties.ReadWriteProperty

/**
 * When defining a class to represent Annotation Instances and benefit from static typing,
 * one should extend this class. It works similarly to BaseNode.
 */
abstract class BaseAnnotation(
    val lionWebVersion: LionWebVersion = LionWebVersion.currentVersion,
) : DynamicAnnotationInstance(null) {
    override fun getClassifier(): Annotation {
        // DynamicAnnotationInstance is created here without an annotation, so the inherited
        // @Nonnull contract does not hold and the definition can be null
        val definition: Annotation? = super.getAnnotationDefinition()
        return definition ?: DefaultMetamodelRegistry.getAnnotation(this.javaClass.kotlin, lionWebVersion)
            ?: throw IllegalStateException("Unknown annotation class ${this.javaClass.kotlin}")
    }

    inline fun <P : BaseAnnotation, reified T : Node> singleReference(
        referenceName: String,
    ): ReadWriteProperty<P, SpecificReferenceValue<T>?> = io.lionweb.kotlin.singleReference(referenceName)

    inline fun <P : BaseAnnotation, reified T : Node> multipleReference(
        referenceName: String,
    ): ReadWriteProperty<P, MutableList<SpecificReferenceValue<T>>> = io.lionweb.kotlin.multipleReference(referenceName)

    fun <C : Node> multipleContainment(name: String): MutableList<C> = multipleContainment(this, name)

    protected fun <P : BaseAnnotation, C : Node> singleContainment(containmentName: String): ReadWriteProperty<P, C?> =
        io.lionweb.kotlin.singleContainment(containmentName)

    protected fun <P : BaseAnnotation, V : Any> property(propertyName: String): ReadWriteProperty<P, V?> =
        io.lionweb.kotlin.property(propertyName)
}
