plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Inputs built outside Gradle (android/README.md):
//   - libpocketslicer_jni.so, the engine, from engine/CMakeLists.txt with the
//     Android toolchain, stripped into <pocketslicer.jniLibsDir>/arm64-v8a/;
//   - the engine's data files from the pinned OrcaSlicer source (engine/fetch_orca.sh);
//   - the built-in profile, Rey's Ender 3 Pro desktop project from the test corpus.
val repoRoot = rootProject.layout.projectDirectory.dir("..")
val jniLibsDir = providers.gradleProperty("pocketslicer.jniLibsDir")
    .map { file(it) }
    .orElse(repoRoot.dir("build/android-app-jni").asFile)
val orcaResources = repoRoot.dir("engine/third_party/OrcaSlicer/resources")
val builtInProfile = repoRoot.file("test-corpus/orca/ender3pro_profile.3mf")
val engineAssetsDir = layout.buildDirectory.dir("generated/engineAssets")

// The commit the APK is built from, for the About screen's source link (AGPL-3.0:
// the exact source of the installed build). CI sets GITHUB_SHA; local builds ask git.
val sourceRevision: String = providers.environmentVariable("GITHUB_SHA").orNull
    ?: runCatching {
        providers.exec {
            commandLine("git", "rev-parse", "HEAD")
            workingDir = repoRoot.asFile
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim()
    }.getOrDefault("")
// The pinned engine release (engine/fetch_orca.sh), shown with the credit.
val engineVersion: String = Regex("""ORCA_TAG=v(\S+)""")
    .find(repoRoot.file("engine/fetch_orca.sh").asFile.readText())?.groupValues?.get(1) ?: "unknown"

// A private release key, when one is given (android/README.md); otherwise
// release builds keep the committed debug key so they install over Rey's copy.
val releaseStore = providers.gradleProperty("pocketslicer.releaseStoreFile").orNull

android {
    namespace = "io.github.reyvanza.pocketslicer"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.reyvanza.pocketslicer"
        minSdk = 29 // the engine is built for API 29 (engine/android/toolchain.cmake)
        targetSdk = 36
        versionCode = 5
        versionName = "0.9.0-beta.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" } // the only ABI the engine is built for
        buildConfigField("String", "SOURCE_REVISION", "\"$sourceRevision\"")
        buildConfigField("String", "ENGINE_VERSION", "\"$engineVersion\"")
        buildConfigField("String", "SOURCE_URL", "\"https://github.com/ReyvanZA/PocketSlicer\"")
    }

    signingConfigs {
        // A fixed debug key in the repository, so every build (CI or local)
        // installs over the last one on the phone. Android refuses an update
        // signed with another key, and each CI machine would make its own.
        // It is a debug key with the standard public passwords, not a secret.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = providers.gradleProperty("pocketslicer.releaseStorePassword").get()
                keyAlias = providers.gradleProperty("pocketslicer.releaseKeyAlias").get()
                keyPassword = providers.gradleProperty("pocketslicer.releaseKeyPassword").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // The release APK is signed with the private release key only. Without
            // the key properties it is not signed, and packageRelease below fails:
            // the public debug key must never sign a release.
            signingConfig = releaseStore?.let { signingConfigs.getByName("release") }
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets {
        getByName("main") {
            jniLibs.directories += jniLibsDir.get().path
        }
        // The generated test models and the OrcaSlicer files, used by the on-phone tests.
        getByName("androidTest") {
            assets.directories += repoRoot.dir("test-corpus/generated").asFile.path
            assets.directories += repoRoot.dir("test-corpus/orca").asFile.path
        }
    }
    packaging {
        // Stripped before it gets here; AGP would otherwise need the NDK to strip it.
        jniLibs.keepDebugSymbols += "**/libpocketslicer_jni.so"
        // Uncompressed and page-aligned, so the phone maps it in place.
        jniLibs.useLegacyPackaging = false
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    lint {
        abortOnError = true
        lintConfig = file("lint.xml")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Copies the engine's data files (info/, flush/) and the built-in profile into
// the APK's assets under engine/, and the licence texts under legal/.
abstract class EngineAssetsTask : Sync() {
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
}

val prepareEngineAssets by tasks.registering(EngineAssetsTask::class) {
    from(orcaResources.dir("info")) { into("engine/resources/info") }
    from(orcaResources.dir("flush")) { into("engine/resources/flush") }
    from(builtInProfile) { into("engine"); rename { "builtin_profile.3mf" } }
    // The licence texts the About screen shows.
    from(repoRoot.file("LICENSE")) { into("legal") }
    from(repoRoot.file("THIRD_PARTY_NOTICES.md")) { into("legal") }
    outputDir.set(engineAssetsDir)
    into(outputDir)
    val resourcesDir = orcaResources.asFile
    doFirst {
        check(resourcesDir.resolve("info").isDirectory) {
            "OrcaSlicer resources not found at $resourcesDir. Run engine/fetch_orca.sh first."
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(prepareEngineAssets, EngineAssetsTask::outputDir)
    }
}

val verifyNativeEngine by tasks.registering {
    val lib = jniLibsDir.map { it.resolve("arm64-v8a/libpocketslicer_jni.so") }
    inputs.property("lib", lib.map { it.path })
    doLast {
        check(lib.get().isFile) {
            "Native engine not found at ${lib.get()}. Build the pocketslicer_jni target and strip it " +
                "there (android/README.md), or pass -Ppocketslicer.jniLibsDir=<dir>."
        }
    }
}

tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("JniLibFolders") && !name.contains("AndroidTest")) {
        dependsOn(verifyNativeEngine)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.kotlinx.coroutines.android)

    // Leak checks in debug builds (docs/PLAN.md quality gates).
    debugImplementation(libs.leakcanary.android)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.json) // Android's org.json is a stub on the JVM
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.leakcanary.android.instrumentation)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}

// A release APK needs the private release key (android/README.md, "Publishing a beta").
// Failing here, instead of falling back to the committed debug key, keeps anyone
// from building an APK that installs over a real release.
val hasReleaseKey = releaseStore != null
tasks.matching { it.name == "packageRelease" || it.name == "bundleRelease" }.configureEach {
    doFirst {
        check(hasReleaseKey) {
            "A release build needs the release key: set pocketslicer.releaseStoreFile, releaseStorePassword, " +
                "releaseKeyAlias and releaseKeyPassword (android/README.md). Debug builds use the debug key."
        }
    }
}
