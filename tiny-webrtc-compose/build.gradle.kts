import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.android.lint)
    alias(libs.plugins.maven.publish)
}

kotlin {
    // so apps on Kotlin 2.2, which the Android Gradle plugin comes with, can read the library
    coreLibrariesVersion = "2.2.21"
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_2)
        apiVersion.set(KotlinVersion.KOTLIN_2_2)
        freeCompilerArgs.add("-Xsuppress-version-warnings")
    }

    explicitApi()

    // checkKotlinAbi fails when the public API differs from api/, which updateKotlinAbi writes
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {}

    android {
        namespace = "org.morethansolitaire.tinywebrtc.compose"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    // no tvOS or watchOS, which have no web view
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":tiny-webrtc"))
            api(libs.compose.ui)
        }
    }
}

// the library's version, as they're released together
val version = Properties().apply { rootProject.file("tiny-webrtc/gradle.properties").reader().use(::load) }.getProperty("VERSION_NAME")

mavenPublishing {
    coordinates(version = version)
    // uploads only: a release can't be changed or removed, so someone presses Publish on central.sonatype.com
    publishToMavenCentral(automaticRelease = false)
    // so publishToMavenLocal works without a key; Maven Central refuses unsigned files anyway
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
}
