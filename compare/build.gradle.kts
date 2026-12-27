import com.android.build.api.artifact.SingleArtifact

// An app with either tiny-webrtc-compat or Google's own library, which have the same classes, to run the same tests with both and to connect one to
// the other. Not published: Google's library is in no artifact of this repository.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "org.webrtc.compare"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.compileSdk.get().toInt()
        testInstrumentationRunner = "org.morethansolitaire.tinywebrtc.devices.GuardedRunner"
        ndk {
            // those of phones and of the emulators in CI
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }
    flavorDimensions += "library"
    productFlavors {
        create("compat") { applicationIdSuffix = ".compat" }
        create("google") { applicationIdSuffix = ".google" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    lint {
        checkReleaseBuilds = false
    }
    // the tests' devices, which tiny-webrtc-compat's own tests have too
    sourceSets.getByName("androidTestCompat").java.srcDir("../tiny-webrtc-compat/src/madeUp/java")
    // what keeps them from a real device's camera and microphone
    sourceSets.getByName("androidTest").kotlin.directories.add("../device-tests/src")
}

// Google's tests as they are in tiny-webrtc-compat, which runs them itself
val googleTests by tasks.registering(GoogleTestsTask::class) {
    tests = file("../tiny-webrtc-compat/src/androidTest/java")
    output = layout.buildDirectory.dir("generated/googleTests")
}

androidComponents {
    onVariants(selector().withFlavor("library" to "google")) { variant ->
        variant.androidTest?.sources?.java?.addGeneratedSourceDirectory(googleTests, GoogleTestsTask::output)
    }
}

// the apps for a real device, which can't get its camera and microphone
if (providers.gradleProperty("forPhone").isPresent) {
    androidComponents.onVariants { variant ->
        listOfNotNull(variant, variant.androidTest).forEach { app ->
            val forPhone = tasks.register<ForPhoneTask>("${app.name}ForPhone")
            app.artifacts
                .use(forPhone)
                .wiredWithFiles(ForPhoneTask::manifest, ForPhoneTask::without)
                .toTransform(SingleArtifact.MERGED_MANIFEST)
        }
    }
}

dependencies {
    "compatImplementation"(project(":tiny-webrtc-compat"))
    // for the page of tiny-webrtc-compat, which has what's internal there
    "androidTestCompatImplementation"(project(":tiny-webrtc"))
    "googleImplementation"(libs.stream.webrtc)
    implementation(libs.androidx.annotation)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)
}
