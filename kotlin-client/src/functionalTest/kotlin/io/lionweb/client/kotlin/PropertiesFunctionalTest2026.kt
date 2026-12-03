package io.lionweb.client.kotlin

import io.lionweb.LionWebVersion
import org.testcontainers.junit.jupiter.Testcontainers

/**
 * Runs [PropertiesFunctionalTest] against lionweb-server with LionWeb 2026.1 repositories.
 */
@Testcontainers
class PropertiesFunctionalTest2026 : PropertiesFunctionalTest(LionWebVersion.v2026_1)
