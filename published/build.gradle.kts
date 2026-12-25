import java.util.Properties

// A release app that gets tiny-webrtc-compat as any other app does, from a repository. A build of its own, as the project's modules would take its place.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "org.morethansolitaire.tinywebrtc.published"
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
            // so that it can be tried on a device
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    lint { checkReleaseBuilds = false }
}

// the version that was published last
val libraryVersion: String = Properties().apply {
    file("../tiny-webrtc/gradle.properties").reader().use(::load)
}.getProperty("VERSION_NAME")

dependencies {
    implementation("org.morethansolitaire:tiny-webrtc-compat:$libraryVersion")
    // -Pbeside=<version>: an app that also uses the library itself, in a version of its own
    providers.gradleProperty("beside").orNull?.let { implementation("org.morethansolitaire:tiny-webrtc:$it") }
}
