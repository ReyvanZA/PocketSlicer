# PocketSlicer build plan

The full plan, with goals, deliverables, risks and exit criteria for each phase, is in the
[build phases doc](https://claude.ai/artifact/3Rwf9MdLyE9g2yi7GyzSZB). This file records the
decisions the code depends on.

## v1 scope

- Input: STL, 3MF, OBJ and STEP only. OBJ was added at the owner's request on 2026-12-22, as a plain
  one-filament model: its material file and colours are not read, and faces need three or four corners.
  STEP was added at the owner's request on the same day; see "STEP import" below.
- 3D view of the selected plate as it will be sliced (bed, placement, model tools, fit), added at
  the owner's request on 2026-12-19. After a slice the same view shows the G-code (see below).
- Flow: import, choose plate, choose profile, adjust, slice, save G-code.
- Profiles: imported from an OrcaSlicer desktop project 3MF (`Metadata/project_settings.config`)
  or from Orca-sliced G-code. Orca's own config validation runs before every slice.
- Model tools: lay flat, uniform scale (x25.4, x10, x0.1, scale to fit), centre on bed.
  Desktop placement in a 3MF is kept. Fit check reruns after lay flat or scale.
- Edit in the 3D view (Rey, 2026-12-19): tap a face to lay it on the bed, drag a model to move it on
  the bed, turn it in 15 degree steps, undo. Edits apply after the other model tools, per copy, and
  are dropped when plate, lay flat, scale or centring change. The fit check reruns after each edit.
  Copies and automatic arrange were added on 2026-12-23, see below.
- One profile for all objects. Per-plate settings and support enforcers/blockers are ignored,
  with a notice. Model parts and negative volumes are kept. Until 2026-12-22 this also held for
  per-object settings and modifiers; see "Per-object settings from a 3MF" below.
- Single extruder.

## Additions to v1 agreed with the owner

- Phone layout (Rey, 2026-12-19, proposal approved with its recommendations): three bottom
  destinations, Prepare, Slice and Print; the profile library behind profile chips; the model card
  merged into the 3D view. Built in four sequential pull requests. Step 1: the bottom bar and ⋮ menu
  with a real back stack (`ui/AppNav.kt`); screens moved under their destination without redesign.
  Step 2: one pinned button per screen (Open model; Slice, then Send to printer), printer, material and
  process chips on Slice with bottom sheets (`ui/ProfileChips.kt`, `ui/PhoneLayout.kt`), the settings
  moved to Slice, and the model card under the 3D view on Prepare. Step 3: the Print screen is the one
  place after slicing: send to printer, live progress and temperatures, pause, resume and cancel
  (cancel asks first), and the printer camera. Step 4: a small profile library behind the chips
  (`profile/ProfileLibrary.kt`: a few printers, and generic PLA, PETG, ABS, ASA and TPU) and Auto-orient
  in the 3D view (`preview/AutoOrient.kt`).

- Per-object settings from a 3MF (Rey, 2026-12-22): the settings that an OrcaSlicer project's
  objects, parts, modifiers and height ranges carry themselves are used in the slice, as the
  desktop does. A setting is kept only where OrcaSlicer applies it: object settings (layer height,
  supports, brim) on the object, region settings (walls, infill, speeds) also on parts, modifiers
  and height ranges, and a height range's layer height. Anything that chooses another filament is
  dropped, as are support enforcers and blockers, painting, variable layer height and plate
  settings, each with a notice. A modifier that is left with no setting is removed. The engine keeps the model it shows and edits as before and a second copy
  with the settings; a slice takes the placement from the first and the settings from the second
  (`engine/src/engine.cpp`: `reduce_to_scope`, `model_for_print`). A switch on the model card,
  "Use this project's object settings" (on for every newly opened project), slices with the one
  profile instead, exactly as before this feature. The card lists the settings read-only; editing a few of them on the phone
  was added on 2026-12-23, see below. A setting the chosen profile cannot print (for example an object's own
  layer height above the nozzle size) fails the slice with an error that names the object.

- Print order (Rey, 2026-12-23): the settings card on Slice has "Layer by layer" and "Object by
  object", which is the profile's `print_sequence`. It follows the profile until chosen, is saved with
  the session, and is sent as an override like the other quick settings. OrcaSlicer's own checks stay in
  charge: objects too close together, or too tall to clear the print head, fail the slice with its error.

- Travel moves in the G-code preview (Rey, 2026-12-23): the app-side parser (`preview/GcodePreview.kt`)
  also keeps the moves that do not extrude, in a second buffer with their own layer ends, up to 2 million
  (more are left out and the preview says so). They do not count towards the limit of the toolpath
  picture. A box under the layer slider, off by default and remembered per slice, draws them for the
  layers that are shown.

- Duplicates and auto-arrange (Rey, 2026-12-23): three more edits in the 3D view tools, replayed like
  the others (`engine/jni/bridge.cpp`: `d` duplicate, `x` remove, `a` arrange). The engine adds a
  copy as another instance of the object and finds its place with OrcaSlicer's own nester
  (`arrangement::arrange`, with the same gaps from the profile as the desktop's Arrange: skirt, brim, and
  the print head's clearance when printing object by object; no turning). Duplicate arranges only the
  new copy among the others, Arrange moves them all. Up to 64 copies on a plate. A copy or an arrangement
  that does not fit fails the preview, and the app takes back only that edit with a notice. The
  project's own object settings follow the copies. Calibration prints cannot be copied.

- Editing an object's settings on the phone (Rey, 2026-12-23): each object on the model card has a
  Settings button with layer height, walls, sparse infill and supports (off, normal, tree). A choice is
  one more edit in the list that the 3D view tools use (`s,<object>,0,<setting>,<value>`, undo and
  session saving come with it), so it is replayed after the model is loaded. The engine puts it on the
  object's own config over the profile and over the project's own value (`Engine::set_object_setting`),
  also when the project's settings are switched off, and checks it like a project's value (a layer
  height the nozzle cannot make fails the slice with the object's name). It applies to all copies
  of the object. Settings for parts, modifiers and height ranges stay read-only. Changing plate, lay
  flat, scale or centring clears these edits with the others.

- Tablet and landscape layout (Rey, 2026-12-22): a narrow window (a phone held upright, a narrow
  split screen) keeps the layout above. From 600 dp wide (a tablet, an unfolded foldable, a phone on
  its side) the bottom bar is a rail on the left with the ⋮ menu at its top, and each destination
  shows two panes: Prepare has the 3D view beside its tools and the model's details; Slice has the
  profiles and settings beside the result and, from 700 dp high, the G-code preview; Print has the
  camera beside the print controls. The pinned button sits at the bottom of the right pane. One
  rule from the window's size decides (`ui/WindowLayout.kt`); the panes are today's parts,
  rearranged in `ui/SliceScreen.kt`. Turning the phone rebuilds the screen: what the user chose in
  the 3D view (`ui/PreviewViewState.kt`), open sheets and open questions are held above the panes
  and saved, so they carry over. Not included: drag and drop between windows, keyboard shortcuts,
  mouse support, special handling of a foldable's hinge. The other screens (printer, profiles, all
  settings, log, about) are as they were.

- Profile library (Rey, 2026-12-20): "Add from library..." in a chip's sheet makes a new saved profile
  from the active one with a library printer (bed size and height) and/or material (temperatures,
  fan, flow, density) put on top; the rest, including start and end G-code, nozzle and process, stays.
  The settings file is patched, then read back by the engine, so OrcaSlicer's checks run on it. The
  values are generic and uncalibrated; no vendor presets.

- Separate printer, material and process profiles (Rey, 2026-12-20): like OrcaSlicer, a profile is
  one of three kinds, kept in its own file with only that kind's settings (OrcaSlicer's own key lists,
  generated from the pinned source by `tools/gen_preset_keys.py` and checked in CI). The app joins the
  active three into one file for the engine. Each chip's sheet lists only its kind, with Edit, Add from
  library (printer and material) and Manage; Manage profiles has a tab per kind with Edit, Rename,
  Duplicate and Delete. Edit shows the kind's settings, simple ones by default and all of them with the
  Advanced switch (printer: bed size, height, nozzle, retraction, limits, start and end G-code); Save
  writes the profile, Save as new makes a copy; built-in profiles can only be saved as new. Changed
  slice settings can be saved into the active process and material, or as new ones. Every save is read
  back by the engine first. Old combined profiles are split once on update.

- Auto-orient (Rey, 2026-12-20): one tap in the 3D view lays the face that leaves the least overhang
  (faces steeper than 45 degrees from the vertical, base at least 1% of the surface) on the bed for the
  selected copy, as a lay-on-face edit, so Undo takes it back. It says when the model is already the
  best way up. No engine change.

- Printer camera (Rey, 2026-12-20): in the printer setup a switch turns the camera on and takes its
  stream or snapshot address, as a path on the printer's own address (`/webcam/?action=stream`) or a
  full http(s) address; "Find the printer's camera" fills it from Moonraker's `/server/webcams/list`
  (from the webcam part of `/api/settings` on OctoPrint).
  When on, the Print screen shows the live view (MJPEG stream or a snapshot every second); when off,
  nothing shows and nothing is read. MJPEG and JPEG snapshots only (no WebRTC), no redirects, and the
  API key goes only to the printer's own host.

- Send to printer (Rey, 2026-12-19): set up a Klipper printer by its Mainsail address
  (optional Moonraker API key), test the connection, then "Send to printer" (upload only, with
  "View in printer" opening Mainsail's G-code viewer) or "Print" (upload and start, after a
  confirmation). Moonraker HTTP API (`/server/info`, `/server/files/upload`); plain http on
  the local network is allowed. No cloud service, and no other printer software than Klipper with
  Moonraker and, since 2026-12-22, OctoPrint (next paragraph).

- Send to OctoPrint (Rey, 2026-12-22; changes the rule above, which allowed Moonraker only): the
  printer setup has a type, Klipper (Mainsail) or OctoPrint. "Test connection" asks the chosen kind
  and, when the address answers as the other kind, sets the type to what it found (Moonraker's
  imitation of OctoPrint's API counts as Klipper). OctoPrint needs an API key (an application key
  or a user's key). Send, Print, the progress view, pause, resume, cancel and the camera lookup work
  as for Klipper, through OctoPrint's REST API in its form from before 2.0.0, which OctoPrint 2
  still answers when no API version is asked for: `/api/version`, `/api/connection`,
  `/api/files/local` (`select`, `print`), `/api/job`, `/api/printer` and `/api/settings`. The same
  safety rules hold: plain http only on the local network, the key goes only to the printer's own
  host, no redirect is followed, an upload ends after 30 seconds without progress, and the key is
  stored encrypted. OctoPrint has no state for a cancelled print, so a print cancelled from the app
  is shown as cancelled by the app. Checked in CI against real OctoPrint 1.11.8 and 2.0.3 with their
  virtual printer (`tools/octoprint_test_server.py`, `OctoPrintLiveTest`). Not included: PrusaLink,
  OctoPrint plug-ins, several saved printers, OctoPrint's own slicing and file management, and
  uploads to the printer's SD card.

- Calibration prints (Rey, 2026-12-22): "Calibration prints" in the ⋮ menu makes one of five test
  prints in place of a model: temperature tower, flow rate pass 1 and pass 2, pressure advance
  tower, retraction tower. They are OrcaSlicer's tests: its models, and its set-up of the model and
  the settings, which on the desktop is window code and is done again in `engine/src/calibration.cpp`
  with the same steps; the values that change with the height are written by the engine library
  itself (`Print::set_calib_params`). The form starts with the desktop's ranges (temperature by the
  active material's type, pressure advance by the printer's kind of extruder) and refuses what the
  desktop's dialogs refuse. The print is then sliced, saved, sent and printed like any model, with
  the active profiles; it can be moved and turned, not scaled or laid down. While it is loaded the
  test's own settings go before the user's, and leave with it. "Save result…" on the model card
  takes the value read off the print (the best block's temperature, the number on the best tile,
  the pressure advance or the retraction length), shows the settings it changes with their old and
  new values, and then asks into which profile to save them, as "Save to profile" does (a built-in
  profile gets a copy). A retraction result goes into the material when the material has a length
  of its own, otherwise into the printer. The app starts no print by itself.
  Differences from the desktop, each deliberate: the flow rate tiles are printed "by layer" also
  when the profile prints by object (the desktop then refuses the tiles as too close together); a
  warning when the temperature tower is sliced with supports on (the desktop says nothing); a
  range with more steps than its tower has millimetres is refused, 59 for pressure advance and 79
  for retraction, as is a pressure advance above 1000 (the desktop prints more pressure advance
  steps in thinner bands, so that a millimetre is no longer a step, and prints a retraction range
  only as far as the tower goes); the flow rate tiles follow a speed that is changed after they
  were made. The engine is built without Draco, the format of the desktop's tower models, so the
  three towers are in `engine/resources/calib` decoded once to a plain list of triangles
  (`tools/calib/drc_to_mesh.cpp`, Draco 1.5.7); `tools/check_calib_models.py` and
  `engine/resources/calib/SOURCES.tsv` hold them to the pinned source's files, and CI decodes them
  again and compares. Not included: the pressure advance line and pattern tests, max flow rate
  ("YOLO"), VFA, input shaping, cornering, and anything that measures or decides by itself.

- G-code preview (Rey, 2026-12-19): after a slice, the 3D view shows the G-code's extrusions
  layer by layer, coloured by OrcaSlicer's feature types (walls, infill, supports, ...), with a
  layer slider, "only this layer" and a colour key. Travel moves are not shown. Read in the app
  from the sliced file; at most 4 million extrusion segments are drawn.

- Log viewer (Rey, 2026-12-19): the ⋮ menu at the top right
  (Log, About, Printer setup, Manage profiles) opens the app log and local crash reports with Share and Save; local only, with the printer
  address and API key redacted (`log/Redactor`).

- Open from a link (Rey, 2026-12-19): share a link from the browser to PocketSlicer, or paste one
  under "Open link", and the STL, OBJ or 3MF is downloaded and imported like a picked file. Supported with
  no account or key: direct https links to a file, GitHub file pages (fetched as the raw file) and
  Dropbox share links. https only (also across redirects), 512 MB cap, no cookies or login. Sites that
  need a login or a private API (Printables, Thingiverse, MakerWorld, ...) are named and refused with
  a hint to download in the browser and use Open model. Any support for them needs the owner's say-so.

- G-code thumbnail (Rey, 2026-12-19): after a slice the app draws the part from the G-code's own
  extrusions (the preview's colours, seen from the front right and above, transparent background) and writes
  a 48x48 and a 300x300 PNG as Klipper-style `thumbnail begin ... thumbnail end` comments after the header, so Mainsail
  and Fluidd show it. A switch under Settings turns it off (default on). The engine and its golden G-code are
  unchanged; a failure only adds a warning. No other formats (JPG, QOI) or sizes.

- STEP import (Rey, 2026-12-22): a `.step` or `.stp` file opens like any model, from the picker,
  "Open with", a share or a link. The engine is built with the CAD kernel OrcaSlicer uses (OCCT
  8.0.1, by OrcaSlicer's own recipe and with its seam patch) and with OrcaSlicer's own reader
  (`Format/STEP.cpp`, switched back on in the minimal engine by `SLIC3R_MINIMAL_ENGINE_STEP`). The
  file is made into a mesh with the detail the desktop's dialog starts with (no point further
  than 0.003 mm from the surface, neighbouring triangles at most 0.5 rad apart); an assembly
  becomes one object with a part for each solid, each where the assembly puts it, as on the
  desktop. A STEP file is told by its first line (`ISO-10303-21;`), whatever it is named.
  The reading takes from half a second to minutes, so it reports its progress and can be stopped:
  the app shows a progress line with Cancel while the engine reads, Cancel closes the model, and
  the model cannot be sliced until it is read. The kernel looks for a stop only between its stages
  (the file is parsed, the shapes are made, each solid is meshed), so an engine that still reads
  three seconds after Cancel ends its process; the next model starts a new one. The engine keeps
  the mesh of the STEP file it read last, because the app loads the model again for every check
  and every slice; the mesh goes when another model is loaded or the file changes.
  What differs from the desktop, each a patch or wrapper code:
  - A STEP file that names other files (an assembly split over files) is read alone, because the
    kernel would open any path such a file names (`engine/deps/patches/OCCT/0001`).
  - Only the solids and their names are read. The kernel's readers for colours, layers,
    properties, dimensions, materials and views are switched off, and the kernel prints nothing
    (`engine/patches/0003`).
  - A damaged file is refused or read in part, and does not end the program. Where the desktop's
    reader lets a failure leave the kernel's thread, it is now a file that cannot be read, and a
    reading that runs out of memory is reported as that (`engine/patches/0003`). The kernel's
    translator checks for the empty references a damaged file leaves behind
    (`engine/deps/patches/OCCT/0003`): without the checks it ended the program on 41 of 400
    damaged test files. A part with fewer than four triangles, the scrap of a damaged solid, is
    left out and the model carries a warning that says how many were, because the engine library
    needs a body to place.
  - A mesh that is nothing but triangles without area no longer takes 13 GB of memory
    (`engine/patches/0004`). The mesh library drops such triangles and then sized its table for a
    mesh without faces by a number that wraps around. A damaged STEP solid gives such a mesh, and
    so does an STL file of a few hundred bytes, in every release before this one.
  - A solid larger than 3 m is meshed to a millionth of its size instead of 0.003 mm
    (`engine/patches/0003`). At 0.003 mm a ball of 20 m works out at some 16 million triangles
    and one of a kilometre fits in no memory, and such a model, which is in the wrong unit or is
    a building, took minutes or the phone's whole memory. Made to fit a bed of 3 m or less, the coarser mesh
    is still finer than 0.003 mm. Up to 3 m nothing differs from the desktop.
  - The kernel is built without X11 (`engine/deps/patches/OCCT/0002`), so Linux builds what
    Android builds.
  Known limits. The kernel is checked only where damaged test files broke it: another damaged
  file can still end the engine's process, which the app reports as an engine that stopped while
  it read the file (the engine runs in a process of its own, and the next model starts a new
  one), or make the meshing take very long, which Cancel ends. The reading goes on only while PocketSlicer is open: Android
  may end it in the background, the app says so while it reads, and closing the app stops the
  reading. The kernel takes the app's native library from 14.8 MB to 34.1 MB (arm64, stripped).
  Not included: a detail setting, STEP export, CAD editing, and the names of a file that is not
  UTF-8.

- Translations (Rey, 2026-12-22 and 23): German, French, Spanish, Dutch and Simplified Chinese next to
  English. The language follows the phone; Android 13 and newer also offer a language for the app
  alone (`generateLocaleConfig`). The app's own texts are Android string resources, reached from
  code that is no screen through `text/Texts.kt`. The engine stays English and unchanged: the names,
  groups, help texts, units and choices of its settings and its progress steps are looked up in a
  table for each language (`assets/setting-texts`), which `tools/setting_texts.py` makes from
  OrcaSlicer's own `.po` files at the pinned version, and CI fails when a table no longer matches the
  engine. A text without a translation is shown in English, and the search in the settings finds both.
  Numbers keep the decimal point everywhere, as in OrcaSlicer's settings and G-code; a typed comma
  is accepted. How the translations were checked: Claude wrote them, and separate Claude runs that had
  not seen the original translated each language back to English; the two were compared, and what differed or read badly was
  corrected and checked again. No native speaker has read them.
  Every later change that adds a text adds it in every language: a unit test, lint and a rule against
  English sentences in the code (`tests/tools/test_app_source_rules.py`) fail otherwise.
  Not included: the engine's errors and warnings, the log, comments and file names of G-code,
  languages written from right to left, and a language picker inside the app.

## Fixed decisions

| Decision | Value |
| --- | --- |
| Engine | OrcaSlicer `v2.5.3` (commit `40c0512`), pinned |
| Test phone | Samsung Galaxy S24 (arm64) |
| Test printer | Creality Ender 3 Pro, direct drive, Marlin |
| Phase 2 gate | 20 mm cube slices in under 20 s on the S24, output matches desktop |
| If the gate fails | Project is shelved. No PC or server fallback |
| Distribution | Sideloaded. Public beta APKs as GitHub pre-releases from a `v*-beta.*` tag (owner, 2026-12-19); the owner called it ready on 2026-12-24 and 1.0.0 is a final release from a `v1.0.0` tag |
| Licence | AGPL-3.0 |

## Phases

0. Setup and decisions
1. Engine on desktop (headless reference, golden G-code)
2. Engine on Android (go/no-go gate)
3. End-to-end skeleton app
4. Profile import and validation
5. Models, plates and placement
6. Model tools
7. Settings, results and output
8. Hardening and install
9. Privacy clean-up: audit of history, releases and test files (2026-12-20: clean), CI privacy scan of history and APKs (`tools/privacy_scan.py`), GitHub secret scanning and push protection, machine names kept out of public PR text; then the 2026-12-20 code assessment findings, High first and one themed pull request each: no shell command from `post_process` or plug-in settings, no private, local or link-local hosts in model downloads, release builds only with the private key (the debug key never signs a release), plain http only for printers and cameras on the home network, "Open with" only for `content://` addresses and no API key in saved state, then the Medium findings (Moonraker redirects and upload size, crash report writes, JNI and engine robustness, crash and hang guards in the app)
10. Assessment follow-ups: what the second code assessment of 2026-12-20 left open (`docs/code-assessment.md`): a beta.4 release from `main` because the published beta.3 predates the fixes, rules for `v*` tags and pull requests on `main`, a size limit and no regex scans on untrusted 3MF and G-code text in the engine, downloads that connect to the checked address, build hardening flags and a supported OpenSSL
11. Third code review (2026-12-22, `docs/code-assessment.md`), eight findings fixed in one pull request: the printer address check parses IP addresses itself (no name lookup on the main thread); a slice reads the profile first when it is not loaded yet, and fails with a message instead of dropping chosen settings; `normal(manual)` and `tree(manual)` profiles are sliced with automatic supports, because painted supports are out of scope; a slice left running by an ended screen is followed again after a restore, or stopped when it is not wanted or a new slice starts; an upload that the printer stops taking ends on Cancel or after 30 seconds; copies are assigned to plates by the project's own bed size and move with their plate when the profile's bed differs; a 3MF settings entry over 16 MiB is refused, G-code lines over 1 MiB are skipped and no regular expression runs on file text (A7); a download served as `text/*` is judged by its content
12. Repository tidy-up and README in six languages (2026-12-23): the test corpus moved to `tests/corpus` and the third-party notices to `docs/`, so the root holds only the README, licence and top-level folders; the README in English, German, French, Spanish, Dutch and Simplified Chinese (`docs/readme/`), with a language switcher. Checked like the app texts: a fresh Claude run per language translated it back to English without seeing the original, and a chain test (French, Dutch, English) was a second smoke test. No native speaker has read them.

## Quality gates (every phase)

- Every change goes through a pull request with an automated code review, then the owner's review.
  Review findings and fixes are recorded in the PR description.
- Unit tests: every change to code comes with tests, run by CI on every pull request. A PR merges
  only with CI green.
- Fuzz tests: damaged STL, OBJ, STEP, 3MF and G-code files are fed to the engine (`tools/fuzz_inputs.py`, on the
  release and ASan builds) and to the app's parsers (`FuzzTest` in the JVM unit tests). A bad input must
  be refused cleanly: no crash, hang, sanitizer report or unexpected exception. Fixed seeds; findings are
  turned into regression tests. Added at the owner's request on 2026-12-19.
- Leak tests: ASan/LSan and a 50-run soak test on Linux from Phase 1, HWASan on the S24 from
  Phase 2, LeakCanary and 20 repeated slice cycles in the app from Phase 3.
- Roadmap: every PR that adds, changes or finishes a feature updates the Roadmap section of the
  README and the Status column of the feature priorities doc
  (https://claude.ai/artifact/J3JczfYwVy9FBvvNQbJ3rY), so both match what has been built. Added at the
  owner's request on 2026-12-19.
