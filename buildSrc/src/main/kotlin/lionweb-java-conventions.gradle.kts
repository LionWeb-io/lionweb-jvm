import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    id("net.ltgt.errorprone")
}

val jvmVersion = extra["jvmVersion"] as String
val libs = versionCatalogs.named("libs")

repositories {
    mavenCentral()
}

java {
    sourceCompatibility = JavaVersion.toVersion(jvmVersion)
    targetCompatibility = JavaVersion.toVersion(jvmVersion)
}

// Error Prone needs JDK 21 or later to run javac. On an older JDK the build compiles without it.
// Its jar must then stay off the processor path too: javac would fail to load it.
val errorProneSupported = JavaVersion.current() >= JavaVersion.VERSION_21

if (errorProneSupported) {
    dependencies {
        "errorprone"(libs.findLibrary("errorprone-core").get())
    }
}

// Warnings fail the build. Run with -PwarningsAsErrors=false to see all of them at once.
val warningsAsErrors = (findProperty("warningsAsErrors") as String?)?.toBoolean() ?: true

tasks.withType<JavaCompile>().configureEach {
    options.release.set(jvmVersion.toInt())
    // serial: these classes are not meant for Java serialization.
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-serial", "-Xmaxwarns", "10000"))
    if (JavaVersion.current() >= JavaVersion.VERSION_21) {
        // this-escape: fixing it means making public classes or methods final, which changes the API.
        options.compilerArgs.add("-Xlint:-this-escape")
    }
    if (warningsAsErrors) {
        options.compilerArgs.add("-Werror")
    }
    options.errorprone {
        // Not "isEnabled": inside this block that name resolves to the task's own enabled flag,
        // and on an older JDK it would skip the compilation altogether.
        enabled.set(errorProneSupported)
        disableWarningsInGeneratedCode = true
        excludedPaths = ".*/(build/generated|src-gen)/.*"
        // Design choices of this code base, not defects:
        // - EqualsGetClass: equals() uses getClass() on purpose; instanceof would change its meaning.
        // - JdkObsolete: LinkedList and similar classes are a performance choice.
        // - UnnecessaryParentheses: style only.
        disable("EqualsGetClass", "JdkObsolete", "UnnecessaryParentheses")
        // These suggest newer syntax (pattern matching, arrow switches, text blocks), which the
        // existing code does not use: not defects either.
        disable("PatternMatchingInstanceof", "StatementSwitchToExpressionSwitch", "StringConcatToTextBlock")
    }
}

tasks.register<Jar>("sourcesJar") {
    archiveClassifier.set("sources")
    // See https://discuss.gradle.org/t/why-subproject-sourceset-dirs-project-sourceset-dirs/7376/5
    // Without the closure, parent sources are used for children too
    from(sourceSets.getByName("main").java.srcDirs)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        events("standardOut", "passed", "skipped", "failed")
    }
}

// Since JDK 23 the javadoc tool bundles ~4 MB of web fonts into every generated site, which bloats
// the -javadoc.jar files published to Maven Central. Skip them when the javadoc tool supports it.
tasks.withType<Javadoc>().configureEach {
    doFirst {
        if (javadocTool.get().metadata.languageVersion.asInt() >= 23) {
            (options as StandardJavadocDocletOptions).addBooleanOption("-no-fonts", true)
        }
    }
}
