import com.android.build.api.artifact.SingleArtifact
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.BaseKotlinCompile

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
            instrumentationRunner = "org.morethansolitaire.tinywebrtc.devices.GuardedRunner"
        }
    }

    // ios-test links this into its app
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            // not Loopback, which Swift would confuse with the class
            baseName = "LoopbackKit"
            isStatic = true
        }
        // see below; on iOS it takes the path of what the library is compiled to
        val library = rootDir.resolve("tiny-webrtc/build/classes/kotlin/${target.name}/main/klib/tiny-webrtc")
        target.compilations.getByName("main").compileTaskProvider.configure {
            compilerOptions.freeCompilerArgs.add("-friend-modules=$library")
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":tiny-webrtc"))
            implementation(project(":tiny-webrtc-compose"))
            implementation(libs.compose.foundation)
        }
        getByName("androidDeviceTest") {
            // what keeps the tests of all modules from a real device's camera and microphone
            kotlin.srcDir("../device-tests/src")
            dependencies {
                implementation(libs.androidx.activity.compose)
                implementation(libs.androidx.test.runner)
                implementation(libs.junit)
            }
        }
    }
}

// the test app for a real device, which can't get its camera and microphone
if (providers.gradleProperty("forPhone").isPresent) {
    androidComponents.onVariants { variant ->
        variant.deviceTests.values.forEach { test ->
            val forPhone = tasks.register<ForPhoneTask>("${test.name}ForPhone")
            test.artifacts
                .use(forPhone)
                .wiredWithFiles(ForPhoneTask::manifest, ForPhoneTask::without)
                .toTransform(SingleArtifact.MERGED_MANIFEST)
        }
    }
}

// PageTests looks at the library's own page, which no app gets, so these tests see what's internal in it
tasks.withType<BaseKotlinCompile>().configureEach {
    friendPaths.from(libraries.filter { "tiny-webrtc/build" in it.invariantSeparatorsPath })
}
