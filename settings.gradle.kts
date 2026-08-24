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
        maven { url = uri("https://maven.scijava.org/content/groups/public") } // Add this line
        maven { url = uri("https://jitpack.io") } // (If using JitPack as well)

    }
}

rootProject.name = "G1App"
include(":app")


