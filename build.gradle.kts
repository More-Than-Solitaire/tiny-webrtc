plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.android.lint) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.maven.publish) apply false
    alias(libs.plugins.spotless)
}

// Gradle gives an app all its permissions when it installs it for its tests, also a real device's camera and microphone
subprojects {
    val onlyEmulators = OnlyEmulators(rootDir)
    tasks.matching { it.name.startsWith("connected") && it.name.endsWith("Test") }.configureEach { doFirst(onlyEmulators) }
}

spotless {
    kotlin {
        target("*/src/**/*.kt")
        ktlint()
    }
    kotlinGradle {
        target("*.gradle.kts", "*/*.gradle.kts")
        ktlint()
    }
}
