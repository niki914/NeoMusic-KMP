---
name: upstream-sync
description: Synchronize NeoMusic-KMP (`kmp` branch) with `upstream/main`, resolve `Core/Netease` and `Core/Lyrics` KMP conflicts, port backend/lyrics deltas to Kotlin, or upgrade `FrontAM` across minor versions.
---
# Upstream Sync

Keep `kmp` aligned with `upstream/main` (`Fab1e2000/NeoMusic`) via guarded `git merge` while confining KMP logic to Kotlin modules and thin Swift adapters.

Read `UPSTREAM_SYNC.md` first for the last synced upstream SHA.

## Golden Path

1. **Fetch and merge upstream**
   - When upgrading `FrontAM` across a minor version (`0.4.x -> 0.5.x`), run this sync first so upstream UI adaptations land before bumping to the fork patch tag.
   - Run `git fetch upstream && git merge --no-commit --no-ff upstream/main` on `kmp` (or a sync branch off `kmp`).

2. **Resolve conflicts deterministically**
   - `NeoMusic/Core/Netease/` and `NeoMusic/Core/Lyrics/`: keep `ours` (thin Swift KMP adapters).
   - `project.yml` and `NeoMusic.xcodeproj/project.pbxproj`: accept upstream targets, deployment target, and versions while preserving `niki914/FrontAM`, local `shared-apple` (`NeoMusicCore`), and `*.kmp` Bundle IDs / App Group. Refresh `Package.resolved` to the target `niki914/FrontAM` tag and stage all three files together.
   - `NeoMusicTests/`: prefer upstream split extension files over stale monolithic `--ours` files; verify no KMP-only test is lost before discarding a monolith, and drop dead tests referencing removed Swift internals.
   - `AGENTS.md`: keep the KMP & dual-fork sections; absorb only new hard verification rules.

3. **Port backend and lyrics deltas to KMP**
   - Extract the semantic delta since the last synced commit:
     ```bash
     git diff <last-synced-sha>..upstream/main -- NeoMusic/Core/Netease/ NeoMusic/Core/Lyrics/
     ```
   - Port every new endpoint, model field, state transition, and lyrics fix into `:music-domain`, `:netease-protocol`, and `:netease-feature` with unit tests.
   - Expose the new surface through the thin Swift adapters in `NeoMusic/Core/Netease/` and `NeoMusic/Core/Lyrics/`.

4. **Verify and record baseline**
   - Run KMP unit tests:
     ```bash
     ./gradlew :music-domain:jvmTest :netease-protocol:jvmTest :netease-feature:jvmTest
     ```
   - Rebuild `NeoMusicCore.xcframework`:
     ```bash
     bash scripts/build-apple-xcframework.sh
     ```
   - Verify the standalone iOS build with `ARCHS=arm64` (the XCFramework simulator slice is arm64-only):
     ```bash
     bash scripts/verify.sh locked
     ```
     (Or `./build-ipa.sh --skip-kmp --clean` for Release IPA packaging.)
   - Update `Last Synced Commit` and `Commit Summary` in `UPSTREAM_SYNC.md` and keep `Package.resolved` staged with `project.yml` / `project.pbxproj`.

## Completion Criteria

- Zero merge conflict markers remain, and `Package.resolved` matches the version declared in `project.yml` and `project.pbxproj`.
- Every semantic delta from `NeoMusic/Core/Netease/` and `NeoMusic/Core/Lyrics/` is ported to Kotlin and bridged cleanly to Swift.
- KMP unit tests pass, `NeoMusicCore.xcframework` is rebuilt, and standalone `arm64` iOS build succeeds against the locked `niki914/FrontAM` version.
- `UPSTREAM_SYNC.md` reflects the merged `upstream/main` SHA.
