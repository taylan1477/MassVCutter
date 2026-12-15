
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
`v*` biçiminde bir sürüm etiketi (`git tag v1.7.0 && git push origin v1.7.0`) gönderdiğinizde [.github/workflows/release.yml](../.github/workflows/release.yml) otomatik olarak `windows-latest` üzerinde tüm testleri koşar, WiX + FFmpeg'i kurup doğrular, `.msi`, portable `.zip` ve `SHA256SUMS.txt` dosyalarını üretip **GitHub Releases** sayfasına yükler.

---

## 6. Canlı Bulut Dağıtımı (`Render Free` + `Neon Free` — \$0) ve Alternatif Servisler

Bu bölüm, `trimdb-server` API ve PostgreSQL veritabanını **kredi kartı gerektirmeyen \$0 ücretsiz katman** üzerinde internete açma adımlarını ve ileride trafik/ihtiyaç arttığında geçilebilecek alternatif servisleri belgeler.

### 6.1 Seçilen Üretim Mimarisi (\$0, Kredi Kartsız)
- **Backend (`trimdb-server` Docker):** **Render Free** (512 MB RAM / 0.1 CPU, kredi kartı gerektirmez, 15 dk trafik olmazsa uyur; açılışta masaüstü istemci arka planda `/api/health` warm-up isteği atar ve `65 sn` timeout bekler).
- **Veritabanı (`PostgreSQL 15+`):** **Neon Free** (`1 GB` depolama, `100 CU-saat/ay`, kredi kartı gerektirmez, 5 dk hareketsizlikte otomatik uyur ve istek geldiğinde otomatik uyanır; `application-prod.yml` içinde `HikariCP minimum-idle: 0` ayarlıdır).
- **Blueprint:** Kök dizindeki [render.yaml](../render.yaml) dosyası `Java 25 LTS` Docker imajını (`trimdb-server/Dockerfile`), `SPRING_PROFILES_ACTIVE=prod` ayarını ve Adım 12 Web Portalı CORS iznini hazır tanımlar.

### 6.2 Adım 1 — Neon Free PostgreSQL Kurulumu
1. [Neon Console](https://console.neon.tech/) üzerinden ücretsiz hesap açın ve yeni bir proje oluşturun (bölge olarak Render'a yakın **Europe / Frankfurt (`aws-eu-central-1`)** seçmeniz gecikmeyi azaltır).
2. Veritabanı oluşturulduktan sonra **Connect** panelinden bağlantı bilgilerini alın ve aşağıdaki biçimde Spring Boot JDBC URL'sine dönüştürün:
   - `SPRING_DATASOURCE_URL`: `jdbc:postgresql://<neon-host>/<veritabani-adi>?sslmode=require`
   - `SPRING_DATASOURCE_USERNAME`: Neon kullanıcı adınız (örn. `neondb_owner`)
   - `SPRING_DATASOURCE_PASSWORD`: Neon parolanız
3. Flyway `V1`–`V6` tablolarını ayrıca el ile oluşturmanız gerekmez; Render servisi ilk başladığında `trimdb-server` tabloları otomatik oluşturur.

### 6.3 Adım 2 — Render Free (`render.yaml` Blueprint) Kurulumu
1. Güncel kodun GitHub reponuza push edildiğinden emin olun (`git push origin main`).
2. [Render Dashboard](https://dashboard.render.com/) → **New + → Blueprint** yolunu izleyip GitHub reponuzu seçin.
3. Render, kökteki [render.yaml](../render.yaml) dosyasını otomatik algılar (`massvideocutter-trimdb`, Docker, `plan: free`, `region: frankfurt`, `healthCheckPath: /api/health`).
4. **Environment Variables** ekranında `sync: false` olarak işaretlenen 6 gizli değişkeni girin:
   - `SPRING_DATASOURCE_URL` *(Adım 1'deki Neon JDBC URL)*
   - `SPRING_DATASOURCE_USERNAME` *(Neon kullanıcı adı)*
   - `SPRING_DATASOURCE_PASSWORD` *(Neon şifresi)*
   - `TRIMDB_JWT_SECRET` *(en az 32 byte rastgele anahtar; PowerShell ile üretebilirsiniz:)*
     ```powershell
     -join ((1..48) | ForEach-Object { '{0:x2}' -f (Get-Random -Maximum 256) })
     ```
   - `GOOGLE_CLIENT_ID` *(Google Cloud Console Web Client ID)*
   - `GOOGLE_CLIENT_SECRET` *(Google Cloud Console Web Client Secret)*
5. **Apply** ile kurulumu başlatın. İlk Docker derlemesi bittiğinde servisinizin canlı HTTPS adresi (`https://<servis-adi>.onrender.com`) hazır olacaktır.

### 6.4 Adım 3 — Google Auth Platform: Canlı Redirect URI & `Publish App`
1. [Google Cloud Console](https://console.cloud.google.com/) → **Google Auth Platform / APIs & Services → Clients (Credentials)** altında Web OAuth istemcinizi açın.
2. **Authorized redirect URIs** listesine canlı Render adresinizi ekleyin ve kaydedin:
   - `https://<servis-adi>.onrender.com/login/oauth2/code/google`
3. **Google Auth Platform → Audience (OAuth consent screen)** ekranına gidin ve **Publish app** butonuna basarak durumu **Testing** → **In production** haline getirin.
   - *Not:* Uygulama yalnızca temel `openid`, `profile`, `email` scope'larını istediği için Google'ın ağır hassas-scope denetimine takılmadan dış kullanıcıların girişine açılır.

### 6.5 Adım 4 — Canlı Doğrulama Komutları
Render deploy'u tamamlandıktan sonra PowerShell üzerinden kontrol edin (ilk istek uyku modundaysa 30–60 sn sürebilir):
```powershell
$BASE = "https://<servis-adi>.onrender.com"
Invoke-RestMethod -Uri "$BASE/api/health"        # Beklenen: status = UP
Invoke-RestMethod -Uri "$BASE/api/auth/config"   # Beklenen: googleOAuthConfigured = True, devLoginEnabled = False
Invoke-RestMethod -Uri "$BASE/api/recipes"       # Beklenen: HTTP 200 (boş veya kayıtlı tarif listesi)
```

---

### 6.6 Alternatif Servisler ve Büyüme / Geçiş Seçenekleri

Kullanıcı sayısı arttığında, cold-start istenmediğinde veya ücretsiz katman sınırlarına yaklaşıldığında başvurulabilecek alternatifler:

#### A) Backend Barındırma Alternatifleri
| Servis | Ücretsiz Katman / Fiyat | Kredi Kartı | RAM / CPU | Uyku / Cold Start | Ne Zaman Geçilmeli? |
|---|---|---|---|---|---|
| **Render Free (Seçilen)** | \$0 | Hayır | 512 MB / 0.1 CPU | 15 dk hareketsizlikte uyur (~30–60 sn cold start) | Kartsız sıfır maliyet başlangıcı için ideal. |
| **Fly.io** | Aylık \$5 ücretsiz kredi (~1 tiny VM 7/24 yeter) | **Evet** (zorunlu) | 256–512 MB shared-cpu-1x | **7/24 uyanık kalabilir (cold start yok)** | Kart eklemek sorun olmadığında ve cold-start'ı sıfırlamak istediğinizde ilk geçiş noktası. |
| **Koyeb Free** | \$0 (1 web instance) | **Evet** (geçici provizyon doğrulaması) | 512 MB / 0.1 vCPU | 1 saat hareketsizlikte uyur | Render'dan daha uzun uyanık kalma penceresi gerektiğinde. |
| **VPS (Hetzner CX22 / DigitalOcean)** | ~\$4–5 / ay | Evet | 2–4 GB RAM / 2 vCPU | **7/24 kesintisiz, sıfır cold start** | Günlük `1,000+` aktif kullanıcıya çıkıldığında veya API + PostgreSQL tek makinede yönetilmek istendiğinde. |

#### B) Veritabanı Alternatifleri
| Servis | Ücretsiz Katman | Kredi Kartı | Depolama / Kota | Uyku Davranışı | Notlar |
|---|---|---|---|---|---|
| **Neon Free (Seçilen)** | \$0 | Hayır | 1 GB / proje (100 CU-saat/ay, 5 GB egress) | 5 dk boşta uyur, istekte **otomatik uyanır** | Java serverless kullanım için sıfır bakım. |
| **Supabase Free** | \$0 (2 aktif proje) | Hayır | 500 MB DB + 1 GB dosya bucket | **7 gün trafik yoksa duraklatılır** (panelden manuel açılır) | İleride S3/Bucket dosya depolaması gerekirse değerlendirilebilir. |
| **VPS İçinde Docker PostgreSQL** | VPS fiyatına dahil | VPS ile | Disk boyutuna bağlı (sınırsız bağlantı) | Uyumaz | `trimdb-server/docker-compose.yml` ile birlikte çalışır; düzenli `pg_dump` yedeklemesi kurun. |

#### C) Cold-Start ve Alan Adı İyileştirme Seçenekleri
- **Sıcak Tutma (Keep-Alive Ping):** `HealthController` (`/api/health`) veritabanına dokunmadığı için Neon CU-saat kotasını tüketmez. İsteğe bağlı olarak **UptimeRobot** (ücretsiz) veya **GitHub Actions `schedule` cron** ile her 14 dakikada bir `GET https://<servis>.onrender.com/api/health` atılarak Render'ın uyku moduna girmesi büyük ölçüde engellenebilir. (Ücretli planlarda — Render Starter \$7/ay, Fly.io, VPS — buna gerek kalmaz.)
- **Özel Alan Adı (`api.<domain>.com`):** İleride platform değiştirdiğinizde masaüstü uygulamasındaki URL'yi yeniden derlemeden taşıyabilmek için bir alan adı alıp Render **Custom Domains** üzerinden `CNAME` bağlayabilir, Google OAuth Redirect URI'yi kendi alan adınıza geçirebilirsiniz.
- **VPS Ölçekleme Adımı (`docker-compose` + Caddy):**
  1. Sunucuda `trimdb-server/.env` dosyasını `SPRING_PROFILES_ACTIVE=prod` ve `TRIMDB_TRUST_PROXY=true` ile hazırlayıp `cd trimdb-server && docker compose up -d --build` çalıştırın.
  2. Repo içindeki [deploy/Caddyfile](../deploy/Caddyfile) dosyasını `/etc/caddy/Caddyfile` olarak kopyalayıp alan adınızı yazın; Caddy Let's Encrypt TLS sertifikasını otomatik alır ve `127.0.0.1:8081` API'sini HTTPS üzerinden yayınlar.
