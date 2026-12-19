package io.lionweb.kotlin

import io.lionweb.language.Concept
import io.lionweb.language.Reference
import io.lionweb.model.ClassifierInstance
import io.lionweb.model.ClassifierInstanceUtils
import io.lionweb.model.HasSettableParent
import io.lionweb.model.Node
import io.lionweb.model.ReferenceValue
import io.lionweb.model.impl.DynamicNode
import io.lionweb.model.impl.ProxyNode
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

/**
 * Create a Dynamic Node with the given Concept and a random node ID.
 */
fun Concept.dynamicNode(nodeId: String = "node-id-rand-${Random.nextInt()}"): DynamicNode = DynamicNode(nodeId, this)

fun <N> N.withParent(parent: Node?): N where N : Node, N : HasSettableParent {
    this.setParent(parent)
    return this
}

fun <N : Node> ClassifierInstance<*>.walkDescendants(kClass: KClass<N>): Sequence<N> {
    if (this is ProxyNode) {
        throw IllegalStateException("Cannot call walkDescendants on a ProxyNode")
    }
    return sequence {
        this@walkDescendants.children.forEach { child ->
            if (child is ProxyNode) {
                throw IllegalStateException("Cannot call walkDescendants on a ProxyNode (parent is ${this@walkDescendants}")
            }
            if (kClass.isInstance(child)) {
                yield(kClass.cast(child))
            }
            yieldAll(child.walkDescendants(kClass))
        }
    }
}

fun ClassifierInstance<*>.getOnlyReferenceValueByReferenceName(referenceName: String) =
    ClassifierInstanceUtils.getOnlyReferenceValueByReferenceName(
        this,
        referenceName,
    )

fun ClassifierInstance<*>.setOnlyReferenceValue(
    reference: Reference,
    value: ReferenceValue?,
) {
    ClassifierInstanceUtils.setOnlyReferenceValue(this, reference, value)
}

fun ClassifierInstance<*>.setOnlyReferenceValueByName(
    referenceName: String,
    value: ReferenceValue?,
) {
    ClassifierInstanceUtils.setOnlyReferenceValueByName(this, referenceName, value)
}

fun ClassifierInstance<*>.setReferenceValuesByName(
    referenceName: String,
    values: List<ReferenceValue>,
) {
    ClassifierInstanceUtils.setReferenceValuesByName(this, referenceName, values)
}

fun ClassifierInstance<*>.getOnlyChildByContainmentName(containmentName: String) =
    ClassifierInstanceUtils.getOnlyChildByContainmentName(this, containmentName)

fun ClassifierInstance<*>.getPropertyValueByName(propertyName: String) = ClassifierInstanceUtils.getPropertyValueByName(this, propertyName)

fun ClassifierInstance<*>.setPropertyValueByName(
    propertyName: String,
    value: Any?,
) = ClassifierInstanceUtils.setPropertyValueByName(this, propertyName, value)

fun ClassifierInstance<*>.getChildrenByContainmentName(propertyName: String): List<Node> =
    ClassifierInstanceUtils.getChildrenByContainmentName(
        this,
        propertyName,
    )

fun ClassifierInstance<*>.getReferenceValueByName(propertyName: String) =
    ClassifierInstanceUtils.getReferenceValueByName(
        this,
        propertyName,
    )

val ClassifierInstance<*>.children
    get() = ClassifierInstanceUtils.getChildren(this)
