# CLAUDE.md

## Publishing directive (strict)

**Only publish a version when the user explicitly asks to publish a release.** Never create or
push a version tag (`v*`), run the release workflow with `publish_release`, or create/edit a
GitHub Release unless the user has explicitly requested publishing in that conversation.
Building a local APK, installing it on the tablet, pushing code to `main`, or letting CI run is
**not** permission to publish.

Features should be planned, implemented and tested before publishing. There is no release per
feature: let changes accumulate and become established on `main` and on the tablet, and wait
for an explicit request before bumping the version, tagging or publishing.

**Always keep the changelog current while working.** Whenever you implement a feature, fix a
bug or make any notable change, add or revise a curated bullet in the `sections` of the top
(current version under development) release entry in `release.json`, then regenerate
`CHANGELOG.md` with `python3 scripts/release.py changelog` and commit it with the change.
This is not permission to bump the version or publish.

## Git push directive (strict)

**Never `git push` (branches, tags or anything else) unless the user explicitly asks to push.**
Making a local commit is fine, but do not push automatically after each commit or at the end
of a task. Wait for the user to request a push.

## Commit messages

This project uses **Scoped Commits** (https://scopedcommits.com/), not Conventional Commits.
Format commit subjects as `<scope>: <description>` (for example
`editor: add pinch dead zone for two-finger scrolling`) and never use `feat:` / `fix:` /
`chore:` prefixes. Valid scopes, version/changelog rules and build/test commands are listed in
`AGENTS.md` below.

@AGENTS.md
