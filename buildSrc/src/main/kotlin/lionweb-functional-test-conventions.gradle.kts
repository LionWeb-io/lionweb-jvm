plugins {
    `jvm-test-suite`
}

testing {
    suites {
        val test =
            getByName<JvmTestSuite>("test") {
                useJUnitJupiter()
            }

        register<JvmTestSuite>("functionalTest") {
            targets {
                all {
                    testTask.configure {
                        shouldRunAfter(test)
                    }
                }
            }
        }
    }
}
