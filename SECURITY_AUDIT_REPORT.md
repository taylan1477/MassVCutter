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
- `ProfileController.updateMyProfile`: restricts `avatarUrl` to `^$|^https://.*$` (blocks `javascript:` / `http:` / `file:` schemes).
- `AuthController.startGoogleOAuth`: validates `redirect_uri` via `LoopbackRedirectValidator` (`127.0.0.1` / `localhost` `/callback` only).
- `AuthController.devLogin`: disabled by default (`false`), active only under `dev` profile (`application-dev.yml`), verified `403` in `prod` and default profiles via `DevLoginGatingTest`.
