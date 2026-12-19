plugins {
    `kotlin-dsl`
}

repositories {
    gradlePluginPortal()
}

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
    implementation("net.ltgt.gradle:gradle-errorprone-plugin:${libs.versions.errorproneGradlePluginVersion.get()}")
}
