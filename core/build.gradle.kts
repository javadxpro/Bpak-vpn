// Pure-Kotlin, dependency-free protocol/configuration core.
// No Android classes are used here: the module can be compiled and tested on a plain JVM.
import org.gradle.api.plugins.JavaPluginExtension

plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// The tests in this repository deliberately use a tiny dependency-free assertion
// harness (see VerifyMain.kt) so they can be run with just a JDK + kotlinc.
val verification by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Runs the dependency-free core unit test suite."
    classpath = project.extensions.getByType(JavaPluginExtension::class.java).sourceSets.test.get().runtimeClasspath
    mainClass.set("com.bpak.vpn.core.VerifyMainKt")
}

tasks.named("test") {
    dependsOn(verification)
}
