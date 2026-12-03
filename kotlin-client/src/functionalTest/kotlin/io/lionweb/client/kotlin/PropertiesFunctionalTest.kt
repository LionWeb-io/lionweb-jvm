package io.lionweb.client.kotlin

import io.lionweb.LionWebVersion
import org.testcontainers.junit.jupiter.Testcontainers

/**
 * Runs [AbstractPropertiesFunctionalTest] against lionweb-server with repositories using the current
 * LionWeb version.
 */
@Testcontainers
class PropertiesFunctionalTest : AbstractPropertiesFunctionalTest(LionWebVersion.currentVersion)
