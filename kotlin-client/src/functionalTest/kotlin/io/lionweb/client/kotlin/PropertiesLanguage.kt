package io.lionweb.client.kotlin

import io.lionweb.LionWebVersion
import io.lionweb.kotlin.Multiplicity
import io.lionweb.kotlin.createConcept
import io.lionweb.kotlin.createContainment
import io.lionweb.kotlin.lwLanguage
import io.lionweb.language.Concept
import io.lionweb.language.Language
import io.lionweb.language.LionCoreBuiltins

/**
 * The language used by the functional tests, defined with the given LionWeb version.
 */
class PropertiesLanguage(
    lionWebVersion: LionWebVersion,
) {
    val language: Language = lwLanguage("Properties", lionWebVersion = lionWebVersion)
    val partition: Concept = language.createConcept("PropertiesPartition")
    val file: Concept = language.createConcept("PropertiesFile")
    val property: Concept = language.createConcept("Property")

    init {
        partition.isPartition = true
        partition.createContainment("files", file, Multiplicity.ZERO_TO_MANY)
        file.createContainment("properties", property, Multiplicity.ZERO_TO_MANY)
        property.addImplementedInterface(LionCoreBuiltins.getINamed(lionWebVersion))
    }
}

private val currentVersionPropertiesLanguage = PropertiesLanguage(LionWebVersion.currentVersion)
val propertiesPartition: Concept = currentVersionPropertiesLanguage.partition
val propertiesFile: Concept = currentVersionPropertiesLanguage.file
val property: Concept = currentVersionPropertiesLanguage.property
val propertiesLanguage: Language = currentVersionPropertiesLanguage.language
