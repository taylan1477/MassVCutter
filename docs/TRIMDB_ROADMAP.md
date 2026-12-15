# TrimDB Implementation Roadmap

> **Community-Powered Trim Database for Mass Video Cutter**
>
> **Release Schedule (`v1.0.0` -> `v2.0.0` -> `v3.0.0`):** See [RoadtoRelease.md](RoadtoRelease.md) ([Turkish](Gereksiz/%5BTR%5DRoadtoRelease.md)) for the post-`v1.0.0` priority/difficulty matrix, sequential version plan, cloud launch strategy, and `v3.0.0` architecture roadmap.

This document outlines the technical implementation plan for TrimDB - a system that allows users to share and reuse intro/outro detection results across the community.

---

## 🎯 Vision

**Problem:** Detecting intros/outros for 1000+ episodes takes hours of processing time.

**Solution:** Once one user processes a series, they can share their "Trim Recipe" so others can apply the same trim points instantly without any analysis.

---

## 📊 System Architecture

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                            TRIMDB ARCHITECTURE                               │
├─────────────────────────────────────────────────────────────────────────────┤
│                                                                              │
│   ┌─────────────┐         ┌─────────────────┐         ┌─────────────────┐   │
│   │   Client    │◄───────►│   REST API      │◄───────►│   Database      │   │
│   │  (JavaFX)   │  HTTPS  │  (Spring Boot)  │   SQL   │  (PostgreSQL)   │   │
│   └─────────────┘         └─────────────────┘         └─────────────────┘   │
│         │                         │                           │             │
│         │                         │                           │             │
│         ▼                         ▼                           ▼             │
│   ┌─────────────┐         ┌─────────────────┐         ┌─────────────────┐   │
│   │ Local Cache │         │  Auth Service   │         │  File Storage   │   │
│   │  (SQLite)   │         │  (OAuth2/JWT)   │         │   (S3/MinIO)    │   │
│   └─────────────┘         └─────────────────┘         └─────────────────┘   │
│                                                                              │
└─────────────────────────────────────────────────────────────────────────────┘
```

---

## 📦 Data Models

### TrimRecipe (Main Entity)

```java
public class TrimRecipe {
    Long id;
    String seriesName;           // "One Piece"
    String description;          // "Wano Arc", "Season 1", "Episodes 1-100"
    String contributor;          // "@taylan1477"
    String contributorId;        // UUID
    LocalDateTime createdAt;
    LocalDateTime updatedAt;
    int episodeCount;
    double averageRating;        // 0.0 - 5.0
    int downloadCount;
    int reportCount;
    RecipeStatus status;         // PENDING, APPROVED, FLAGGED
    List<EpisodeTrim> episodes;
}
```

### EpisodeTrim

```java
public class EpisodeTrim {
    int episodeNumber;
    String episodeTitle;         // Optional
    double videoDuration;        // For matching (±2s tolerance)
    double introStart;
    double introEnd;
    double outroStart;
    double outroEnd;
}
```

### UserRating

```java
public class UserRating {
    Long recipeId;
    String oderId;
    int rating;                  // 1-5
    String comment;
    LocalDateTime createdAt;
}
```

---

## 🛠️ Implementation Phases

### Phase 1: Local Export/Import (Offline) ✅ Completed

**Goal:** Allow users to export/import trim recipes as JSON files without any backend.

| Task | Priority | Effort |
| ------ | ---------- | -------- |
| Create `TrimRecipe` data model | P0 | 2h |
| Add "Export Recipe" button to UI | P0 | 3h |
| Generate JSON from detection results | P0 | 2h |
| Add "Import Recipe" button | P0 | 3h |
| Parse JSON and apply to loaded videos | P0 | 4h |
| Episode matching by duration | P0 | 3h |
| UI: Import preview dialog | P1 | 4h |

**Deliverable:** Users can share `.trimrecipe` JSON files manually (Discord, GitHub, etc.)

---

### Phase 2: Episode Matching System ✅ Completed

**Goal:** Reliably match user's video files to recipe episodes even with different filenames.

| Matching Method | Implementation | Accuracy |
| ----------------- | ---------------- | ---------- |
| Duration Match | Compare video duration ±2s tolerance | 85% |
| Episode Regex | Extract episode number from filename (e.g., E01, - 05 -) | 80% |
| Combined Score | Weighted combination of Duration + Regex | 99% |

*(Note: Audio Fingerprinting is intentionally skipped to keep the implementation lightweight and fast).*

```java
public class EpisodeMatcher {
    
    public MatchResult match(File videoFile, List<EpisodeTrim> candidates) {
        double duration = getVideoDuration(videoFile);
        int episodeNum = extractEpisodeNumber(videoFile.getName());
        
        // Score each candidate
        for (EpisodeTrim candidate : candidates) {
            double score = 0;
            score += durationMatch(duration, candidate.duration) * 0.5;
            score += episodeMatch(episodeNum, candidate.episodeNumber) * 0.5;
            // ...
        }
    }
}
```

---

### Phase 3: Cloud Backend & Online Library (TrimDatabase) ✅ Completed

**Goal:** Central database where users can share, rate, and reuse trim data online, creating an open-source community library of video trimming data. This allows users to simply download a recipe and trim instantly without analyzing.

- [x] Spring Boot 4 Backend REST API (`RecipeController`, `AuthController`, `TelemetryController`, `CommentController`, `ProfileController`, `LeaderboardController`)
- [x] Flyway Database Migrations (`V1__init.sql`, `V2__users_auth_and_telemetry.sql`, `V3__community_and_gamification.sql`, `V4__multi_segment_skip_ranges.sql`)
- [x] PostgreSQL + API Docker Compose full stack (`trimdb-postgres` + `trimdb-api`, multi-stage `Dockerfile`)
- [x] Security hardening (Rate limiting, Bean Validation, JWT HS256 enforcement, loopback OAuth2 validation)
- [x] Java client integration (`TrimDbApiClient`)
- [x] Desktop UI Browser (`TrimDbBrowserController` & `trimdb_browser.fxml`: auto-popular, health status, Details + comments modal, created date)
- [x] Direct recipe upload via Export Dialog & Auto-Submit prompt
- [x] Community metrics: Download counter, 1-5 star ratings, and reports
- [ ] Public cloud deployment (VPS / Render / Railway / Fly.io + HTTPS + Google OAuth "Publish app")

#### API Endpoints

| Method | Endpoint | Description |
| -------- | ---------- | ------------- |
| `GET` | `/api/recipes?series={name}` | Search recipes by series in the online library |
| `GET` | `/api/recipes/{id}` | Get recipe details and download |
| `POST` | `/api/recipes` | Upload and share a new recipe to the library |
| `PUT` | `/api/recipes/{id}` | Update your recipe |
| `DELETE` | `/api/recipes/{id}` | Delete own recipe |
| `POST` | `/api/recipes/{id}/rate` | Rate a recipe (1-5 stars) to help community curation |
| `POST` | `/api/recipes/{id}/report` | Report incorrect recipe timings |
| `GET` | `/api/recipes/popular` | Top rated and downloaded recipes |

#### Tech Stack

| Component | Technology | Rationale |
| ----------- | ------------ | ----------- |
| JSON Format | **Jackson** | Enterprise standard for open-source Java projects, integrates natively with Spring Boot |
| Backend | Spring Boot 4 | Java ecosystem, easy integration, robust |
| Database | PostgreSQL | Reliable, JSON support for fast queries |
| Auth | OAuth2 (GitHub/Google) | No password management, secure |
| Storage | PostgreSQL JSONB (Initial) -> Cloudflare R2 / S3 (Scaled) | Fast and free scaling |
| Hosting | Render / Railway / Fly.io (Free Tier) | $0 initial cost |

#### Infrastructure Evolution

1. **MVP (0-1000 users):** $0/month. Render (Backend) + Supabase (Database). JSON recipes stored directly in PostgreSQL as `JSONB` for instant retrieval. Users authenticate via OAuth2 (GitHub/Google/Discord) - no password storage.
2. **Growth (1000+ users):** $5-$10/month. Migrate to Hetzner/DigitalOcean VPS. Scale storage to Cloudflare R2 (10GB free tier) if recipe count reaches millions.

---


### Phase 4: Community Features ✅ Completed

| Feature | Description | Priority | Status |
| --------- | ------------- | ---------- | -------- |
| **Rating System** | 1-5 star ratings per recipe | P0 | ✅ Done |
| **Download Counter** | Track popularity | P0 | ✅ Done |
| **Report System** | Flag incorrect timings | P0 | ✅ Done |
| **Comments** | `GET/POST/DELETE /api/recipes/{id}/comments` + Details modal UI | P1 | ✅ Done |
| **Contributor Profiles** | `GET /api/users/{id}` & `PUT /api/users/me` (PII-free public profile) | P1 | ✅ Done |
| **Recipe Versioning** | `PUT/DELETE /api/recipes/{id}`, `GET /versions` history snapshots | P2 | ✅ Done |
| **Merge Recipes** | `POST /api/recipes/merge` combining episode timings | P2 | ✅ Done |
| **Auto-Submit** | Prompt to share after batch auto-detection | P2 | ✅ Done |

#### Community & Marketing Strategy

- **Target Audience:** "Data Hoarders" and anime archivists.
- **Distribution Channels:** Reddit (`r/DataHoarder`, `r/animepiracy`, `r/PleX`, `r/jellyfin`), Discord servers for media servers.
- **Hook:** A simple GIF showing 1000+ episodes being trimmed in 3 seconds using a downloaded recipe.
- **Landing Page:** A sleek, dark-themed website (`massvideocutter.com` or GitHub Pages) demonstrating the tool in action.

---

### Phase 5: User Accounts & Gamification (Auth & Stats) ✅ Completed

| Feature | Description | Priority | Status |
|---------|-------------|----------|--------|
| **Part 1: Auth & Telemetry MVP** | Google OAuth2 + RFC 8252 loopback login, HS256 JWT, `dev-login` gated to `dev` profile, telemetry endpoints & Desktop Login UI | P0 | ✅ Done |
| **Part 2: Rich Profiles & Leaderboards** | `RankCalculator` ranks, `ProfileController`, `LeaderboardController` (creators & trimmers) + Desktop Hub (`ProfileHubController`, `EditProfileController`) | P1 | ✅ Done |

#### Phase 5 Strategy

- **Part 1 (Pre-Launch):** Secure the backend with Google OAuth2. Start collecting valuable telemetry anonymously or tied to basic accounts.
- **Part 2 (Post-Launch Update):** Introduce gamification elements to keep the community engaged, rewarding top contributors with cosmetics and ranks.

---

### Phase 6: Advanced Matching & Desktop UX Polish ✅ Completed

| Feature | Description | Status |
| --------- | ------------- | -------- |
| **Scene Detection** | FFmpeg scene-change / blackframe intro & outro detection (`SceneDetector`, `SceneDetectStrategy`) | ✅ Done |
| **Subtitle Detection** | Parse `.srt` / `.ass` & embedded subtitle streams for OP/ED markers (`SubtitleDetector`) | ✅ Done |
| **Video Hash / Template Learning** | 64-bit dHash frame matcher (`ImageHashMatcher`, `ImageMatchStrategy`) + multi-episode clustering (`TemplateLearner`) | ✅ Done |
| **MAL / AniList Integration** | `AnimeMetadataClient` (AniList GraphQL + optional `MAL Client ID` in Settings) + Export Auto-Fill | ✅ Done |
| **Desktop UX & Performance** | Resizable `SplitPane`, Undo/Redo, Timeline Zoom, Thumbnail Strip, Output Preview, Status Filter, TR/EN i18n, System Tray, fast MKV `-c:a copy` preview (~1.1s) | ✅ Done |
| **DX & Quality** | `MainController` modularized, JUnit 5 Surefire (`108` desktop + `21` backend tests), GitHub Actions CI, Post-Wave-2 Security Audit | ✅ Done |

> **Post-Baseline (`v1.1.0`–`v1.6.0`) Extensions Implemented:** MKV Chapter Detection (`ChapterDetector`), AniSkip API Bridge (`AniSkipClient`), Hybrid Auto-Detect Waterfall (`HybridAutoDetector`), Multi-Segment Cutting + Flyway `V4` (`MultiSegmentCutter`, `SkipSegment`), Keyframe-Aware Smart Cut (`SmartCutEngine`), Non-Destructive Export (`NonDestructiveExporter`), and Headless Automation CLI & Watch Folder (`CliOptions`, `HeadlessCliRunner`, `WatchFolderService`). See [RoadtoRelease.md](RoadtoRelease.md) for details.

---

### Phase 7: Desktop Architecture & Next-Gen Playback Engine (Future Decision)

JavaFX `MediaPlayer` lacks native support for MKV, HEVC/H.265 (10-bit), AV1, Opus, FLAC, and embedded ASS subtitles. While fast stream-copy remuxing (`-c:a copy`) reduced H.264 MKV load time from ~20s to ~1.1s, eliminating remuxing altogether and supporting all modern anime codecs requires one of the two paths below (keeping the Spring Boot `trimdb-server` backend unchanged in both):

| Option | Architecture | Pros | Trade-offs |
|--------|--------------|------|------------|
| **Option A (In-Place Upgrade)** | Keep Java + JavaFX, replace `MediaPlayer` with **`libmpv`** or **`vlcj`** | Zero remux / zero temp files, instant (~0.2s) native playback for MKV, 10-bit HEVC, AV1, and ASS subtitles; preserves 100% of existing Java codebase and tests | Remains JavaFX UI; larger bundled runtime (~100 MB with `jpackage`) |
| **Option B (v2.0 Desktop Rewrite)** | **Tauri v2 (Rust + React/TypeScript)** + embedded **`mpv` / `ffmpeg`** | Lightweight installer (~15–20 MB), low RAM footprint, modern Web/Canvas timeline UX, instant native codec playback; reuses existing Spring Boot `trimdb-server` as-is | Full rewrite of the desktop client & UI |

---

## 🖥️ UI Mockups

### Recipe Browser Dialog

```
┌──────────────────────────────────────────────────────────────────┐
│  TrimDB Browser                                            [X]  │
├──────────────────────────────────────────────────────────────────┤
│  🔍 [Search series name...                           ] [Search] │
├──────────────────────────────────────────────────────────────────┤
│                                                                  │
│  📺 One Piece (Complete)                                        │
│     By: @anime_master  ⭐ 4.9 (1,234 ratings)  📥 15,432        │
│     Episodes: 1-1200  |  Updated: 2026-01-10                    │
│     [Apply to My Videos]  [Preview]  [Details]                  │
│  ─────────────────────────────────────────────────────────────  │
│  📺 One Piece (Wano Arc)                                        │
│     By: @wano_fan  ⭐ 4.7 (342 ratings)  📥 2,341               │
│     Episodes: 890-1088  |  Updated: 2025-12-20                  │
│     [Apply]  [Preview]  [Details]                               │
│                                                                  │
└──────────────────────────────────────────────────────────────────┘
```

### Export Recipe Dialog

```
┌──────────────────────────────────────────────────────────────────┐
│  Export Trim Recipe                                        [X]  │
├──────────────────────────────────────────────────────────────────┤
│                                                                  │
│  Series Name: [One Piece                                     ]  │
│  Description: [Wano Arc - Episodes 890 to 1088               ]  │
│  Your Name:   [@taylan1477                                   ]  │
│                                                                  │
│  Episodes to export: 198                                        │
│  Intro detected: 198 (100%)                                     │
│  Outro detected: 198 (100%)                                     │
│                                                                  │
│  ☐ Upload to TrimDB Online Library (Coming Soon)               │
│                                                                  │
│           [Cancel]  [Export to File]                            │
│                                                                  │
└──────────────────────────────────────────────────────────────────┘
```

---

## 📅 Timeline

| Phase | Status | Target |
| ------- | -------- | -------- |
| Phase 1: Local Import/Export | ✅ Completed | v1.1.0 |
| Phase 2: Episode Matching | ✅ Completed | v1.2.0 |
| Phase 3: Cloud Backend & Docker Stack | ✅ Completed (Cloud Deploy pending) | v2.0.0 |
| Phase 4: Community Features | ✅ Completed | v2.1.0 |
| Phase 5: Auth & Gamification | ✅ Completed | v2.2.0 |
| Phase 6: Advanced Matching & Desktop UX Polish | ✅ Completed | v2.3.0 |
| Phase 7: Next-Gen Playback / Desktop Architecture (Option A: `libmpv`/`vlcj` or Option B: Tauri v2 + `mpv`) | 🚧 Planned | v3.0 |

---

## 🔒 Security Considerations

1. **Rate Limiting** - Prevent spam uploads
2. **Content Moderation** - Review flagged recipes
3. **User Verification** - OAuth login required to upload
4. **Data Validation** - Sanitize all input
5. **HTTPS Only** - All API communication encrypted

---

## 📝 File Format Specification

### `.trimrecipe` File Format (v1)

```json
{
  "version": 1,
  "series": "One Piece",
  "description": "Season 1",
  "contributor": "@taylan1477",
  "created": "2026-04-27T07:00:00Z",
  "episodeCount": 1200,
  "episodes": [
    {
      "ep": 1,
      "title": "I'm Luffy!",
      "duration": 1430.5,
      "intro": { "start": 0, "end": 90 },
      "outro": { "start": 1340, "end": 1430 }
    }
  ]
}
```

---

## 🚀 Getting Started (Development)

### Phase 1 Implementation Order

1. `TrimRecipe.java` - Data model
2. `TrimRecipeExporter.java` - JSON serialization
3. `TrimRecipeImporter.java` - JSON parsing
4. `EpisodeMatcher.java` - Duration-based matching
5. UI dialogs (Export, Import, Apply)

---

*This document will be updated as implementation progresses.*
