# Zumi Notes

[![Android CI](https://github.com/suzumi-nagata/zumi-notes/actions/workflows/android-ci.yml/badge.svg)](https://github.com/suzumi-nagata/zumi-notes/actions/workflows/android-ci.yml)

A small, local-first Android handwriting app for class notes and PDFs.

Zumi Notes treats a folder as your vault: every note is an ordinary PDF living in that folder, and every pen stroke, highlight and underline is saved as a **standard PDF annotation inside the same file**. There is no export step, no proprietary container and no account. A folder synced with Syncthing (or any folder-sync tool) is synced with Zumi Notes.

| Onboarding | Library | Endless paper |
| --- | --- | --- |
| ![Onboarding](docs/screenshots/onboarding.jpg) | ![Library](docs/screenshots/library.jpg) | ![Endless page break](docs/screenshots/endless-page-break.jpg) |

| Stroke crossing a hidden page boundary | Lecture PDF with PC annotations |
| --- | --- |
| ![Stroke across pages](docs/screenshots/stroke-across-pages.jpg) | ![Lecture PDF](docs/screenshots/lecture-pdf.jpg) |

## Status

Version 0.2.0 — an early but working prototype. Built and exercised on an Android 13 tablet emulator (API 33, x86_64) and installed on the physical Galaxy Tab S6 Lite (SM-P615, Android 13) for S Pen testing. Real-device tuning of pen feel continues; see [Testing on the real tablet](#testing-on-the-real-tablet). The current version and changelog live in [`release.json`](release.json), and release history is in [`CHANGELOG.md`](CHANGELOG.md).

## What works today

### Vault (library)

- Pick any folder with the system folder picker (Storage Access Framework). The grant is persisted; no storage permissions are requested.
- Notes and subfolders appear in the library. PDFs and folders added from a file manager or a sync tool show up after a refresh.
- **Subfolder management:** create folders with the top-bar folder button or the ⋮ menu, rename notes and folders from each row’s ⋮ menu, move PDFs into any other folder in the vault (⋮ → **Move to…**), and delete notes (⋮ → **Delete**, with a confirmation dialog). Moving uses the document provider’s native move when available and falls back to copy + delete. Name collisions are rejected with an inline message.
- **New note** creates an endless A4 PDF in the current folder with one of five paper templates: Blank, Lined, Dotted, Grid or Cornell Dots. Cornell Dots repeats a per-page Cornell layout (title band, left cue column, main notes area and bottom summary area) with a dot grid instead of ruled lines.
- **Add PDF from device:** the top-bar page-add button (or ⋮ → **Add PDF from device**) opens the system file picker and copies the chosen PDF into the current folder so downloaded or external PDFs can be edited in place. Name collisions get a numeric suffix, and files without a `%PDF-` header are rejected.
- Tapping any PDF opens it in the editor. PDFs not created by Zumi Notes open in fixed-page mode.

### Editor

- **Endless vertical paper** for Zumi notes: starts at the top, grows downward, has no margins and no “add page” button. Dragging past the bottom edge of the last page materialises the next page. Writing near the bottom of the last page also prepares the next page so a stroke can continue across it. Unused trailing pages are provisional: they appear on screen so you can keep scrolling and writing, but they are only saved once something is drawn on them, and empty trailing pages are trimmed when the note is saved.
- **Page-break indicators** (on by default): a dashed seam and a `PAGE n` pill mark every hidden boundary between PDF pages. They are a UI overlay only — never saved into the PDF, never printed. The toggle lives in the top bar and the ⋮ menu.
- **Tools** in one bottom toolbar: Pen, Highlighter, Underline, Strikeout, Squiggly (wavy underline), Eraser, Select, Text.
  - Pen, Underline, Strikeout and Squiggly share 8 colors and 3 line widths; Highlighter has 5 colors and 3 thicknesses. With Highlighter selected, the **Straight** chip toggles between freehand highlighting and dragging a straight highlight line (remembered across notes).
  - **Custom colors:** the rainbow swatch at the end of the palette opens an HSV picker (saturation/value square, hue strip and hex field). Up to 8 recent custom colors are appended to the pen or highlighter palette and remembered between sessions. Remove one by long-pressing its swatch in the toolbar, or via the × on the **Saved custom colors** row inside the picker (tapping a saved swatch there loads it into the picker).
  - Eraser removes whole strokes/objects as you drag over them, with three sizes (small, medium, large).
  - Select: draw a freehand **lasso** around items to select them; drag inside the selection to move it, drag a corner handle to scale it proportionally, drag an edge handle to scale horizontally or vertically only, drag the top dot handle to rotate it, tap a palette color or size to restyle the selection (pen widths, highlighter thicknesses and markup line widths are applied per annotation type), Delete removes it. The selection box rotates with the content (the rotate handle stays under the pointer like turning a compass), transforms keep selected elements inside the note bounds, and each gesture is one undo step. Selection groups segments that share a logical stroke id, even across a page seam.
  - Text: drag across PDF text in an existing file to select it (the text layer is extracted when the PDF opens), then tap **Highlight**, **Underline**, **Strikeout** or **Squiggly** in the toolbar to apply standard PDF text-markup annotations aligned to the selected lines. The Text tool shows the same color palette as the pen — 8 built-in colors, up to 8 saved custom colors, HSV custom picker and long-press removal — and choosing a color applies it to subsequent text markup of any style (until then, Highlight uses the current highlighter color and line markup uses the current pen color/width). Multi-line selections create one markup per line, and Clear dismisses the selection. Text selection covers horizontal text on unrotated pages.
  - Undo / Redo (up to 60 steps) for strokes, erases, moves and deletes.
- **S Pen first**: the stylus draws, fingers scroll/pinch-zoom. A second finger during a finger-drawn stroke switches to pinch/pan and discards the unfinished mark. Finger and palm touches are ignored completely while the stylus is down or hovering, even if “Draw with finger” is enabled (tested with split touch streams in `StylusPalmTest`). The ⋮ menu has **S Pen button erases** (on by default, remembered across notes): while enabled, touching the screen with the S Pen side button held temporarily uses the eraser with the current eraser size. Legacy Samsung firmware actions 211–214 are rewritten to standard stylus-button events so this works on One UI 5 / Android 13 devices such as the Tab S6 Lite. If pressing the pen button also opens Samsung's Air Command popup, disable **Settings → Advanced features → S Pen → Air command → Open Air command with Pen button** (and optionally **Show Air command icon**); Samsung exposes no per-app API to block Air Command.
- **Two-finger mode** (hand button in the top bar, also in the ⋮ menu, persisted across notes): like Samsung Notes’ S Pen-only mode — a single finger never scrolls, zooms or selects the page; two fingers are needed to pan and zoom. The stylus keeps working normally, including Select. A snackbar confirms when it is switched on. It and “Draw with finger” are mutually exclusive.
- **Zoom has a dead zone:** two-finger scrolling ignores small changes in finger spacing (up to 16 dp / 9% of the initial span) so sliding two fingers pans the page instead of zooming; pinch zoom engages smoothly only once the span really changes.
- **Draw with finger** (⋮ menu, off by default) makes one-finger input draw with the current tool; two fingers still pan/zoom. Useful without the S Pen and for testing.
- **Smooth rendering while scrolling and zooming**: PDF pages are rendered off the main thread with a coalescing queue limited to visible pages and their neighbours, and prefetched ahead of the viewport. When zooming, Zumi keeps displaying the already-rendered bitmap (scaled) while the sharper one is generated after the pinch settles, and endless pages have an instant drawn paper-pattern placeholder, so pages don’t flash blank. Appending a page keeps existing page bitmaps cached.
- **Autosave** ~0.9 s after every change and on leaving the editor; the top bar shows `Saved` / `Saving…` / `Save failed — tap to retry`.
- **Page PDFs** (existing lecture PDFs, slides, etc.): pages are shown as separate sheets; existing Highlight, Underline, StrikeOut, Squiggly and Ink annotations are parsed and rendered, and new marks are clamped to the page they start on.

### How notes look in other PDF apps

Zumi Notes writes only standard PDF annotation types into a normal PDF 1.4+ file:

| Zumi tool | PDF annotation | Notes |
| --- | --- | --- |
| Pen | `/Ink` | Centerline in `/InkList`, round-capped appearance stream, `/BS /W` width. |
| Highlighter | `/Highlight` | QuadPoints along the stroke, multiply-blended translucent appearance stream. |
| Underline | `/Underline` | QuadPoints + appearance stream. |
| Strikeout | `/StrikeOut` | QuadPoints + appearance stream. |
| Squiggly | `/Squiggly` | QuadPoints + appearance stream. |

Each annotation is an individual object with `/Rect`, `/C`, `/CA`, `/F 4` (print), `/T (Zumi Notes)`, `/NM`, `/M` and an `/AP /N` appearance stream. Foxit, Xodo, Acrobat and Poppler can select and move them; the sample PDFs in this repo's testing were verified with Poppler and pypdf (structure, rendering, move/delete, preservation of existing text, links and annotations).

Small custom keys are ignored by other readers:

- PDF catalog `/ZumiMode (endless)` and `/ZumiTemplate (blank|lined|dotted|grid|cornell_dots)` — identifies endless Zumi notes and the paper style for newly appended pages.
- Annotation `/ZumiSID (uuid)` — the logical stroke id shared by segments split across a hidden page boundary. The editor uses it for selection/erase/undo across the seam. If another app rewrites the PDF and drops the key, the note still opens; segments simply become independent objects.

### Endless paper and page boundaries

PDF has no infinite page. Zumi Notes keeps the **visible** surface continuous and stores it as a stack of ordinary A4 pages:

- Background dots/lines are generated in PDF page content using global coordinates, so the pattern lines up across page seams.
- A stroke that crosses a hidden seam is drawn as one continuous live stroke. On save it is clipped at the boundary into one ink annotation per page, both tagged with the same `/ZumiSID`. On a PC they appear as two adjacent ink objects on consecutive pages; inside Zumi Notes they select, move and erase as one.
- If a large PDF is opened in another editor and re-saved without the custom keys, Zumi Notes opens it as a normal paged PDF (with visible page gaps) rather than losing data.

## Known limitations and rough edges

- **No pressure-sensitive stroke width.** Ink is constant-width, smoothed from S Pen input, which keeps strokes identical in Zumi Notes and other PDF readers and keeps them fully editable. Pressure is deliberately deferred.
- **Whole-file save.** Each autosave re-opens the PDF with PDFBox, updates annotations and rewrites the file. It runs off the main thread, but a very large lecture PDF will take noticeably longer to save than a small note. Incremental appends are the next optimisation.
- **Unsupported PDF annotations are preserved but not drawn.** Links, stamps, text notes, form fields and other annotation types stay in the file when Zumi Notes saves, but the editor only renders the five types above. Links are not clickable in the editor.
- **Rotated PDF pages** (`/Rotate` 90/180/270) are not handled correctly for imported files; Zumi-created pages are unrotated A4, and text selection/markup skips rotated pages and rotated text.
- **Encrypted / password-protected PDFs** cannot be opened yet (the editor shows an error).
- **No text tool, shapes, images, page deletion/reordering, or handwriting search.**
- **No library thumbnails, folder deletion, folder moving, or reordering.** Notes can be renamed, moved or deleted in-app; folders can be created and renamed; note reordering still uses the file manager.
- **OneDrive is not integrated.** The app only knows local folders exposed through SAF. For the sister’s OneDrive workflow, use a folder-sync bridge on Android that keeps a local folder in sync with OneDrive (the app needs no cloud code), or add Microsoft Graph sync as a separate layer.
- **Syncthing conflicts** are ordinary file conflicts; Zumi Notes does not merge edits made on two devices while offline.
- **Zoom sharpness is capped**: page bitmaps are rendered up to 2048 px wide, so extreme zoom levels show an upscaled page. Tiled rendering is the next step if crispness at high zoom matters.
- **S Pen feel (latency, hover, palm rejection) needs real-device tuning.** Unbuffered stylus dispatch is requested on Android 12+, historical samples are consumed and Catmull-Rom smoothing is applied, but the tablet has a 60 Hz panel and no real S Pen hardware has been used yet.

## Build and install

Requirements: JDK 17+ (Gradle provisions a Java 17 toolchain through foojay if needed), Android SDK platform 36 and build-tools 36.1.0. This repository was set up with the SDK at `~/Android/Sdk` (see `local.properties`, which is gitignored).

```bash
./gradlew :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug APK includes `arm64-v8a` (the tablet) and `x86_64` (the emulator). For a smaller release build, restrict `abiFilters` in `app/build.gradle.kts` to `arm64-v8a`. The app's `versionName` and `versionCode` are read from `release.json`; do not edit them in Gradle.

### Architecture at a glance

| Area | File(s) |
| --- | --- |
| Compose UI: onboarding, library, template sheet | `ui/LibraryScreen.kt`, `ui/Theme.kt`, `MainActivity.kt` |
| Editor UI, toolbar, tool glyphs | `EditorActivity.kt` |
| Canvas: gestures, rendering, autosave, undo | `editor/NoteCanvasView.kt` |
| PDF annotations: read/write, appearance streams, page templates | `pdf/PdfStore.kt` |
| PDF page rasterisation (PDFium worker thread, coalesced priority queue, byte-bounded LRU cache with lower-res fallback) | `pdf/PdfPageRenderer.kt` |
| Vault / SAF helpers | `vault/VaultStore.kt` |
| Geometry and annotation model | `model/Model.kt` |
| Version/changelog source, generator and contributor rules | `release.json`, `scripts/release.py`, `CHANGELOG.md`, `AGENTS.md`, `CLAUDE.md` |

Libraries: Jetpack Compose + Material 3, AndroidX DocumentFile, `com.github.mhiew:pdfium-android` (PDFium rendering, annotations disabled in the base bitmap because Zumi draws its own overlay), `com.tom-roush:pdfbox-android` (PDF parsing/writing).

## Versioning, changelog and releases

[`release.json`](release.json) is the single source of truth for the version and changelog:

```json
{
  "version": "0.1.0",
  "versionCode": 1,
  "releases": [
    {
      "version": "0.1.0",
      "date": "2026-12-31",
      "sections": {
        "Added": ["..."],
        "Fixed": ["..."],
        "Documentation": ["..."]
      }
    }
  ]
}
```

- `version` and `versionCode` are read directly by `app/build.gradle.kts` and by CI, so the app version is defined in one place.
- Each entry in `releases` holds curated changelog bullets grouped into `Added`, `Changed`, `Fixed`, `Removed`, `Security` and `Documentation`.
- [`CHANGELOG.md`](CHANGELOG.md) is generated from `release.json`; do not edit it by hand.
- `scripts/release.py` (Python 3 standard library only) generates the changelog, prints release notes for a version, and validates tags:

```bash
python3 scripts/release.py changelog          # regenerate CHANGELOG.md
python3 scripts/release.py changelog --check  # CI check that CHANGELOG.md is in sync
python3 scripts/release.py notes --version 0.1.0
python3 scripts/release.py version
python3 scripts/release.py check-tag v0.1.0
```

Releases are only cut when explicitly requested; unreleased features accumulate on `main`, get tested first, and are batched into a release instead of one release per feature.

To prepare a release: update `version` and `versionCode` in `release.json`, add a release entry at the top of `releases`, run `python3 scripts/release.py changelog`, commit both files, and push a matching tag (`git tag v0.1.1 && git push origin v0.1.1`). Alternatively, run the **Android CI** workflow manually from the Actions tab with **Publish a GitHub Release** checked; CI creates the tag if it does not exist. In both cases CI rejects a tag that does not match `v<version>` and uses the matching changelog section as the release notes.

## Commit messages: Scoped Commits

This repository uses [Scoped Commits](https://scopedcommits.com/): commit subjects are `<scope>: <description>`, for example `editor: add pinch dead zone for two-finger scrolling`. Scopes name subsystems (`app`, `editor`, `pdf`, `vault`, `model`, `release`, `ci`, `tests`, `build`, `docs`), not change types — do not use Conventional Commits prefixes like `feat:` or `fix:`. The full convention, examples and release workflow are in [`AGENTS.md`](AGENTS.md), which [`CLAUDE.md`](CLAUDE.md) imports for Claude Code.

Changelog entries are curated in `release.json` rather than generated from commit messages: Scoped Commits are for history, while the changelog is written for users (the Scoped Commits FAQ recommends keeping them separate).

## Continuous integration

GitHub Actions (`.github/workflows/android-ci.yml`) runs on every push to `main`, on pull requests, on version tags (`v*`) and on demand:

- validates release metadata: `CHANGELOG.md` matches `release.json`, the version has a release entry, and a pushed tag equals `v<version>`;
- sets up JDK 17 and the Android SDK (platform 36 + build-tools 36.1.0);
- builds the debug APK and the instrumentation test APK (`:app:assembleDebug :app:assembleDebugAndroidTest`);
- runs `:app:lintDebug`;
- uploads the debug APK as the `zumi-notes-debug-apk` workflow artifact with 3-day retention (requires a GitHub login to download); this upload is skipped on tag pushes and manual release publishes because the APK is attached to the GitHub Release instead;
- on version tags, or a manual run with **Publish a GitHub Release** checked, creates or updates a GitHub Release with the matching `release.json` changelog section as its notes and attaches `zumi-notes-<tag>-debug.apk`, giving a direct public download link such as `https://github.com/suzumi-nagata/zumi-notes/releases/download/v0.1.0/zumi-notes-v0.1.0-debug.apk`.

Note that CI builds use the ephemeral debug keystore, so a newer CI build may need the previous one uninstalled before installing.

The instrumentation tests are not run in CI yet (they need an Android emulator); they are run locally on the emulator with the commands below. There are 16 tests in `StylusPalmTest`.

## Tests

On a connected emulator/device:

```bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.zumi.notes.StylusPalmTest \
  com.zumi.notes.test/androidx.test.runner.AndroidJUnitRunner
```

`StylusPalmTest` covers:

1. Stylus strokes draw when finger drawing is disabled.
2. A finger/palm stream touching, dragging and lifting while the stylus is down is ignored even when finger drawing is enabled.
3. Two-finger mode ignores a single-finger drag for both drawing and scrolling, while the stylus still draws.
4. Single-finger dragging scrolls the page when two-finger mode is off.
5. A two-finger pinch zooms in even in two-finger mode.
6. Finger strokes draw normally when no stylus is active and finger drawing is enabled.
7. A freehand lasso selects an enclosed stroke, an empty-area lasso clears the selection, and deleting removes it.
8. A parallel two-finger scroll with a small span change pans the page without zooming.
9. A page revealed by scrolling is not saved while unused, is saved when drawn on, and is trimmed again when its only stroke is undone.
10. Eraser size controls erase reach: a small eraser misses a nearby stroke that a large eraser removes.
11. A selected stroke can be recolored and resized, and undo restores its previous width.
12. Straight-highlight mode stores a straight two-point highlight between drag start and end.
13. With S Pen button erase enabled, a side-button-held stylus touch erases the stroke under it instead of drawing.
14. Selection corner/rotation handles scale and rotate a selected stroke (and undo restores the scaled size).
15. Samsung legacy S Pen side-button actions (211/213/212) rewrite to standard stylus-button events and erase, while non-stylus events pass through unchanged.
16. Edge handles scale a selection on one axis only, and the selection frame rotation follows the rotated contents (~90°).

`VaultImportTest` covers importing an external PDF: it copies the bytes, renames a duplicate to `name (2).pdf`, and rejects a non-PDF file.

`TextMarkupTest` generates a two-line text PDF, verifies the extracted text line geometry, selects lines via PDF coordinates, applies Underline, Highlight, multi-line Strikeout and Squiggly text markup, saves, and verifies the standard annotations and text layer survive a reload.

The PDF round-trip was additionally checked manually during development with a generated two-page lecture PDF and pypdf/Poppler: split strokes remain exactly one `/Ink` object per page after reopen and re-save; highlights re-open as one stroke; text, links and existing Highlight/Underline/StrikeOut/Squiggly annotations survive a Zumi save.

## Testing on the real tablet

Things worth checking first on the Tab S6 Lite:

- Pick a real synced folder (for example a Syncthing folder under `Documents` or shared storage) and create a note; confirm `.pdf` files appear on the PC and open in Foxit/Xodo with selectable/movable annotations.
- S Pen writing: latency, stroke smoothing, hover cursor, palm resting on the screen, accidental edge touches, and whether the S Pen eraser button (if any) does anything unexpected.
- Scroll to the bottom of page 1, drag past the end, confirm page 2 is added and the `PAGE 2` indicator sits where the PDF page breaks.
- Write across a page break, save, copy the PDF to the PC and confirm the stroke is split into two ink objects on the two pages.
- Open an existing lecture PDF, annotate it, save, and check text/links/annotations in Foxit.
- Toggle the **hand button** (two-finger mode) in the top bar and confirm a single finger cannot move the page while two fingers still pan/zoom.
- Toggle **Draw with finger** in the ⋮ menu to check touch-only use and two-finger pan/zoom.
- Scroll quickly through a multi-page note and pinch-zoom an existing lecture PDF: pages should stay visible (scaled/blurred briefly) rather than going blank.

## Roadmap ideas

- Incremental PDF saving / atomic replace, plus compaction of repeated saves.
- Optional pressure-varying ink via appearance streams (with the documented cross-editor caveat).
- Shapes and typed text boxes.
- Real PDF thumbnails, folder deletion/moving, recent notes.
- Rotation-safe annotation mapping for imported PDFs.
- Native OneDrive vault via Microsoft Graph: MSAL sign-in, AppFolder or user-selected OneDrive folder, local cache for offline editing, upload/conflict handling and folder operations (the OneDrive Android app itself does not expose a synced folder to SAF).
