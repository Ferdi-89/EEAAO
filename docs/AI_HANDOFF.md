# EEAAO — AI Handoff Guide

Dokumen ini dibuat agar **AI agent atau developer mana pun** dapat langsung melanjutkan pengerjaan proyek **EEAAO** tanpa kehilangan konteks ketika sesi sebelumnya terkena limit.

## 1. Quick Start Untuk AI Penerus

1. Baca [TODO.md](../TODO.md) bagian **Current State** dan cari task pertama yang berstatus `[/]` atau `[ ]`.
2. Baca [ARCHITECTURE.md](ARCHITECTURE.md) untuk memahami pembagian microservice dan batas RAM 2 GB.
3. Jangan mengubah keputusan terkunci di bawah ini tanpa konfirmasi user.
4. Setelah menyelesaikan setiap unit kerja:
   - Jalankan test relevan (`cargo test -p <crate>` atau `cargo test --workspace`).
   - Centang `[x]` di `TODO.md`.
   - Tambahkan `[ ]` baru di `TODO.md` bila muncul bug, edge-case, atau tugas tambahan.
   - Update bagian **Latest Handoff Log** di bagian bawah dokumen ini.

## 2. Keputusan Arsitektur Terkunci (Locked Decisions)

- **Bahasa**: Rust (Cargo Workspace, edisi `2021`).
- **Infrastruktur**: Native **Microservices** di Arch Linux via `systemd` (`eeaao.target`), **DILARANG menggunakan Docker**.
- **Target Resource**: Arch Linux, Intel CPU, **2 GB RAM**. Total target semua service aktif: `< 460 MB RSS`.
- **Database**: **SQLite WAL mode per-service** (`sqlx` + `PRAGMA cache_size = -4000;`), tanpa PostgreSQL/Redis/Kafka/RabbitMQ.
- **Komunikasi Internal**: Loopback HTTP/JSON (`127.0.0.1:5555`–`5564`) — mendukung migrasi ke Unix Domain Socket (`/run/eeaao/*.sock`) di Arch Linux via config.
- **Jaringan Publik**: **Cloudflare Tunnel (`cloudflared`)** mengarah hanya ke `eeaao-gateway`.
- **Notifikasi**: **ntfy + FCM / Web Push + WebSocket**. **JANGAN** tambahkan Telegram Bot.
- **AI Control Plane**: **Custom OpenAI-compatible API** (`base_url`, `api_key`, `model`, `extra_headers`) + built-in **MCP Server** (`POST /mcp`). Mode default: `confirm_high_risk`.
- **Klien Android**: Headless Kotlin background service **tanpa UI** di `clients/android-service`.
- **Urutan Fase**: **Social Media (`eeaao-social`) + scheduling upload WAJIB paling terakhir (Fase 6)**.

## 3. Konvensi Kode Rust

- **Crate Bersama**: Taruh semua struct bersama, auth, crypto, config, error envelope, SQLite helper, dan AI tool descriptor di `crates/eeaao-common`.
- **Tokio Runtime**: Gunakan `#[tokio::main(flavor = "multi_thread", worker_threads = 2)]` atau `current_thread` per service agar thread stack tidak boros RAM di CPU Intel kecil.
- **Error Handling**: Gunakan `AppError` dari `eeaao_common::error` sehingga semua service mengembalikan format JSON seragam:
  ```json
  { "error": { "code": "unauthorized", "message": "...", "details": null } }
  ```
- **Keamanan Secret**:
  - Jangan log token/API key/password.
  - Simpan OAuth token / API key pihak ketiga terenkripsi memakai `eeaao_common::crypto::SecretVault` (AES-256-GCM).
  - Tool AI hanya boleh membaca metadata (`connected`, `scopes`, `expires_at`, `last_error`).
- **Port Default Internal (Loopback Dev / Arch Linux)**:
  - `eeaao-gateway`: `127.0.0.1:5555` (publik via `cloudflared`)
  - `eeaao-planner`: `127.0.0.1:5556`
  - `eeaao-notify`: `127.0.0.1:5557`
  - `eeaao-telemetry`: `127.0.0.1:5558`
  - `eeaao-accounts`: `127.0.0.1:5559`
  - `eeaao-ai`: `127.0.0.1:5560`
  - `eeaao-health`: `127.0.0.1:5561`
  - `eeaao-spotify`: `127.0.0.1:5562`
  - `eeaao-iot`: `127.0.0.1:5563`
  - `eeaao-social`: `127.0.0.1:5564`

## 4. Latest Handoff Log

- **Last Updated**: 2026-12-25 (Audit & penyelesaian sisa pekerjaan Codex)
- [x] **Audit & Perbaikan Keamanan AI RBAC** (`services/ai/src/{main,tools}.rs`, `services/gateway/src/main.rs`):
  - `system.list_connections` dinaikkan ke scope `admin` agar selaras dengan gateway.
  - `execute_tool_with_guardrails` wajib mengecek `auth.has_scope(&desc.required_scope)` sebelum mengeksekusi atau membuat approval.
  - `get_ai_config`, `save_ai_config`, `fetch_ai_models`, `list_audit_logs`, dan `decide_approval` kini mewajibkan `admin` (defense-in-depth).
  - `list_tools`, katalog `ai_chat`, dan MCP `tools/list` difilter sesuai scope pemanggil; `list_approvals` dibatasi `WHERE actor = ?` untuk non-admin; `generate_report` mengecek scope per bagian.
  - Normalisasi trailing slash `/ai/{config,models/fetch,audit}` di gateway; `AiStudioScreen.kt` menangani penolakan `decideApproval` tanpa crash.
- [x] **Perbaikan Retry Parsial Notifikasi** (`services/notify/src/main.rs`): `delivery_result_with_failed` melacak `failed_channels` dan `process_due_jobs` memperbarui `channels_json` ke kanal yang gagal saja (tidak mengirim ulang ke kanal yang sudah `:sent`; jika semua kanal skipped tetap dipertahankan untuk `no_available_channel`).
- [x] **Perbaikan Packaging/Deploy** (`deploy/systemd/eeaao-backup.service`, `deploy/setup.sh`): tambah `ReadWritePaths` direktori DB `/var/lib/eeaao-*` untuk kompatibilitas WAL `-shm` dengan `ProtectSystem=strict`, dan regex pengganti `hostname:` di `prepare_tunnel`.
- [x] **Verifikasi Penuh Windows (`2026-12-25`)**:
  - `cargo test --workspace`: **43/43 PASSED** (`accounts` 3, `ai` 13, `common` 10, `gateway` 4, `notify` 5, `planner` 4, `telemetry` 4).
  - `cargo build --locked --release --workspace`: 6 binary `4.19–4.65 MB` (0 warning).
  - `node tests/isolated-smoke.mjs`: **PASS** (termasuk guard `403` AI tool admin & filter MCP `tools/list`).
  - `node --test tests/dashboard.test.cjs`: **2/2 PASSED**.
  - `clients/windows-app/dist/EEAAO-Desktop.exe`: **38.0 KB** (0 warning).
  - Gradle `testDebugUnitTest assembleDebug`: `android-app` **3/3 PASSED** (`17.17 MB`), `android-service` **3/3 PASSED** (`3.24 MB`).
- [x] **GitHub Releases Otomatis (`.github/workflows/ci.yml`)**: tambah trigger `tags: ["v*"]` dan job `publish-release` terpisah (`permissions: contents: write`, built-in `gh release create`/`upload --clobber`) yang mengunggah `eeaao-linux-x86_64.tar.gz` dan `.sha256` sehingga VPS Arch Linux cukup mengunduh dan menjalankan `setup.sh install`.
- [x] Antarmuka dipisahkan. Dashboard admin di `/admin`, ruang kerja PC di `/pc` dengan alias `/` dan `/ui`, Android native untuk agenda dan perangkat. Login admin dan PC memakai kunci sesi berbeda.
- [ ] Evaluasi pemisahan data planner per pengguna sebelum membuka pendaftaran untuk pengguna yang tidak saling percaya.
- **Blocker / Verification Pending**: `bash tests/deployment.sh`, `tests/smoke_test.sh`, pengukuran RSS Linux/Arch Linux, uji fisik Android, dan aktivasi tunnel Cloudflare belum dijalankan di VPS. Tidak ada proses `eeaao-*` yang masih aktif/mengunci EXE.
- **Next Exact Step**: Push `main` (dan tag `v0.1.0` bila siap rilis) ke GitHub untuk memicu build Linux + Release, lalu pasang di VPS mengikuti `docs/DEPLOY_CLOUDFLARED.md` (atau lanjut **Fase 4** `eeaao-health` & `eeaao-spotify`).

### Catatan implementasi sebelumnya

- **Date**: `2026-12-25`
- **Completed**:
  - **Fase 0 selesai**: `TODO.md`, `README.md`, `.gitignore`, `config/*.example`, `docs/*.md`.
  - **Fase 1 source code selesai**: `Cargo.toml`, `crates/eeaao-common`, `services/gateway`, `services/notify`, `services/planner`.
  - **Fase 2 source code selesai**:
    - `services/telemetry/src/{main,geo}.rs` (telemetry batch + rollup harian + retention 30/90d, Find My Phone location/history/commands/ack, geofences Haversine)
    - `services/accounts/src/main.rs` (devices + cascade revoke, active sessions, OAuth vault AES-256-GCM metadata-only read, health check, login alerts ingest + auto severity + notify)
    - `clients/android-service/` (headless Kotlin Android service **tanpa UI**: `EeaaoConfig`, `CommandHandler`, `ApiClient`, `BootReceiver`, `ConfigProvisionReceiver`, `EeaaoTelemetryWorker`, `EeaaoFmpService`, `CommandAndConfigTest.kt`)
  - **Fase 3 source code selesai (`services/ai`)**:
    - `services/ai/src/{main,guardrails,tools,llm}.rs` (32 tool lintas service, policy matrix `off`/`read_only`/`confirm_high_risk`/`full`, secret redaction rekursif, human-in-the-loop approval TTL + `ntfy`, audit log ter-redaksi, Custom OpenAI-compatible tool-calling loop, generator laporan, MCP Server JSON-RPC 2.0 `/mcp`).
    - `Cargo.toml` workspace diperbarui (7 crate members).
  - **Static HTTPS Cloudflare Tunnel Readiness & AI Deployer Guide (`2026-12-25`)**:
    - Dokumentasi lengkap khusus AI deployer VPS: **`docs/DEPLOY_CLOUDFLARED.md`** (ditautkan dari `AGENTS.md`, `README.md`, `docs/DEPLOY_ARCH.md`) + `config/cloudflared.yml.example` + helper **`scripts/set_tunnel_url.sh`** untuk mengganti placeholder `https://eeaao.domain-anda.com` di semua target sekali perintah.
    - `services/gateway/src/main.rs`: tambah CORS allowlist opsional (`EEAAO_ALLOWED_ORIGINS`) & **WebSocket `Ping` setiap 30 detik** agar koneksi tidak terputus batas idle ~100s Cloudflare Tunnel.
    - `services/gateway/src/ui/index.html`: auto-reconnect WebSocket 5 detik (dibatalkan bersih saat logout) & indikator `WSS tunnel connected`.
    - `clients/android-app`: konstanta tunggal `AppDefaults.DEFAULT_SERVER_URL`, `Formatters.normalizeServerUrl`, `usesCleartextTraffic="false"` di release (`src/debug/AndroidManifest.xml` mengizinkan HTTP hanya pada build debug emulator).
    - `clients/android-service`: `EeaaoConfig.DEFAULT_SERVER_URL`, validasi menolak `http://` non-loopback kecuali `allow_insecure_local: true`.
    - `clients/windows-app`: `ApiClient.DefaultServerUrl`, `ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12` eksplisit, auto-prefix `https://`, peringatan untuk `http://` non-loopback (`EEAAO-Desktop.exe` **37.0 KB**).
    - Verifikasi: `eeaao-gateway` **4/4 PASSED**, `clients/android-app` **3/3 PASSED** (`1.73 MB` release), `clients/android-service` **3/3 PASSED** (`0.43 MB` release).
  - **Multi-User Login & Register (Backend + Web + PC Windows + Android, `2026-12-25`)**:
    - `crates/eeaao-common/src/{crypto,config}.rs`: tambah RFC 2898 `PBKDF2-HMAC-SHA256` (`100_000` rounds, salted, zero extra deps) + `AuthConfig.{allow_registration, registration_invite_code}` (`EEAAO_ALLOW_REGISTRATION`, `EEAAO_INVITE_CODE`).
    - `services/gateway/src/main.rs`: tabel SQLite `users`, `spawn_blocking` untuk PBKDF2, endpoint `GET /api/v1/auth/registration-status`, `POST /api/v1/auth/register`, `POST /api/v1/auth/login` (admin env atau tabel `users`), `GET /api/v1/auth/me`, `POST /api/v1/auth/logout` (revoke sesi + kick WS), `GET /api/v1/auth/users` (`admin`), `POST /api/v1/auth/users/:id/disable` (`admin`). Scopes user baru mencakup `system:read` + akses fitur pribadi tanpa `admin`.
    - **Web UI** (`services/gateway/src/ui/index.html`): segmented tabs `Masuk` / `Daftar Akun`, deteksi dinamis `registration-status` + `invite_required`, server-side logout, panel **Pengguna Terdaftar** di tab Accounts & Tokens.
    - **PC Windows** (`clients/windows-app/`): native WinForms C# 5 compiled via `.NET Framework csc.exe` (`build.bat` / `build.ps1`) → `EEAAO-Desktop.exe` (**36.0 KB**, 0 warnings), Login/Register, profil `/auth/me`, logout server-side, sesi terenkripsi **Windows DPAPI**, tombol buka Web Dashboard dalam mode `msedge --app` (tanpa menyisipkan JWT ke URL).
    - **Android** (`clients/android-app`): `LoginScreen.kt` dengan segmented tabs `Masuk` / `Daftar Akun`, toggle password, `invite_code` dinamis, `displayName`/`role` di `SettingsStore` (Keystore AES-256-GCM), server-side `logout()`.
    - **Verifikasi**: `cargo test --workspace` **37/37 PASSED** (gateway `4/4`, 0 warnings), live E2E auth `LIVE_AUTH_E2E_OK`, `clients/android-app` **3/3 PASSED** (`17.26 MB` debug, **`1.73 MB` release R8**).
  - **Android Build & Test Verified Lokal di Windows (`2026-12-25`)**:
    - Portable user-space toolchain terpasang (tanpa UAC/admin): Temurin JDK `17.0.21.1+2`, Gradle `8.10.2` (`%LOCALAPPDATA%\eeaao-toolchain`), Android SDK 35 (`%LOCALAPPDATA%\Android\Sdk`). Installer MSI winget sebelumnya (`EclipseAdoptium.Temurin.17.JDK`) macet menunggu instalasi sehingga diganti portable zip.
    - Fix `clients/android-app/app/src/main/java/com/eeaao/app/ui/components/Components.kt`: ganti `Icons.Outlined.OpenInNew` & `ShowChart` ke `Icons.AutoMirrored.Outlined.*` (**0 warnings**).
    - Fix `clients/android-service/app/src/main/AndroidManifest.xml`: hapus `--es` di dalam komentar XML (tidak valid menurut XML 1.0).
    - Workaround Windows path apostrof `'`: gunakan init script Gradle `-I %USERPROFILE%\.eeaao-android-build\redirect-build.gradle` untuk mengalihkan `layout.buildDirectory` ke folder tanpa `'`.
    - **`clients/android-app`**: `testDebugUnitTest` **3/3 PASSED** (`0.123s`), `assembleDebug` **17.09 MB**, `assembleRelease` (R8 + `shrinkResources` + `lintVitalRelease`) **1.71 MB**.
    - **`clients/android-service`**: `testDebugUnitTest` **2/2 PASSED** (`0.050s`), `assembleDebug` **3.24 MB**, `assembleRelease` (R8 + `lintVitalRelease`) **0.43 MB**.
  - **Android UI Client (`clients/android-app`, `2026-12-25`)**: Native Kotlin + Jetpack Compose + OkHttp + `kotlinx.serialization` + DataStore + Android Keystore AES-256-GCM + `osmdroid` pastel OpenStreetMap map ringan (terpisah penuh dari `clients/android-service` headless!). Mengikuti 4 mockup Google Stitch (`projects/3596401668433142577`): `HomeScreen`, `PlannerScreen` (gaya **Google Calendar** + timeline per jam + Libur Nasional + Goals/Notes FTS5 sheets), `AiStudioScreen` (OpenClaw-style chat + 6-tab Inspector sheet termasuk Config/Fetch Models), `MonitorScreen` (FMP + OSM Map + Geofences + Live Devices/Sessions + Telemetry + Security + Notify), dan `HubScreen` (slot Fase 4–6 + Settings).
  - **Live Server Connections Monitor (`2026-12-25`)**: `eeaao-gateway` melacak `live_ws` (in-memory), `active_sessions` (JWT `jti` di SQLite + revoke instan yang menutup WS), serta `last_used_at`/`last_ip`/`last_user_agent` pada `device_tokens`; endpoint `GET /api/v1/system/connections`, `POST /api/v1/system/connections/:id/revoke`, AI/MCP tools `system.list_connections` (`read`) & `system.revoke_session` (`high_risk`), serta panel real-time di tab **Accounts & Tokens**.
  - **AI Provider Config & Model Fetch (`2026-12-25`)**: `GET/POST /api/v1/ai/config` (simpan `base_url`, `model`, `api_key` terenkripsi AES-256-GCM di `ai_runtime_settings`, read metadata-only `has_api_key`) + `POST /api/v1/ai/models/fetch` (OpenAI `{data:[{id}]}` & Ollama `{models:[{name}]}`) + panel UI **Provider & Model Configuration** di tab **AI & MCP**. `cargo test -p eeaao-ai`: **10/10 PASSED** + verifikasi live mock `/v1/models` & zero-leak OK.
  - **Web Control UI (Test Console)**: `services/gateway/src/ui/index.html` di-embed via `include_str!` pada `GET /` & `GET /ui` (tanpa Node/npm, tanpa tambahan RAM) mencakup Login JWT, WebSocket live event stream, Overview, Planner/Notes/FTS5/Holidays, Notify, Telemetry & FMP, Accounts/Tokens/OAuth/Alerts, serta AI Chat/Tool Invoker/Approvals/Reports/MCP tester.
  - **Dev Runner Scripts**: `scripts/start_dev.ps1`, `scripts/stop_dev.ps1`, `scripts/start_dev.sh`.
  - **AI Entrypoints**: `AGENTS.md`, `CLAUDE.md`, `GEMINI.md`, `.cursorrules`.
  - **GitHub & CI**: repo `https://github.com/Ferdi-89/EEAAO.git`, `.github/workflows/ci.yml`, `docs/TESTING.md`, `tests/smoke_test.sh`.
  - **Verifikasi End-to-End Live + RSS (`2026-12-25`, Windows debug build)**:
    - UI `GET /` → `HTTP 200` (44 KB), login JWT OK, 5 backend Fase 1–3 `up` (`health`/`iot`/`social`/`spotify` `down` sesuai jadwal Fase 4–6), `notify ws:sent`, `planner` FTS5 search hit=1, `telemetry` batch+summary=120s, `fmp` latest location OK, `accounts` OAuth zero-leak (`postLeak=False`, `getLeak=False`), `ai` `fmp.send_command` → `HTTP 202 pending_approval`, `daily_digest` report OK, `mcp` `tools/list` = **32 tools**.
    - **Total RSS (6 service, debug build)**: **98.69 MB** (`accounts` 15.29 MB, `ai` 16.39 MB, `gateway` 17.09 MB, `notify` 19.34 MB, `planner` 15.37 MB, `telemetry` 15.22 MB).
  - **Verifikasi Cargo (`2026-12-25`)**: `cargo test --workspace` **29/29 PASSED** (0 error; warning `IntoResponse` di `services/gateway/src/main.rs` sudah dibersihkan).
    - `eeaao-accounts` (3/3), `eeaao-ai` (7/7), `eeaao-common` (7/7), `eeaao-gateway` (2/2), `eeaao-notify` (2/2), `eeaao-planner` (4/4), `eeaao-telemetry` (4/4).
    - Catatan Windows MinGW: gunakan `CARGO_TARGET_DIR="$env:USERPROFILE\.eeaao-target"` karena karakter apostrof `'` di `d:\Project's\Cloud\EEAAO` memicu bug quoting argumen `ld.exe` (`--dynamicbase-Wl`).
  - **AI Tool Registry**: kini **34 tools** (32 awal + `system.list_connections` + `system.revoke_session`), dengan codec `.` ↔ `__` untuk kompatibilitas OpenAI-compatible API.
- **Blocker / Verification Pending**:
  - Smoke test end-to-end (`tests/smoke_test.sh`) siap dijalankan di Linux/Arch Linux.
  - `git push -u origin main` perlu dijalankan user secara interaktif di terminal (kredensial GitHub).
- **Next Exact Step**: Lanjut **Fase 4** (`services/health` + `EeaaoHealthSyncWorker` Android, dan `services/spotify` dengan **Playlist Builder**), atau install debug APK dari `C:\Users\fpaas\.eeaao-android-build\` untuk uji coba di perangkat Android / emulator.
