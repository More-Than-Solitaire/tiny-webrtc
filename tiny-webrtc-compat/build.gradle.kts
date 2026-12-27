import com.android.build.api.artifact.SingleArtifact
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import java.util.Properties

// The API of Google's WebRTC library for Android on this library's page. In Java, as only that gives every class and method Google's signature.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.maven.publish)
}

android {
    namespace = "org.morethansolitaire.tinywebrtc.compat"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        testInstrumentationRunner = "org.morethansolitaire.tinywebrtc.devices.GuardedRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    // the tests' devices, which those of compare/ have too
    sourceSets.getByName("androidTest").java.srcDir("src/madeUp/java")
    // what keeps them from a real device's camera and microphone
    sourceSets.getByName("androidTest").kotlin.directories.add("../device-tests/src")
}

// fails if a class or a method of Google's is missing that api/missing.txt doesn't have, or the other way round
val checkSignatures by tasks.registering(SignaturesTask::class)

// writes api/google.txt from Google's library: -Pgoogle=<a JAR with its classes>; or api/stream.txt with -Plist=stream too
val updateGoogleSignatures by tasks.registering(SignaturesTask::class) {
    update = providers.gradleProperty("list").orElse("google")
    library = layout.file(providers.gradleProperty("google").map(::File))
}

tasks.withType<SignaturesTask>().configureEach {
    lists.from("api/google.txt", "api/stream.txt")
    missing = file("api/missing.txt")
    classpath.from(androidComponents.sdkComponents.bootClasspath)
}

kotlin {
    // There's no Kotlin here, but the plugin adds its standard library, which an app on Kotlin 2.2 has to be able to read too, as in the library
    coreLibrariesVersion = "2.2.21"
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_2)
        apiVersion.set(KotlinVersion.KOTLIN_2_2)
        freeCompilerArgs.add("-Xsuppress-version-warnings")
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        checkSignatures.configure { library = variant.artifacts.get(SingleArtifact.AAR) }
        tasks.withType<SignaturesTask>().configureEach { classpath.from(variant.compileClasspath) }
    }
}

// the test app for a real device, which can't get its camera and microphone
if (providers.gradleProperty("forPhone").isPresent) {
    androidComponents.onVariants { variant ->
        variant.androidTest?.let { test ->
            val forPhone = tasks.register<ForPhoneTask>("${test.name}ForPhone")
            test.artifacts
                .use(forPhone)
                .wiredWithFiles(ForPhoneTask::manifest, ForPhoneTask::without)
                .toTransform(SingleArtifact.MERGED_MANIFEST)
        }
    }
}

// the library's version, as they're released together
val libraryVersion: String = Properties().apply {
    rootProject.file("tiny-webrtc/gradle.properties").reader().use(::load)
}.getProperty("VERSION_NAME")

dependencies {
    // it uses what's internal there, which can change with every version
    implementation(project(":tiny-webrtc"))
    constraints {
        // so an app that also uses the library itself gets a clear error for another version, and no crash
        implementation("org.morethansolitaire:tiny-webrtc") { version { strictly(libraryVersion) } }
    }
    // for the compiler and the IDE only; nothing needs them in an app
    compileOnly(libs.androidx.annotation)

    androidTestImplementation(libs.androidx.annotation)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)
}

mavenPublishing {
    coordinates(version = libraryVersion)
    pom {
        licenses {
            // that of the files taken over from Google, besides the one in gradle.properties
            license {
                name = "BSD-3-Clause"
                url = "https://webrtc.googlesource.com/src/+/refs/heads/main/LICENSE"
                distribution = "repo"
            }
        }
    }
    // uploads only: a release can't be changed or removed, so someone presses Publish on central.sonatype.com
    publishToMavenCentral(automaticRelease = false)
    // so publishToMavenLocal works without a key; Maven Central refuses unsigned files anyway
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
}
