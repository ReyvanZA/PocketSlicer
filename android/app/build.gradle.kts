plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val repoRoot = rootProject.layout.projectDirectory.dir("..")
val jniLibsDir = providers.gradleProperty("pocketslicer.jniLibsDir")
    .map { file(it) }
    .orElse(repoRoot.dir("build/android-app-jni").asFile)
val orcaResources = repoRoot.dir("engine/third_party/OrcaSlicer/resources")
val builtInProfile = repoRoot.file("tests/corpus/orca/ender3pro_profile.3mf")
val engineAssetsDir = layout.buildDirectory.dir("generated/engineAssets")

val sourceRevision: String = providers.environmentVariable("GITHUB_SHA").orNull
    ?: runCatching {
        providers.exec {
            commandLine("git", "rev-parse", "HEAD")
            workingDir = repoRoot.asFile
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim()
    }.getOrDefault("")
val engineVersion: String = Regex("""ORCA_TAG=v(\S+)""")
    .find(repoRoot.file("engine/fetch_orca.sh").asFile.readText())?.groupValues?.get(1) ?: "unknown"

val releaseStore = providers.gradleProperty("pocketslicer.releaseStoreFile").orNull

android {
    namespace = "io.github.reyvanza.pocketslicer"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.reyvanza.pocketslicer"
        minSdk = 29
        targetSdk = 36
        versionCode = 8
        versionName = "0.9.0-beta.6"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
        buildConfigField("String", "SOURCE_REVISION", "\"$sourceRevision\"")
        buildConfigField("String", "ENGINE_VERSION", "\"$engineVersion\"")
        buildConfigField("String", "SOURCE_URL", "\"https://github.com/ReyvanZA/PocketSlicer\"")
    }

    signingConfigs {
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
        getByName("androidTest") {
            assets.directories += repoRoot.dir("tests/corpus/generated").asFile.path
            assets.directories += repoRoot.dir("tests/corpus/orca").asFile.path
        }
    }
    packaging {
        jniLibs.keepDebugSymbols += "**/libpocketslicer_jni.so"
        jniLibs.useLegacyPackaging = false
    }
    androidResources {
        // Android 13 and newer list the app's languages under Settings, Apps, Language.
        generateLocaleConfig = true
        // Only the app's own languages, so that a library's dialog never speaks another one.
        localeFilters += listOf("en", "de", "es", "fr", "nl", "zh-rCN")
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

abstract class EngineAssetsTask : Sync() {
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
}

val prepareEngineAssets by tasks.registering(EngineAssetsTask::class) {
    from(orcaResources.dir("info")) { into("engine/resources/info") }
    from(orcaResources.dir("flush")) { into("engine/resources/flush") }
    // The models of the calibration prints, which are in this repository (engine/resources/calib/SOURCES.tsv says where from).
    from(repoRoot.dir("engine/resources/calib")) {
        into("engine/resources/calib")
        exclude("SOURCES.tsv")
    }
    from(builtInProfile) { into("engine"); rename { "builtin_profile.3mf" } }
    from(repoRoot.file("LICENSE")) { into("legal") }
    from(repoRoot.file("docs/THIRD_PARTY_NOTICES.md")) { into("legal") }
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

// OctoPrintLiveTest talks to the server that these name (tools/octoprint_test_server.py sets them).
// As inputs they make the tests run again for another server instead of reusing an older result.
tasks.withType<Test>().configureEach {
    inputs.property("octoPrintUrl", providers.environmentVariable("OCTOPRINT_URL").orElse(""))
    inputs.property("octoPrintKey", providers.environmentVariable("OCTOPRINT_KEY").orElse(""))
    // The tests read the app's sentences from strings.xml (StringsXml in src/test).
    inputs.files(fileTree("src/main/res") { include("values*/strings.xml") }).withPropertyName("texts").withPathSensitivity(PathSensitivity.RELATIVE)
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

    debugImplementation(libs.leakcanary.android)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.json)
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

tasks.matching { it.name == "packageRelease" || it.name == "bundleRelease" }.configureEach {
    val hasReleaseKey = releaseStore != null
    doFirst {
        check(hasReleaseKey) {
            "A release build needs the release key: set pocketslicer.releaseStoreFile, releaseStorePassword, " +
                "releaseKeyAlias and releaseKeyPassword (android/README.md). Debug builds use the debug key."
        }
    }
}
