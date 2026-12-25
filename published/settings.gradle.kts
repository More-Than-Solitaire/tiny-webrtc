pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        // only what `publishToMavenLocal` wrote, never a released version from Maven Central
        exclusiveContent {
            forRepository { mavenLocal() }
            filter { includeGroup("org.morethansolitaire") }
        }
        google()
        mavenCentral()
    }
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
}

rootProject.name = "published"
