# NeoMusic-KMP Plan — Android: Cirro UI × KMP Backend

> **How to use this plan**: This is the durable execution contract for the Android
> implementation. Read it together with `AGENTS.md` (repo rules in `AGENTS.md` win
> on conflicts about process; this plan wins on Android scope and sequencing).
> Execute **at most one phase per main-agent session**. Each phase runs the meat
> loop: `coding → review → fix → QA → PR` (see §7). Phases are dispatched one by
> one from this document; do not start a later phase on top of an unverified one.
>
> **Mandatory Prior-SPEC Routing Gate**: Every phase maintains its own untracked
> spec file under `.tmp/cirro-android/P<N>-SPEC.md` (excluded from git) and
> registers it in **§10 Phase tracker**. Before planning, authoring task files,
> or dispatching any worker for Phase N, the main agent (meat-proxy) **MUST read
> every prior completed `P<k>-SPEC.md` registered in §10** so locked contracts,
> verified file paths, and user decisions carry forward without re-asking or
> drift. Upon completing Phase N, write `.tmp/cirro-android/P<N>-SPEC.md` (with
> handoff notes) and register it in §10.
>
> **Locked preferences (do not re-ask)**
> - Sub-agent model: **Gemini Helium (High)** for built-in research; **`pi` (`magpie/commandcode/meta/muse-ember-1.1:max`) via `gbridge`** for local coding/review.
> - ≤ 3 concurrent workers in flight; target **500–1,500 LOC** per worker task (hard cap **≤ 3,000 LOC** for `pi` subagents).
> - **Single PR ≤ 7,000 LOC** (added+deleted, excluding mechanical vendored copies
>   verified by checksum — those still ship as their own small PRs). Split the
>   phase into multiple PRs when a phase would exceed the budget.
> - Kotlin root package `com.niki914.neomusic`; iOS identifiers stay
>   `com.elsterlee.NeoMusic.kmp` (+`.Widget`, App Group `group.com.elsterlee.NeoMusic.kmp`),
>   display name `NeoMusic`.
> - Persistence: Room KMP `2.7.2` + `androidx.sqlite:sqlite-bundled` `2.5.2` + atomic
>   JSON + `CredentialStore` abstraction (already locked in Phase 1A–1D, unchanged).
> - Push/PR/publish require separate user authorization (`AGENTS.md` rule).

---

## 1. Goal

Phase 1 (1A–1D, done and verified) turned NeoMusic into a KMP project: the NetEase
protocol, business state, persistence and lyrics parsing live in Kotlin
(`:music-domain`, `:netease-protocol`, `:netease-feature`, `:shared-apple`), and iOS
keeps its upstream SwiftUI/audio shell behind a thin adapter in
`NeoMusic/Core/Netease/` + `Core/Lyrics/`.

**This plan covers Phase 2: the Android app.** Android takes Cirro's frontend
(`github.com/niki914/Cirro`, cloned at `~/.repo_next/android/Cirro`, ~680 Kotlin
files / ~106k LOC) as the UI source, **copies** the UI code into
`androidApp/` in this repo (no whole-repo transplant, no Cirro backend), and
replaces everything below the UI with the existing KMP shared layer. Features
that exist in neither the KMP layer nor the iOS app are removed.

Target shape (the user's diagram, made precise):

```
 iOS:     SwiftUI pages ──► Swift @Observable Store (thin adapter, exists)
                              ↕ SKIE: Intent down / State·Effect up
 Android: Compose pages ──► MVIViewModel (thin AndroidX adapter, new)
                              ↕ StateFlow / dispatch
              Shared: KMP MviStore ×7 ──► Gateway (×6 contracts) ──► :netease-protocol
```

- The single source of truth is the KMP store. The Swift store and the Android
  MVIViewModel are the same store wearing two platform faces.
- Android ViewModels **project and forward only**: read a slice of the singleton
  store's `StateFlow`, convert clicks to `Intent`, convert `Effect` to one-shot
  UI events. No per-screen store instances, no new business logic in `androidApp`.
- Cirro's `CirroBackend` interface layer and its three prebuilt `.so` libraries
  are **deleted, not reimplemented**. A temporary stub inside one phase is allowed
  only if that phase's exit gate deletes it. A permanent adapter preserving
  Cirro's Result-style backend abstraction would create a second backend contract
  next to the KMP one — that is exactly what KMP-driven forbids.

## 2. KMP-Driven Guardrails (parity-first)

### 2.1 Source of truth order

1. `:music-domain` models and gateway contracts (64 model types, 55 methods).
2. `:netease-feature` stores (7 stores, ~81 intents) — what UI is allowed to drive.
3. `:netease-protocol` endpoint implementations (~50 NetEase endpoints).
4. iOS Swift implementation — the reference behavior for every business feature.
5. Cirro UI code — the reference look and interaction for Android.
6. Cirro backend (`.so`) — reference only for response shapes during research;
   never a runtime dependency, never a design source.

When 4 and 5 disagree on behavior, iOS behavior wins and Cirro only supplies the
Android interaction idiom. When KMP and iOS disagree, KMP wins (iOS is the adapter).

### 2.2 Parity-first rule (the Sing lesson)

**Before classifying any feature as remove / skip / defer, inventory all three
columns: iOS implementation (exact file paths), KMP coverage (gateway/store/model),
Cirro implementation.** A feature missing on the Android/KMP side is a task to
build, not a reason to drop the feature.

Worked example — Sing (user correction, 2026 session):

| | Mechanism | Where it lives |
|---|---|---|
| iOS | Official accompaniment stream (`accompany=1`) returns a 4-channel file (accompaniment L/R + vocal L/R); `FFmpegStreamPlayer.fourChannelSingAlong` mixes vocal gain in real time; hot-swap with crossfade, failure falls back to original, availability probe + cache | UI/state: `NeoMusic/Features/Player/NowPlayingModel.swift` (`singAlong*`), `NowPlayingTransport.swift` (`applySingAlongInteraction`); engine: `Core/Playback/PlaybackAudioBackend.swift`, `LocalPlaybackEngine.swift`, `StreamingPlaybackDeck.swift`, `Packages/FFmpegAudio/.../FFmpegStreamPlayer.swift` |
| KMP | Already done: `PlaybackGateway.accompanimentStream`, `NeteaseMusicStore.accompanimentStream()`, probe support in `MusicMediaAndReportsController`, accompaniment file naming in `OnlineAudioCacheStore` | `:music-domain`, `:netease-protocol`, `:netease-feature` |
| Cirro | Local ONNX four-stem separation on the normal stereo stream (`playback/sing/`, `SingAudioProcessor`, `libclassic.so` + ONNX runtime) | Android-only technique, different mechanism, same user-facing button |

Decision recorded: **Android aligns to the iOS mechanism** (official accompaniment
+ platform multichannel mixing in a Media3 `AudioProcessor`), reusing Cirro's
button/slider UI only. Not KMP-izing the mixer: take-stream is business (KMP),
mixing is an audio-engine capability (platform shell), same as FFmpeg on iOS.
Sequenced as its own late sub-task (P7), placeholder-disabled from P4.

### 2.3 Unknowns: research first, then ask

If any cell of the parity table is unknown, stop and either (a) research the exact
source files and cite paths, or (b) ask the user with the options spelled out.
Never fill a gap with a recommendation to skip. Known open unknowns are listed in
§9; each phase's task file must resolve its own unknowns before coding starts.

### 2.4 Feature classification outcomes (default mapping)

- **Align-iOS**: exists in iOS → Android adopts the iOS mechanism/behavior.
- **KMP-first**: exists in KMP but iOS has no/poor UI → Android builds the UI the
  KMP way (e.g. QR login: Cirro's QR UI + polling logic, protocol added to KMP,
  iOS later aligns to Android instead of its current WebView).
- **Platform-native**: belongs to the OS shell on both sides (queue/MediaSession,
  mixing, image loading) → implement natively per platform, keep contracts thin.
- **Remove**: absent from both iOS and KMP **and** confirmed with the user.
  Candidates pending P0 parity verification: ListenTogether, Apple Music
  matching/login/TTML, QQ matching, MV (iOS grep: no MV playback found — verify
  in P0 before deleting ~5.6k LOC).

## 3. Business Inventory (from the KMP models outward)

Android does not dock 55 gateway methods; it projects 7 stores. Roughly half the
intents are UI-facing; the rest are cache/sync internals the UI never sees.

| # | Business | KMP surface | iOS counterpart | Android landing | Class |
|---|---|---|---|---|---|
| 1 | Account/session | `NeteaseAccountStore` (8 intents), `AccountGateway`, `CredentialStore` | `Core/Netease` account adapter + WebView login page | QR login (Cirro UI copied), settings account section, cold-start restore | KMP-first (QR, P1) |
| 2 | Playback stream + reporting | `PlaybackGateway` (6), `NeteaseMusicStore` report intents | `Core/Playback` engines + Swift adapters | Cirro Media3 service/queue kept; URL + scrobble from KMP | Platform-native queue, KMP stream |
| 3 | Lyrics | `LyricsGateway` (word-timed/raw), providers in protocol (YRC/LRC + AMLL TTML) | `Core/Lyrics` adapters | Cirro lyrics UI copied, data from `LyricsGateway`; Apple/QQ sources dropped | Align-iOS |
| 4 | Playlists/library/likes | `NeteaseMusicStore` (19 intents), `PlaylistWriteGateway` (7), `CatalogGateway` library methods | Music Swift adapter | `library/`, `detail/` pages, like/subscribe/menu actions | Align-iOS |
| 5 | Home | `NeteaseHomeStore` (7), `homeFeed`/`homeCharts`/`newTracks`/`followedArtistReleases` | Home SwiftUI + integrations | One home only (copy `home/`; drop `explore/` second home) | Align-iOS structure |
| 6 | Search | `NeteaseSearchStore` (12), search/suggest/categories | Search store adapter | Results page only (drop search-browse/discovery page) | Align-iOS |
| 7 | Artist/album | `NeteaseArtistStore` (11); no separate AlbumStore in KMP | Artist integration | `detail/` Artist/Collection screens | Align-iOS |
| 8 | Quality/network prefs | Inside `NeteaseMusicStore` (`SetWifiQuality`, `ApplyNetworkPath`, …) | Music preferences | Settings page + connectivity callback feeding the store | Align-iOS |
| 9 | Downloads | `NeteaseDownloadStore` (16), `downloadSource/downloadTracks` | Download integration + Swift transport | Cirro has no download UI → new page or omit; runtime ports real-or-NoOp decided at P1, UI decided at P7 | Open (§9) |
| 10 | Cache/support stores | `OnlineAudioCacheStore`, avatar/daily-history/report stores | Swift cache adapters | No UI; runtime assembly only (Android dirs) | Assembly |

Platform-only businesses (not in KMP, by design): playback queue + MediaSession
(Cirro's `playback/` is the Android implementation; iOS has its own),
local-library MediaStore scan (exists on iOS in Swift; Android version is new
work, post-P6), image loading (Coil in UI layer), QR code rendering
(zxing on Android — already a Cirro dep; CoreImage on iOS later).

Cirro-only inventories to re-verify at P0 before any deletion: ListenTogether
(~27 files / ~10.5k LOC), Apple/QQ matching (`backend/native/*Matcher`, `lyrics/data`
Apple/QQ sections, `login/AppleMusic*`), MV (`playback/Mv*` ~5.6k LOC),
Sing ONNX engine (`playback/sing/` ~1.5k LOC — UI kept, engine replaced per §2.2),
spectrum (`ClassicAudioAnalyzer` JNI vs iOS `Core/Playback/AudioSpectrumAnalyzer`
— both exist; P0 researches replacement, never keep `libclassic.so` by default),
Dolby/atmos settings, genre/discovery/memory-playlist pages (map to Home blocks
where KMP has data, else drop the page).

## 4. Locked Contracts (P0 freezes these; later phases consume, never renegotiate silently)

1. **Model mapping table**: KMP domain model → Cirro UI model (e.g. `Track → Song`,
   `PlaylistDetail/AlbumDetail/ArtistDetail → CollectionInfo/CollectionDetail`,
   `HomeFeed/HomeBlock → HomeBlock/ContentPage`), written once in P0 as mapper
   signatures in `androidApp`, reused by every page phase.
2. **AndroidRuntime API**: mirrors `NeoMusicAppleRuntime.create(...)` —
   constructs DB (`createFeatureDatabase(context)` already exists in
   `netease-feature/androidMain`), page caches, KV store, gateways, 6 stores +
   audio-cache store, app scope, `close()`. Lives in
   `netease-feature/src/androidMain` (or a `shared-android` umbrella if P0 finds
   a cleaner home; decision recorded in P0 SPEC). Ports injected: `CredentialStore`,
   `DownloadTransport`, `AudioPostProcessor`, `NetworkPathMonitor`,
   `ArtworkCachePort`.
3. **ViewModel pattern**: AndroidX `ViewModel` hosting a **singleton** KMP store
   from the runtime; exposes `StateFlow<State>` (projected/mapped), `dispatch(intent)`,
   `SharedFlow<Effect>` for one-shot events. Skeleton adapted from Zafiro's
   `ComposeMVIViewModel` (`ui-kit`, main branch) — borrow the shape only; do not
   import ui-kit navigation/Logger/theme.
4. **PlaybackConnection API**: Cirro's existing controller-facing surface
   (queue ops, transport, current track/position flows) stays the contract for
   player UI; internals rewire to KMP `stream()`/`accompanimentStream()` and
   report through `NeteaseMusicStore` report intents (exactly one reporting path).
5. **Build alignment**: NeoMusic toolchain wins (protect iOS SKIE):
   Kotlin 2.2.10 / AGP 9.1.1 / compileSdk 37 / minSdk: take max(26 KMP, 28 Cirro)
   per-module after checking Cirro API-28+ usage in P0; `androidApp` gets
   Compose BOM, Media3, Coil, Koin versions added to `gradle/libs.versions.toml`
   at the newest versions compatible with Kotlin 2.2.10. Cirro's
   `cirro.nativeBuild`, JNI tasks, `jniLibs`, and signing wiring are dropped.

## 5. Phases

Each phase: one session, meat loop (§7), exit gate must be green before the next
phase starts. Write scopes are mutually exclusive between phases; shared
convergence files (`settings.gradle.kts`, `gradle/libs.versions.toml`,
`AppModule`/DI, `AndroidManifest.xml`) are edited only by the main agent or in
P0 — workers report needed additions instead of editing them.

### P0 — Contracts & scaffold (main agent, no dispatch)
- Write `.tmp/cirro-android/SPEC.md` + this phase's task file; freeze §4 contracts.
- Parity inventory (§2.2 table) for every Cirro feature in §3's orphan list;
  record remove/align/KMP-first per feature with iOS+KMP+Cirro file paths.
  Unresolved rows become explicit user questions, not assumptions.
- `androidApp` skeleton in this repo: empty Activity, toolchain alignment done,
  `:androidApp:assembleDebug` green, existing KMP tests untouched-green.
- **Exit**: skeleton builds; SPEC + mapping table on disk; zero `.so` references.

### P1 — KMP completion: QR login + Android runtime (~3k LOC)
- Scope: `music-domain`, `netease-protocol`, `netease-feature` only. No UI.
- QR endpoints in protocol (`qr key/create/check`, weapi) behind
  `AccountGateway`; QR polling state machine in `NeteaseAccountStore`
  (waiting/scanned/expired/success → existing `completeLogin` → `CredentialStore`).
  Research first: exact success payload/cookie location (Cirro native layer notes
  the cookie may already sit in the HTTP client's jar — KMP client must keep a
  cookie store and surface `MUSIC_U`).
- AndroidRuntime (§4.2) + Android ports: `CredentialStore` (Android Keystore,
  hand-rolled AES/GCM — no new dependency), `NetworkPathMonitor`
  (ConnectivityManager), `DownloadTransport`/`AudioPostProcessor` real-or-NoOp
  per §9 decision taken before dispatch.
- **Exit**: `commonTest` QR cases (MockEngine: waiting/scanned/expired/success)
  + JVM + `iosSimulatorArm64` suites green; iOS build unaffected; runtime
  cold-start restore covered by test.

### P2 — UI infrastructure vendoring (2 mechanical PRs, checksum-verified)
- P2a: `shapes` (1.0k) + `reorderable` (2.6k) + `kinetic` (6.4k) into
  `androidApp` (as modules or packages per P0). P2b: `com.nevoit.material`
  subset needed by player+list pages (~7k; remaining components arrive with
  their page phase). Every file byte-identical to Cirro at the P0-pinned commit;
  a checksum script is the acceptance test. No business logic, no `.so`.
- **Exit**: both PRs compile in isolation; checksum script green.

### P3 — Playback engine (~5k LOC)
- Scope: `androidApp/playback` only. Copy Cirro `PlaybackService`,
  `PlaybackConnection`, `PlayQueueStore`, `PlaybackStore`, `PlaybackAudioCache`,
  report repository — excluding ListenTogether, MV, Sing engine, pearmesh/vinyl
  (UI polish lands in P4), spectrum analyzer.
- Rewire: track URL via KMP `PlaybackGateway.stream` (through the §4.1 mapper),
  scrobble/listening reports via `NeteaseMusicStore` intents; queue persistence
  stays Cirro-side (platform-native, §3).
- Debug-only harness activity (not in release) to enqueue a fixed track.
- **Exit**: queue store unit tests; real-device smoke: enqueue → play → pause →
  notification/lock-screen controls → kill & restore queue+position.

### P4 — Player UI + lyrics (split P4a/P4b if needed, ~6k total)
- P4a: copy `PlayerScreen`, mini-player, queue panel, palette integration
  (Cirro screens take Cirro `Song`; feed them via §4.1 mapper from KMP state).
  Sing button present but disabled with the §2.2 note; spectrum area fed by a
  no-op/stub analyzer behind the P0-researched replacement interface.
- P4b: copy `lyrics/ui` (+ its model/preparation subset) with data solely from
  `LyricsGateway` (NetEase YRC/LRC + AMLL TTML); Apple/QQ lyric paths omitted.
- **Exit**: real-device checklist — play/pause/seek, next/prev, queue reorder,
  like toggle persists, lyric line highlight + scroll sync, mini↔full transitions.

### P4 II — Player UI Fidelity Recovery (Lesson & Guardrail for P5/P6)
- **Why P4 II exists (permanent warning)**: The initial P4 pass drifted from
  "copy Cirro UI and subtract" into "rewrite from summary" — shrinking
  `PlayerScreen.kt` (2,221 → 829 LOC), `MiniPlayer.kt` (330 → 143 LOC), and
  `QueuePanel.kt` (934 → 403 LOC), dropping Material 3 Expressive `PlayerControls`,
  moving Sing into the 3-icon bottom bar, and replacing `PlayerExpansion.kt`
  shared-element container transform with a crude `alpha + translationY` fade.
  Static review then mistakenly deleted W2's copied `PlayerExpansion.kt` /
  `PlayerUnderlay.kt` / `PlayerCoverCrossfade.kt` as "dead code", and real-device
  visual verification was skipped.
- **Binding Copy-First UI Guardrail (applies to P4 II, P5, P6, P7)**:
  1. **Subtract, never rewrite**: Every Cirro UI screen/animation/control file
     MUST start from `git show 094f8660dbaea17f3039679d564c9be123cbaa16:<path>`
     and strip ONLY the explicit non-scope whitelist (MV, Vinyl, ListenTogether,
     Koin, `CirroBackend`, Sing ONNX, unported P6 sheets). Preserve layout,
     default styles, spring curves, `GraphicsLayer` transitions, and gesture math.
  2. **Fidelity check in Review**: Every UI phase review MUST diff against the
     pinned Cirro reference files for default styles, layout structure, and
     transition pipelines — never delete a copied Cirro animation/visual file as
     "dead code" without verifying why the caller failed to wire it.
  3. **Real-device visual parity gate**: No UI phase is marked Done without
     installing on a real device with realistic cover art + lyrics and visually
     verifying against Cirro.
- **Scope**: Keep P4's verified vendoring, `pearmesh/`, `palette/`, `lyrics/ui`
  engine, pure-Kotlin 2048-pt FFT, `KmpLyricsRepository`, and `PlayerLikeViewModel`.
  Rebuild the player UI shell (`PlayerExpansion`, `PlayerUnderlay`,
  `PlayerPalettePresentation`, `PlayerCoverCrossfade`, `PlayerArtwork`,
  `MiniPlayer`, `PlayerScreen`/`PlayerLayer`, `PlayerControls`, `PlayerSingControl`,
  `QueuePanel`, `PlayerAudioOutput`, `LyricsPanel` wiring, `PlayerHostShell`)
  directly from Cirro `094f8660`.
- **Exit**: Real-device visual & gesture parity confirmed against Cirro (container
  transform expand/collapse, Expressive default transport controls, 3-icon bottom
  bar, floating lyrics Sing placeholder, PearMesh fluid background with real cover,
  synced lyrics + queue reorder).

### P5 — Browse group A: Home + Search (~4k LOC)
- Scope: `home/`, `search/` packages only. One home (iOS-aligned structure:
  recommend feed, charts, new releases from `NeteaseHomeStore` state);
  `explore/` and search-browse pages not copied.
- **Exit**: per page — loading/paging/error/empty/offline-cache/cold-start cases
  pass on device; pull-refresh replaces content.

### P6 — Browse group B: Detail + Library + Settings (~5k LOC)
- Scope: `detail/`, `library/`, `settings/` packages only. Playlist/album/artist
  detail from Music/Artist stores; library lists + writes (like, subscribe,
  playlist create/add) via intents; settings account + quality/network prefs.
- **Exit**: detail→play/album→artist navigation loop; every write survives cold
  restart; quality switch changes obtained stream level.

### P7 — Parity completion & cleanup (deletion-heavy, ~2k net new)
- Sing engine: Media3 multichannel `AudioProcessor`, accompaniment via KMP
  (probe cache parity with iOS `accompanimentCache` behavior), vocal slider live;
  fallback-to-original on failure. Spectrum: land the P0-researched replacement
  or a documented permanent stub.
- Delete everything §2.4 marked Remove (after P0/user confirmation): ListenTogether,
  Apple/QQ matching and login, MV if confirmed absent on iOS, ONNX sing engine,
  unused vendored files, dead entries/menus.
- Decide-and-land: downloads UI (only if §9 says yes), local MediaStore scan
  (only if §9 says yes), applicationId/branding (Cirro license: no bundled icon,
  fork naming rules — personal/noncommercial PolyForm terms; `libncm_android.so`
  license independently forbids backend changes, satisfied by its removal).
- **Exit**: full Phase-2 acceptance on a real device, itemized:
  QR login → home → search → artist/album → background playback + lock-screen
  controls → synced lyrics (+Sing where available) → playlist/favorite writes →
  cold-restart persistence. Shared KMP modules need zero Android-UI hacks.

## 6. Upstream synchronization (unchanged from Phase 1, still binding)

- `upstream` = `Fab1e2000/NeoMusic`; never rewrite `main`; all work on `kmp`
  (default branch) / feature branches merged into `kmp`.
- iOS stays thin-adapter: upstream UI/audio changes merge with conflicts confined
  to `Core/Netease`/`Core/Lyrics` seams; record synced SHA in `UPSTREAM_SYNC.md`;
  port NetEase deltas (`git diff <last-sha>..upstream/main -- NeoMusic/Core/Netease/
  NeoMusic/Core/Lyrics/`) into KMP + `commonTest`. Android additions in P1
  (QR, runtime) are additive in KMP modules and must not touch the iOS seam.
- FrontAM double-fork order and local verification via
  `NeoMusic-Development.xcworkspace` remain as written in `AGENTS.md`.

## 7. Meat dispatch loop (per phase)

1. **Prior SPECs & phase spec first (main agent)**: Read every prior completed
   `.tmp/cirro-android/P<k>-SPEC.md` listed in §10, then author this phase's
   `.tmp/cirro-android/P<N>-SPEC.md` (locked contracts, exact verified file paths
   in NeoMusic/Cirro/Zafiro, phase scope, Feature Discussion Block, handoff
   notes) + `.tmp/cirro-android/tasks/<phase>-<worker>.md` (goal, required read
   paths, writable scope, interface contract, acceptance commands, report
   format). All `.tmp/` spec/task files are excluded from git commits; register
   `P<N>-SPEC.md` in §10.
2. **Coding**: dispatch ≤3 workers with mutually exclusive write scopes; one-line
   dispatch ("read <path>, execute it"). Workers who need a shared convergence
   file report the addition; they do not edit it.
3. **Review**: blank-slate reviewer told to load `skill:reviewing`; max 2 rounds;
   Round 2 (if any) gets no Round-1 findings. Static-only, no builds in workers.
4. **Fix**: ROI-filtered fix list goes back to the same reviewer session when
   alive; nitpicks and theoretical races are dropped by the main agent.
5. **QA (main agent)**: full integration build + targeted tests + device checklist
   for the phase; `scripts/verify.sh` tiers for anything touching the iOS seam.
6. **PR**: one PR per phase slice (≤7k, §header); push/PR only after user
   authorization. Simulator results and real-device results reported separately.

## 8. Reference map (exact anchors — verify before editing)

- KMP contracts: `music-domain/.../domain/gateway/*.kt`, `.../domain/model/*.kt`
- KMP stores: `netease-feature/.../feature/{account,home,music,artist,search,download,cache,mvi}/`
- KMP Android seams: `netease-feature/src/androidMain/.../AndroidFeatureDatabase.kt`,
  `AndroidFileSystem.kt`; Apple runtime to mirror:
  `shared-apple/.../NeoMusicAppleRuntime.kt`
- iOS Sing/spectrum references: §2.2 table; iOS login to be replaced later:
  `NeoMusic/Features/Account/NeteaseLoginPage.swift` (WebView; iOS adopts QR after P1)
- Cirro sources: `~/.repo_next/android/Cirro/app/src/main/java/com/nevoit/cirro/`
  (`backend/` interfaces = response-shape reference only; `playback/`, `lyrics/ui/`,
  `ui/`, `palette/` = copy sources; `com/nevoit/material`, `com/nevoit/kinetic` =
  vendoring sources), pin commit recorded at P0.
- Zafiro MVI skeleton: `~/.repo_next/android/zafiro/ui-kit/.../ComposeMVIViewModel.kt`
  (main); KMP-bridge precedent on branch `origin/feat/kmp`
  (`shared-apple/`, `appleApp/.../ChatStore.swift`) — reference only.

## 9. Open questions (ask the user when the phase reaches them; defaults noted)

1. **Downloads UI in/out for 1.0?** Default: out (ports NoOp in P1, UI only if
   asked). KMP `DownloadStore` is complete; the cost is a brand-new Android page.
2. **Local music scan for 1.0?** Default: out (new MediaStore work on Android;
   iOS has its own Swift scanner). Revisit after P6.
3. **QR success payload**: exact `qr/check` success shape and cookie location —
   research task inside P1, not a user question unless protocol proves ambiguous.
4. **Spectrum replacement**: ExoPlayer FFT tap vs pure-Kotlin FFT vs stub —
   P0 research decides with iOS `AudioSpectrumAnalyzer` behavior as reference.
5. **applicationId/branding for Android**: P7, with Cirro license constraints (§5 P7).
6. **minSdk**: 26 vs 28 — P0 checks Cirro API-28+ call sites and decides.

## 10. Phase tracker

| Phase | Status | SPEC (untracked, read all prior before starting) |
|---|---|---|
| 1A–1D KMP core + iOS rebind | Done (verified; see git history / `UPSTREAM_SYNC.md`) | — |
| P0 Contracts & scaffold | Done (verified) | `.tmp/cirro-android/P0-SPEC.md` |
| P1 QR + Android runtime | Done (verified) | `.tmp/cirro-android/P1-SPEC.md` |
| P2 UI vendoring (2 PRs) | Done (verified) | `.tmp/cirro-android/P2-SPEC.md` |
| P3 Playback engine | Done (verified) | `.tmp/cirro-android/P3-SPEC.md` |
| P4 Player UI + lyrics | Superseded by P4 II (UI rewritten instead of copied from Cirro; backend/FFT/lyrics/vendoring kept) | `.tmp/cirro-android/P4-SPEC.md` |
| P4 II Player UI Fidelity Recovery | Superseded by P4 III (core shell rebuilt from Cirro, pixel-level gaps audited & closed in P4 III) | `.tmp/cirro-android/P4-II-SPEC.md` |
| P4 III P4 Scope Audit & Pixel-Level Alignment | Done (verified via build/tests/static review/real-device `4eb221b8`) | `.tmp/cirro-android/P4-III-SPEC.md` |
| P5 Home + Search | Done (verified via build/tests/static review/real-device `4eb221b8`) | `.tmp/cirro-android/P5-SPEC.md` |
| P5 II P5 Pixel-Level & Interaction Audit and Alignment | Done (verified via build/tests/static review/real-device `4eb221b8`) | `.tmp/cirro-android/P5-II-SPEC.md` |
| P6 Detail + Library + Settings | Done (build/tests/guardrails/2-round static review green; real-device logged-out E2E verified on `4eb221b8`, logged-in QR & pixel-polish handoff to P6 II) | `.tmp/cirro-android/P6-SPEC.md` |
| P6 II P6 Pixel/Interaction Audit & Alignment | Done (build/tests/guardrails/static review green; user real-device accepted) | `.tmp/cirro-android/P6-II-SPEC.md` |
| P6 III P6 Cross-Platform Parity & Visual/Interaction Polish | Done (build/tests/guardrails/blank-slate review green; user real-device accepted) | `.tmp/cirro-android/P6-III-SPEC.md` |
| P7 Parity completion & cleanup | Done (verified via build/tests/guardrails/blank-slate review/real-device acceptance) | `.tmp/cirro-android/P7-SPEC.md` |

---

## Appendix — Feature Discussion (verbatim)

User messages (verbatim, orchestration chatter stripped):

> Swift UI --> Store <--Shared logic--> MVIViewModel <--- Cirro UI
> I don't know if that's possible. I I don't know how's the structure of this thing

> And also the login scanning QR code. I think we could make the iOS version align to Android because this is actually good. On iOS it seems terrible using web view looks terrible

> Sing&频谱是啥？
> 你觉得我们分几期做这个东西？如何验收？我刚刚测了一下Cirro，我感觉其实大体上UI还是非常同构的呀
> 不过确实有很多没啥用的东西比如搜索页的那个东西和它有两个主页感觉不是特别同构我感觉ios版本更好但我感觉我们可以先把播放器搞起，我更倾向于抄代码而不是直接移植

> sing我看ios已经有了呀，没太懂，难道这个代码压在ios层？要不要kmp化？你说的sing是不是那个歌词旁边左边是歌词按钮右边就是sing按钮可以把人声调小的？
> 我想知道我们究竟有多少个业务需要对接的，从kmp的角度出发（因为数据模型就定义在那）我们怎么推进？

> 不，我要你重写PLAN，聚焦于安卓测实现
> 要点：K M P 驱动 | 分歧需要对比ios + 安卓，不懂的要及时去调研或者问用户，就像我刚刚问你sing功能，明明ios也有你却不知道还建议我不做，这是不好的 | phase&meat驱动
> 我将基于PLAN去一个个派发phase

Agreed conclusions (compact):

- Architecture per §1 diagram is feasible and is the target; stores are singletons,
  Android VMs project/forward only. Zafiro `ComposeMVIViewModel` is the skeleton
  reference; Zafiro KMP work lives on branch `origin/feat/kmp`.
- Login: QR scanning becomes the shared KMP flow, iOS aligns to Android; the iOS
  WebView page is retired only after both-platform QR acceptance.
- Sing: iOS mechanism (official accompaniment 4ch) is the reference; business half
  already in KMP; mixing stays platform-native; Android aligns late (P7), button
  placeholder from P4. Spectrum exists on both sides (iOS `AudioSpectrumAnalyzer`,
  Cirro `libclassic` JNI) — replacement researched at P0, `.so` not kept by default.
- Strategy: copy Cirro code (UI/player/lyrics), do not transplant the repo; player
  first; homepage/search-browse duplication dropped in favor of the iOS-aligned
  single home; features absent from both iOS and KMP are removed.
- Business count from KMP: 10 surfaces (§3); Android UI docking starts with
  account, playback, lyrics, then library/home/search/artist in dependency order.
