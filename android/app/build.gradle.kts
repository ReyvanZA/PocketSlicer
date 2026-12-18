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

android {
    namespace = "io.github.reyvanza.pocketslicer"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.reyvanza.pocketslicer"
        minSdk = 29 // the engine is built for API 29 (engine/android/toolchain.cmake)
        targetSdk = 36
        versionCode = 1
        versionName = "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" } // the only ABI the engine is built for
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
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Sideloaded on the owner's phone only (docs/PLAN.md): the debug key
            // is enough until Phase 8 adds a release key.
            signingConfig = signingConfigs.getByName("debug")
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
// the APK's assets under engine/.
abstract class EngineAssetsTask : Sync() {
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
}

val prepareEngineAssets by tasks.registering(EngineAssetsTask::class) {
    from(orcaResources.dir("info")) { into("engine/resources/info") }
    from(orcaResources.dir("flush")) { into("engine/resources/flush") }
    from(builtInProfile) { into("engine"); rename { "builtin_profile.3mf" } }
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
