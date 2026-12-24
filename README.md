# GDScript Pad

A lightweight, native Android code editor built with Kotlin and Jetpack Compose for opening, editing, and live-previewing **Godot Engine 4** projects locally on-device. No Git, no APK export, no cloud or network features — purely a local editor with embedded Godot preview.

## Core Storage Architecture
The app owns every project directly under real filesystem paths:
```
<app external files dir>/projects/<project-name>/
```
(Automatically falls back to `context.filesDir/projects/` if external storage is unavailable.)

- **Instant Listing**: Project Home scans `projects/` directly and sorts folders by last modified time.
- **Dual One-Shot SAF Import**:
  1. **Import from .zip (Primary)**: Picks a `.zip` archive via `ACTION_OPEN_DOCUMENT` (`application/zip`), streams into a temp cache file, validates zip-slip safety and anti-zip-bomb caps, strips a single common top-level wrapper folder if present, extracts atomically via a `.importing_*` staging directory, and cleans staging/temp files on failure or cancel.
  2. **Import from Folder (Secondary)**: Copies a folder selected via `ACTION_OPEN_DOCUMENT_TREE` atomically into `projects/<name>/`.
- **Direct Editing & Preview**: File tree CRUD, code editor saves, and the embedded Godot runtime all operate on the real project directory — no SAF URI overhead or lock contention.
- **Collision Resolution**: Importing or creating a project with an existing name automatically appends `-2`, `-3`, etc.
- **Export / Share ZIP & Save to Downloads**: Reuses the same `ZipUtils` path-safety rules to create `cacheDir/exports/<name>.zip`, offering both **Share ZIP** (Android share sheet via `ExportFileProvider`) and **Save to Downloads** (zero-permission `MediaStore.Downloads` on Android 10+, SAF `CreateDocument` fallback on older versions).

## Screens & Flow
1. **Project Home Screen (Launch)**: Logo, title, **Import Project** (opens **.zip** / **Folder** choice dialog) and **New Project** pill buttons, animated cancelable import progress pill, and project list with Rename, Duplicate, Delete, and Export (**Share ZIP** / **Save to Downloads**) actions.
2. **Import Project**: Supports **.zip** archive extraction (primary) or folder copy (secondary), warns if `project.godot` is missing (while still allowing open), and opens the editor.
3. **Create New Project**: Modal dialog with project name + template (**Empty**, **2D Scene**, **Control UI**) generating `project.godot`, `icon.svg`, `main.tscn`, and `scripts/main.gd`.
4. **Editor Screen**: Top bar (drawer toggle pill, project & file name + animated dirty dot, Save pill, **Run → Stop** morph pill, overflow menu), adaptive file tree drawer, animated pill tabs, syntax-highlighted editor (`.gd`, `.tscn`, `.tres`, `.json`, `project.godot`, `.cfg`, `.gdshader`) with line numbers, auto-indent, bracket/quote auto-close, Undo/Redo, and optional within-file Find/Replace.
5. **Live Preview**: Checks `project.godot` version against the embedded runtime (warning dialog if mismatched), flushes all dirty tabs, and launches `GodotPreviewActivity` in an isolated `:godot` process with floating translucent **Editor** / **Stop** / **Console** pills and a collapsible live logcat console sheet.

## Embedded Godot Runtime & Renderer
Configured in `gradle/libs.versions.toml` and launched in an isolated `:godot` process (`GodotPreviewActivity`):
```toml
[versions]
godot = "4.4.1.stable"

[libraries]
godot-runtime = { group = "org.godotengine", name = "godot", version.ref = "godot" }
```
- **Embedded Runtime**: `org.godotengine:godot:4.4.1.stable` (Maven Central)
- **Forced Renderer Backend**: `--rendering-method gl_compatibility` (with `--verbose` logging). If a project's `project.godot` requests `mobile` or `forward_plus`, a warning is logged to the runtime Console because shaders/lighting may render differently.
- **Pre-Flight Checks**: Before mounting `GodotFragment`, the runner verifies `project.godot` exists, is non-empty/non-binary, and has a valid `run/main_scene` (verifying `res://` targets exist on disk; `uid://` scenes pass through for Godot 4.4+ runtime resolution).
- **Version Compatibility**: `config/features` minor versions differing from `4.4` (and Godot 3.x projects detected via `config_version=4`) trigger a `VersionMismatchWarning` dialog (`Run Anyway` / `Cancel`).
- **Keep Aligned**: Match `org.godotengine:godot:<version>` to your project's Godot 4.x minor version (e.g. `4.3.0.stable` for 4.3, `4.4.1.stable` for 4.4). You can also drop a locally exported `godot-lib.template_release.aar` into `app/libs/`.

## Security & Reliability Hardening
- **Shared `ZipUtils` (Import & Export)**: Rejects `..`, `.`, leading `/`, Windows drive prefixes, backslashes `\`, and null bytes; resolves every extracted file canonically inside `stagingDir`; strips a single common top-level wrapper folder; skips `.git/`, `__MACOSX/`, `.DS_Store`, and `.importing_*`; enforces anti-zip-bomb caps (**10,000 entries**, **100 MB/file**, **512 MB total uncompressed**, **512 MB archive** measured on actual streamed bytes).
- **Atomic Import & Cleanup**: Both `.zip` extraction and SAF folder copy stage into `.importing_*`, check coroutine cancellation on every file/chunk, support cancelling mid-copy via the progress pill, and clean orphaned staging/temp zip files on Home refresh.
- **Path Containment**: All project/file CRUD operations enforce strict canonical containment inside `projects/` and reject `.`, `..`, `/`, `\`, and null bytes.
- **Binary & Large File Guards**: Rejects common binary extensions and null-byte files from opening as UTF-8 text; caps text editing at **2 MB** and guards syntax tokenization above **80,000 chars** (without truncating saved files).
- **Export Hygiene**: `exportProjectZip` reuses `ZipUtils.writeProjectZip`, excluding `.git` / `__MACOSX` / `.DS_Store` at any depth while preserving `.godot/` caches.

## Permissions & Known Limitations
- Zero broad storage permissions (`READ_EXTERNAL_STORAGE`, `MANAGE_EXTERNAL_STORAGE`, `READ_MEDIA_*` are **not** requested).
- No Git/GitHub sync, cloud accounts, APK export, scene editor, Inspector, or asset editors.
- **GDScript only**: C#/.NET scripts and desktop-only GDExtensions/native plugins are not supported on Android.
- **`.godot/` import cache**: The embedded runtime library does not include the desktop editor's full asset importer pipeline. Projects with pre-imported `.godot/` caches from desktop Godot are preserved during SAF copy and ZIP export.
- **Renderer override**: Preview always passes `--rendering-method gl_compatibility`, which can alter rendering for projects targeting `mobile` or `forward_plus`.
- **SDK config note**: `app/build.gradle.kts` keeps `minSdk = 24`, `targetSdk = 37`, `compileSdk = 37` (template defaults).
- **Cloud test limitation**: This project's automated JVM/Robolectric suite (`./gradlew :app:testDebugUnitTest`) verifies storage, parsing, security, ViewModel, and error-fallback logic, but **cannot execute native `libgodot_android.so` OpenGL ES rendering** without a physical Android device or emulator.

## Physical Device Verification Checklist (Real Project e.g. `NIGHTWIRE-Modern`)
1. Launch app: verify **Project Home** displays logo, **Import Project**, **New Project**, and project list.
2. **Import**: Select a real Godot 4 project folder via SAF. Confirm copy progress pill (and test Cancel once mid-copy to verify no half-copied folder remains). Re-import the same folder to confirm `-2` collision naming.
3. **Asset Recognition**: Verify `project.godot`, `scripts/`, `scenes/`, `assets/`, `episodes/` JSON, and hidden `.godot/` cache exist inside `<externalFilesDir>/projects/<name>/`.
4. **Edit & Save**: Open a `.gd` / `.tscn` / `.json` file (including a 3,000+ line script), test Find & Replace with `$NodePath` text, confirm Undo/Redo and dirty dot, Save, and verify CRLF/UTF-8 round-trip.
5. **Run & Real Rendering**: Tap **Run**:
   - Confirm version mismatch dialog appears if project targets `4.3` or `3.x`.
   - Confirm `GodotPreviewActivity` mounts the **real** project viewport (not a blank screen or fallback).
   - Verify renderer warning appears in Console if `project.godot` requests `mobile`/`forward_plus`.
   - Verify touch input and scene navigation work end-to-end (e.g. **title screen → start story → Messenger screen**).
   - Confirm `logcat` lines/GDScript errors appear in the collapsible Console pill sheet and persist after tapping **Stop**.
6. **Project Actions**: Test **Rename**, **Duplicate**, **Export / Share ZIP** (confirm `.git/` is absent from exported archive), and **Delete**.
7. Run JVM & Robolectric tests:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```

## CI / GitHub Actions
Workflow file: `.github/workflows/android-build.yml` (**Android Build**).

- **Triggers**:
  - `push` to `main` and `engine-development`
  - `pull_request` targeting `main` and `engine-development`
  - `workflow_dispatch` (manual runs from the Actions tab)
- **Concurrency**: Automatically cancels in-progress runs for the same ref (`github.ref`).
- **Gate Job (`validate`)**: Runs on `ubuntu-latest` with Temurin JDK 21 and Gradle caching (`gradle/actions/setup-gradle@v4`):
  - `./gradlew testDebugUnitTest --stacktrace` (JVM + Robolectric tests)
  - `./gradlew lintDebug --stacktrace` (Android Lint)
  - Fails fast on test or lint errors and uploads HTML/XML reports for 7 days on failure.
- **Build Job (`build-preview`)**: Runs only after `validate` succeeds, and only on `push` or `workflow_dispatch` (skipped on PRs):
  - Uses the committed Gradle wrapper (`gradlew`, `gradle/wrapper/*` are already present in the repo).
  - Resolves `org.godotengine:godot:4.4.1.stable` from Maven Central (no local `app/libs/*.aar` vendored).
  - Restores `debug.keystore` from `debug.keystore.base64` (or generates a fresh throwaway debug keystore with `keytool` if absent) so no GitHub Secrets are required.
  - Builds `./gradlew assembleDebug -PtargetAbis=arm64-v8a --stacktrace` (keeping the default multi-ABI build intact for x86_64 emulators), verifies the APK exists and is `>= 1 MB`, prints its **SHA-256** checksum and bundled native **ABIs** (`arm64-v8a` only, **~94 MB** vs ~337 MB universal).
- **Downloading the APK**: Open the completed workflow run under **GitHub → Actions → Android Build**, scroll to **Artifacts**, and download **`GDScript-Pad-Android-preview`** (retained for **7 days** to stay well under the 500 MB Free-tier storage cap).
- **Signing Note**: Release signing is intentionally **not** configured yet; CI produces a **debug-signed preview APK only** (no secrets, no Play Store upload, no Firebase/App Distribution).


