pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "tiny-webrtc-root"
include(":tiny-webrtc")
include(":tiny-webrtc-compose")
include(":tiny-webrtc-compat")
include(":loopback")
include(":size")
