# NeoMusic-KMP Plan

> **Session scope rule**: Execute **at most one Sub-Phase (1A / 1B / 1C / 1D / 2) per main-agent session** (onion-layered progression). Keep all specs and phase progress documents durable so every layer can be revisited cleanly.
> **Orchestration**: Load `.agents/skills/meat-proxy/SKILL.md` and `.agents/skills/prompting/SKILL.md` before writing task specs or dispatching workers. Dispatch reviewers with `.agents/skills/reviewing/SKILL.md`.
> **Model preference (locked)**: Use **Gemini Helium (High)** (`Gemini Helium (High)`) for all dispatched subagents (workers, researchers, and reviewers). Do not ask again unless the user changes this preference.
> **Sub-agent sizing discipline (locked)**: Keep **≤ 3 concurrent workers** in flight and target **≤ 1,000 LOC** per worker task. **Never guess details**—research exact NeoMusic upstream and Zafiro files first and cite real source paths in every spec and task file.
> **Naming & Isolation (locked)**:
> - Kotlin root package: `com.niki914.neomusic`
> - iOS App Bundle ID: `com.elsterlee.NeoMusic.kmp` (Widget: `com.elsterlee.NeoMusic.kmp.Widget`, App Group: `group.com.elsterlee.NeoMusic.kmp`) so it installs side-by-side with upstream NeoMusic without overwriting it.
> - iOS App Display Name: stays **`NeoMusic`**.
> - Upstream file paths and Swift symbol names stay untouched wherever possible for low-friction `upstream/main` merges.
> **Persistence (locked)**: Room KMP (`2.7.2`) + `androidx.sqlite:sqlite-bundled` (`2.5.2`) for structured multiplatform storage + atomic JSON snapshots + `CredentialStore` abstraction (matching Zafiro).
> **iOS delivery preference (locked)**: The user does not use Xcode GUI. Deliver testable unsigned IPAs via CLI (`build-ipa.sh` -> `dist/*.ipa`) alongside automated KMP/Xcode verification.

---

## 1. Goal & User Intent (Verbatim)

- **Repository**: Public fork `niki914/NeoMusic-KMP`, default branch `kmp`, remote `upstream` -> `Fab1e2000/NeoMusic`.
- **End Goal**: Refactor NeoMusic into a Kotlin Multiplatform (KMP) project sharing the NetEase backend, lyrics, persistence, and clean MVI business logic across iOS and Android—making **iOS work again first (Phase 1)** because the user daily-drives iOS, then building an **Android Material You Jetpack Compose app (Phase 2)**.

Verbatim user direction:

> My final goal is to make this project KMP. However, I didn't figure it out. How can we synchronize to the upstream because this project is growing it is growing and I wonder how can we make it synchronized because I'm not gonna maintain the swift version I'll keep stealing code from upstream while I maintain the compose version, I don't know how to do that honestly, but I have artificial intelligence to do the work for me.
>
> So the first step would be make this project KMP and to make OS to work again. That's the first step. Second step make the Android version.
>
> You must write down that we need to reference Zafiro but not all of it, because I said, this project is very geek. We take the parts like MEI structure the way we make it clean on compose.
>
> Also, we want to make it possible that we have multiple flavors of IPA and APK in the future. That's a wish. It doesn't necessarily mean we have to achieve this goal, but it just it's just a fantasy. We have different flavor. And we could build multiple product at once. Have different UI interface for example, I could make a material one on Android and the one who tries to copy Apple Music on Android as well with the share MVI logic under the hood which means the data source, yeah, and so go.
>
> Just make it extendable for everything, all the things we consider is extendable and 解耦. That's what we need for to have a future features and different flavors and multi-platforms that's all we need right so you just have to keep this attention is enough.

---

## 2. Architecture & Design Guardrails

### Core Layering (Decoupled, Extendable, UI-Agnostic Shared Brain)

Separate **contracts**, **protocol implementations**, **MVI state**, and **platform shells** so every layer stays decoupled (解耦) and replaceable via thin glue adapters:

1. **`:music-domain` (Contracts & Pure Models, KMP `commonMain`)**
   - Pure, UI-agnostic and protocol-agnostic domain models (`Track`, `Playlist`, `Album`, `Artist`, `HomeShelf`, `LyricDocument`, `PlaybackStream`, `AccountSession`).
   - Clean service/gateway interfaces (`AccountGateway`, `CatalogGateway`, `PlaylistWriteGateway`, `PlaybackGateway`, `LyricsGateway`) with zero EAPI/WEAPI, JSON, `.so`, SwiftUI, or Material concepts leaking into signatures.
   - Pluggable extension seams kept clean from day one:
     - Credential/auth injection decoupled from transport (so QR login or other auth flows plug in alongside WebView cookie login later without touching stores).
     - `LyricsGateway` composed from pluggable `LyricsProvider` strategies (NetEase YRC/LRC + AMLL TTML in Phase 1; additional providers later).
2. **`:netease-protocol` (Default NetEase Implementation, KMP `commonMain`, `jvmAndAndroidMain`, `appleMain`)**
   - **Networking**: **Ktor Client** (`ktor-client-core` + `kotlinx.serialization`) using `ktor-client-okhttp` on Android/JVM and `ktor-client-darwin` (`NSURLSession`) on Apple. Do not use Retrofit.
   - EAPI (AES-128-ECB + MD5) and WEAPI (AES-128-CBC + RSA Raw) encryption behind unified request primitives (`eapiPost` / `weapiPost`), cookie/redirect handling, NCM audio decryption.
   - Implements the `:music-domain` gateway interfaces using NeoMusic's 53 NetEase endpoints, homepage block parser, and AMLL/YRC/LRC lyrics parsers.
3. **`:netease-feature` (Shared MVI Layer, KMP `commonMain`)**
   - Depends **only** on `:music-domain` contracts (never on `:netease-protocol` internals), injected via clean DI/constructor wiring.
   - Clean MVI stores (`State`, `Intent`, `Effect`, `StateFlow` / `SharedFlow`) covering account/session, home feed, library/playlists, artist/album, search, downloads/cache metadata, and playback queue state.
   - Cross-platform persistence (Room KMP + `sqlite-bundled` and/or atomic JSON stores; credentials abstracted for Keychain / Android Keystore).
4. **`:shared-apple` (KMP Apple Umbrella + SKIE)**
   - Exports static `NeoMusicCore.xcframework` (`iosArm64`, `iosSimulatorArm64`; add `macosArm64` only if needed) via `co.touchlab.skie` so Kotlin `Flow` -> Swift `AsyncSequence`, `suspend` -> `async`, `sealed interface` -> Swift `enum`.
5. **Platform Shells (Native UI + Native Audio)**
   - **iOS (`NeoMusic/`)**: Retain upstream `FrontAM` SwiftUI UI, `Packages/FFmpegAudio`, `Packages/AudioTags`, `Core/Playback/AutoMix` (BeatNet CoreML), and local scanner. Connect `NeoMusicCore.xcframework` via a **thin Swift adapter layer**.
   - **Android (`androidApp/`)**: Native Jetpack Compose + Material You (Material 3 Expressive) + Media3/ExoPlayer + foreground media service + WebView login (`MUSIC_U` cookie) + local audio scanner.

### Extensibility & Multi-Flavor Guardrail (Design Discipline, Not Phase 1 Scope)

Do **not** build extra features, extra sources, or multiple flavors in Phase 1. Enforce decoupling so they remain thin-glue additions later:
- **New backends / sources**: Adding new NetEase endpoints (e.g., QR login, recent songs, history daily), wrapping an external bridge via thin glue, or adding another music source requires only implementing `:music-domain` gateways—zero MVI or UI rewrites.
- **Multiple APK/IPA flavors**: Shared MVI `State` / `Intent` / `Effect` represent semantic music state only, letting future flavors (e.g., Android Material You APK + Apple-Music-style Android APK + alternate iOS SwiftUI shells) swap only the UI layer over the exact same KMP core.

---

## 3. Upstream Synchronization Strategy

The user will not manually maintain the SwiftUI/audio frontend long-term and wants to continuously pull upstream (`Fab1e2000/NeoMusic`) improvements with AI assistance. Protect mergeability with three rules:

1. **Git Topology**
   - `upstream` points to `https://github.com/Fab1e2000/NeoMusic.git`; never rewrite `main`.
   - All KMP and Android development happens on `kmp` (and feature branches merged into `kmp`).
2. **Thin Adapter Boundary on iOS (Minimize Blast Radius)**
   - Leave upstream UI, navigation, `FrontAM`, `Packages/FFmpegAudio`, `Packages/AudioTags`, `Core/Playback/`, `NeoMusic/App/`, and `NeoMusic/Features/` untouched wherever possible.
   - Confine KMP integration to a dedicated Swift adapter layer replacing `NeoMusic/Core/Netease/` (and optionally `Core/Lyrics/`) behind existing store/client surfaces and `AppContainer.OnlineBridge`.
   - Result: when `upstream/main` improves UI, `FrontAM`, `FFmpegAudio`, or `AutoMix`, `git merge upstream/main` (or AI-assisted rebase/cherry-pick) lands with near-zero conflicts outside the adapter seam.
3. **Diff-Driven Backend Sync (AI Workflow)**
   - Record the last synced upstream commit SHA in `UPSTREAM_SYNC.md` (create during Phase 1).
   - To sync future upstream NetEase fixes/features:
     1. Run `git fetch upstream`.
     2. Merge/apply non-NetEase iOS UI & playback changes from `upstream/main`.
     3. Inspect `git diff <last-synced-sha>..upstream/main -- NeoMusic/Core/Netease/ NeoMusic/Core/Lyrics/` and port only the semantic delta into KMP `:netease-protocol` / `:netease-feature` + `commonTest`.
     4. Update `UPSTREAM_SYNC.md` with the new SHA.

---

## 4. Reference Baseline: Zafiro (What to Adopt vs Skip)

Reference workspace: `/Users/niki/.repo_next/android/worktrees/zafiro/slot-2` (built on `origin/feat/kmp`).

### Adopt
- **MVI mental model & Android ViewModel base**: `ui-kit/src/main/java/com/niki914/uikit/base/ComposeMVIViewModel.kt` (`Intent`, `State`, one-shot `Effect`; stateless Compose screens reading `State` and sending `Intent`).
- **KMP + SKIE Apple umbrella**: `shared-apple/build.gradle.kts` (`XCFramework` + `co.touchlab.skie`), `docs/tmp/kmp/PRD.md` (target/persistence/logging/DI conventions).
- **Apple SwiftUI <-> KMP bridge pattern**: `appleApp/Zafiro/Features/Chat/Store/ChatStore.swift` + `ChatStore+Observation.swift` (`@MainActor @Observable` Swift store with `State`/`Intent` observing SKIE `AsyncSequence` flows via `for await` and `onEnum(of:)`).
- **Persistence & testing patterns**: Room KMP (`sqlite-bundled`), atomic JSON with `.good` snapshot fallback, fast JVM `commonTest` + Apple target test verification.

### Skip (Out of Scope / Too Geeky)
- Xposed/LSPosed host takeover (`xposed-*`, `BreenoHook`), Shizuku/Root/libterm (`libs/shizuku`, `libs/libterm`), Chaquopy Python runtime, Accessibility screen control (`accessibility/`, `business:screen`).
- Zafiro's Android `ui-kit` LiquidGlass/backdrop stack and custom navigation framework—NeoMusic Android targets clean **Material You (Material 3 Expressive)** with standard Android Compose tooling.

---

## 5. NeoMusic Codebase Baseline (Summary for Fast Start)

Verify exact file contents directly before editing; this baseline captures initial research:

- **Scale**: ~71.8k LOC Swift total (including ~15k+ LOC unit tests).
- **NetEase module**: `NeoMusic/Core/Netease/` has 41 files (~15.9k LOC), cleanly decoupled from UI and audio (**0 imports** of `SwiftUI`, `UIKit`, `AVFoundation`, `Combine`, `CoreData`, `SwiftData`).
  - Core protocol + clients + homepage block parser + models + AMLL lyrics subset is **~5.5k LOC**; the remaining ~10k LOC are SwiftUI-facing `@Observable` `*Store` and cache classes.
  - **53 unique NetEase `/api/...` endpoints** (direct `interface.music.163.com/eapi/...`, `clientlog.music.163.com/eapi/...`, `music.163.com/weapi/...`, plus NOS cover upload and WebView `music.163.com/#` login) + **3 external helpers** (AMLL TTML lyrics on jsDelivr/GitHub raw, release/message endpoints).
  - Apple-specific primitives inside `Core/Netease/`: `CommonCrypto` (AES-ECB/CBC, NCM decryption), `CryptoKit` (MD5/SHA256), `Security` (RSA Raw + Keychain), `SQLite3`, `Network`, `Nuke`, `Observation`.
- **Golden test suite**: `NeoMusicTests/NeteaseAccountClientTests.swift` (3,492 LOC) plus NetEase account, download, NCM, cache, and lyrics tests under `NeoMusicTests/`.
- **iOS integration seam**: `NeoMusic/App/AppContainer.swift` (`OnlineBridge`), `NeoMusic/App/OnlineMusicIntegration.swift`, `HomeMusicIntegration.swift`, `ArtistMusicIntegration.swift`, `DownloadMusicIntegration.swift`.
- **Local Apple toolchain verified**: Xcode 27.3 / iOS 27.3 SDK / Swift 6.4.4 (matches `project.yml` `iOS: "27.0"`).

---

## 6. Onion-Layered Roadmap (Sub-Phases 1A → 1D → 2)

Every Sub-Phase is a self-contained, green-verified layer (≤ 3 concurrent workers, ≤ 1,000 LOC target per worker, exact upstream + Zafiro source anchors). Keep all phase records and `.tmp/` specs durable for revisiting.

### Phase 1A: Gradle KMP Skeleton + `:music-domain` Contracts + Crypto/Transport Foundation
- **Goal**: Establish the 4-module KMP Gradle build (`com.niki914.neomusic`), lock decoupled `:music-domain` contracts and pure models, and implement `:netease-protocol` EAPI/WEAPI crypto + Ktor (`OkHttp`/`Darwin`) transport + NCM audio decryption with golden `commonTest` parity.
- **Status**: Done (Verified — JVM & `iosSimulatorArm64` tests green; `androidMain`, `jvm`, `iosArm64`, `iosSimulatorArm64` compile across all 4 modules; upstream iOS boundary check passed)
- **Workstreams (≤ 3 parallel workers)**:
  1. **Gradle KMP Skeleton**: Root `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, Gradle wrapper (aligned with Zafiro Kotlin `2.2.0` / KSP `2.3.6` / AGP `9.1.1` / Room `2.7.2` / SKIE `0.10.16`), 4 modules (`:music-domain`, `:netease-protocol`, `:netease-feature`, `:shared-apple`) targeting `android`, `jvm`, `iosArm64`, `iosSimulatorArm64`, plus `UPSTREAM_SYNC.md` pinned to `c5a6147`.
  2. **`:music-domain` Contracts & Models**: Pure UI/protocol-agnostic domain models (`Track`, `Playlist`, `Album`, `Artist`, `HomeShelf`, `LyricDocument`, `PlaybackStream`, `AccountSession`, etc.) and pluggable gateway interfaces (`AccountGateway`, `CatalogGateway`, `PlaylistWriteGateway`, `PlaybackGateway`, `LyricsGateway`, `LyricsProvider`, `CredentialStore`).
  3. **`:netease-protocol` Crypto, Transport & NCM**: EAPI (AES-128-ECB + MD5) and WEAPI (AES-128-CBC + RSA Raw) behind `eapiPost`/`weapiPost`, Ktor Client (`OkHttp` on JVM/Android, `Darwin` on Apple), cookie/redirect/header primitives, NCM audio decryption, and golden crypto/signing/NCM `commonTest` vectors ported from `NeoMusicTests/`.
- **Exit Gate**: `./gradlew :music-domain:check :netease-protocol:jvmTest :netease-protocol:iosSimulatorArm64Test` green; iOS Xcode project untouched and intact.

### Phase 1B: `:netease-protocol` Complete Endpoints, Homepage Block Parser & Pluggable Lyrics
- **Goal**: Achieve full backend protocol parity across all 53 NetEase endpoints, homepage block parsing, and pluggable lyrics providers.
- **Status**: Done (Verified — JVM & `iosSimulatorArm64` tests green across `:music-domain` and `:netease-protocol`; `androidMain`, `jvm`, `iosArm64`, `iosSimulatorArm64` compile across all 4 modules; `.githooks` 0 errors/0 warnings; upstream Swift/Xcode files untouched)
- **Workstreams (≤ 3 parallel workers)**:
  1. Account, Library, Playlist Writes, Avatar, Playback Report, Download Client endpoints + `commonTest`.
  2. Catalog, Artist, Album, Search, Song Payload endpoints + `commonTest`.
  3. `NeteaseRecommendPageParser` (+ `+Blocks`) and pluggable `LyricsGateway` (NetEase YRC/LRC + AMLL TTML parser/client) + `commonTest`.
- **Exit Gate**: All 53 endpoints, homepage block parser, and lyrics parsers pass `jvmTest` and `iosSimulatorArm64Test` with parity against `NeteaseAccountClientTests.swift` and lyrics tests.

### Phase 1C: `:netease-feature` KMP MVI Core + Room KMP Persistence
- **Goal**: Implement the UI-agnostic shared MVI layer depending strictly on `:music-domain`, backed by Room KMP (`sqlite-bundled`) and atomic JSON persistence.
- **Status**: Done (Verified — 145/145 `:netease-feature` tests green on both JVM and `iosSimulatorArm64` including Room KMP & `.good` JSON cold-restart tests; `:music-domain`, `:netease-protocol`, `:netease-feature`, `:shared-apple` all green; `.githooks` 0 errors/0 warnings; `check-module-boundaries.py` passed; upstream Swift/Xcode files untouched)
- **Workstreams (≤ 3 parallel workers)**:
  1. Shared KMP `MviStore<Intent, State, Effect>` (mirroring Zafiro's MVI mental model) + Room KMP (`2.7.2`, `sqlite-bundled:2.5.2`) database/entities/DAOs + atomic JSON store + JVM/iOS persistence tests.
  2. MVI Stores Batch 1: Account/Session, Home Feed, Search, Artist/Album Stores + unit tests.
  3. MVI Stores Batch 2: Library/Music (playlists/favorites/writes), Download & Audio Cache orchestration, Queue/Playback Report Stores + unit tests.
- **Exit Gate**: `:netease-feature` `jvmTest` and `iosSimulatorArm64Test` (including cold-restart Room persistence tests) all green.

### Phase 1D: `:shared-apple` SKIE XCFramework + iOS Thin Adapter Rebind + Unsigned IPA
- **Goal**: Export `NeoMusicCore.xcframework` via SKIE, wire thin Swift `@Observable` adapters into `NeoMusic/Core/Netease/` (and lyrics parsing seam) with side-by-side Bundle ID `com.elsterlee.NeoMusic.kmp` (display name `NeoMusic`), and deliver a sideloadable unsigned IPA via CLI.
- **Status**: Done (Verified — `:shared-apple` SKIE static `NeoMusicCore.xcframework` (`iosArm64` + `iosSimulatorArm64`) + `Package.swift` + thin Swift 6 `@MainActor @Observable` adapters in `Core/Netease/` and `Core/Lyrics/{LyricsDocument,LyricsTTMLParser}.swift`; coexistence IDs `com.elsterlee.NeoMusic.kmp` / `.Widget` / `group.com.elsterlee.NeoMusic.kmp`; 0 changes to `App/`, `Features/`, `Core/Playback/`, `Core/Library/`, `Core/LocalMusic/`, `Packages/`; full KMP JVM & `iosSimulatorArm64` tests + `androidMain` & `iosArm64` compiles green; `.githooks` 0 errors/0 warnings; `check-module-boundaries.py` passed; `NeoMusicTests` `TEST BUILD SUCCEEDED`; `./build-ipa.sh` produced unsigned `dist/NeoMusic-0.3.4-b1-release-unsigned.ipa`)
- **Workstreams (2 small waves, ≤ 3 workers each)**:
  - **Wave 1**: `:shared-apple` (`NeoMusicAppleRuntime`, SKIE `NeoMusicCore.xcframework`, `shared-apple/Package.swift` + Swift smoke tests), Xcode/SPM wiring (`com.elsterlee.NeoMusic.kmp`, Widget `com.elsterlee.NeoMusic.kmp.Widget`, App Group `group.com.elsterlee.NeoMusic.kmp`, App Name `NeoMusic`), `scripts/check-module-boundaries.py` update, and root `./build-ipa.sh`.
  - **Wave 2**: Thin Swift `@Observable` adapters replacing `NeoMusic/Core/Netease/` (and lyrics fetch/parse seam) split into 3 domain workers (Account+Home / Music+Artist+Search / Download+Cache+Lyrics), keeping `NeoMusic/App/`, `Features/`, `Core/Playback/`, `LocalMusic/`, `FrontAM`, `FFmpegAudio`, and `AudioTags` minimally touched.
- **Exit Gate**:
  - All KMP `commonTest` suites pass on JVM and `iosSimulatorArm64Test`.
  - `:shared-apple` builds `NeoMusicCore.xcframework` cleanly for `iosArm64` and `iosSimulatorArm64`.
  - `xcodebuild`, `NeoMusicTests`, and `scripts/check-module-boundaries.py` pass cleanly.
  - `./build-ipa.sh` produces unsigned `dist/NeoMusic-*.ipa` ready for side-by-side iPhone acceptance: WebView login -> home feed -> search -> artist/album -> lossless playback via existing `FFmpegAudio` -> synced lyrics -> playlist/favorite mutations -> cold restart persistence.
- **Deferred Follow-up Note (Upstream vs KMP Decision)**:
  - **Concurrent album download list jitter ("LRU-like jumping")**: Root cause verified in upstream `NeoMusic/App/DownloadMusicIntegration.swift:375` (`albumsByID` picks the *max* `record.downloadedAt` per album) + `L572` (`addedOrder` derived from that max timestamp) -> `NeoMusic/Core/Library/LibraryRecentAdditions.swift:48-55` (sorts descending by date). Every newly finished track bumps its album to the top while multiple albums download concurrently. Defer decision to Phase 1D / Phase 2 on whether to submit an upstream Swift PR (switch to earliest `downloadedAt` or stable `collection.createdAt`) and/or enforce a stable enqueue/first-completion sort key in Phase 2 Android library projections.

---

### Phase 2: Android Material You App (Jetpack Compose)

**Goal**: Build a native Android client (`androidApp/`) in Jetpack Compose with Material You (Material 3 Expressive) directly consuming the Phase 1 KMP MVI core.

**Milestones**:
1. **App Shell & Material You Design System**: Material 3 Expressive dynamic color + artwork color extraction, navigation, mini-player + full-screen player + synced lyrics sheet.
2. **Playback & System Integration**: Media3 / ExoPlayer streaming & local playback, foreground `MediaSessionService`, notification/lock-screen controls, audio focus, NCM/cache integration.
3. **Feature Wiring**: Connect Android Compose screens to KMP MVI `StateFlow` / `Intent` / `Effect` (WebView `MUSIC_U` login, home feed, library/playlists, artist/album, search, downloads, local scanner).

**Phase 2 Completion Criteria**:
- `:androidApp:assembleDebug` builds cleanly and passes core Android unit/smoke tests.
- End-to-end verification on Android device/emulator: login -> home feed -> search -> artist/album -> background playback + lock-screen controls -> synced lyrics -> playlist/favorite mutations -> cold restart persistence.
- Shared KMP modules require zero Android UI-specific hacks, keeping multi-flavor expansion intact.
