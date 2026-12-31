import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.javadoc.Javadoc
import org.gradle.external.javadoc.StandardJavadocDocletOptions

plugins {
    alias(libs.plugins.release)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.dokka) apply (false)
    alias(libs.plugins.versioncheck)
    alias(libs.plugins.spotless)
    alias(libs.plugins.cpd)
    alias(libs.plugins.vt.publish) apply (false)
    id("java")
}

repositories {
    mavenCentral()
}

// The Java API the Javadoc links to: it follows jvmVersion (see gradle.properties)
val javaApiUrl = "https://docs.oracle.com/en/java/javase/${property("jvmVersion")}/docs/api/"

subprojects {
    extra["javaApiUrl"] = javaApiUrl

    apply(plugin = "com.diffplug.spotless")

    spotless {
        java {
            googleJavaFormat()
            targetExclude("**/src-gen/**", "**/build/**")
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        testLogging {
            showStandardStreams = true
            showExceptions = true
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    tasks.withType<Javadoc>().configureEach {
        isFailOnError = false

        val javadocOptions = options as StandardJavadocDocletOptions
        javadocOptions.addStringOption("Xdoclint:none", "-quiet")
        javadocOptions.addStringOption("tag", "generated:a:Generated")
        javadocOptions.addStringOption("tag", "model:a:Model")
        javadocOptions.addStringOption("tag", "ordered:a:Ordered")
    }
}

allprojects {

    group = "io.lionweb"
    project.version = version

    repositories {
        mavenLocal()
        mavenCentral()
    }
}

cpd {
    toolVersion = libs.versions.pmdVersion.get()
    minimumTokenCount = 100
}

fun mainSources(extension: String) =
    fileTree(rootDir) {
        include("*/src/main/**/*.$extension")
        exclude("**/build/**", "**/src-gen/**", "buildSrc/**")
    }

tasks.named<de.aaschmid.gradle.plugins.cpd.Cpd>("cpdCheck") {
    language = "java"
    source = mainSources("java")
    reports {
        text.required.set(true)
        xml.required.set(true)
    }
}

val cpdKotlinCheck =
    tasks.register<de.aaschmid.gradle.plugins.cpd.Cpd>("cpdKotlinCheck") {
        description = "Runs PMD CPD on Kotlin sources"
        language = "kotlin"
        source = mainSources("kt")
        reports {
            text.required.set(true)
            xml.required.set(true)
        }
    }

tasks.named("check") {
    dependsOn("cpdCheck", cpdKotlinCheck)
}

release {
    buildTasks =
        listOf(
            ":core:publishAllPublicationsToMavenCentralRepository",
            ":extensions:publishAllPublicationsToMavenCentralRepository",
            ":client:publishAllPublicationsToMavenCentralRepository",
            ":client-testing:publishAllPublicationsToMavenCentralRepository",
            ":emf:publishAllPublicationsToMavenCentralRepository",
            ":emf-builtins:publishAllPublicationsToMavenCentralRepository",
            ":gradle-plugin:publishPlugins",
            ":core:publishAllPublicationsToMavenCentralRepository",
            ":client:publishAllPublicationsToMavenCentralRepository",
            ":kotlin-core:publishAllPublicationsToMavenCentralRepository",
            ":kotlin-client:publishAllPublicationsToMavenCentralRepository",
            ":server:publishAllPublicationsToMavenCentralRepository",
        )
    versionPropertyFile = "./gradle.properties"
    git {
        requireBranch.set("main")
        pushToRemote.set("origin")
    }
}

tasks.wrapper {
    gradleVersion = "9.5.1"
    distributionType = Wrapper.DistributionType.ALL
}

gradle.projectsEvaluated {
    tasks.register<Javadoc>("aggregateJavadoc", Javadoc::class) {
        group = "documentation"
        description = "Aggregate Javadoc from all subprojects"
        destinationDir = file("$rootDir/website/static/api")

        val allSources =
            files(
                subprojects.mapNotNull {
                    it.extensions
                        .findByType<JavaPluginExtension>()
                        ?.sourceSets
                        ?.findByName("main")
                        ?.allJava
                },
            ).asFileTree

        val allClasspaths =
            files(
                subprojects.mapNotNull {
                    it.extensions
                        .findByType<JavaPluginExtension>()
                        ?.sourceSets
                        ?.findByName("main")
                        ?.compileClasspath
                },
            )

        source = allSources
        classpath = allClasspaths

        val javadocOptions = options as StandardJavadocDocletOptions
        javadocOptions.encoding = "UTF-8"
        javadocOptions.charSet = "UTF-8"
        javadocOptions.setAuthor(true)
        javadocOptions.setVersion(true)
        javadocOptions.links(javaApiUrl)
        javadocOptions.addStringOption("Xdoclint:none", "-quiet")
        javadocOptions.addStringOption("tag", "generated:a:Generated")
        javadocOptions.addStringOption("tag", "model:a:Model")
        javadocOptions.addStringOption("tag", "ordered:a:Ordered")

        doFirst {
            println("Javadoc will be generated from:")
            allSources.forEach { println("  - $it") }
        }
    }
}

tasks.register("integrationTest") {
    group = "verification"
    description = "Runs core module integration tests"
    dependsOn(":core:integrationTest")
}

tasks.register("format") {
    subprojects.forEach {
        if (it.tasks.findByName("spotlessApply") != null) {
            dependsOn(it.tasks.named("spotlessApply"))
        }
        if (it.tasks.findByName("ktlintFormat") != null) {
            dependsOn(it.tasks.named("ktlintFormat"))
        }
    }
}
