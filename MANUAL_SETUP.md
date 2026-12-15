
# Manuel Kurulum Rehberi (Harici Gizli Anahtarlar, OAuth2 ve Docker Dağıtımı)

Bu rehber, yerel geliştirmeyi bloklamadan harici kimlik bilgileri veya bulut hesapları gerektiren kurulum adımlarını açıklar.

---


## 1. Google OAuth2 Anahtarı Olmadan Yerel Geliştirme (Sıfır Konfigürasyon)

1. PostgreSQL'i başlatın (halihazırda çalışmıyorsa):

   ```powershell
   docker compose -f trimdb-server/docker-compose.yml up -d db
   ```

1. `trimdb-server` sunucusunu `dev` profiliyle başlatın (`dev-login` varsayılan olarak kapalıdır ve `prod` ortamında kesinlikle devre dışıdır):

   ```powershell
   $env:JAVA_HOME="C:\Users\taycore\.jdks\jdk-23"
   $env:SPRING_PROFILES_ACTIVE="dev"
   cd trimdb-server
   .\mvnw.cmd spring-boot:run
   ```

1. MassVideoCutter masaüstü uygulamasında:
   - **TrimDB -> Account / Sign In...** menüsünü açın.
   - Google OAuth2 anahtarları olmadan yerel olarak geçerli ve imzalı bir JWT almak için **Dev Quick Login** (e-posta + görünen ad) seçeneğini kullanın.

---


## 2. Gerçek Google OAuth 2.0 Girişini Yapılandırma

5. [Google Cloud Console](https://console.cloud.google.com/) adresine gidin ve bir proje oluşturun veya mevcut projenizi seçin.
6. **APIs & Services -> OAuth consent screen** bölümünü açın:
   - **External** (veya Workspace için Internal) seçeneğini işaretleyin.
   - Şu scope'ları ekleyin: `openid`, `profile`, `email`.
   - Uygulama Testing durumundayken kendi Google hesabınızı **Test users** altına ekleyin.
7. **APIs & Services -> Credentials -> Create Credentials -> OAuth client ID** bölümünü açın:
   - Uygulama türü: **Web application** (TrimDB Server gizli OAuth2 istemcisi olarak çalışır ve masaüstü loopback callback adresine imzalı JWT döndürür).
   - **Authorized redirect URIs** listesine şunları ekleyin:
     - Yerel geliştirme: `http://localhost:8081/login/oauth2/code/google`
     - Üretim (Production): `https://your-domain.com/login/oauth2/code/google`
8. `.env.example` dosyasını `.env` (ve `trimdb-server/.env`) olarak kopyalayıp değerleri doldurun:

   ```env
   GOOGLE_CLIENT_ID=your-actual-client-id.apps.googleusercontent.com
   GOOGLE_CLIENT_SECRET=your-actual-client-secret
   TRIMDB_JWT_SECRET=<en-az-32-bayt-rastgele-gizli-anahtar>
   ```

10. `trimdb-server` sunucusunu yeniden başlatın. Masaüstü uygulamasındaki **Sign in with Google** butonu otomatik olarak aktif olacaktır.

---


## 3. Docker Compose ile Tam Yığını (Full Stack) Çalıştırma

3. `trimdb-server/.env` (veya kök `.env`) dosyasının istediğiniz kimlik bilgileriyle oluşturulduğundan emin olun.
4. Aşağıdaki komutları çalıştırın:

   ```powershell
   cd trimdb-server
   docker compose up --build -d
   ```

6. Sağlık (health) kontrolünü doğrulayın:

   ```powershell
   Invoke-RestMethod -Uri "http://localhost:8081/api/health"
   ```

8. Üretim (production) ortamı için `SPRING_PROFILES_ACTIVE=prod` ayarını yapın (`dev-login` ve ayrıntılı SQL loglarını kapatır) ve `8081` portunun önüne TLS destekli bir reverse proxy (Caddy/Nginx/Cloudflare) yerleştirin.

---

## 4. Anime Metadata API Anahtarları (MAL / AniList)

- **AniList GraphQL:** Herkese açık sorgular anahtar gerektirmeden çalışır; isteğe bağlı OAuth istemci kimliği `ANILIST_CLIENT_ID` değişkenine yazılabilir.
- **MyAnimeList (MAL v2):** `https://myanimelist.net/apiconfig` adresinden bir uygulama oluşturun ve aldığınız Client ID değerini `MAL_CLIENT_ID` değişkenine ekleyin.

---

## 5. Tek Tık Windows Kurulumu (`jpackage`) ve GitHub Releases

`v1.7.0` ile birlikte paketleme betiği, Java 23 çalışma zamanını (`jlink`) ve portable `ffmpeg.exe` / `ffprobe.exe` ikililerini tek pakete gömer; son kullanıcı bilgisayarına ayrıca Java veya FFmpeg kurmak gerekmez.

### Pakette Neler Var?
- **`MassVideoCutter.exe`:** Masaüstü / Başlat Menüsü kısayolu için siyah konsolsuz saf GUI başlatıcısı.
- **`mvc.exe`:** Terminal, PowerShell, qBittorrent ve Sonarr otomasyonları için canlı çıktılı CLI başlatıcısı (`mvc --headless -i "..." --dry-run`).
- **`app/bin/ffmpeg.exe` & `ffprobe.exe`:** Otomatik olarak keşfedilen (`FFmpegBinaryLoader`) gömülü motor ikilileri.
- **`add-to-path.ps1`:** Kurulum veya portable klasöründen `mvc`'yi tek komutla kullanıcı `PATH`'ine ekleyen betik (`powershell -ExecutionPolicy Bypass -File .\add-to-path.ps1`).

### Yerelde Paket Üretme
1. Gereksinimler: **JDK 23+** (`jpackage`, `jlink`) ve yerel `ffmpeg.exe` / `ffprobe.exe` (`.msi` kurulum dosyası üretimi için ek olarak [WiX Toolset v3](https://wixtoolset.org/) gerekir; WiX yoksa portable `.zip` + `app-image` otomatik üretilir).
2. PowerShell'den çalıştırın:
   ```powershell
   pwsh -File scripts/build-windows-package.ps1
   ```
3. Üretilen çıktılar:
   - `target/jpackage-out/MassVideoCutter/` (çalıştırılabilir app-image)
   - `dist/MassVideoCutter-v<sürüm>-windows-portable.zip`
   - `dist/MassVideoCutter-v<sürüm>-windows-x64.msi` *(WiX kuruluysa)*
   - `dist/SHA256SUMS.txt`

### GitHub Releases Otomasyonu
`v*` biçiminde bir sürüm etiketi (`git tag v1.7.0 && git push origin v1.7.0`) gönderdiğinizde [.github/workflows/release.yml](.github/workflows/release.yml) otomatik olarak `windows-latest` üzerinde tüm testleri koşar, WiX + FFmpeg'i kurup doğrular, `.msi`, portable `.zip` ve `SHA256SUMS.txt` dosyalarını üretip **GitHub Releases** sayfasına yükler.
