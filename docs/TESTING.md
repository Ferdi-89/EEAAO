# EEAAO — Panduan Pengujian (Fase 1–3)

Panduan ini mencakup pengujian **unit test Rust**, **menjalankan 6 microservice yang sudah dibangun**, dan **smoke test end-to-end** lintas service.

## 1. Pengujian lokal di Windows

Jika path repositori mengandung apostrof, gunakan direktori target tanpa apostrof untuk menghindari masalah linker MinGW. Jalankan dari root repositori dalam PowerShell.

```powershell
$env:CARGO_TARGET_DIR = "$env:USERPROFILE\.eeaao-target"
cargo test --workspace
node --test tests/dashboard.test.cjs
```

Tes dashboard memakai Node.js 20+ tanpa dependensi npm. Data simulasi mencakup layanan bermasalah, layanan yang masih direncanakan, kegagalan memuat data, dan hasil kosong. Periksa juga layar masuk dan ringkasan pada lebar 390 dan 1280 piksel.

Untuk Android di host ini, tambahkan `-I "$env:USERPROFILE\.eeaao-android-build\redirect-build.gradle"` ke perintah Gradle bila kelas tes tidak ditemukan akibat apostrof pada path. Skrip ini lokal dan tidak disertakan dalam repo.

### Uji integrasi terisolasi

Jalankan `cargo build --release --workspace`, lalu `node tests/isolated-smoke.mjs target/release`. Jika memakai direktori target Windows di atas, gunakan `node tests/isolated-smoke.mjs "$env:CARGO_TARGET_DIR\release"`. Skrip memakai port loopback acak, akun sementara dan SQLite terpisah. Setelah pengujian, skrip menghentikan proses yang dimulainya dan menghapus data sementara. Skenario mencakup login, status enam layanan, pengiriman WebSocket, kanal dilewati, tugas dan persetujuan AI.

## 2. Unit & Compile Test (Arch Linux)

```bash
sudo pacman -S --needed rust base-devel curl jq
cd /path/to/EEAAO
cargo test --workspace
```

Yang diuji otomatis:
- `eeaao-common`: AES-256-GCM vault round-trip & nonce acak, `constant_time_eq`, JWT encode/decode, wildcard scope, parsing config TOML.
- `eeaao-gateway`: pemetaan rute 9 microservice, autentikasi device token SHA-256 & pencabutan (revoke).
- `eeaao-notify`: exponential backoff retry & persistensi job `pending`.
- `eeaao-planner`: ekspansi RRULE (`DAILY/WEEKLY/MONTHLY/YEARLY` + `COUNT`/`UNTIL`), parsing feed libur nasional Indonesia, dan pencarian teks penuh **SQLite FTS5**.
- `eeaao-telemetry`: rumus jarak **Haversine**, deteksi masuk/keluar geofence, batch rollup `daily_usage_summary`, dan retention otomatis.
- `eeaao-accounts`: klasifikasi kesehatan token OAuth (`healthy`/`expiring_soon`/`expired`/`degraded`), jaminan secret **tidak pernah bocor** saat read, inferensi severity alert.
- `eeaao-ai`: matriks policy (`off`/`read_only`/`confirm_high_risk`/`full` — `HighRisk` selalu butuh approval), secret redaction rekursif, expiry approval TTL, daftar MCP `tools/list`, dan persistensi audit log ter-redaksi.

## 3. Menjalankan 6 Microservice Lokal & Web Control UI (Dev Mode)

### Windows (PowerShell)
```powershell
.\scripts\start_dev.ps1
# Buka http://127.0.0.1:5555 — login default: admin / change-me-dev
# Untuk menghentikan semua service:
.\scripts\stop_dev.ps1
```

### Arch Linux / Linux
```bash
./scripts/start_dev.sh
# Buka http://127.0.0.1:5555 — login default: admin / change-me-dev
```

*(Manual export env vars bila tidak memakai skrip:)*
```bash
export EEAAO_DATA_DIR="./data-dev"
export EEAAO_MASTER_KEY="0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
export EEAAO_JWT_SECRET="dev-jwt-secret-change-in-production-min32"
export EEAAO_INTERNAL_TOKEN="dev-internal-token-change-in-production"
export EEAAO_ADMIN_PASSWORD="dev-admin-password"
export EEAAO_AI_MODE="confirm_high_risk"

cargo build --workspace

./target/debug/eeaao-gateway &
./target/debug/eeaao-notify &
./target/debug/eeaao-planner &
./target/debug/eeaao-telemetry &
./target/debug/eeaao-accounts &
./target/debug/eeaao-ai &
```

Lalu jalankan smoke test otomatis:
```bash
chmod +x tests/smoke_test.sh
./tests/smoke_test.sh
```

Hentikan semua proses dev:
```bash
pkill -f 'target/debug/eeaao-'
```

## 4. Checklist Verifikasi Manual (RAM & Fungsional)

1. Cek status semua service:
   ```bash
   curl -s http://127.0.0.1:5555/api/v1/system/services \
     -H "Authorization: Bearer $TOKEN" | jq
   ```
2. Cek pemakaian RAM tiap binary (release build lebih kecil lagi):
   ```bash
   cargo build --release --workspace
   ps -eo pid,rss,comm | grep eeaao-
   ```
3. Uji MCP Server (`POST /api/v1/mcp`) memakai scoped device token dengan scope `mcp:access`:
   ```bash
   curl -s -X POST http://127.0.0.1:5555/api/v1/mcp \
     -H "Authorization: Bearer $MCP_TOKEN" \
     -H "Content-Type: application/json" \
     -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' | jq
   ```
4. Uji **Human Approval** di `eeaao-ai`: panggil `POST /api/v1/ai/tools/fmp.send_command/invoke` dengan `{"arguments":{"device_id":"pixel-1","command":"ring"}}` → pastikan status `202 Accepted` (`pending_approval`), bukan langsung dieksekusi!
