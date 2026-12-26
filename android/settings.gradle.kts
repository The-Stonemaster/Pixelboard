// Google's mirror comes first, because Maven Central often answers GitHub's build machines with "429 Too Many Requests".
// The same address is in app/build.gradle.kts for the downloads of Robolectric.
pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "Pixelboard"
include(":app")
