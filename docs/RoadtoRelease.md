# MassVideoCutter & TrimDB — Road to Release (`v1.0.0` -> `v3.0.0`)

> Comprehensive post-`v1.0.0` engineering roadmap covering Core Video Engine upgrades, TrimDB Ecosystem growth, Zero-Cost Cloud Launch (`v2.0.0`), and the Next-Generation Native Desktop Architecture (`v3.0.0`).
>
> - Previous Foundation & TrimDB Plan: [TRIMDB_ROADMAP.md](TRIMDB_ROADMAP.md)
> - Turkish Mirror: [\[TR\]RoadtoRelease.md](Gereksiz/T%C3%BCrk%C3%A7e/%5BTR%5DRoadtoRelease.md)

---

## Versioning & Milestone Policy

| Major Milestone | Qualification Rule |
|-----------------|--------------------|
| **`v1.0.0` (Completed Baseline)** | Phases 1–6 completed, manual setup verified, desktop smoke-tested (`~1.1s` fast MKV preview), `66` desktop + `19` backend tests passing at baseline. |
| **`v1.1.0` – `v1.7.0` (Implemented in Codebase)** | Steps 1–10 completed in codebase (MKV Chapters, Image Template UI, AniSkip, Hybrid Waterfall, Multi-Segment + Flyway `V4`, Smart Cut, Non-Destructive Export, Profile & Leaderboard Hub UI, Headless CLI & Watch Folder, One-Click `jpackage` `.msi`/portable `.zip` + dual `MassVideoCutter.exe`/`mvc.exe` + `.github/workflows/release.yml`), plus the **Pre-v2.0.0 Security Hardening Sprint** (RFC 8252 PKCE OAuth2, local `128x128` PNG avatar uploads via Flyway `V5`, Java 21 bytecode / Java 25 LTS server runtime); `124` desktop + `24` backend tests. |
| **`v2.0.0` (Next Milestone — Public Launch Release)** | **Every feature in this roadmap EXCEPT the Next-Gen Desktop / Playback Engine** is implemented, deployed to public cloud (`$0` tier + HTTPS), and launched with the TrimDB Web Portal. |
| **`v3.0.0` (Next-Gen Desktop Release)** | Completed **Next-Gen Desktop Client & Native Playback Engine** (**Option B: Tauri v2 + `mpv`/`ffmpeg`** primary target; Option A documented as fallback). |

---

## Current Implementation Status (`v1.7.0` Feature-Complete + Pre-v2.0.0 Security Hardening / `pom.xml` `1.0.0`)

- **Core Engine & Matching:** Lossless FFmpeg stream-copy cutting (`MKV`, `MP4`, `TS`), Multi-Segment cutting (`Cold Open + OP + ED + Post-Credits` via `concat` demuxer), Keyframe-Aware Smart Cut (`SmartCutEngine`, `KeyframeProber`, default ON), Non-Destructive Export (`NonDestructiveExporter`: `.edl`, Jellyfin Intro Skipper JSON, MKV Chapter XML), Hybrid Auto-Detect Waterfall (`HybridAutoDetector`: `Chapter -> TrimDB -> AniSkip -> Subtitle -> Image -> Audio/Scene`), MKV Chapter Detection (`ChapterDetector`), AniSkip API bridge (`AniSkipClient`), Audio Silence/Volume Analyzer, Scene Detection (`SceneDetector`), Subtitle Detection (`SubtitleDetector` `.srt`/`.ass`/embedded), Image Hash & Template Learning (`ImageHashMatcher`, `TemplateLearner`, `ImageMatchStrategy`), AniList/MAL metadata auto-fill (`AnimeMetadataClient` + optional `MAL Client ID` in Settings), and `EpisodeMatcher`.
- **Headless Automation CLI & Watch Folder (`v1.6.0`):** `Launcher` CLI routing (`CliOptions`, `HeadlessCliRunner`, `WatchFolderService`) supporting `--headless`, `--input`, `--watch`, `--series`, `--recursive`, `--smart-cut`/`--no-smart-cut`, `--non-destructive-edl`, `--export`, `--delete-source`, `--dry-run`, `--process-existing`, and `--settle-ms`.
- **One-Click Windows Packaging & Dual Launchers (`v1.7.0`):** `FFmpegBinaryLoader`, dual `jpackage` launchers (`MassVideoCutter.exe` GUI + `mvc.exe` console CLI), local build script (`scripts/build-windows-package.ps1`), PATH helper (`packaging/add-to-path.ps1`), and automated GitHub Releases CI (`.github/workflows/release.yml` with pinned WiX `3.14.1` and SHA-256 verified FFmpeg `7.1.1`).
- **Desktop UX (`JavaFX 23`):** Modularized `MainController`, resizable `SplitPane`, Timeline Zoom (`1.0x–10.0x`), async Thumbnail Strip, Marker Undo/Redo (`Ctrl+Z`/`Ctrl+Y`), modal Output Preview, Status Filter, TR/EN i18n, System Tray notifications, `~1.1s` fast MKV `-c:a copy` preview remuxing, and TrimDB Community Hub (`ProfileHubController`, `EditProfileController` with local `128x128` PNG avatar upload, `RankProgressHelper`).
- **TrimDB Server (`Spring Boot 4` + `PostgreSQL 15`):** `Java 21` bytecode on `Java 25 LTS` Docker/CI runtime, Flyway migrations (`V1`–`V5` including `skip_segments` and local `128x128` PNG `avatar_data` storage), Google OAuth2 + RFC 8252 Authorization Code + PKCE (`S256`) + `state` loopback login, HS256 JWT auth with strict `prod` secret validation, rate limiting, Bean Validation, comments, recipe versioning & merge (`RecipeEpisodeMerger`), profiles/ranks/leaderboards, anonymous telemetry, and hardened Docker Compose stack (`127.0.0.1` binding, `read_only`, `cap_drop: ALL`).
- **Quality & Security:** Post-Wave-2 & Pre-v2.0.0 Full-Stack Security Hardening Audit ([SECURITY_AUDIT_REPORT.md](../SECURITY_AUDIT_REPORT.md)), GitHub Actions CI ([.github/workflows/ci.yml](../.github/workflows/ci.yml)), `124` desktop unit tests + `24` backend integration/security tests.

---

## Master Feature Priority & Difficulty Matrix

| # | Feature | Category | Priority | Integration Difficulty | Prerequisites | Target Version | Status |
|---|---------|----------|----------|------------------------|---------------|----------------|--------|
| 1 | **MKV Chapter Detection** (`ffprobe -show_chapters`) | Core Engine | P0 | Low (1/5) | None (`FFmpegWrapper` / `VideoPreviewHelper` path) | `v1.1.0` | ✅ Done |
| 2 | **Image Template Matching UI Wiring** (`ImageHashMatcher` + `TemplateLearner`) | Core Engine / UI | P1 | Low-Medium (2/5) | Core classes exist (`introImage` / `outroImage` panels) | `v1.1.0` | ✅ Done |
| 3 | **AniSkip API Bridge** (MAL ID -> community OP/ED timestamps) | TrimDB Ecosystem | P0 | Low-Medium (2/5) | `AnimeMetadataClient` + `EpisodeMatcher` | `v1.2.0` | ✅ Done |
| 4 | **Smart Hybrid Auto-Detect Waterfall** (`Chapter -> TrimDB -> AniSkip -> Subtitle -> Image -> Audio/Scene`) | Core Engine | P0 | Medium (3/5) | `v1.1.0` + AniSkip Bridge | `v1.2.0` | ✅ Done |
| 5 | **Multi-Segment Cut** (Cold Open + OP + ED + Post-Credits via lossless `concat` demuxer) | Core Engine | P0 | High (4/5) | Waterfall + Timeline/Recipe model extension | `v1.3.0` | ✅ Done |
| 6 | **Smart Cut** (Keyframe-aware local GOP boundary re-encode + stream-copy body) | Core Engine | P1 | High (4/5) | Multi-segment pipeline (`v1.3.0`) | `v1.4.0` | ✅ Done |
| 7 | **Non-Destructive Export** (`.edl` for `mpv`/Kodi, Jellyfin Intro Skipper JSON, MKV Chapter XML) | Core Engine | P1 | Medium (3/5) | Segment intervals (`v1.3.0`) | `v1.4.0` | ✅ Done |
| 8 | **Desktop Profile, Rank & Leaderboard UI** | TrimDB Ecosystem | P1 | Low (1/5) | Backend `/api/users/*` & `/api/leaderboard/*` ready | `v1.5.0` | ✅ Done |
| 9 | **Headless Automation CLI & Watch Folder** (`--watch`, Sonarr / qBittorrent hook) | Automation | P1 | Medium (3/5) | Final core detection + multi-segment + export (`v1.4.0`) | `v1.6.0` | ✅ Done |
| 10 | **One-Click Installer** (`jpackage` `.msi`/portable `.zip` + bundled JRE/FFmpeg + CI Releases) | Distribution | P0 | Medium (3/5) | Desktop features & CLI finalized (`v1.5.0`, `v1.6.0`) | `v1.7.0` | ✅ Done |
| 11 | **Public Cloud Deployment** (`$0` Free Tier + HTTPS + Google OAuth *Publish app*) | Infrastructure | P0 | Medium (3/5) | Hardened Docker build & production env config | `v2.0.0` | ⏳ Next |
| 12 | **TrimDB Web Portal & Landing Page** (GitHub Pages: recipe browser, hours-saved counter, download) | TrimDB Ecosystem | P1 | Medium (3/5) | Live Public Cloud API (`v2.0.0`) | `v2.0.0` | 📋 Planned |
| 13 | **Next-Gen Desktop Client & Native Playback Engine** (**Option B: Tauri v2 + `mpv`/`ffmpeg`**) | Architecture | P0 (`v3`) | Very High (5/5) *(Fallback Opt. A: 4/5)* | Stable `v2.0.0` API & recipe schema | `v3.0.0` | 🚧 Planned |

---

## Dependency & Release Flow

```mermaid
flowchart TD
    V10["✅ v1.0.0 Baseline"] --> V11["✅ v1.1.0: MKV Chapters + Image Template UI"]
    V11 --> V12["✅ v1.2.0: AniSkip Bridge + Hybrid Waterfall"]
    V12 --> V13["✅ v1.3.0: Multi-Segment Cut (Cold Open/OP/ED)"]
    V13 --> V14["✅ v1.4.0: Smart Cut + Non-Destructive Export"]
    V10 --> V15["✅ v1.5.0: Desktop Profile & Leaderboard UI"]
    V14 --> V16["✅ v1.6.0: Headless CLI & Watch Folder"]
    V15 --> V17["✅ v1.7.0: jpackage Installer, GitHub Releases & Security Hardening"]
    V16 --> V17
    V17 --> V20["⏳ Next — v2.0.0: Cloud Deploy ($0 Tier) + TrimDB Web Portal"]
    V20 --> V30["🚧 v3.0.0: Next-Gen Desktop (Tauri v2 + mpv)"]
```

---

## Sequential Execution Plan (`v1.0.0` -> `v3.0.0`)

### `v1.1.0` — Instant Chapter Detection & Image Template UI ✅ Completed
- **Goal:** Deliver zero-analysis detection when MKV chapters exist and unlock the already-built `ImageHashMatcher` / `TemplateLearner` in the desktop UI.
- **Technical Scope:**
  - Add `ChapterDetector` + `ChapterDetectStrategy` using `ffprobe -show_chapters -of json` to match `OP`, `Opening`, `ED`, `Ending`, `Preview` titles in `<100 ms`.
  - Wire `TrimMethod.IMAGE_MATCH` toggle/action in `MainController`, `menu.fxml`, and `BatchExecutionCoordinator`, using the right-side `introImage` / `outroImage` reference pickers or auto-learning via `TemplateLearner`.
- **Definition of Done:**
  - MKV files with OP/ED chapters populate timeline markers in `<200 ms` with unit tests covering chapter JSON parsing.
  - Selecting two reference frames or batch-learning across episodes applies `ImageHashMatcher` end-to-end without blocking the JavaFX UI thread.

### `v1.2.0` — AniSkip Bridge & Smart Hybrid Auto-Detect Waterfall ✅ Completed
- **Goal:** Give users a single **"Auto Detect"** pipeline that automatically falls back from fastest/exact sources to heuristic signal detection.
- **Technical Scope:**
  - Add `AniSkipClient` (`https://api.aniskip.com/v2/skip-times/{malId}/{episode}?types=op&types=ed`), resolving MAL ID via `AnimeMetadataClient`.
  - Add `HybridAutoDetector` executing in priority order: `MKV Chapters` -> `TrimDB Online Library` -> `AniSkip API` -> `Subtitle Detection` -> `Image Template` -> `Audio + Scene Detection`.
  - Show the detection source badge per episode in the inspector (`[Chapter]`, `[TrimDB]`, `[AniSkip]`, `[Sub]`, `[Audio]`, `[Scene]`).
- **Definition of Done:**
  - Waterfall short-circuits as soon as a high-confidence match is found and degrades cleanly when offline.
  - Mocked HTTP tests verify AniSkip response parsing and fallback ordering.

### `v1.3.0` — Multi-Segment Cutting (Cold Open + OP + ED + Post-Credits) ✅ Completed
- **Goal:** Upgrade from single `[start, end]` retention to cutting arbitrary internal segments (such as a `01:30–03:00` OP after a `00:00–01:30` Cold Open) while keeping lossless speed.
- **Technical Scope:**
  - Introduce `SkipSegment(start, end, SegmentType)` (`OP`, `ED`, `RECAP`, `PREVIEW`) alongside kept ranges in `TrimStateStore`.
  - Add FFmpeg lossless `concat` demuxer command builder (`Split segments` -> `concat -c copy`) when 2+ kept slices exist, retaining single-pass `-ss/-to -c copy` when only outer bounds change.
  - Extend `TrimRecipe` / `EpisodeTrim` and Flyway `V4` migration with optional `skipSegments` JSONB (100% backward-compatible with `v1` recipes).
- **Definition of Done:**
  - Episodes with Cold Open + OP + Main + ED + Post-Credits trim cleanly with no A/V desync and no orphan temporary part files.
  - Both desktop JSON tests and `trimdb-server` Flyway `V4` + DTO validation tests pass.

### `v1.4.0` — Frame-Accurate Smart Cut & Non-Destructive Export ✅ Completed
- **Goal:** Fix keyframe boundary drift (`1–3s` offset in pure `-c copy`) and allow zero-disk-space playback integration for Plex/Jellyfin/mpv power users.
- **Technical Scope:**
  - **Smart Cut:** Probe nearest keyframe around cut points; re-encode only the `~1–3s` boundary GOP matching source video/audio codec parameters (`H.264`/`HEVC`, `AAC`), and `-c copy` the rest before concatenating.
  - **Non-Destructive Export:** Generate `.edl` (`mpv`/Kodi EDL v1), Jellyfin Intro Skipper segment JSON, and MKV XML chapter markers (`mkvpropedit` / `ffmpeg -i metadata` injection) without creating trimmed video copies.
- **Definition of Done:**
  - Smart Cut toggle in UI produces frame-accurate cuts in `<5s` per episode while keeping quality intact.
  - Exported `.edl` and XML/JSON outputs validate against `mpv` EDL specification in unit tests.

### `v1.5.0` — Desktop Profile, Rank & Leaderboard UI ✅ Completed
- **Goal:** Surface existing backend gamification (`/api/users/{id}`, `/api/users/me`, `/api/leaderboard/creators`, `/api/leaderboard/trimmers`) inside the desktop application.
- **Technical Scope:**
  - Add `ProfileHubController` / `profile_hub_dialog.fxml` (safe avatar rendering via `TrimDbApiClient.fetchSafeAvatarBytes`, `RankProgressHelper` rank progress badge, personal uploaded recipes & saved hours, and Top Recipe Creators / Top Trimmers leaderboards accessible from the `TrimDB` menu).
  - Add `EditProfileController` / `edit_profile_dialog.fxml` for updating display name, local `128x128` PNG avatar upload (`POST /api/users/me/avatar`, replacing arbitrary external avatar URLs), and bio.
- **Definition of Done:**
  - Signed-in users can edit bio/avatar from desktop and view live ranks/leaderboards without freezing the UI thread.
  - `FxmlBindingVerificationTest` and `ProfileAndLeaderboardTest` verify all new FXML bindings and helpers.

### `v1.6.0` — Headless Automation CLI & Watch Folder (`Sonarr` / `qBittorrent`) ✅ Completed
- **Goal:** Let media server owners (`r/DataHoarder`, `r/PleX`, `r/jellyfin`) run MassVideoCutter automatically after downloads finish without opening the GUI.
- **Technical Scope:**
  - Add CLI entry routing in `Launcher` via `CliOptions`, `HeadlessCliRunner`, and `WatchFolderService` (`--headless`, `--input`, `--output`, `--watch <dir>`, `--series`, `--recursive`, `--smart-cut`/`--no-smart-cut`, `--non-destructive-edl`, `--export <format>`, `--delete-source`, `--dry-run`, `--process-existing`, `--settle-ms`).
  - Run `HybridAutoDetector` -> trim or non-destructive export (`.edl`, `jellyfin-json`, `mkv-chapters`) automatically as new episodes arrive in watched directories, respecting `.massvideocutter/config.json` settings.
- **Definition of Done:**
  - Running headless CLI on a folder completes batch processing and exits `0` (or stays daemonized cleanly in `--watch` mode) with zero JavaFX toolkit initialization required.

### `v1.7.0` — One-Click Installer (`jpackage`), GitHub Releases & Pre-v2.0.0 Security Hardening ✅ Completed
- **Goal:** Eliminate manual Java 23 or FFmpeg setup for end users with a self-contained Windows installer, and harden both server and desktop stacks prior to public cloud deployment.
- **Technical Scope:**
  - `FFmpegBinaryLoader`, dual `jpackage` launchers (`MassVideoCutter.exe` GUI + `mvc.exe` console CLI), local packaging script (`scripts/build-windows-package.ps1`), PATH helper (`packaging/add-to-path.ps1`), and automated `.github/workflows/release.yml` (pinned WiX `3.14.1` and SHA-256 verified FFmpeg `7.1.1`) producing `.msi` and portable `.zip` artifacts.
  - Pre-v2.0.0 Security Hardening Sprint ([SECURITY_AUDIT_REPORT.md](../SECURITY_AUDIT_REPORT.md)): `JwtTokenService` strict `prod` secret checks, Docker Compose `127.0.0.1` binding + `read_only` + `cap_drop: ALL`, `Java 21` bytecode on `Java 25 LTS` Docker/CI server runtime, RFC 8252 PKCE (`S256`) + `state` OAuth exchange, Flyway `V5` + local `128x128` PNG avatar uploads, FFmpeg `-protocol_whitelist file,pipe` & concat/symlink/path guards, and desktop CVE dependency upgrades.
- **Definition of Done:**
  - Self-contained Windows `.msi` / portable `.zip` builds run both `MassVideoCutter.exe` and `mvc.exe` cleanly, and all `124` desktop + `24` backend security/integration tests pass.

---

### `v2.0.0` — Public Cloud Deployment (`$0` Tier) & TrimDB Web Portal ⏳ Next **(Major Milestone)**
> Reaching `v2.0.0` marks feature completion of every item above + live community launch.

- **Goal:** Take TrimDB from `localhost` to a live public service with `$0/month` initial hosting cost and a public web portal.
- **Technical Scope:**
  1. **Backend & DB Deployment (`$0` Free Tier):**
     - Deploy `trimdb-server` Docker image on **Render / Fly.io / Railway** free tier with `SPRING_PROFILES_ACTIVE=prod` (enforces `dev-login` disabled, strict rate limiting, HTTPS redirect).
     - Provision managed **PostgreSQL** on **Supabase** free tier running existing Flyway `V1`–`V5` migrations.
     - Configure production redirect URI in Google Auth Platform and switch consent screen from *Testing* to **Publish app** (`In production`).
     - Update desktop `DEFAULT_TRIMDB_URL` to the production `https://` endpoint (keeping `localhost` configurable in Settings).
     - **Scale Path (1,000+ daily users):** Documented 1-command migration to a `~$5/mo` VPS (`Hetzner` / `DigitalOcean`) running existing `docker-compose.yml` + `Caddy` automatic TLS reverse proxy.
  2. **TrimDB Web Portal & Landing Page (GitHub Pages):**
     - Static dark-themed site (`React`/`Vite` or lightweight SPA hosted free on GitHub Pages) consuming read-only TrimDB endpoints: searchable recipe catalog, live "Total Hours Saved by Community" telemetry counter, creator/trimmer leaderboards, demo GIF, and `v2.0.0` installer download buttons.
- **Definition of Done:**
  - Public `https://.../api/health` returns `UP`, Google sign-in works for any external Google account without *Test user* listing, and the GitHub Pages portal displays live recipes & telemetry stats.

---

### `v3.0.0` — Next-Gen Desktop Client & Native Playback Engine **(Major Milestone)**
- **Primary Target (`Option B`): Tauri v2 (`Rust` + `React/TypeScript`) + Embedded `mpv` / `ffmpeg`**
- **Fallback Alternative (`Option A`): Keep `Java + JavaFX`, replace `MediaPlayer` with `libmpv` / `vlcj`**

#### Why `v3.0.0` Exists
JavaFX `MediaPlayer` lacks native support for MKV, 10-bit HEVC (H.265), AV1, Opus, FLAC, and styled ASS subtitles. Even with `v1.0.0` fast remux optimization (`~1.1s` for H.264 MKV), eliminating remuxing completely and delivering a modern LosslessCut-grade timeline UI requires replacing the JavaFX `MediaPlayer` layer.

#### Primary Architecture (`Option B — Tauri v2 + mpv`)
- **Backend Preserved 100%:** The existing `Spring Boot` `trimdb-server` REST API, PostgreSQL schema, OAuth2/JWT flow, and TrimDB Web Portal remain untouched.
- **Native Playback & Cutting Core (Rust side):**
  - Embed `libmpv` for instant (`~0.2s`) zero-remux playback across all codecs (10-bit HEVC, AV1, MKV, ASS subtitles, hardware decoding).
  - Port or wrap FFmpeg orchestration (Chapters, AniSkip, Waterfall, Multi-Segment Concat, Smart Cut, Audio/Scene/Subtitle analysis, Watch Mode) in async Rust tasks.
- **Modern Frontend (`React` + `TypeScript`):**
  - Smooth 60 FPS Canvas/WebGL multi-segment timeline, waveform zoom, instant thumbnail strip, keyboard-driven editing, and unified TrimDB Browser / Leaderboard views inside a `~15–20 MB` installer.
- **Fallback Plan (`Option A`):** If Tauri rewrite budget/time shifts, embed `libmpv`/`vlcj` inside the existing JavaFX `v2.0.0` client instead—preserving all Java code while immediately achieving `0.2s` native MKV/HEVC/ASS playback.

- **Definition of Done (`v3.0.0`):**
  - Native playback opens 10-bit HEVC/MKV + styled ASS anime episodes in `<300 ms` with zero temporary preview remux files.
  - Full feature parity with `v2.0.0` (Multi-Segment Cut, Smart Cut, Hybrid Waterfall, TrimDB OAuth2 sync, Profiles/Leaderboards, Headless CLI) verified across automated tests and packaged in `~20 MB` cross-platform builds.

---

## Optional Visual Polish Backlog — Modern Dark Studio UI Refresh (Option 1)

*(Deferred after keeping existing orange/black styling + `SplitPane` layout cleanup in `v1.4.0`.)*

- **Neutral Dark Studio Palette Hierarchy:** Transition surfaces from flat `#1a1a1a` + bright orange saturation everywhere to deeper neutral NLE layers (`#0F1115` canvas, `#161920` panels, subtle `1px` dividers), removing heavy button drop shadows/glows and reserving warm amber (`#F59E0B`) strictly for the primary **`TRIM`** CTA, active tab/selection, and timeline cut markers.
- **Vector Icon System (`SVGPath`):** Replace OS emoji glyphs (`✋`, `✨`, `🔊`, `🎬`, `💬`, `📑`, `🖼`, `✂`) across menus, buttons, and method badges with crisp monochrome JavaFX `SVGPath` icons.
- **Dark Dashed Reference Dropzones:** Replace the legacy light-gray placeholder PNGs (`defintro.png`, `defoutro.png`) with compact dark dashed-border dropzone cards styled to match the studio canvas in `Image` mode.
