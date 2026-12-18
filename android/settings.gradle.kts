// PocketSlicer Android app. The native engine (libpocketslicer_jni.so) is built
// by engine/CMakeLists.txt, not by Gradle: see android/README.md.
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
rootProject.name = "PocketSlicer"
include(":app")
