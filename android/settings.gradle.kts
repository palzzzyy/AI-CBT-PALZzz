pluginManagement {
    repositories {
        google()
        // cermin Maven Central milik Google (jarang kena batas 429)
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // cermin Maven Central milik Google (jarang kena batas 429)
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        maven("https://jitpack.io")
    }
}
rootProject.name = "WABotAI"
include(":app")
