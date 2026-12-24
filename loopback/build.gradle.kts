import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Two connections in one app that talk to each other, for the tests that need a real web view. Not published.
plugins {
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

kotlin {
    android {
        namespace = "org.morethansolitaire.tinywebrtc.loopback"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
        withDeviceTest {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }

    // ios-test links this into its app
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            // not Loopback, which Swift would confuse with the class
            baseName = "LoopbackKit"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":tiny-webrtc"))
            implementation(project(":tiny-webrtc-compose"))
            implementation(libs.compose.foundation)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.test.runner)
            implementation(libs.junit)
        }
    }
}
