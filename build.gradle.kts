// Pinned build plugins. Keep in sync with docs/DEPENDENCIES.md and gradle/DEPENDENCY_PINS.md.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.1.21" apply false
}

tasks.register("printToolchain") {
    doLast {
        println("Gradle ${gradle.gradleVersion} / JVM ${JavaVersion.current()}")
    }
}
