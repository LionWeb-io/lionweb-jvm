import java.net.URI
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.external.javadoc.StandardJavadocDocletOptions

plugins {
    id("java-library")
    id("idea")
    alias(libs.plugins.vt.publish)
    jacoco
    id("integration-test-conventions")
    id("lionweb-publish-conventions")
    id("lionweb-java-conventions")
}

repositories {
    // Required for MPS OpenAPI and Modelix's Model API
    maven {
        url = URI("https://artifacts.itemis.cloud/repository/maven-mps/")
    }
}

val javadocConfig by configurations.creating {
    extendsFrom(configurations.testImplementation.get())
}

dependencies {
    // Use JUnit test framework.
    testImplementation(libs.junit.api)
    testImplementation(libs.junit.params)
    testRuntimeOnly(libs.junit.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.archunit.junit5)

    // This dependency is exported to consumers, that is to say found on their compile classpath.
    api(libs.commonsMath3)

    // This dependency is used internally, and not exposed to consumers on their own compile classpath.
    implementation(libs.guava)

    javadocConfig(libs.emf.ecore)

    // Please note that this forces us to use Java 11 for the javadoc tasks
    // unfortunately earlier version of these libraries, which were compatible with Java 8, are not available
    // on Maven
    javadocConfig(libs.mpsOpenApi)
    javadocConfig(libs.modelApi)
    compileOnly(libs.jsr305)
    testCompileOnly(libs.jsr305)
    implementation(libs.gson)
    implementation(libs.jsonSchemaValidator)
    implementation(libs.protobuf)
}

tasks.withType<Javadoc>().configureEach {
    val mainSourceSet = sourceSets.main.get()
    classpath = files(mainSourceSet.output, mainSourceSet.compileClasspath, javadocConfig)
    (options as StandardJavadocDocletOptions).apply {
        links(
            "https://docs.oracle.com/en/java/javase/11/docs/api/",
            "https://download.eclipse.org/modeling/emf/emf/javadoc/2.10.0/",
            "https://alexanderpann.github.io/mps-openapi-doc/javadoc_2021.2/",
        )
        addStringOption("Xdoclint:none", "-quiet")
    }
}

tasks.register<Javadoc>("myJavadoc") {
    source = sourceSets.main.get().allJava
}

tasks.register<Jar>("javadocJar") {
    dependsOn("myJavadoc")
    from(tasks.getByName("myJavadoc")/*.destinationDir*/)
    archiveClassifier.set("javadoc")
}

mavenPublishing {
    pom {
        description.set("Java APIs for the LionWeb system")
    }
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()
}

val integrationTestResources : File = File(project.layout.buildDirectory.get().asFile, "integrationTestResources")

// The lionweb-integration-testing commit the integration tests run against. It is pinned so that
// new fixtures (e.g. for a newer version of the Delta protocol) do not break the build unexpectedly.
// This commit provides the LionWeb 2026.1 delta fixtures.
val integrationTestingCommit = "a121a69b2d721986151ed37c727555bed196a463"

val downloadIntegrationTestResources = tasks.register("downloadIntegrationTestResources") {
    val repoURL = "https://github.com/LionWeb-io/lionweb-integration-testing.git"
    doLast {
        val destinationDir = integrationTestResources
        val pinFile = File(destinationDir, ".pinned-commit")
        if (destinationDir.exists() && pinFile.exists() && pinFile.readText().trim() == integrationTestingCommit) {
            logger.info("Not downloading integration test resources as directory ${destinationDir.absolutePath} exist")
        } else {
            // Missing, or a clone of a different (or unpinned) commit: download it again
            destinationDir.deleteRecursively()
            destinationDir.mkdirs()
            fun git(vararg args: String) {
                val cmdLine = listOf("git") + args
                logger.info("About to download integration test resources using this command: $cmdLine")
                val process = ProcessBuilder()
                    .command(cmdLine)
                    .directory(destinationDir)
                    .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start()
                val finished = process.waitFor(60, TimeUnit.SECONDS)
                if (!finished) {
                    throw RuntimeException("Unable to run $cmdLine for $repoURL in 60 seconds, giving up")
                }
                if (process.exitValue() != 0) {
                    throw RuntimeException("Command $cmdLine for $repoURL failed with exit code ${process.exitValue()}")
                }
            }
            git("init", "--quiet")
            git("fetch", "--quiet", "--depth", "1", repoURL, integrationTestingCommit)
            git("checkout", "--quiet", "FETCH_HEAD")
            pinFile.writeText(integrationTestingCommit)
            logger.info(
                "Downloaded integration test resources repo from $repoURL at $integrationTestingCommit " +
                    "in directory ${destinationDir.absolutePath}",
            )
        }
        require(destinationDir.exists() && destinationDir.isDirectory) {
            throw IllegalStateException("Directory $destinationDir does not exist or is not a directory")
        }
    }
}

val jsonSchemasDir: File = File(project.layout.buildDirectory.get().asFile, "jsonSchemas")

// Downloads the official LionWeb JSON Schemas from the specification repository, rather than
// committing them here, so that we always validate against the latest published version.
val downloadJsonSchemas = tasks.register("downloadJsonSchemas") {
    val schemaURL =
        "https://raw.githubusercontent.com/LionWeb-io/specification/refs/heads/main/serialization/serialization.schema.json"
    val destinationFile = File(jsonSchemasDir, "serialization.schema.json")
    outputs.file(destinationFile)
    doLast {
        if (destinationFile.exists()) {
            logger.info("Not downloading JSON schema as file ${destinationFile.absolutePath} exists")
        } else {
            jsonSchemasDir.mkdirs()
            logger.info("Downloading JSON schema from $schemaURL to ${destinationFile.absolutePath}")
            URI(schemaURL).toURL().openStream().use { input ->
                destinationFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        require(destinationFile.exists() && destinationFile.isFile) {
            "Unable to download the JSON schema from $schemaURL"
        }
    }
}

tasks.named<Test>("integrationTest") {
    dependsOn(downloadIntegrationTestResources)
    dependsOn(downloadJsonSchemas)
    description = "Runs integration tests in core/src/integrationTest"
    environment("integrationTestingDir", File(integrationTestResources.absolutePath, "testset"))
    environment("jsonSchemasDir", jsonSchemasDir.absolutePath)
    environment(
        "serializationChunksDir",
        File(project.projectDir, "src/test/resources/serialization").absolutePath,
    )
}

tasks.jacocoTestReport {
    dependsOn(tasks.test) // run tests before generating report
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.test {
    finalizedBy(tasks.jacocoTestReport) // run report after tests
}

val performanceTestSourceSet = sourceSets.create("performanceTest") {
    compileClasspath += sourceSets["main"].output + sourceSets["test"].output
    runtimeClasspath += sourceSets["main"].output + sourceSets["test"].output
}

configurations["performanceTestImplementation"]
    .extendsFrom(configurations["testImplementation"])
configurations["performanceTestRuntimeOnly"]
    .extendsFrom(configurations["testRuntimeOnly"])

dependencies {
    add("performanceTestImplementation", libs.jmh.core)
    add("performanceTestAnnotationProcessor", libs.jmh.annprocess)
}

// Runs performance tests in src/performanceTest/java. Right-clicking a test in that
// directory in IDEA will automatically target this task.
tasks.register<Test>("performanceTest") {
    group = "Verification"
    description = "Runs performance tests in src/performanceTest/java"
    shouldRunAfter(tasks.test)
    testClassesDirs = performanceTestSourceSet.output.classesDirs
    classpath = performanceTestSourceSet.runtimeClasspath
    testLogging {
        events(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED)
        showStandardStreams = true
    }
}

tasks.register<JavaExec>("jmhBenchmark") {
    group = "Verification"
    description = "Runs JMH benchmarks in src/performanceTest/java"
    dependsOn("performanceTestClasses")
    classpath = performanceTestSourceSet.runtimeClasspath
    mainClass.set("org.openjdk.jmh.Main")
    // Other benchmarks can be run with, e.g., -PjmhArgs="ChunkValidatorBenchmark -prof gc"
    args = (findProperty("jmhArgs") as String?)?.split(" ")?.filter { it.isNotBlank() }
        ?: listOf("ProtoBufBytesBenchmark", "-prof", "gc")
}

idea {
    module {
        testSources.from(performanceTestSourceSet.java.srcDirs)
        testResources.from(performanceTestSourceSet.resources.srcDirs)
    }
}
