# Code assessment

Two reviews of PocketSlicer's own code (the Kotlin app, the JNI and engine glue, `tools/` and CI)
for code quality, security, memory safety, input handling, private data and release practice.
Upstream OrcaSlicer is out of scope.

| Review | Commit | Result |
| --- | --- | --- |
| First, 2026-12-20 | `f635fac` | 4 High, 23 Medium and about 20 Low findings |
| Second, 2026-12-20 | `9edf2aa` | No High left in the code. 16 of 23 Medium fixed, 7 partly. One new High about the published release |

Neither review found a memory leak or an out-of-bounds defect in PocketSlicer's own native code.
The working tree, the whole git history and the screenshots hold no keys, tokens or personal data.
The second review read the code and did not build it; CI on that commit was green, including
ASan, HWASan and UBSan.

## Fixed since the first review

- A loaded project or profile can no longer run a shell command (`post_process` and the plug-in
  settings are cleared and refused).
- Model downloads refuse private, loopback and link-local hosts at every redirect.
- Release builds need the private key. The debug key never signs a release, and CI checks the
  signing certificate of every tag build.
- Plain http only for printers and cameras on the home network.
- "Open with" and share accept only `content://` addresses. The printer API key is encrypted with
  an Android Keystore key and is not kept in saved state.
- Moonraker redirects are explained and never followed. Uploads send exactly the announced bytes.
- Crash reports and the profile list are written under a lock, by temp file and rename.
- JNI string and handle checks, ordered progress reports, slice errors returned as results, time
  limits on engine replies.
- Size caps on image decoding, bed outlines, G-code layers and preview data.
- UBSan in CI for the engine code, and the release key reaches one CI step only.

## Still open

| # | Severity | What remains | Proposed fix |
| --- | --- | --- | --- |
| N1 | High | The published `v0.9.0-beta.3` APK was built before all of the fixes above | Bump the version and tag a beta.4 from `main`. Mark beta.2 and beta.3 as superseded |
| N2 | Medium | No rule protects `v*` tags, and the `main` rule requires CI but not a pull request or review | Add a tag rule, require pull requests on `main`, and sign under a protected Environment |
| A7 | Medium | A 3MF settings entry is unzipped with no size limit, and regex scans run over untrusted text (`engine/src/engine.cpp`) | Check the entry size first, scan with `find()` and cap the line length |
| 3 | Medium | The downloader checks a host name, then connects by name, so DNS can change in between | Connect to the address that was checked |
| A13 | Medium | No compiler warning or hardening flags, OpenSSL 1.1.1w is end of life, no Gradle dependency verification | Add the flags, move to OpenSSL 3.x or drop it, generate `verification-metadata.xml` |
| N3 | Low | A printer address saved by an older version is loaded without the home-network check | Apply the rule on load and ask for the address again when it fails |
| N4 | Low | Java strings are converted before the JNI exception guard | Convert inside the guard |
| N5 | Low | Reading a profile from a 3MF loads the whole model | Read only the settings entry |
| N6 | Low | One leak suppression names a whole upstream loader function | Narrow it to the failing path |
| 7, A9, A10, A11, A14, A17 | Low | Early cancel in the engine, const calls that change the model, scratch-folder guard, no result for an unreadable job, signing in the build job, printer save on the main thread | As proposed in the review |
| 11 to 15, A18 to A25, N7, N8 | Low | R8 off, CI actions pinned by tag, small robustness and readability items, "fully offline" wording in the release notes | As proposed in the review |

## Wider gaps for a managed or enterprise release

- Supply chain: Dependabot is off, and releases carry no SBOM or build provenance.
- Static analysis: no detekt, Android Lint as errors, clang-tidy or CodeQL in CI, and no coverage floor.
- Security documents: no `SECURITY.md` with a contact and no written threat model.
- Printer trust: no https with a pinned or user-approved certificate.
- Structure: `engine.cpp` is one large file, and three HTTP clients repeat their set-up.
- Product: user-facing text is partly in code, which blocks translation.
