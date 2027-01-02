import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.android.lint)
    alias(libs.plugins.maven.publish)
}

// The page's scripts, as Kotlin constants. Their comments and indentation would be a third of them in every app, so those stay out.
val pageScripts by tasks.registering(PageScriptsTask::class) {
    scripts.from(fileTree("src/commonMain/page") { include("*.js") })
    packageName = "org.morethansolitaire.tinywebrtc"
    owners =
        listOf(
            "channels.js",
            "peer.js",
            "senders.js",
            "limits.js",
            "media.js",
            "audio.js",
            "outputs.js",
            "sound.js",
            "cryptor.js",
            "cryptors.js",
            "rule.js",
            "encryption.js",
            "codecs.js",
            "support.js",
            "clocks.js",
            "tones.js",
            "servers.js",
            "layers.js",
        ).associateWith { "PeerPage" } +
        listOf("video.js", "pictures.js").associateWith { "VideoScript" } +
        mapOf("shares.js" to "SoundTurns")
    output.set(layout.buildDirectory.dir("generated/pageScripts"))
}

kotlin {
    // so apps on Kotlin 2.2, which the Android Gradle plugin comes with, can read the library
    coreLibrariesVersion = "2.2.21"
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_2)
        apiVersion.set(KotlinVersion.KOTLIN_2_2)
        // the engine's lock is such a class, which Kotlin still calls a beta
        freeCompilerArgs.addAll("-Xsuppress-version-warnings", "-Xexpect-actual-classes")
        optIn.add("org.morethansolitaire.tinywebrtc.engine.EngineApi")
    }

    explicitApi()

    // checkKotlinAbi fails when the public API differs from api/, which updateKotlinAbi writes
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {}

    android {
        namespace = "org.morethansolitaire.tinywebrtc"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
        // the log is Android's, which these tests don't have
        withHostTest { isReturnDefaultValues = true }
        optimization {
            consumerKeepRules.apply {
                publish = true
                file("consumer-rules.pro")
            }
        }
    }

    // no tvOS or watchOS, which have no web view
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain {
            kotlin.srcDir(pageScripts)
            dependencies {
                api(libs.coroutines.core)
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
        }
    }
}

mavenPublishing {
    // uploads only: a release can't be changed or removed, so someone presses Publish on central.sonatype.com
    publishToMavenCentral(automaticRelease = false)
    // so publishToMavenLocal works without a key; Maven Central refuses unsigned files anyway
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
}
