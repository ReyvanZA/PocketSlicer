<div align="center">

<img src="docs/images/icon.svg" width="96" alt="PocketSlicer icon">

# PocketSlicer

**Slice 3D models into G-code on your Android phone, with your own OrcaSlicer settings.**

No computer, no cloud, no account. Open an STL, OBJ, STEP or 3MF, tap Slice, and send the G-code to your printer.

**English** · [Deutsch](docs/readme/README.de.md) · [Français](docs/readme/README.fr.md) · [Español](docs/readme/README.es.md) · [Nederlands](docs/readme/README.nl.md) · [简体中文](docs/readme/README.zh-CN.md)

[![Download](https://img.shields.io/github/v/release/ReyvanZA/PocketSlicer?include_prereleases&label=download&color=1F6F5C)](https://github.com/ReyvanZA/PocketSlicer/releases)
![Android 10+](https://img.shields.io/badge/Android-10%2B-1F6F5C)
[![Licence: AGPL-3.0](https://img.shields.io/badge/licence-AGPL--3.0-1F6F5C)](LICENSE)

<sub>Powered by the OrcaSlicer engine · not made or endorsed by the OrcaSlicer project</sub>

</div>

<p align="center">
  <img src="docs/screenshots/02-model.png" width="30%" alt="A 3MF project opened, with its size, fit check and model tools">
  &nbsp;
  <img src="docs/screenshots/09-3d-view.png" width="30%" alt="The 3D view: the plate on the printer's bed">
  &nbsp;
  <img src="docs/screenshots/05-result.png" width="30%" alt="Slicing finished: print time, filament and cost">
</p>

## Why PocketSlicer

You found a model on your phone, the printer is right there, and the computer is off. PocketSlicer
runs the real OrcaSlicer slicing engine on the phone itself, so the G-code it makes is the G-code
your desktop would make with the same settings.

- **Your settings, not generic ones.** Import a project or G-code you sliced in OrcaSlicer on the
  desktop, and the phone uses exactly those printer, filament and process settings.
- **Works offline.** Slicing happens on the phone and your models and settings never leave it. There
  is no account and no server behind the app. The app only uses the network when you ask it to:
  to download a model from a link you share or paste, or to send G-code to your own printer.
- **Fast.** A 20 mm test cube slices in well under a second on a Galaxy S24; bigger models take seconds.
- **See it before you slice.** A 3D view shows the plate on your printer's bed, after every
  scale, lay flat or centre, so a model that does not fit is obvious.
- **Straight to the printer.** One tap sends the G-code to a Klipper printer (Mainsail) or to
  OctoPrint over your home network, with no SD card to carry.
- **Made for a phone.** Big buttons, a short path from file to G-code, and only the settings you
  change often up front. Everything else is one search away. On a tablet, or with the phone on its
  side, the same screens show two panes side by side.

## What it does

| | |
| --- | --- |
| 📂 **Open models** | STL, 3MF, OBJ (as a one-colour model) and STEP (.step and .stp CAD files, made into a mesh on the phone with OrcaSlicer's CAD kernel; an assembly becomes one object with its parts), from the file picker, from "Open with" in your file manager, shared from another app, or from a link (direct https file links, GitHub and Dropbox; sites that need a login, like Printables, Thingiverse and MakerWorld, do not work, so download there first) |
| 🧩 **3MF projects** | Pick a plate (with the project's own plate pictures), keep the desktop placement or centre it on the bed |
| 🧊 **3D view** | See the plate exactly as it will be sliced: the bed, every part, and anything that does not fit in orange. After slicing, step through the G-code layer by layer. Drag to turn, pinch to zoom |
| 📐 **Model tools** | Lay flat, tap a face in the 3D view to lay it on the bed, move and turn objects, scale, fix models drawn in inches or centimetres, scale to fit the bed, with a fit check after every change |
| ⚙️ **Profiles** | Separate printer, material and process profiles, like OrcaSlicer. Import them from an OrcaSlicer project (.3mf) or OrcaSlicer G-code, with OrcaSlicer's own checks. Switch each one from the Slice screen, edit its settings (simple, or all with Advanced), save or save as, rename, duplicate, delete |
| 🧪 **Calibration prints** | Temperature tower, flow rate (pass 1 and 2), pressure advance tower and retraction tower from the ⋮ menu, with OrcaSlicer's ranges for your material. Print one, read the best value off it, and **Save result…** writes it into your material or printer profile after showing the old and the new value |
| 🎚️ **Quick settings** | Layer height, walls and supports right on the main screen, plus a searchable list of every setting |
| 🖨️ **Send to Mainsail or OctoPrint** | Set up a Klipper printer by its Mainsail address (and API key, if it has one) or a printer run by OctoPrint (address and API key); **Test connection** also finds which of the two it is. Then **Send to printer** (upload, and open it in the printer's web interface) or **Print** (upload and start, after a confirmation); after a print starts, the app shows its progress, nozzle and bed temperatures and state, refreshed every 3 seconds, with pause, resume and cancel |
| 🖼️ **G-code thumbnail** | A picture of the sliced part is written into the G-code (a switch under Settings, on by default), so Mainsail and Fluidd show it in the file list. Marlin printers ignore it |
| ⏱️ **Results** | Print time, filament used and filament cost, then save or share the G-code with a sensible file name |
| 🌍 **Languages** | English, German, French, Spanish, Dutch and Simplified Chinese. The app follows the phone's language; on Android 13 and newer you can also choose one for PocketSlicer alone (Settings, Apps, PocketSlicer, Language). The names and help texts of the settings are OrcaSlicer's own translations. The app's other texts were translated by an AI (Claude) and no native speaker has read them yet, so corrections are welcome. Warnings and errors from the slicing engine are in English |
| 🛡️ **Safe slicing** | The engine runs in its own process with a Cancel button in the notification; a crash or an out-of-memory never takes the app down with it |

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/01-home.png" width="240" alt="Main screen"><br><sub>Start: open a model</sub></td>
    <td align="center"><img src="docs/screenshots/02-model.png" width="240" alt="A 3MF project opened"><br><sub>Size, fit check and model tools</sub></td>
    <td align="center"><img src="docs/screenshots/09-3d-view.png" width="240" alt="The 3D view"><br><sub>3D view of the plate</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/03-settings.png" width="240" alt="Quick settings"><br><sub>Quick settings</sub></td>
    <td align="center"><img src="docs/screenshots/04-slicing.png" width="240" alt="Slicing in progress"><br><sub>Slicing on the phone</sub></td>
    <td align="center"><img src="docs/screenshots/05-result.png" width="240" alt="Slice result"><br><sub>Time, filament and cost</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/06-profiles.png" width="240" alt="Profiles"><br><sub>Your OrcaSlicer profiles</sub></td>
    <td align="center"><img src="docs/screenshots/07-advanced.png" width="240" alt="All settings"><br><sub>Every setting, searchable</sub></td>
    <td align="center"><img src="docs/screenshots/08-about.png" width="240" alt="About"><br><sub>Free software, AGPL-3.0</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/10-gcode-preview.png" width="240" alt="G-code preview"><br><sub>G-code preview, layer by layer</sub></td>
    <td align="center"><img src="docs/screenshots/11-printer.png" width="240" alt="Printer settings"><br><sub>Printer: your Mainsail address</sub></td>
    <td></td>
  </tr>
</table>

The model in the screenshots is [#3DBenchy](https://www.3dbenchy.com/) by Daniel Norée and Paulo Kiefe
(CreativeTools), released under [CC0 1.0](https://www.3dbenchy.com/license/). The printer address in
the Printer screenshot is a placeholder.

## Install

PocketSlicer is not in the Play Store yet. You install it straight from this page.
It needs Android 10 or newer on a 64-bit phone (almost every phone from 2019 on).

1. **Download the APK on your phone.** Open the
   [latest release](https://github.com/ReyvanZA/PocketSlicer/releases) and tap
   `PocketSlicer-<version>.apk` under **Assets**.
2. **Open the downloaded file.** Tap the download notification, or find the file in **Files → Downloads**.
3. **Allow the install.** The first time, Android asks whether your browser (or Files app) may
   install apps. Tap **Settings**, turn on **Allow from this source**, then go back.
4. **Tap Install.** Google Play Protect may say it does not know this app, because it is not from
   the Play Store. Tap **More details → Install anyway**.
5. **Open PocketSlicer.** Allow notifications when asked: the slicing progress and its Cancel button
   live there.

Updating is the same: install the new APK over the old one and your profiles stay.

<details>
<summary>Installing from a computer with adb instead</summary>

```sh
adb install -r PocketSlicer-<version>.apk
```

</details>

## First slice in a minute

1. **Bring your settings over (once).** In OrcaSlicer on your computer, open a project that prints
   well on your printer and save it (**File → Save Project**, a `.3mf`), or keep any G-code it sliced.
   Copy that file to the phone, then in PocketSlicer open **⋮ → Manage profiles**, tap **Import from OrcaSlicer** and pick it.
   PocketSlicer comes with an Ender 3 Pro profile, so you can also try it straight away.
2. **Open a model.** Tap **Open model**, or open an STL, OBJ, STEP or 3MF from your downloads with PocketSlicer.
3. **Check the plate.** Too big or drawn in inches? One tap fixes it: **Scale to fit** or **Inches → mm**.
   The 3D view on **Prepare** shows it on the bed.
4. **Slice.** Tap **Slice** at the bottom, then **Preview** to go through the G-code layer by layer, coloured by
   feature (walls, infill, supports). Then **Save G-code** or **Share G-code** to put it on the
   printer's SD card, a USB stick or your printer's web interface, or send it to a Klipper printer
   through Mainsail or to a printer run by OctoPrint.

## Notes

PocketSlicer 1.0 slices on the phone and tells you how it went. It has been
tested on a Samsung Galaxy S24 with a Creality Ender 3 Pro (Marlin), and the engine's output is
checked against desktop OrcaSlicer 2.5.3 on every change.

- A single extruder. Settings that the objects, parts, modifiers and height ranges of an OrcaSlicer
  project carry themselves are used (a switch on the model card slices with the one profile
  instead) and shown, but not edited on the phone. Plate settings, support enforcers and blockers
  and painting are skipped, with a notice.
- Sending to OctoPrint is tested against OctoPrint 1.11.8 and 2.0.3 with their virtual printer, not
  yet on a real printer behind OctoPrint.
- The 3D view shows the model on the bed and, after a slice, the G-code's extrusions layer by
  layer. Travel moves can be shown.
- Very large models can run out of memory on phones with little RAM; the app warns you first.
- Found a problem, or does it work on your phone and printer? Please
  [open an issue](https://github.com/ReyvanZA/PocketSlicer/issues), with the phone model and,
  if you can, the model file.

## Roadmap

Here is what is planned next, in the order we plan to do it. Everything under "What it does" above
already works; this is the list of what comes after. It is a plan, not a promise, and it changes as
we learn from your feedback.

| # | Feature | Status |
| --- | --- | --- |
| 1 | Log and crash report viewer (in the ⋮ menu at the top right; share and save, printer address and API key hidden) | Done |
| 2 | Open models and save G-code with Google Drive or OneDrive, through Android's own file picker | On hold |
| 3 | Print monitoring from Mainsail: progress, temperatures and state of the print started from the app (pause and cancel are not included) | Done |
| 4 | G-code thumbnail (PNG) embedded for Mainsail | Done |
| 5 | Import OBJ models (opened as a one-colour model; faces need three or four corners) | Done |
| 6 | Lay a tapped face on the bed, and move and rotate objects in the 3D view (copies and automatic arrange came later, row 34) | Done |
| 7 | Several saved Orca profiles, with quick switching from the main screen | Done |
| 8 | Nightly soak test on an emulator | On hold |
| 9 | Per-object settings from a 3MF: the settings that a project's objects, parts, modifiers and height ranges carry themselves are used in the slice and listed on the model card, with a switch to slice everything with the one profile instead (editing them on the phone came later, row 35) | Done |
| 10 | Import STEP models (.step and .stp, meshed with OrcaSlicer's CAD kernel at its usual detail; an assembly opens as one object with a part for each solid; a progress line with Cancel while the file is read. No detail setting, no STEP export) | Done |
| 11 | Travel moves in the G-code preview: a "Show travel moves" box under the layer slider draws the moves where the nozzle does not print, as thin blue lines, for the layers that are shown | Done |
| 12 | Pause, resume and cancel a print from the phone, with a confirmation before cancel (on the Print screen) | Done |
| 13 | A small material and printer profile library (Add from library… in the chip sheets: a few printers and generic PLA, PETG, ABS, ASA, TPU on top of your profile) | Done |
| 14 | Auto-orient a model for the least support (one tap in the 3D view, Undo goes back) | Done |
| 15 | Phone layout, step 1 of 4: bottom bar with Prepare, Slice and Print, and a ⋮ menu (Log, About, Printer setup, Manage profiles) with real Back navigation (PR 38) | Done |
| 16 | Phone layout, step 2 of 4: a pinned Open model, Slice (then Send to printer) button above the bottom bar; printer, material and process chips on Slice that open bottom sheets; the model card under the 3D view on Prepare (PR 39) | Done |
| 17 | Phone layout, step 3 of 4: Print screen, the one place after slicing: send to printer, live progress and temperatures, pause, resume and cancel | Done |
| 18 | Phone layout, step 4 of 4: profile library and auto-orient | Done |
| 19 | FRONT label lying on the build plate in the 3D view, fixed to the plate so it reads upside down from the back | Done |
| 20 | Printer camera: switch it on in the printer setup with its stream or snapshot address (the printer can suggest it), and the Print screen shows the live view | Done |
| 21 | Privacy clean-up: every build checks the whole git history and the APK for secrets and private data, and the release is blocked if anything is found. Also fixes from a code review: no commands from shared projects, no private hosts in downloads, release builds only with the private key, plain http only on the home network, encrypted printer key, engine reply time limits, and smaller robustness fixes | Done |
| 22 | Follow-ups from the second code review ([docs/code-assessment.md](docs/code-assessment.md)): a new beta built from the fixed code (beta.5, done), protected release tags, and the remaining engine and download hardening. Done so far: model downloads connect only to the address that was checked, so a host name cannot be switched to a private address after the check; the engine refuses a 3MF whose settings entry is larger than any real one and reads project and G-code text with a line limit and without regular expressions | In progress |
| 23 | Separate printer, material and process profiles: each chip lists and manages only its own kind; edit any profile's settings (simple ones, or all of them with Advanced), Save or Save as new; save changed slice settings back into the profile; existing profiles are split automatically | Done |
| 24 | Slice progress and result show at the top of the Slice tab, above the settings, so slicing is visible without scrolling | Done |
| 25 | Fixes from the third code review (2026-12-22): a mistyped printer address no longer closes the app; the settings you chose always reach the slice, also right after the app was reopened; a profile set to manual supports gets automatic supports (painted supports are not read); a slice that is still running when the app comes back is shown again instead of lost; Cancel stops an upload to a printer that went away; a multi-plate project made for another bed size keeps every part on its plate; text STL files open from GitHub links | Done |
| 26 | Tablet and landscape layout: from 600 dp wide (a tablet, an unfolded foldable, a phone on its side) a rail on the left and two panes on Prepare, Slice and Print; turning the phone keeps a running slice, open sheets, the viewing angle and the chosen layer | Done |
| 27 | Send to OctoPrint, next to Mainsail: the printer setup has a type (Klipper or OctoPrint) that "Test connection" can find by itself; send, print, progress, pause, resume, cancel and the camera lookup work through OctoPrint's API with an API key. Tested against OctoPrint 1.11.8 and 2.0.3 with their virtual printer | Done |
| 28 | Calibration prints: temperature tower, flow rate pass 1 and 2, pressure advance tower and retraction tower from the ⋮ menu, made by the engine from OrcaSlicer's own models and rules, sliced and sent like any model; "Save result…" writes the value read off the print into the material or printer profile, after showing old and new | Done |
| 29 | Translations: German, French, Spanish, Dutch and Simplified Chinese next to English, following the phone's language or a language chosen for the app (Android 13 and newer); setting names, help texts and choices come from OrcaSlicer's own translations. The app's own texts are AI translations, checked by an AI translation back to English made without the original; no native speaker has read them yet | Done |
| 30 | Clear button in the Log screen: empties the log view, crash reports included, so only what happens from then on is shown until the app is closed (Refresh keeps it that way) | Done |
| 31 | Tidier repository and a README in the app's six languages: the repository root holds only the README, licence and top-level folders (test corpus is now `tests/corpus`, the third-party notices are in `docs/`), and the README exists in English, German, French, Spanish, Dutch and Simplified Chinese ([docs/readme](docs/readme)) with a language switcher at the top. The translations were checked by an AI translation back to English made without the original | Done |
| 32 | Beta 6: the release that carries the seven new features (OBJ, per-object settings, tablet layout, OctoPrint, calibration prints, STEP, translations). Published as v0.9.0-beta.6 on 2026-12-23 | Done |
| 33 | Print order on the Slice screen: print all objects layer by layer, or one object after the other (OrcaSlicer's "print sequence"), with a note that objects need room around them when printed one by one | Done |
| 34 | Duplicate objects and arrange them: Duplicate adds a copy of the chosen object in the nearest free place, Remove copy takes one away (an object keeps one), and Arrange places every copy on the plate apart from the others with the gaps OrcaSlicer's own Arrange keeps (more room when printing object by object). Copies keep the object's settings, undo works, a copy that does not fit is taken back with a notice | Done |
| 35 | Edit an object's settings on the phone: a Settings button on each object of the model card opens layer height, walls, infill and supports for that object (all of its copies), over the profile and over what its project gave it; applied together, undone with Undo one setting at a time, kept with the session; they are cleared, like moves, when the plate, lay flat, scale or centring change. Other settings, parts, modifiers and height ranges are still read-only | Done |
| 36 | Dark mode: the app follows the phone's dark mode setting, including the 3D view's background, bed and labels | Done |
| 37 | Version 1.0.0: the first final release, no longer a beta; carries everything since beta 6 (print order, duplicates and arrange, per-object editing, dark mode). Prepared in a pull request; the tag v1.0.0 is pushed on the owner's go | In progress |

**Maybe later:** Orca's built-in printer and filament library, support and seam painting and
modifiers, sending to PrusaLink, and Play Store or F-Droid distribution.

**Not planned for now:** multi-material printing, a server or PC slicing fallback, accounts or
cloud services inside the app, Bambu LAN or cloud printing, modelling tools, and an iOS version.

## For developers

The engine is [OrcaSlicer](https://github.com/SoftFever/OrcaSlicer) `v2.5.3`, built for Android
arm64 and called from a Kotlin and Jetpack Compose app. Every change runs unit tests, golden G-code
comparisons with the desktop, fuzz tests that feed damaged models, projects and G-code to the engine and the app's readers, and AddressSanitizer and LeakSanitizer on Linux; each phase is also
tested on a real phone.

- [docs/PLAN.md](docs/PLAN.md): scope and decisions
- [engine/README.md](engine/README.md): building and testing the engine
- [android/README.md](android/README.md): building and testing the app

## Licence

PocketSlicer is free software under the GNU Affero General Public License v3.0, the same as
OrcaSlicer. See [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](docs/THIRD_PARTY_NOTICES.md).

PocketSlicer is powered by the OrcaSlicer engine. It is not affiliated with or endorsed by the
OrcaSlicer project.
