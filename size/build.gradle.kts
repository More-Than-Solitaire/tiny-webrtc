import com.android.build.api.artifact.SingleArtifact

// An app that uses as much of the library as it says, to measure what that adds to a release app. Not published.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "org.morethansolitaire.tinywebrtc.size"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = 28
        targetSdk = libs.versions.compileSdk.get().toInt()
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    flavorDimensions += "uses"
    productFlavors {
        // nothing of the library
        create("without")
        // data channels only
        create("data")
        // audio and video, as most calls use them
        create("everything")
        // the same, and what few calls need, each of which an app without it has no code for
        create("chosen")
        // the same, encrypted
        create("encrypted")
        // the engine, with the microphone and the other side's video
        create("engine")
        // data channels, with the API of Google's library
        create("compat")
        // the same with a camera and a view, but nothing that wants pixels
        create("filmed")
        // the same, encrypted with a FrameCryptor
        create("sealed")
    }
    lint {
        // the library's own lint looks at what matters
        checkReleaseBuilds = false
    }
}

dependencies {
    // what an app has anyway, so it doesn't count as the library's
    implementation(libs.coroutines.android)
    "dataImplementation"(project(":tiny-webrtc"))
    "everythingImplementation"(project(":tiny-webrtc"))
    "chosenImplementation"(project(":tiny-webrtc"))
    "compatImplementation"(project(":tiny-webrtc-compat"))
    "filmedImplementation"(project(":tiny-webrtc-compat"))
    "sealedImplementation"(project(":tiny-webrtc-compat"))
    "encryptedImplementation"(project(":tiny-webrtc"))
    "engineImplementation"(project(":tiny-webrtc"))
}

// writes today's sizes to sizes.properties
val updateSize by tasks.registering(SizeTask::class) { update = true }

// fails if the library got larger than sizes.properties says, or an app without audio and video gets their code
val checkSize by tasks.registering(SizeTask::class) {
    update = false
    mustRunAfter(updateSize)
}

tasks.withType<SizeTask>().configureEach {
    scripts = rootDir.resolve("tiny-webrtc/src/commonMain/page")
    sizes = file("sizes.properties")
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val apk = variant.artifacts.get(SingleArtifact.APK)
        tasks.withType<SizeTask>().configureEach {
            when (variant.flavorName) {
                "without" -> without = apk
                "data" -> data = apk
                "everything" -> everything = apk
                "chosen" -> chosen = apk
                "compat" -> compat = apk
                "filmed" -> filmed = apk
                "sealed" -> sealed = apk
                "encrypted" -> encrypted = apk
                "engine" -> engine = apk
            }
        }
    }
}
