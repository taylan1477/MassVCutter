# Mass Video Cutter Tool

> **Batch video trimming with intelligent intro/outro detection, multi-segment Smart Cut, and TrimDB community recipes**

A JavaFX-based desktop application (with headless automation CLI & watch-folder daemon) for automatically detecting and removing intros, outros, cold opens, recaps, and previews from video archives. Perfect for anime series, TV shows, and movie collections.

## ✨ Features

### Currently Implemented (`v1.7.0` Feature Set)
- **Hybrid Auto-Detect Waterfall (`Auto`)** - Prioritized pipeline (`MKV Chapters -> TrimDB -> AniSkip -> Subtitle -> Image Template -> Audio/Scene`) with per-episode source badges
- **MKV Chapter Detection** - Instant (`<100 ms`) `ffprobe` chapter parsing for `OP`, `Opening`, `ED`, `Ending`, and `Preview` markers
- **AniSkip API Bridge** - Resolve MAL IDs via AniList (`AnimeMetadataClient`) and fetch community OP/ED timestamps from AniSkip
- **Audio Analysis (Silence & Anime Mode)** - Volume-based intro/outro detection using FFmpeg `astats` (`VolumeAnalyzer`, `AudioAnalyzer`)
- **Scene Detection** - FFmpeg scene-change and blackframe intro/outro detection (`SceneDetector`)
- **Subtitle Detection** - Parse `.srt` / `.ass` files and embedded subtitle streams for OP/ED cues (`SubtitleDetector`)
- **Image Template Matching & Learning** - 64-bit dHash frame matching (`ImageHashMatcher`) and multi-episode clustering (`TemplateLearner`) wired into `Image Match` mode
- **Multi-Segment Cutting** - Cut arbitrary internal skip segments (`OP`, `ED`, `RECAP`, `PREVIEW`) while preserving Cold Opens and Post-Credits via lossless FFmpeg `concat`
- **Keyframe-Aware Smart Cut (Default ON)** - Re-encodes only the `~1–3s` boundary GOP around cut points while stream-copying the body for frame-accurate, near-lossless trims
- **Non-Destructive Export** - Generate `.edl` (`mpv` / Kodi), Jellyfin Intro Skipper JSON, or MKV Chapter XML without duplicating video files
- **Headless Automation CLI & Watch Folder** - `--headless`, `--input`, `--watch`, `--export`, `--smart-cut` integration for qBittorrent / Sonarr pipelines
- **TrimDB Online Library & Community Hub** - RFC 8252 Google OAuth2 Authorization Code + PKCE (`S256`) loopback login, search/preview/apply recipes, upload/version/merge, 1–5★ ratings, reports, comments, contributor profiles with local avatar upload (`128x128` PNG via `POST /api/users/me/avatar`), ranks, and leaderboards
- **Offline Trim Recipes** - Export/import `.trimrecipe` JSON files with duration + regex episode auto-matching (`EpisodeMatcher`)
- **Modern Desktop UX** - Resizable `SplitPane`, Timeline Zoom (`1.0x–10.0x`), async Thumbnail Strip, Waveform caching, Marker Undo/Redo (`Ctrl+Z`/`Ctrl+Y`), Output Preview, Status Filter, TR/EN i18n, System Tray notifications, and fast (`~1.1s`) MKV `-c:a copy` preview remuxing

- **One-Click Windows Packaging & Dual Launchers (`v1.7.0`)** - Self-contained `jpackage` `.msi` installer & portable `.zip` bundling a slimmed `jlink` Java 23 runtime + portable `ffmpeg`/`ffprobe`, shipping both `MassVideoCutter.exe` (GUI) and `mvc.exe` (console CLI) with `add-to-path.ps1` and automated GitHub Releases CI (`.github/workflows/release.yml`)
- **Pre-v2.0.0 Security Hardening** - Prod secret fail-fast (`JwtTokenService`), hardened Docker Compose (`127.0.0.1` binding + `read_only` + `cap_drop: ALL`), FFmpeg `-protocol_whitelist file,pipe`, symlink/path guards, and SHA-256 verified CI release packaging ([SECURITY_AUDIT_REPORT.md](SECURITY_AUDIT_REPORT.md))

### Upcoming Milestones
> See [RoadtoRelease.md](docs/RoadtoRelease.md) ([Turkish](docs/Gereksiz/T%C3%BCrk%C3%A7e/%5BTR%5DRoadtoRelease.md)) and [TRIMDB_ROADMAP.md](docs/TRIMDB_ROADMAP.md) ([Turkish](docs/Gereksiz/T%C3%BCrk%C3%A7e/%5BTR%5DTRIMDB_ROADMAP.md)) for full details.
- **`v2.0.0`** - Public `$0` free-tier Cloud Deployment (HTTPS + Google OAuth *Publish app*) & TrimDB Web Portal (GitHub Pages)
- **`v3.0.0`** - Next-Gen Desktop Client & Native Playback Engine (**Tauri v2 + embedded `mpv`/`ffmpeg`**; fallback: `libmpv`/`vlcj` in JavaFX)

## 🖼️ UI Overview

```
┌─────────────────────────────────────────────────────────────────┐
│  File  Edit  TrimDB  Help                            [Progress] │
├────────┬─────────────────────────────────────────────┬──────────┤
│        │                                             │          │
│  FILE  │          VIDEO PLAYER                       │ ANALYSIS │
│  LIST  │                                             │   LOG    │
│        ├─────────────────────────────────────────────┤          │
│ METHOD │  [S]▂▄█▃▅█▂▄██▃▅█▂▄█▃▅█▂▄██▃▅█▂▄█[E]      │ ✓ vid1   │
│ Auto   │        START: 01:32     END: 24:00         │ ✓ vid2   │
│ Chapter│  [INTRO] [✂] [⏪▶⏩] [✂] [OUTRO]            │          │
│ Audio  │  [✓ Smart Cut]  [Skip Segments]             │ [TRIM]   │
│ Scene  │                                             │[TRIM ALL]│
└────────┴─────────────────────────────────────────────┴──────────┘
```

## 📦 Tech Stack

| Component | Technology |
|-----------|------------|
| UI Framework | JavaFX 23 |
| Video Processing | FFmpeg & FFprobe |
| Backend Framework | Spring Boot 4 (`trimdb-server`, Java 21 bytecode on Java 25 LTS Docker/CI runtime) |
| Database & Migration | PostgreSQL 15 + Flyway (`V1`–`V5`) |
| Build Tool | Maven |
| Language | Java 23 (Desktop) / Java 21 bytecode & Java 25 LTS runtime (Server) |
| Testing & CI | JUnit 5 (Surefire) + GitHub Actions CI |

## 🚀 Getting Started

### Windows One-Click Install (Recommended for End Users)
1. Download `MassVideoCutter-vX.Y.Z-windows-x64.msi` (or `MassVideoCutter-vX.Y.Z-windows-portable.zip`) from **GitHub Releases** — Java 23 and FFmpeg/FFprobe are bundled, so no extra setup is required.
2. Launch **`MassVideoCutter.exe`** for the desktop GUI, or run `add-to-path.ps1` once inside the install folder to use **`mvc`** (`mvc.exe`) directly from any terminal.

```powershell
# Quick headless preview via mvc.exe
mvc --headless -i "D:\Plex\Anime" --dry-run

# Watch folder automation into Plex library
mvc --watch "D:\Downloads\Anime" -o "D:\Plex\Anime" --smart-cut
```

### Build Package Locally (Windows)
```powershell
pwsh -File scripts/build-windows-package.ps1
```

### Prerequisites (Source / IDE Development)
- Java 23+ with JavaFX
- FFmpeg & FFprobe installed and accessible on `PATH` (or configured in Settings)

### Run Desktop GUI from IDE
1. Open project in IntelliJ IDEA
2. Run `io.github.taylan1477.massvideocutter.Launcher` (or `Main.java`)

### Run Desktop GUI from Terminal
```bash
mvn javafx:run
```

### Run Headless CLI / Watch Folder
```bash
# Show all CLI flags and examples (or run `mvc --help` when packaged)
mvc --help

# Process a directory with Hybrid Auto-Detect + Smart Cut
mvc --headless -i "D:\Downloads\Anime" -o "D:\Plex\Anime" --recursive --smart-cut

# Watch a folder continuously for completed downloads and export non-destructive Jellyfin JSON
mvc --watch "D:\Downloads\Anime" --export jellyfin-json
```

Supported CLI flags (`CliOptions`): `-h`/`--help`, `-v`/`--version`, `--headless`, `-i`/`--input`, `-o`/`--output`, `-w`/`--watch`, `-s`/`--series`, `-r`/`--recursive`, `--smart-cut`, `--no-smart-cut`, `--non-destructive-edl`, `--export <mpv-edl|kodi-edl|jellyfin-json|mkv-chapters>`, `--delete-source`, `--dry-run`, `--process-existing`, `--settle-ms <ms>`.

## 📁 Project Structure

```
src/main/java/io/github/taylan1477/massvideocutter/
├── Launcher.java                       # GUI / Headless CLI entrypoint router
├── Main.java                           # JavaFX application bootstrap
├── cli/
│   ├── CliOptions.java                 # CLI flag parser & usage text
│   ├── HeadlessCliRunner.java          # Batch headless runner
│   └── WatchFolderService.java         # Continuous watch-folder daemon
├── core/
│   ├── HybridAutoDetector.java         # Waterfall auto-detection pipeline
│   ├── ChapterDetector.java            # MKV chapter parser (ffprobe)
│   ├── AudioAnalyzerStrategy.java      # Silence + Anime modes
│   ├── VolumeAnalyzer.java             # Volume-based intro/outro detection
│   ├── SceneDetector.java              # Scene change & blackframe detection
│   ├── SubtitleDetector.java           # .srt / .ass / embedded OP-ED cues
│   ├── ImageHashMatcher.java           # 64-bit dHash reference matcher
│   ├── TemplateLearner.java            # Multi-episode template clustering
│   ├── SegmentCalculator.java          # Multi-segment keep/skip ranges
│   ├── TrimFacade.java / TrimStrategy.java / TrimMethod.java
│   ├── BatchProcessFacade.java / TaskManager.java
│   ├── export/NonDestructiveExporter.java  # .edl, Jellyfin JSON, MKV XML
│   ├── ffmpeg/                         # FFmpegWrapper, SmartCutEngine, MultiSegmentCutter, KeyframeProber, VideoPreviewHelper
│   ├── metadata/                       # AnimeMetadataClient (AniList/MAL), AniSkipClient, SeriesMetadata
│   └── trimdb/                         # TrimDbApiClient, DesktopOAuthHelper, EpisodeMatcher, RecipeApplicationService, TrimStateStore, MarkerUndoManager
├── model/                              # TrimRecipe, EpisodeTrim, SkipSegment, VideoItem, ProcessState
├── ui/                                 # MainController, TimelineControl, PlaybackPreviewController, TrimDbBrowserController, ProfileHubController, EditProfileController, ...
└── util/                               # AppSettings, I18n, TrayNotifier, FFmpegBinaryLoader, VideoFormats, DataSerializer

trimdb-server/                          # Spring Boot 4 + PostgreSQL 15 + Flyway (V1–V5) REST API
├── src/main/java/io/github/taylan1477/trimdb/
│   ├── controller/                     # RecipeController, AuthController, CommentController, ProfileController, LeaderboardController, TelemetryController, HealthController
│   ├── dto/ / entity/ / repository/ / security/ / service/ / exception/
└── src/main/resources/db/migration/    # V1__init.sql .. V5__security_and_avatar_upload.sql
```

---

# 🗺️ Roadmap (2026)

## Group 1: Trimming & Detection Methods 🎬

### Completed ✅
- [x] Manual trim with draggable timeline markers
- [x] Silence-based detection & volume-based anime intro/outro detection (`VolumeAnalyzer`)
- [x] Batch analysis with result caching
- [x] **Scene Detection** - FFmpeg scene change & blackframe detection (`SceneDetector`)
- [x] **Subtitle Detection** - Detect "Opening" / "Ending" markers in `.srt`, `.ass`, and embedded streams (`SubtitleDetector`)
- [x] **Image Matching & Template Learning** - 64-bit dHash reference matching (`ImageHashMatcher`) & multi-episode clustering (`TemplateLearner`)
- [x] **MKV Chapter Detection** - Instant `ffprobe` chapter matching (`ChapterDetector`)
- [x] **AniSkip & Hybrid Auto-Detect Waterfall** - `Chapter -> TrimDB -> AniSkip -> Subtitle -> Image -> Audio/Scene`
- [x] **Multi-Segment Cut, Smart Cut & Non-Destructive Export** - Lossless `concat`, keyframe-aware boundary re-encoding, `.edl`/Jellyfin JSON/MKV XML

### Intentionally Skipped / Future Notes
- [ ] **Audio Fingerprinting** *(Intentionally skipped in favor of lightweight AniSkip + dHash + Audio/Subtitle pipeline)*

---

## Group 2: User Experience (UX) 🎨

### Completed ✅
- [x] Drag & drop file import
- [x] Modern dark theme with orange accents & resizable `SplitPane`
- [x] Waveform caching & detection result caching
- [x] Inspector log with analysis results & detection source badges
- [x] **Settings Panel** - Custom output folder, FFmpeg path, MAL Client ID, Smart Cut defaults
- [x] **Keyboard Shortcuts** - `Space`=play/pause, `S`=set start, `E`=set end, `Ctrl+Z`/`Ctrl+Y`, etc.
- [x] **Advanced ListView & Context Menu Actions** - State-aware list cells, multi-selection, tooltips, batch reset/check
- [x] **Progress Notifications** - System tray notifications for batch completion (`TrayNotifier`)
- [x] **Output Preview** - Modal trimmed result preview (`PlaybackPreviewController`)
- [x] **Undo/Redo** - Marker change history (`MarkerUndoManager`)
- [x] **Timeline Zoom & Thumbnail Strip** - `1.0x–10.0x` zoom & async video frame strip (`ThumbnailGenerator`)
- [x] **List Filtering** - Filter video list by status (Pending, Success, Error, Ignored)
- [x] **Multi-Language (TR / EN)** - Turkish & English localization (`I18n`)

### Planned 📋
- [ ] **JP Language Pack** - Japanese localization
- [ ] **Custom Themes** - Light mode, custom accent colors / Dark Studio visual refresh
- [ ] **Preset Library** - Save/load trim presets per series

---

## Group 3: Developer Experience (DX) 🛠️

### Completed ✅
- [x] Strategy Pattern for trim methods & Facade Pattern for FFmpeg operations
- [x] Centralized exception handling & SLF4J / Logback logging
- [x] **Unit & Integration Tests** - `124` desktop JUnit 5 tests + `24` backend tests
- [x] **CI Workflow** - GitHub Actions Maven build & test pipeline (`.github/workflows/ci.yml`)
- [x] **Changelog & Contributing Guide** - [CHANGELOG.md](docs/CHANGELOG.md) & [CONTRIBUTING.md](docs/CONTRIBUTING.md)
- [x] **One-Click Installer & Release Workflow (`v1.7.0`)** - `jpackage` `.msi`/portable `.zip` + GitHub Releases automation (`.github/workflows/release.yml`)

### Planned 📋
- [ ] **API Documentation** - Complete JavaDoc generation for public APIs
- [ ] **Code Style** - Checkstyle / EditorConfig enforcement

---

## Group 4: TrimDB (Community Trim Database) 🌐

### Completed ✅
- [x] **Offline MVP** - Export/Import JSON `.trimrecipe` files (`skipSegments` `V4`-compatible)
- [x] **Episode Matching** - Duration & regex-based video matching (`EpisodeMatcher`)
- [x] **Backend Server** - Spring Boot 4 + PostgreSQL 15 + Flyway (`V1`–`V5`) + Docker Compose
- [x] **TrimDB Browser UI** - Search, preview, and apply recipes directly inside the app
- [x] **Community Curation** - 1–5 star ratings, download counters, report system, comments, recipe versioning & merge
- [x] **Direct Cloud Upload** - Upload recipes to TrimDB server from Export Dialog & auto-submit prompts
- [x] **User Accounts (Google OAuth2 (PKCE + `state`) + HS256 JWT)** - Loopback OAuth2 PKCE authentication and HS256 JWT tokens
- [x] **Profiles, Ranks & Leaderboards** - `ProfileHubController`, `EditProfileController` (local `128x128` PNG avatar uploads), `RankCalculator` ranks, and creator/trimmer leaderboards

### Planned 📋
- [ ] **Public Cloud Deployment (`v2.0.0`)** - `$0` free-tier hosting + HTTPS + Google OAuth *Publish app*
- [ ] **TrimDB Web Portal (`v2.0.0`)** - Static GitHub Pages catalog, telemetry counter, and downloads
- [ ] **Cloud Storage** - Cloudflare R2 / S3 integration for large-scale recipe archives

---

## 🌐 TrimDB - Community Trim Database

> **Share your trim work. Skip the detection. Instant batch processing.**

TrimDB is a community-powered system where users can share their intro/outro detection results with others. Once someone has processed an entire series, they can upload their "Trim Recipe" so others don't have to analyze at all.

### How It Works

```
CONTRIBUTOR                         CLOUD                          CONSUMER
┌─────────────┐                 ┌──────────────┐               ┌─────────────┐
│ Analyze     │   ──Upload──▶   │   TrimDB     │   ◀──Search── │ Load videos │
│ 1200 eps    │                 │   Database   │               │             │
│             │                 │              │               │             │
│ One Piece   │                 │ ┌──────────┐ │               │ One Piece   │
│ Ep 001-1200 │                 │ │One Piece │ │   ──Apply──▶  │ Ep 001-1200 │
│             │                 │ │@user ⭐4.9│ │               │             │
│ Upload ──────────────────────▶│ │15K down  │ │               │ INSTANT     │
│             │                 │ └──────────┘ │               │ TRIM!       │
└─────────────┘                 └──────────────┘               └─────────────┘
     Hours of work                 Shared once                   Zero analysis
```

### Trim Recipe Structure (JSON via Jackson)

```json
{
  "version": 1,
  "series": "One Piece",
  "description": "Season 1 to Wano Arc",
  "contributor": "@taylan1477",
  "episodes": 1200,
  "recipe": [
    { "ep": 1, "intro": [0, 90], "outro": [1340, 1430], "duration": 1430.5 },
    { "ep": 2, "intro": [0, 92], "outro": [1338, 1428], "duration": 1428.2 }
  ]
}
```

### Episode Matching

User filenames may differ. TrimDB matches episodes by:

| Method | Reliability | Speed |
|--------|-------------|-------|
| Video Duration (±2s tolerance) | High | ⚡ Instant |
| Episode Number (Regex e.g. E01, - 05) | Medium | ⚡ Instant |
| Combined (Duration + Regex) | Very High | ⚡ Instant |

### Features

- **Upload, Version & Merge Recipes** - Share your detection work and merge episode ranges
- **Search & Apply** - Find recipes by series name
- **Auto-Match** - Match your files to recipe episodes automatically
- **Rating & Comments** - Upvote accurate recipes (1–5★) and discuss timings
- **Report Errors** - Flag incorrect timings
- **User Profiles & Hub** - Login via Google, set avatars and bios
- **Gamification** - Earn ranks like "Arşiv Ustası" and compete in creator/trimmer leaderboards

> 📋 **See [TrimDB Implementation Plan](docs/TRIMDB_ROADMAP.md) and [Road to Release](docs/RoadtoRelease.md) for technical details**

---

## 💾 Storage Savings Example

| Series | Episodes | Intro+Outro | Total Saved |
|--------|----------|-------------|-------------|
| One Piece | 1000+ | ~3 min/ep | **~50 hours / 90+ GB** |
| Naruto | 720 | ~2.5 min/ep | **~30 hours / 50+ GB** |
| Ghost in the Shell | 52 | ~3 min/ep | **~3 hours / 5+ GB** |

## 📄 License

MIT License - Free to use and modify.

---

Made with ☕ and JavaFX
