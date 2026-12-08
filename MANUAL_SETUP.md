# Manual Setup Guide (External Secrets, OAuth2 & Docker Deployment)

This guide covers steps that require external credentials or cloud accounts so local development never blocks.

---

## 1. Local Development Without Google OAuth2 Keys (Zero-Config)

1. Start PostgreSQL (if not already running):
   ```powershell
   docker compose -f trimdb-server/docker-compose.yml up -d db
   ```
2. Start `trimdb-server` in `dev` mode (`dev-login` is disabled by default and strictly off in `prod`):
   ```powershell
   $env:JAVA_HOME="C:\Users\taycore\.jdks\jdk-23"
   $env:SPRING_PROFILES_ACTIVE="dev"
   cd trimdb-server
   .\mvnw.cmd spring-boot:run
   ```
3. In MassVideoCutter Desktop:
   - Open **TrimDB -> Account / Sign In...**
   - Use **Dev Quick Login** (email + display name) to obtain a valid signed JWT locally without Google OAuth2 keys.

---

## 2. Configuring Real Google OAuth 2.0 Login

1. Go to [Google Cloud Console](https://console.cloud.google.com/) and create or select a project.
2. Open **APIs & Services -> OAuth consent screen**:
   - Choose **External** (or Internal for Workspace).
   - Add scopes: `openid`, `profile`, `email`.
   - Add your Google account under **Test users** while in Testing status.
3. Open **APIs & Services -> Credentials -> Create Credentials -> OAuth client ID**:
   - Application type: **Web application** (TrimDB Server acts as the OAuth2 confidential client and hands back a signed JWT to the desktop loopback callback).
   - Authorized redirect URIs:
     - Local development: `http://localhost:8081/login/oauth2/code/google`
     - Production: `https://your-domain.com/login/oauth2/code/google`
4. Copy `.env.example` to `.env` (and `trimdb-server/.env`) and set:
   ```env
   GOOGLE_CLIENT_ID=your-actual-client-id.apps.googleusercontent.com
   GOOGLE_CLIENT_SECRET=your-actual-client-secret
   TRIMDB_JWT_SECRET=<generate-at-least-32-random-bytes>
   ```
5. Restart `trimdb-server`. The desktop **Sign in with Google** button will automatically become active.

---

## 3. Running Full Stack with Docker Compose

1. Ensure `trimdb-server/.env` (or root `.env`) exists with your desired credentials.
2. Run:
   ```powershell
   cd trimdb-server
   docker compose up --build -d
   ```
3. Verify health:
   ```powershell
   Invoke-RestMethod -Uri "http://localhost:8081/api/health"
   ```
4. For production deployments, set `SPRING_PROFILES_ACTIVE=prod` (disables `dev-login` and verbose SQL logging) and place a TLS reverse proxy (Caddy/Nginx/Cloudflare) in front of port `8081`.

---

## 4. Future Wave 3 API Keys (MAL / AniList)

- **AniList GraphQL:** Public queries work without a key; optional OAuth client credentials can be placed in `ANILIST_CLIENT_ID`.
- **MyAnimeList (MAL v2):** Register an application at https://myanimelist.net/apiconfig and place the Client ID in `MAL_CLIENT_ID`.
