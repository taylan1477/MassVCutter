# Security Audit Report (Post-Wave 2 — Strix)

Scope: `trimdb-server` authentication, ownership/IDOR controls, rate limiting, and anonymous telemetry validation.

---

## Findings & Remediations

### 1. [HIGH] Rate-Limit Bypass via Unverified `X-Forwarded-For` Header + Unbounded Bucket Map
- **Location:** `trimdb-server/src/main/java/io/github/taylan1477/trimdb/security/RateLimitingFilter.java`
- **PoC:** Attacker sends arbitrary `X-Forwarded-For: 1.2.3.<n>` headers to evade per-IP throttling (`60 req/min`, `15 write/min`) and grow `ConcurrentHashMap<String, WindowBucket>` without bound.
- **Remediation Applied:**
  - Added `trimdb.rate-limit.trust-proxy` (`false` by default in `application.yml`). `X-Forwarded-For` is ignored unless explicitly enabled behind a trusted reverse proxy.
  - Added `MAX_BUCKET_ENTRIES = 10_000` eviction of expired buckets before inserting new keys.
  - Verified by `RateLimitingFilterTest.ignoresSpoofedXForwardedForWhenTrustProxyIsFalse`.

### 2. [MEDIUM] Anonymous Telemetry Score/Stats Inflation via Loose Upper Bounds
- **Location:** `trimdb-server/src/main/java/io/github/taylan1477/trimdb/dto/TelemetryEventRequest.java`
- **PoC:** Sending `videosTrimmed: 10000` or `secondsSaved: 1e12` / `bytesSaved: Long.MAX_VALUE` on `POST /api/telemetry/events` inflates global telemetry summaries and leaderboard ranks.
- **Remediation Applied:**
  - Tightened `videosTrimmed` to `@Min(1) @Max(500)` per batch.
  - Added `@DecimalMax("864000.0")` on `secondsSaved` and `@Max(1099511627776L)` on `bytesSaved`.
  - Restricted `trimMethod` to `@Pattern(regexp = "^[A-Z0-9_]{1,64}$")`.
  - Verified by `TelemetryIntegrationTest.rejectsInvalidTelemetryPayload`.

### 3. [MEDIUM] JWT Algorithm Header Enforcement (`alg=HS256`)
- **Location:** `trimdb-server/src/main/java/io/github/taylan1477/trimdb/security/JwtTokenService.java`
- **Remediation Applied:** `verifyToken` decodes and asserts JWT header `"alg"` equals `"HS256"` before accepting claims, in addition to constant-time `MessageDigest.isEqual` HMAC verification and `exp` checking.

### 4. [INFO / VERIFIED] Ownership, IDOR, Redirect & PII Controls
- `RecipeController.updateRecipe` & `deleteRecipe`: require authenticated `ownerUserId == user.id()` or `ROLE_ADMIN` (`403 Forbidden` otherwise; legacy null-owner recipes cannot be edited by regular users).
- `CommentController.deleteComment`: requires `comment.userId == user.id()` and checks `comment.recipeId.equals(recipeId)` (`403`/`404`).
- `ProfileController.getPublicProfile`: returns `PublicProfileDto` without `email` or `googleSub`.
- `ProfileController.updateMyProfile`: restricts `avatarUrl` to relative `/api/users/{id}/avatar` or `https://lh3.googleusercontent.com/...` (arbitrary external image URLs eliminated via local avatar upload `POST /api/users/me/avatar`).
- `AuthController.startGoogleOAuth`: validates `redirect_uri` via `LoopbackRedirectValidator` (`127.0.0.1` / `localhost` `/callback` only, rejecting userinfo).
- `AuthController.devLogin`: disabled by default (`false`), active only under `dev` profile (`application-dev.yml`), verified `403` in `prod` and default profiles via `DevLoginGatingTest`.

---

# Pre-v2.0.0 Full-Stack Security Hardening Audit

Scope: Full audit prior to public cloud launch (`trimdb-server`, Desktop JavaFX app, FFmpeg/CLI engine, local OAuth2, and GitHub Actions CI/CD).

## Summary of Remediations Applied

### 1. [CRITICAL] Production Secret & Database Exposure (`trimdb-server`)
- **`JwtTokenService` Startup Validation (`prod`):** Rejects blank, `< 32`-byte, and known dev/placeholder secrets (`IllegalStateException` in `prod`); `application-prod.yml` requires `${TRIMDB_JWT_SECRET}` with no fallback. Verified in `JwtTokenServiceTest.rejectsWeakOrDefaultSecretInStrictProdMode`.
- **Docker Compose & PostgreSQL Hardening (`trimdb-server/docker-compose.yml`):** Removed `0.0.0.0:5432` public DB binding (now `127.0.0.1:5432:5432`), bound API to `${BIND_ADDR:-127.0.0.1}`, defaulted `SPRING_PROFILES_ACTIVE` to `prod`, required `POSTGRES_PASSWORD` & `TRIMDB_JWT_SECRET` via `:?`, dropped container capabilities (`cap_drop: ALL`, `no-new-privileges:true`, `read_only: true`), and upgraded Docker runtime to **Java 25 LTS** (`eclipse-temurin:25-jre-alpine`).

### 2. [HIGH] Backend Auth, PKCE, Proxy Rate Limiting, & Recipe Bounds (`trimdb-server`)
- **`dev-login` Fail-Closed & Account Protection (`AuthController`):** Default flag switched to `false`, startup fails if enabled under `prod`, and `dev-login` refuses (`409 CONFLICT`) to overwrite accounts bound to real Google OAuth (`googleSub` not prefixed with `dev:`).
- **RFC 8252 OAuth2 Authorization Code + PKCE (`DesktopOAuthCodeStore`, `OAuth2LoginSuccessHandler`, `DesktopOAuthHelper`):** Replaced URL-transmitted JWT (`?token=...`) with a single-use 60s opaque `code` + S256 `codeVerifier` backchannel `POST /api/auth/exchange` + 256-bit anti-CSRF `state` nonce + IPv4 loopback binding + `Cache-Control: no-store` / `Referrer-Policy: no-referrer` headers. Backend `HttpSession` is invalidated immediately and `SecurityContextHolder` cleared after issuing the code; email linking now requires `email_verified=true`.
- **Reverse-Proxy Rate Limiting & Exception Redaction (`RateLimitingFilter`, `application-prod.yml`, `GlobalExceptionHandler`):** Uses rightmost proxy-appended IP (`CF-Connecting-IP` / `X-Real-IP` / last `X-Forwarded-For` entry) when `trust-proxy=true`, added `server.forward-headers-strategy: native`, strict session cookie flags, catch-all `@ExceptionHandler(Exception.class)` without stacktrace/message leakage, and Flyway `V5` fixing `trim_recipes.description` (`VARCHAR(1000)`).
- **Recipe Merge Ownership & Query Bounds (`RecipeController`, `TrimRecipeRepository`):** Enforces authentication on `POST /api/recipes` & `/merge`, forces `version = 1` & server-derived `contributor`, verifies recipe ownership across all merged source recipes (`403` otherwise), enforces `>= 2` distinct sources & `<= 5000` episodes, and bounds list/popular queries.

### 3. [HIGH] Local Avatar Upload Replacing External URLs (SSRF / IP Leak Elimination)
- Added `POST /api/users/me/avatar`, `DELETE /api/users/me/avatar`, and `GET /api/users/{id}/avatar` with Flyway `V5` storage, strict `256 KB` cap, `ImageIO` PNG re-encoding (`128x128`), and `X-Content-Type-Options: nosniff`.
- Desktop `EditProfileController` & `ProfileHubController` now pick local images via `FileChooser` and fetch community avatars exclusively through `TrimDbApiClient.fetchSafeAvatarBytes(...)` (`Redirect.NEVER`, 5s timeout, 512 KB cap, `/api/users/{id}/avatar` or `lh3.googleusercontent.com` only).

### 4. [HIGH] Desktop FFmpeg, CLI, WatchFolder, & Dependency CVEs
- **`FFmpegBinaryLoader`:** Removed untrusted `user.dir` (`CWD`) lookup to prevent local binary hijacking.
- **FFmpeg Command & Subprocess Hardening:** Added `-protocol_whitelist file,pipe` on FFmpeg/ffprobe invocations; removed `-safe 0` from `MultiSegmentCutter.buildConcatCommand` and rejected newlines/null bytes in `formatConcatListFile` using relative slice filenames; validated `ext`, `pixFmt`, and `frameRate` in `SmartCutEngine`; added timeouts and `destroyForcibly()` cleanup in `VolumeAnalyzer`; moved `VideoPreviewHelper` cache into private per-process `Files.createTempDirectory("mvc-preview-")`.
- **CLI / WatchFolder / File I/O:** Rejected symlinks (`LinkOption.NOFOLLOW_LINKS`, `Files.isSymbolicLink`), verified `watchDir` path containment, guarded `--delete-source` with `Files.isSameFile` + output duration probing, wrote `AppSettings` config atomically with `0600` POSIX permissions, cleared auth tokens in `SettingsController` when changing TrimDB origin, and rejected path separators/`..` in `FileListCoordinator` rename.
- **Desktop CVE Upgrades (`pom.xml`):** Upgraded `logback-classic` (`1.5.6 -> 1.5.18`), `slf4j-api` (`2.0.13 -> 2.0.17`), and `jackson` (`2.17.0 -> 2.18.3`).

### 5. [HIGH / MEDIUM] CI/CD & Supply Chain (`.github/workflows/*`, `scripts/*`, `packaging/*`)
- Removed PowerShell expression injection from `.github/workflows/release.yml` (all inputs/refs via `env:` + strict semver regex), split build & publish jobs (`permissions: contents: read` vs `contents: write`), pinned `wixtoolset@3.14.1`, and pinned FFmpeg `7.1.1` download with explicit SHA-256 verification (`04861d3339c5ebe38b56c19a15cf2c0cc97f5de4fa8910e4d47e5e6404e4a2d4`).
- Hardened `scripts/build-windows-package.ps1` (parameter validation, removed hardcoded local user paths, BOM-less `SHA256SUMS.txt`) and `packaging/add-to-path.ps1` (preserves `REG_EXPAND_SZ`, validates `mvc.exe`).
- Untracked `trimdb-server/spring-boot.log` and expanded `.gitignore` secret/log exclusions.

### 6. [HIGH] Follow-Up Hardening (Final 2 Open HIGH Items Closed)
- **Authenticated & Deduplicated Ratings, Reports, Downloads, and Telemetry (`SecurityConfig`, `RecipeController`, `TelemetryController`, `TelemetryEventRequest`, `V6__recipe_votes_and_reports.sql`, `TrimDbApiClient`):**
  - `POST /api/recipes/{id}/rate` and `POST /api/recipes/{id}/report` now require JWT authentication (`401` otherwise). Flyway `V6` enforces one rating per `(recipe_id, user_id)` (updating score recalculates `ratingSum` without inflating `ratingCount`) and one report per `(recipe_id, user_id)` (`409 ALREADY_REPORTED` on duplicate).
  - `POST /api/recipes/{id}/download` excludes recipe owner self-downloads and deduplicates repeat downloads within a 1-hour window.
  - `TelemetryEventRequest` / `TelemetryController` enforce `videosTrimmed <= 200`, `secondsSaved <= 120000.0`, `bytesSaved <= 200 GiB`, cross-field `secondsSaved <= videosTrimmed * 600.0`, and a 24h per-account cap of `500` videos (`429 TELEMETRY_DAILY_CAP`), verified in `CommunityAndVersioningIntegrationTest` and `TelemetryIntegrationTest`.
  - Desktop `TrimDbApiClient.rateRecipe` and `reportRecipe` now throw explicit `IOException` messages for `401`/`409`/server errors instead of logging silently.
- **`AudioAnalyzer` Silence-Detect Timeout & Deadlock Prevention (`AudioAnalyzer`, `AudioAnalyzerTest`):**
  - Added background stdout draining, defensive number parsing, and a `ScheduledExecutorService` watchdog (`DEFAULT_TIMEOUT_MILLIS = 180_000L`) calling `destroyForcibly()` and throwing `TimeoutException` if `ffmpeg` hangs, verified by `AudioAnalyzerTest`.

