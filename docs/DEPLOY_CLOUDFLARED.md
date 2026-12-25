# EEAAO — Panduan AI Deployer: VPS + Cloudflare Named Tunnel (Static HTTPS)

> Dokumen ini ditulis khusus agar **AI agent atau operator** yang men-deploy **EEAAO** di VPS (Arch Linux / Debian / Ubuntu) dapat mengatur **static HTTPS Cloudflare Tunnel (`cloudflared`)**, mengamankan gateway, menyinkronkan URL ke seluruh aplikasi (**Web**, **PC Windows**, **Android App**, **Android Headless Service**), dan memverifikasi semuanya tanpa menebak-nebak.

## 1. Prinsip Arsitektur (Wajib Dipatuhi)

- **Tidak memakai Docker.** Semua service Rust berjalan native via `systemd` (`eeaao.target`).
- **Hanya `eeaao-gateway` (`127.0.0.1:8080`) yang diekspos melalui Cloudflare Tunnel.**
- Microservice internal (`:8081`–`:8089`) tetap bind ke `127.0.0.1` dan **tidak boleh** dibuka ke internet publik.
- Seluruh koneksi klien produksi memakai **HTTPS statis** (`https://<hostname>`) dan **WebSocket Secure** (`wss://<hostname>/api/v1/ws`).
- **Jangan pernah** commit file rahasia (`config/eeaao.toml`, `/etc/eeaao/secrets.env`, `/etc/cloudflared/*.json`, `*.db`, key keystore).

---

## 2. Daftar Port & Firewall VPS

Tutup semua port inbound HTTP/API pada firewall VPS (UFW/nftables) — Cloudflare Tunnel hanya butuh koneksi **outbound** ke edge Cloudflare (port `7844` TCP/UDP dan `443` TCP):

```bash
# Contoh UFW (sesuaikan port SSH Anda!)
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow OpenSSH
sudo ufw deny 8080:8089/tcp
sudo ufw enable
```

---

## 3. Siapkan Secret Produksi (`/etc/eeaao/secrets.env`)

Buat secret acak yang kuat (mode `600`, owner `root:eeaao`):

```bash
sudo mkdir -p /etc/eeaao /var/lib/eeaao /var/backups/eeaao /opt/eeaao/bin
cat <<EOF | sudo tee /etc/eeaao/secrets.env > /dev/null
EEAAO_DATA_DIR=/var/lib/eeaao
EEAAO_MASTER_KEY=$(openssl rand -hex 32)
EEAAO_JWT_SECRET=$(openssl rand -base64 48 | tr -d '\n')
EEAAO_INTERNAL_TOKEN=$(openssl rand -hex 32)
EEAAO_ADMIN_PASSWORD=GANTI-PASSWORD-ADMIN-KUAT
EEAAO_AI_MODE=confirm_high_risk
# Hardening publik Cloudflare Tunnel:
EEAAO_ALLOWED_ORIGINS=https://eeaao.domain-anda.com
# Pilih salah satu: false (hanya admin) atau true + EEAAO_INVITE_CODE
EEAAO_ALLOW_REGISTRATION=false
EEAAO_INVITE_CODE=
EOF
sudo chmod 600 /etc/eeaao/secrets.env
```

> **Penting:** Ganti `https://eeaao.domain-anda.com` dengan hostname static tunnel Anda. Jika ingin mengizinkan registrasi akun baru lewat Web/PC/Android, set `EEAAO_ALLOW_REGISTRATION=true` **dan wajib** isi `EEAAO_INVITE_CODE=<kode-rahasia>` agar publik tidak bebas mendaftar.

---

## 4. Setup Cloudflare Named Tunnel (`cloudflared`)

1. **Install `cloudflared`**:
   - Arch Linux: `sudo pacman -S cloudflared`
   - Debian/Ubuntu: gunakan paket resmi Cloudflare apt repo (`cloudflared`).
2. **Login & buat named tunnel** (butuh akun Cloudflare dengan domain aktif):
   ```bash
   cloudflared tunnel login
   cloudflared tunnel create eeaao
   ```
   Catat **Tunnel UUID** yang muncul (mis. `12345678-aaaa-bbbb-cccc-1234567890ab`).
3. **Buat DNS CNAME statis** (otomatis mengarah ke `<UUID>.cfargotunnel.com`):
   ```bash
   cloudflared tunnel route dns eeaao eeaao.domain-anda.com
   ```
4. **Salin template config**:
   Salin [config/cloudflared.yml.example](../config/cloudflared.yml.example) ke `/etc/cloudflared/config.yml`, lalu ganti `YOUR-TUNNEL-UUID` dan `hostname`:
   ```yaml
   tunnel: YOUR-TUNNEL-UUID
   credentials-file: /etc/cloudflared/YOUR-TUNNEL-UUID.json

   ingress:
     - hostname: eeaao.domain-anda.com
       service: http://127.0.0.1:8080
       originRequest:
         noTLSVerify: false
         connectTimeout: 10s
         keepAliveTimeout: 90s
         http2Origin: false
     - service: http_status:404
   ```
5. **Validasi & aktifkan service**:
   ```bash
   cloudflared tunnel ingress validate
   sudo cloudflared service install
   sudo systemctl enable --now cloudflared
   sudo systemctl status cloudflared --no-pager
   ```

> **Catatan Cloudflare Dashboard (SSL/TLS):**
> - Pastikan mode **WebSockets = On** (default Cloudflare aktif).
> - `eeaao-gateway` mengirim frame **WebSocket `Ping` setiap 30 detik** sehingga koneksi live tidak diputus oleh batas idle ~100 detik Cloudflare Tunnel.
> - `eeaao-gateway` sudah membaca header `CF-Connecting-IP` untuk rate limiting dan pelacakan sesi login aktif.

---

## 5. Sinkronisasi URL Static HTTPS ke Semua Aplikasi

Setelah hostname statis final diketahui (mis. `https://eeaao.domainku.com`), **jalankan satu perintah** dari root repo:

```bash
chmod +x scripts/set_tunnel_url.sh
./scripts/set_tunnel_url.sh https://eeaao.domainku.com
```

Script tersebut memperbarui konstanta tunggal di seluruh target berikut (atau edit manual bila di Windows):

| Target | File | Konstanta / Baris | Perilaku HTTPS |
|---|---|---|---|
| **Android UI Client** | `clients/android-app/app/src/main/java/com/eeaao/app/core/data/AppDefaults.kt` | `DEFAULT_SERVER_URL` | `usesCleartextTraffic="false"` di release (HTTP hanya diizinkan pada build `debug` untuk emulator); `wss://` otomatis |
| **Android Headless Service** | `clients/android-service/app/src/main/java/com/eeaao/service/EeaaoConfig.kt` | `DEFAULT_SERVER_URL` | `usesCleartextTraffic="false"` & menolak `http://` non-loopback kecuali `allow_insecure_local: true` |
| **PC Windows Client** | `clients/windows-app/EeaaoDesktop.cs` | `DefaultServerUrl` | `TLS 1.2` diaktifkan eksplisit (`ServicePointManager.SecurityProtocol`), auto-prefix `https://`, peringatan untuk `http://` non-loopback |
| **Web Control UI** | `services/gateway/src/ui/index.html` | Otomatis (relative path) | Otomatis mengikuti `https://` & `wss://` dari `location.host` + auto-reconnect WS tiap 5 detik |
| **Gateway Config** | `config/eeaao.toml.example` & `config/cloudflared.yml.example` | `EEAAO_ALLOWED_ORIGINS` & `hostname` | Hardening CORS ke origin tunnel statis |

### Rebuild Klien Setelah Mengganti URL
1. **Android UI & Headless Service** (Windows gunakan init script pengalih apostrof `'`):
   ```bash
   # Linux / CI
   cd clients/android-app && gradle testDebugUnitTest assembleRelease
   cd ../android-service && gradle testDebugUnitTest assembleRelease
   ```
   *(Di Windows host `d:\Project's\Cloud\EEAAO`, tambahkan `-I %USERPROFILE%\.eeaao-android-build\redirect-build.gradle`.)*
2. **PC Windows (`EEAAO-Desktop.exe`)**:
   ```cmd
   cd clients\windows-app
   build.bat
   ```
   Output: `clients\windows-app\dist\EEAAO-Desktop.exe` (~36 KB).
3. **Provisioning Android Headless Service** (via ADB setelah dapat device token dari admin):
   ```bash
   adb shell am broadcast -n com.eeaao.service/.ConfigProvisionReceiver \
     -a com.eeaao.service.ACTION_PROVISION \
     --es config_json '{"server_url":"https://eeaao.domainku.com","device_id":"pixel-utama","device_token":"eeaao_dev_GANTI"}'
   ```

---

## 6. Checklist Verifikasi Wajib untuk AI Deployer

Jalankan semua pemeriksaan ini dan catat hasilnya di `docs/AI_HANDOFF.md`:

```bash
STATIC_URL="https://eeaao.domainku.com"

# 1. Gateway hidup via HTTPS Cloudflare Tunnel
curl -sf "$STATIC_URL/healthz" | jq .

# 2. Web UI termuat (HTTP 200)
curl -sI "$STATIC_URL/" | head -n 5

# 3. Cek status registrasi sesuai kebijakan VPS
curl -sf "$STATIC_URL/api/v1/auth/registration-status" | jq .

# 4. Login admin berhasil & bisa melihat status layanan
TOKEN=$(curl -sf -X POST "$STATIC_URL/api/v1/auth/login" \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"GANTI-PASSWORD-ADMIN-KUAT"}' | jq -r '.access_token')
curl -sf "$STATIC_URL/api/v1/system/services" -H "Authorization: Bearer $TOKEN" | jq .

# 5. Logout mencabut sesi segera (permintaan berikutnya harus 401)
curl -sf -X POST "$STATIC_URL/api/v1/auth/logout" -H "Authorization: Bearer $TOKEN" -d '{}' | jq .
curl -s -o /dev/null -w "after_logout_status=%{http_code}\n" "$STATIC_URL/api/v1/auth/me" -H "Authorization: Bearer $TOKEN"

# 6. Pastikan port internal tidak terekspos dari luar VPS (jalankan dari komputer lain)
# curl --max-time 3 http://<IP-VPS>:8080/healthz   -> HARUS gagal/timeout
# curl --max-time 3 http://<IP-VPS>:8081/healthz   -> HARUS gagal/timeout
```

---

## 7. Troubleshooting Cepat

| Gejala | Penyebab Umum | Solusi |
|---|---|---|
| **Cloudflare Error 1033** | Service `cloudflared` mati / kredensial JSON salah | `sudo systemctl restart cloudflared && journalctl -u cloudflared -n 50` |
| **HTTP 502 Bad Gateway** | `eeaao-gateway` belum jalan di `127.0.0.1:8080` | `sudo systemctl status eeaao-gateway` & cek `ss -tlnp \| grep 8080` |
| **WebSocket sering putus ~100 dtk** | Idle timeout proxy / versi gateway lama | Pastikan `eeaao-gateway` terbaru (kirim `Ping` tiap 30 dtk) & `keepAliveTimeout: 90s` |
| **Android `Cleartext HTTP traffic not permitted`** | URL masih `http://` di build release | Ganti ke `https://` static tunnel URL (cleartext hanya aktif di build `debug`) |
| **Windows `Could not create SSL/TLS secure channel`** | Binary lama tanpa `TLS 1.2` | Rebuild `clients/windows-app` versi terbaru (`build.bat`) |
| **CORS blocked di browser** | `EEAAO_ALLOWED_ORIGINS` tidak cocok | Pastikan persis `https://<hostname>` tanpa trailing slash |
| **Registrasi ditolak `403`** | `EEAAO_ALLOW_REGISTRATION=false` atau `invite_code` salah | Cek `/etc/eeaao/secrets.env` dan `GET /api/v1/auth/registration-status` |
