# Upstream Sync Record

- **Upstream Remote**: `https://github.com/Fab1e2000/NeoMusic.git`
- **Last Synced Commit**: `ea14626` (`ea14626`) — `v0.4.1`
- **Commit Summary**: `更新 SideStore 软件源到 v0.4.1。` (synced with `niki914/FrontAM` `0.5.2`)

## Git Topology Rules

1. `upstream` points to `https://github.com/Fab1e2000/NeoMusic.git`; never rewrite `main`.
2. All KMP and Android development happens on `kmp` (and feature branches merged into `kmp`).
3. Keep upstream UI, navigation, `FrontAM`, `Packages/FFmpegAudio`, `Packages/AudioTags`, `Core/Playback/`, `NeoMusic/App/`, and `NeoMusic/Features/` untouched wherever possible; confine iOS KMP integration to the thin Swift adapter layer replacing `NeoMusic/Core/Netease/` (and optionally `Core/Lyrics/`).

## Diff-Driven Sync Workflow

1. Run `git fetch upstream`.
2. Merge/apply non-NetEase iOS UI and playback changes from `upstream/main`.
3. Inspect the backend delta:
   ```bash
   git diff <last-synced-sha>..upstream/main -- NeoMusic/Core/Netease/ NeoMusic/Core/Lyrics/
   ```
   Port only the semantic delta into KMP `:netease-protocol` / `:netease-feature` and corresponding `commonTest` suites.
4. Update this file (`Last Synced Commit` and `Commit Summary`) with the new upstream SHA once verified.
