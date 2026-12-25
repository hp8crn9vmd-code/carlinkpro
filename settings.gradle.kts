// Maven Central answers CI runners with 429 (Too Many Requests) at busy times.
// Google's mirror of Maven Central serves the same files and is tried first.
pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
    }
}
rootProject.name = "CarLinkPro"

// The protocol engine (plain JVM), the Android SDK, an example app and the host-side head unit of the emulator tests.
include(":engine", ":sdk", ":example", ":headunit")
project(":headunit").projectDir = file("tools/emulator")
