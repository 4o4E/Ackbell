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
        maven(url = "https://jitpack.io")
    }
}

rootProject.name = "Ackbell"
include(":app")
include(":reminder-core", ":reminder-client", ":reminder-ui", ":reminder-server", ":reminder-desktop")
include(":ui-gallery")
