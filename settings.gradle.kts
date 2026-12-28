pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
    // Versions are declared once here; modules apply plugins without a version.
    // Declaring a version does not download anything until a module actually applies the plugin.
    plugins {
        kotlin("jvm") version "2.0.21"
        id("com.android.application") version "8.7.3"
        id("org.jetbrains.kotlin.android") version "2.0.21"
        id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "ScoringApp"
include(":core", ":vision")
// The Android module needs the Android SDK. Android Studio writes local.properties,
// and CI sets ANDROID_HOME. Without either, only the pure-Kotlin :core module is built.
if (System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null || file("local.properties").exists()) {
    include(":app")
}
