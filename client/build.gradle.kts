plugins {
    id("java-library")
    alias(libs.plugins.vt.publish)
    jacoco
    id("integration-test-conventions")
    id("lionweb-functional-test-conventions")
    id("lionweb-publish-conventions")
    id("lionweb-java-conventions")
}

val lionwebServerCommitID: String by project

tasks.withType<Jar>().configureEach {
    manifest {
        attributes["lionwebServerCommitID"] = lionwebServerCommitID
    }
}

mavenPublishing {
    pom {
        description.set("Java APIs for the LionWeb system")
    }
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()
}

tasks.jacocoTestReport {
    dependsOn(tasks.test) // tests are required to run before generating the report
}

tasks.withType<Test>().all {
    // Set the environment variable so that Testcontainers can reuse containers between test runs
    environment("TESTCONTAINERS_REUSE_ENABLE", "true")
}

val performanceTestSourceSet = sourceSets.create("performanceTest") {
    compileClasspath += sourceSets["main"].output + sourceSets["test"].output
    runtimeClasspath += sourceSets["main"].output + sourceSets["test"].output
}

configurations["performanceTestImplementation"]
    .extendsFrom(configurations["testImplementation"])
configurations["performanceTestRuntimeOnly"]
    .extendsFrom(configurations["testRuntimeOnly"])

tasks.register<Test>("performanceTest") {
    group = "Verification"
    description = "Runs performance tests in src/performanceTest/java"
    shouldRunAfter(tasks.test)
    testClassesDirs = performanceTestSourceSet.output.classesDirs
    classpath = performanceTestSourceSet.runtimeClasspath
    testLogging {
        events(
            org.gradle.api.tasks.testing.logging.TestLogEvent.PASSED,
            org.gradle.api.tasks.testing.logging.TestLogEvent.SKIPPED,
            org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED,
        )
        showStandardStreams = true
    }
}

// Runs the JMH benchmarks in src/performanceTest/java, for example:
//   ./gradlew :client:jmh -PjmhArgs="InMemoryBulkCommandsBenchmark -prof gc"
// The JVM to run them with can be chosen with -PjmhJava=/path/to/bin/java
tasks.register<JavaExec>("jmh") {
    group = "Verification"
    description = "Runs the JMH benchmarks in src/performanceTest/java"
    classpath = performanceTestSourceSet.runtimeClasspath
    mainClass.set("org.openjdk.jmh.Main")
    (findProperty("jmhJava") as String?)?.let { setExecutable(it) }
    args = (findProperty("jmhArgs") as String?)?.split(" ")?.filter { it.isNotBlank() } ?: emptyList()
}

tasks.named<Test>("integrationTest") {
    dependsOn(project(":core").tasks.named("downloadIntegrationTestResources"))
    description = "Runs delta protocol integration tests against the lionweb-integration-testing examples"
    val deltaDir =
        File(
            project(":core").layout.buildDirectory.get().asFile,
            "integrationTestResources/delta")
    environment("deltaIntegrationTestingDir", deltaDir.absolutePath)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.okhttp)
    implementation(libs.gson)
    testImplementation(libs.junit.api)
    // Validates the serialized delta messages against the LionWeb Delta JSON schema
    testImplementation(libs.jsonSchemaValidator)
    testRuntimeOnly(libs.junit.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    add("integrationTestImplementation", libs.junit.api)
    add("integrationTestRuntimeOnly", libs.junit.engine)
    add("integrationTestRuntimeOnly", libs.junit.platform.launcher)
    add("performanceTestImplementation", libs.jmh.core)
    add("performanceTestAnnotationProcessor", libs.jmh.annprocess)

    "functionalTestImplementation"(project(":core"))
    "functionalTestImplementation"(project(":client"))
    "functionalTestImplementation"(project(":client-testing"))
    "functionalTestImplementation"(libs.testcontainers)
    "functionalTestImplementation"(libs.testcontainers.junit)
    "functionalTestImplementation"(libs.testcontainers.pg)
    "functionalTestImplementation"(libs.junit.api)
    "functionalTestImplementation"(libs.junit.engine)
    "functionalTestRuntimeOnly"(libs.junit.platform.launcher)
    "functionalTestImplementation"(libs.gson)
}
