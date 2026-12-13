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
        // `adaptive-speech-dsp` is consumed from mavenLocal while iterating locally, and from
        // JitPack once a matching tag has been built.
        mavenLocal()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "G1App"
include(":app")


