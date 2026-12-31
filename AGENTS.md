# AGENTS.md — Zumi Notes contributor and agent guide

Zumi Notes is a local-first Android handwriting and PDF annotation app. Notes are ordinary PDFs
in a user-chosen folder; ink and markup are standard PDF annotations. See `README.md` for
architecture, file format, build and testing details.

## Commit messages: Scoped Commits (required)

This project uses **Scoped Commits** (https://scopedcommits.com/), **not** Conventional Commits.

Format:

```text
<scope>: <description>

[optional body]

[optional trailers]
```

- `<scope>` names the subsystem, area or module touched.
- `<description>` is a short, imperative summary of the change.
- The body and trailers are optional; use the body to explain what and why.
- Do **not** use Conventional Commits type prefixes such as `feat:`, `fix:`, `chore:`,
  `docs:` or breaking-change `!` markers. The scope is a subsystem name, not a change type.
- Keep the summary line under ~72 characters where practical.

### Scopes used in this repository

| Scope | Area |
| --- | --- |
| `app` | Activities, Compose chrome, toolbar, theme, navigation |
| `editor` | Canvas, drawing tools, gestures, selection, undo, viewport |
| `pdf` | PDF reading/writing, annotations, appearance streams, page rendering |
| `vault` | Storage Access Framework, folder/library file operations, library UI |
| `model` | Annotation model, geometry, smoothing and clipping |
| `release` | `release.json`, `CHANGELOG.md`, versioning and `scripts/release.py` |
| `ci` | GitHub Actions workflows and release publishing |
| `tests` | Instrumentation and other tests |
| `build` | Gradle, dependencies, SDK and toolchain configuration |
| `docs` | README, AGENTS.md, CLAUDE.md, screenshots |

### Multiple scopes and special commits

- Prefer a single accurate scope. When a change genuinely spans several areas, either pick a
  broader accurate scope, use a comma-separated list (`editor,pdf: ...`), or use
  `treewide` / `all` / `global` for repository-wide changes.
- Ticket or issue references can follow the scope (`auth (PROJ-123): ...`), go in the body, or
  use a trailer such as `Issue: #12`.
- Merge, revert and other special commits may use git's usual message format.
- Commits made before this convention was introduced are kept as-is.

Examples:

```text
editor: add pinch dead zone for two-finger scrolling
vault: allow renaming notes and folders
editor,pdf: split strokes at hidden page seams
ci: publish release notes from release.json
docs: document scoped commits and the release process
```

## Git pushes

- **Never `git push` unless the user explicitly asks to push.** Commit locally when asked to
  commit, but do not push branches or tags automatically after each commit or at the end of a
  task.

## Versioning, changelog and releases

- **Publish only when explicitly asked.** Never create or push a `v*` tag, run the workflow
  with `publish_release` enabled, or create/edit a GitHub Release unless the user explicitly
  asked to publish a release. Local APK builds, tablet installs, pushes to `main` and CI runs
  are not permission to publish.
- **Always update the changelog while working on a change.** Whenever you implement a
  feature, fix a bug or make any notable change, add or revise a curated bullet in the
  `sections` of the top (current version under development) release entry in `release.json`,
  then run `python3 scripts/release.py changelog`. Include `release.json` and `CHANGELOG.md`
  in the same commit as the change (for example with scope `release`, or a comma-separated
  scope such as `editor,release`). Write bullets for users in plain language; never derive
  them mechanically from the commit message. This keeps the changelog current between
  releases and is **not** permission to bump the version or publish.
- **Do not release per feature.** Plan, implement and test features first; let unreleased
  changes accumulate on `main` and on the tablet until the user asks to cut a release.
  Bumping `version`/`versionCode`, starting a new version entry, tagging and publishing are
  part of preparing an explicitly requested release, not an automatic follow-up to each
  feature.
- `release.json` is the **single source of truth** for the app `version`, `versionCode` and the
  curated changelog. `app/build.gradle.kts` reads the version from it; never hard-code the
  version in Gradle, workflows or scripts.
- `CHANGELOG.md` and GitHub Release notes are generated from `release.json` by
  `scripts/release.py`. Do not edit `CHANGELOG.md` by hand and do not generate user-facing
  changelog entries from commit messages: Scoped Commits are for history, while the changelog
  is curated for users (the Scoped Commits FAQ explicitly recommends against deriving
  changelogs from commit logs).
- To prepare a release (only after the user explicitly asks to publish one):
  1. Update `version` and `versionCode` at the top of `release.json`.
  2. Make sure the top release object matches the new `version` and has a `date` and curated
     `sections` (`Added`, `Changed`, `Fixed`, `Removed`, `Security`, `Documentation`) with
     all accumulated bullet points; add a new release object at the top of `releases` when
     starting a new version.
  3. Run `python3 scripts/release.py changelog` and commit `release.json` + `CHANGELOG.md`
     (for example `release: prepare v0.2.0`).
  4. Publish by pushing a matching tag (`git tag v0.2.0 && git push origin v0.2.0`) or by
     manually running the **Android CI** workflow with `publish_release` enabled.
- CI checks that `CHANGELOG.md` matches `release.json`, rejects a tag whose name does not
  equal `v<version>`, builds the APKs, and publishes the release with the matching
  changelog section as its notes. A manual publish creates the tag if it does not exist.
- Useful commands:
  - `python3 scripts/release.py changelog` — regenerate `CHANGELOG.md`.
  - `python3 scripts/release.py changelog --check` — verify `CHANGELOG.md` is current.
  - `python3 scripts/release.py notes --version 0.1.0` — print release notes for a version.
  - `python3 scripts/release.py version` / `version --field versionCode`.
  - `python3 scripts/release.py check-tag v0.1.0`.

## Build and test

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleDebugAndroidTest
./gradlew :app:lintDebug

adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.zumi.notes.StylusPalmTest \
  com.zumi.notes.test/androidx.test.runner.AndroidJUnitRunner
```

- `scripts/release.py` must stay Python 3 standard-library only (no third-party packages).
- Keep `local.properties` and build outputs out of git.
