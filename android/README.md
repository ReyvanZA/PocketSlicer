# PocketSlicer Android app

Kotlin and Jetpack Compose. Open an STL, OBJ, STEP or 3MF, slice it with a profile, save or share the G-code.
The built-in profile is Rey's Ender 3 Pro desktop project (`tests/corpus/orca/ender3pro_profile.3mf`);
more are imported from OrcaSlicer desktop files (Phase 4). Quick settings (from Phase 7) change the
layer height, the number of walls and the supports on top of the profile.

## How it fits together

| Part | Where | What it does |
| --- | --- | --- |
| Screen | `ui/MainActivity.kt`, `ui/SliceScreen.kt` | File picker, "Open with", share sheet in; save dialog and share sheet out |
| Window layout | `ui/WindowLayout.kt`, `ui/PreviewViewState.kt` | One rule from the window's size: narrow keeps the bottom bar and one column; from 600 dp wide a rail and two panes per destination (the G-code preview beside the result from 700 dp high). The activity is rebuilt when the phone turns, so what was chosen in the 3D view, open sheets and open questions are held above the panes and saved |
| Flow | `ui/SliceController.kt` | Import, slice, cancel, save. No Android types, so JVM-tested |
| Object settings | `ui/ObjectSettings.kt`, `ui/ModelDetails.kt` | The settings a project's objects carry themselves come with every model check (`ModelInspection.objectSettings`). The model card has the switch (`Placement.useObjectSettings`, saved with the session, on for a new model) and a read-only list for the chosen plate; the Slice screen names the objects that keep their own layer height, walls or supports |
| Calibration prints | `model/Calibration.kt`, `ui/CalibrationDialogs.kt` | "Calibration prints" in the ⋮ menu: a form with the test and its range (`CalibrationPrint`, the desktop's first ranges and rules). The print reaches the engine as a one-line `.pscal` file in the model's place (`ModelImporter.calibration`, `ModelType.CALIBRATION`), so jobs, checks, preview and the saved session work as for a model; scale and lay flat are off for it. "Save result…" on the model card turns the value read off the print into setting changes (`CalibrationResult.changes`, old and new shown) and saves them through `ProfilesController.saveOverrides`. The tower models are packed from `engine/resources/calib` into the assets beside the engine's other files |
| Profiles | `profile/ProfileStore.kt`, `ui/ProfilesController.kt`, `ui/ProfilesScreen.kt` | Import from an OrcaSlicer project 3MF or G-code, choose, rename, duplicate, delete |
| Engine client | `service/EngineClient.kt` | Binds to the engine process, starts jobs and profile imports, turns its death into an error |
| Engine process | `service/SliceService.kt` | Foreground service in the `:engine` process, with a progress notification and Cancel |
| Jobs | `service/SliceJobRunner.kt` | Loads the job's profile (kept while unchanged), then model, setting changes, validation, slice; polls progress; cancel; profile imports |
| Plates and placement | `ui/ModelDetails.kt`, `SliceJobRunner.inspect` | After an import the engine describes the model (`MSG_INSPECT_MODEL`): plates with the project's pictures, the chosen plate's objects with size and fit, notices for what v1 drops, "Centre on bed", "Use this project's settings". Model tools: lay flat, scale % with Inches → mm, cm → mm, × 0.1 and Scale to fit (the engine's `fitScale`). The job carries a `Placement` (plate, lay flat, scale, centre) |
| Quick settings | `ui/QuickSettings.kt`, `ui/SettingsCard.kt` | Layer height, walls, supports. Only values that differ from the profile go to the engine, as OrcaSlicer settings (`SliceJob.overrides`) |
| JNI | `engine/NativeEngine.kt` and `engine/jni/` | Strings in, JSON out; logic in `engine/jni/bridge.cpp` |

A profile import copies the picked file to `cache/profile-import/`; the engine reads it, lists the
settings it does not know (skipped) and OrcaSlicer's validation problems, and writes the settings as
an OrcaSlicer `.ini` to `files/profiles/<id>.ini`, which `profiles.json` describes. A slice job names
that `.ini` (or nothing, for the built-in profile).

Only file paths cross between the two processes, never meshes: the model is copied into the app's
cache (`cache/import/`), the engine writes G-code to `cache/gcode/`, and both processes share the
cache folder. A native crash ends only the engine process; the app shows "The slicing engine stopped
unexpectedly" and the next slice starts a new engine process.

## Building

The native library is built by `engine/CMakeLists.txt`, not by Gradle, because the engine takes
over an hour to compile and CI already builds it. Build the Android engine as in
`engine/README.md`, then:

```sh
ndk=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin
cmake --build build/android-engine --target pocketslicer_jni
mkdir -p build/android-app-jni/arm64-v8a
$ndk/llvm-strip --strip-unneeded -o build/android-app-jni/arm64-v8a/libpocketslicer_jni.so \
    build/android-engine/libpocketslicer_jni.so
cd android
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest   # needs Android SDK platform 37.2
```

Gradle also needs the pinned OrcaSlicer source (`engine/fetch_orca.sh`): it packs the engine's data
files (`resources/info`, `resources/flush`) and the built-in profile into the APK's assets. Pass
`-Ppocketslicer.jniLibsDir=<dir>` to take the library from elsewhere (CI does this with its
artifact).

### Signing

Debug APKs (and the on-phone test APK) are signed with the committed `app/debug.keystore`, so every
build, from CI or a computer, installs over the copy on the phone. A release APK is never signed
with that public key: `assembleRelease` fails unless you pass a private key. Keep the keystore out
of the repository and pass:

```sh
./gradlew :app:assembleRelease \
    -Ppocketslicer.releaseStoreFile=/path/to/release.jks \
    -Ppocketslicer.releaseStorePassword=... \
    -Ppocketslicer.releaseKeyAlias=... \
    -Ppocketslicer.releaseKeyPassword=...
```

Android refuses an update signed with a different key, so a phone that has a debug-signed build
needs the app uninstalled first before the release APK goes on (imported profiles are lost; export
them as G-code from the desktop again).

Debug and release APKs use different keys, so one cannot be installed over the other.

### Publishing a release

Set `versionName` (for example `1.0.1`) and raise `versionCode` in `app/build.gradle.kts`,
merge, then push a matching tag from `main`:

```sh
git tag v1.0.1 && git push origin v1.0.1
```

CI builds everything and, once every job passes, its `release` job publishes the release APK as a
GitHub release (a pre-release when the version has a `-suffix`) named `PocketSlicer-<version>.apk`, with a `.sha256` file and
`docs/release-notes.md` as the notes. Only tag builds get the private release
key, which CI takes from four repository secrets: `RELEASE_KEYSTORE_BASE64` (the `.jks` file,
base64-encoded), `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`. The
release job refuses an APK signed with the committed debug key, because that key is public, and
any key other than the release key (its fingerprint is in `ci.yml`), because installed copies could
not update to it. `tools/release_info.py` stops the release if the tag does not
match `versionName`. A version without a suffix (1.0.0 on) needs `--allow-final`, which CI passes since
the owner called the app ready on 2026-12-24.

### About, licence and crash reports

The About screen (from the main screen) shows the version and the commit it was built from, the
"Powered by the OrcaSlicer engine" credit, the AGPL-3.0 licence and `docs/THIRD_PARTY_NOTICES.md`
(both packed from the repository root), and a link to the source. Crash reports are off by default;
when the user turns them on, crashes of either process and the process ends Android records
(native engine crashes, out of memory) are kept as text files on the phone, at most ten, and leave
it only through the user's own Share.

### Log viewer

The document icon at the top right of the main screen opens the log viewer: the app's own log lines
(both processes, read from Android's log buffer, no permission needed) and any kept crash reports.
Share (as a text file) and Save (a file dialog) are the user's own actions; nothing is uploaded.
Everything shown or exported goes through `log/Redactor`, which hides the saved printer address and
API key plus anything shaped like an API key, token, password, IP address, `.local` name or URL host.
The About screen's crash-report Share goes through it too.

## Texts and languages

Every text on the screen is in `app/src/main/res/values/strings.xml` and in each `values-<language>`
folder (de, es, fr, nl, zh-rCN). Screens use `stringResource`, other code uses `Texts.of` and
`Texts.plural`. A new text goes into every language; `TranslationsTest`, lint and
`tests/tools/test_app_source_rules.py` check that, and that the placeholders are the same.
A new language also needs its name in `localeFilters` (`app/build.gradle.kts`) and in
`tools/setting_texts.py`, and its table of the engine's texts:

```sh
python3 tools/setting_texts.py --pslice build/engine/pslice            # compare, as CI does
python3 tools/setting_texts.py --pslice build/engine/pslice --write    # make the tables again
```

The tables hold OrcaSlicer's own translations. `tools/setting_texts_extra.json` has PocketSlicer's,
for the few texts that OrcaSlicer has not translated.

## Privacy checks

The repository is public, so CI runs `tools/privacy_scan.py` on the whole git history, on every APK it
builds and again on the APK before it is published. It blocks private keys, tokens, key/password
assignments, keystore files, e-mail addresses, home-directory paths, home-network addresses and `.local`
names. To also block your own machine names, add a repository secret `PRIVACY_TERMS` (comma-separated
words). Run it locally with `python3 tools/privacy_scan.py --history --tree` or `--zip app.apk`.
A harmless example value goes in `ALLOWED` in the script, with the reason.

## Tests

```sh
cd android
./gradlew :app:testDebugUnitTest :app:lintDebug              # JVM unit tests and lint, no phone
python3 tools/app_gate.py --apk app-debug.apk --test-apk app-debug-androidTest.apk   # on the S24
```

The JVM unit tests include `FuzzTest`, which feeds random and damaged input to the G-code and plate
preview readers, the printer address and the Moonraker and OctoPrint reply parsers, the engine's JSON, model detection and
file naming, and 3MF thumbnails. Bad input must be refused the documented way. The seed is fixed; to
look further: `FUZZ_SEED=5 FUZZ_ITERATIONS=20000 ./gradlew :app:testDebugUnitTest --tests '*FuzzTest*'`.

`OctoPrintLiveTest` runs the app's OctoPrint client against a real OctoPrint with its virtual
printer: connection test, upload, print, pause, resume, cancel and a print that runs to its end. It
is skipped unless a server is named, which `tools/octoprint_test_server.py` does (from the
repository root; CI runs it for OctoPrint 1.11.8 and 2.0.3):

```
python3 -m venv /tmp/octoprint && /tmp/octoprint/bin/pip install octoprint
python3 tools/octoprint_test_server.py --python /tmp/octoprint/bin/python -- \
    ./android/gradlew -p android :app:testDebugUnitTest --tests '*OctoPrintLiveTest'
```

`tools/app_gate.py` (from the repository root) installs both APKs over adb and runs the on-phone
tests: 20 import, slice and save cycles with the engine process's memory checked for growth and
LeakCanary checking the app for leaks, an engine crash in the middle of a slice, and "Open with"
and share-sheet input, and the quick settings reaching the G-code. `TabletLayoutTest` lays the front
screen out in windows the size of a tablet and of a phone on its side, and `RotationTest` turns the phone
during a slice, with a sheet open and with the 3D view turned. `ObjectSettingsTest` slices a project with
and without its objects' own settings and works the switch on the model card. `OctoPrintTest` sets the
printer up as OctoPrint against a fake one on the phone (the connection test finds the type), then
prints, pauses, resumes and cancels. `CalibrationPrintsTest` has the engine make all five calibration
prints from the models in the app, and makes a retraction tower from the menu, slices it and saves its
result into a copy of the material. `LanguagesTest` checks that Android picks each language's texts.
The gate sets the app to English for its run, because the tests look for English texts. CI builds the APKs on every pull request (artifact `pocketslicer-apks`).

The debug build carries LeakCanary, which also shows its own launcher icon on the phone.
