# EEAAO — Dynamic Build TODO & AI Handoff Tracker

> **Protokol Wajib untuk Semua AI / Developer**
> 1. **Sebelum mulai bekerja**: Baca `docs/AI_HANDOFF.md` dan bagian **Current State** di bawah ini, lalu ambil item `[ ]` atau `[/]` pertama.
> 2. **Saat bekerja**: Tandai `[/]` saat dikerjakan, dan `[x]` segera setelah selesai & terverifikasi.
> 3. **Saat menemukan tugas tambahan / blocker / bug**: **Tambahkan item `[ ]` baru** pada fase terkait atau di bagian **Backlog / Tugas Tambahan**.
> 4. **Sebelum sesi berakhir / terkena limit**: Perbarui **Current State** di file ini dan di `docs/AI_HANDOFF.md` (file terakhir diubah, hasil command terakhir, dan *next exact step*).

---

## Current State (AI Handoff Snapshot)

- **Last Updated**: `2026-12-26`
- **Status**: `IN_PROGRESS` — Backend Fase 0–3 matang (**46/46 test Rust**, **6 binary release `4.19–4.77 MB`**, **`isolated-smoke.mjs` PASS**), **77 tool AI/MCP CRUD penuh tanpa batas putaran 4-round**, **Target/Goals Relasional bergaya Notion**, **Web `/pc` (v0.5.1)** dan **`clients/android-app` (v0.6, calm decluttered Stitch UI)** terpasang & terverifikasi **`● Online`** di HP fisik `22071219CG` (**0 crash**, **4/4 unit test**).
- **Workspace**: `d:\Project's\Cloud\EEAAO`
- **Local Toolchain**: `git`, `rustup`, `rustc 1.101.0`, `cargo 1.101.0` (`stable-x86_64-pc-windows-gnu`), WinLibs MinGW-w64 `gcc 16.2.0`, portable Temurin JDK `17.0.21.1+2`, Gradle `8.10.2`, dan Android SDK 35 (`$env:LOCALAPPDATA\eeaao-toolchain` & `$env:LOCALAPPDATA\Android\Sdk`). `docker` tidak dipakai.
- **Locked Decisions**:
  - Bahasa: **Rust** (`axum 0.7.9`, `tokio`, `sqlx 0.8` SQLite WAL, `reqwest` rustls, `rumqttc`)
  - Arsitektur: **Native Microservices** (Cargo Workspace + `systemd`, **tanpa Docker**)
  - Target Server: **Arch Linux**, Intel CPU, **2 GB RAM**
  - Jaringan: **Cloudflare Tunnel** (`cloudflared`)
  - Notifikasi: **ntfy + FCM / Web Push + WebSocket** (**NO Telegram Bot**)
  - AI Provider: **Custom OpenAI-compatible API** + built-in **MCP Server**, default mode `confirm_high_risk`
  - Android: **Headless Kotlin background service (tanpa UI)** untuk FMP, telemetry, dan Health Connect
  - Social Media + Scheduling Upload: **Fase 6 (paling terakhir)**
- [x] Antarmuka dipisahkan. Dashboard admin di `/admin`, ruang kerja PC di `/pc` dengan alias `/` dan `/ui`, Android native untuk agenda dan perangkat. Login admin dan PC memakai kunci sesi berbeda.
- [x] Uji release terisolasi memastikan akun biasa bisa menambah tugas dan mendapat 403 pada metrik, status layanan, koneksi, daftar pengguna, konfigurasi/audit AI, tool AI admin (`system.list_connections`, `system.revoke_session`), serta MCP `tools/list` tidak menampilkan tool admin.
- [ ] Evaluasi pemisahan data planner per pengguna sebelum membuka pendaftaran untuk pengguna yang tidak saling percaya.
- [x] Scheduler menolak hasil semua kanal dilewati (`no_available_channel`) dan pada gagal parsial hanya me-retry kanal yang gagal (tanpa duplikasi ke kanal yang sudah `:sent`).
- [x] Pemeriksaan layanan paralel di gateway, perbaikan status dashboard, navigasi ponsel, tema web, Android dan Windows.
- [x] **43 tes Rust**, **2 tes dashboard Node**, **6 build release Rust** (`4.19–4.65 MB`), **`tests/isolated-smoke.mjs`**, **`EEAAO-Desktop.exe` (`38.0 KB`)**, dan Gradle `testDebugUnitTest`/`assembleDebug` kedua klien Android (**3/3** & **3/3**) **lulus**.
- [x] Build release Rust dan `tests/isolated-smoke.mjs` lulus di Windows untuk 6 layanan, UI, login, status, notifikasi, planner dan antrean AI.
- [x] Tambahkan job `publish-release` di `.github/workflows/ci.yml` (`gh release create` saat push tag `v*`, `permissions: contents: write` hanya pada job release) untuk menerbitkan `eeaao-linux-x86_64.tar.gz` + `.sha256` siap unduh di VPS.
- **Blocker / Verification Pending**: Verifikasi visual browser live `/pc` tertunda (Chrome remote debugging di `chrome://inspect/#remote-debugging` belum aktif). Verifikasi Linux/Arch Linux (`bash tests/deployment.sh`, `tests/smoke_test.sh`, pengukuran RSS cgroup/live, aktivasi `cloudflared`). `com.eeaao.service` belum terpasang di HP fisik (`INSTALL_FAILED_USER_RESTRICTED` sebelumnya).
- **Next Exact Step**: Uji tab `Agenda` (`Kalender`/`Alarm`/`Todo`/`Catatan`/`Target`) serta `Pengaturan` v0.6 di HP fisik `22071219CG`, aktifkan Chrome remote debugging bila ingin inspeksi visual `/pc`, dan lanjutkan perubahan server AI yang masih uncommitted bila siap.

---

### Operator AI 2026-12-26

- [x] Inventaris 77 entri MCP diverifikasi dari registri, termasuk 6 entri fase mendatang serta operasi host yang terpisah.

- [x] Skill lintas runtime dan panduan MCP serta operasi host. Scope operator terpisah dari admin, dengan uji persetujuan manusia.
- **Blocker / Verification Pending**: Token operator belum dibuat pada instalasi produksi. Uji Arch Linux dan Cloudflare tetap tertunda.
- **Next Exact Step**: Saat gateway produksi tersedia, pasang skill pada runtime operator dan uji `tools/list` menggunakan token khusus.

### Audit kode 2026-12-26

- [x] Audit perubahan Antigravity (2026-12-26). Tes workspace Rust, build release Windows, smoke terisolasi enam layanan, 2 tes dashboard dan pemeriksaan skrip deployment lulus. Migrasi port 5555–5560 konsisten pada installer dan tunnel.
- [ ] Tetapkan anggaran jumlah pemanggilan tool, durasi, dan ukuran konteks per permintaan AI. Batas duplikasi saat ini hanya menghentikan pengulangan identik berturut-turut.
- [ ] Kurangi beban sinkronisasi planner. Gabungkan event WebSocket beruntun, agregasikan hitungan Goals dalam SQL, serta pisahkan status sinkronisasi HTTP dari status koneksi WS.
- **Blocker / Verification Pending**: Login browser live, pengukuran Atom, systemd dan Cloudflare di server belum diverifikasi pada sesi audit.
- **Next Exact Step**: Tambahkan batas kerja chat AI dan ukur sinkronisasi workspaces berisi banyak Goals pada server target.

## Fase 0 — Dokumentasi & Handoff Foundation

- [x] Buat `TODO.md` di root workspace
- [x] Buat `docs/AI_HANDOFF.md`
- [x] Buat `docs/ARCHITECTURE.md`
- [x] Buat `docs/API.md`
- [x] Buat `docs/AI_MCP.md`
- [x] Buat `docs/ANDROID_SERVICE.md`
- [x] Buat `docs/DEPLOY_ARCH.md`
- [x] Buat `config/eeaao.toml.example` & `config/cloudflared.yml.example`
- [x] Buat `.gitignore` & `README.md`
- [x] Buat `docs/TESTING.md` & `tests/smoke_test.sh` (panduan pengujian & smoke test end-to-end Fase 1–3)
- [x] Buat `.github/workflows/ci.yml` (CI `cargo test --workspace` + release build di Linux) & hubungkan repo GitHub `https://github.com/Ferdi-89/EEAAO.git`
- [x] Buat file entrypoint AI universal: `AGENTS.md`, `CLAUDE.md`, `GEMINI.md`, `.cursorrules`
- [x] Buat **Web Control UI** tertanam di `eeaao-gateway` (`services/gateway/src/ui/index.html`, zero-dependency, zero extra RAM) + skrip `scripts/start_dev.{ps1,sh}` & `scripts/stop_dev.ps1`
- [x] Tambah monitoring perangkat login/terhubung real-time: `active_sessions` + `live_ws` + `last_used_at`/`last_ip` di `eeaao-gateway` (`GET /api/v1/system/connections`, `POST /api/v1/system/connections/:id/revoke`), 2 AI/MCP tools (`system.list_connections`, `system.revoke_session`), dan panel UI real-time di tab **Accounts & Tokens**
- [x] Buat **`clients/android-app`** (Native Kotlin + Jetpack Compose + OkHttp + `osmdroid` pastel map ringan, 100% terpisah dari `clients/android-service` headless, mengikuti 4 mockup Google Stitch: **Home**, **AI & MCP OpenClaw Studio**, **Monitor + FMP Map**, **Planner Google Calendar View**, dan **Hub**)
- [x] Tambah **multi-user Login & Register** lintas platform: `PBKDF2-HMAC-SHA256` (`100_000` rounds, zero extra deps) di `eeaao-common`, endpoint `registration-status`, `register`, `login`, `me`, `logout` (revoke server-side), `users`, `users/:id/disable` di `eeaao-gateway` (dengan `allow_registration` & `registration_invite_code`), **Web UI** (`Masuk`/`Daftar Akun` + panel Pengguna Terdaftar), **Android** (`LoginScreen.kt` + `Keystore`), dan **PC Windows** native **[clients/windows-app](clients/windows-app)** (`EEAAO-Desktop.exe` **36.0 KB**, sesi terenkripsi DPAPI + Edge `--app`)
- [x] Siapkan koneksi **Static HTTPS Cloudflare Tunnel** terpusat lintas semua aplikasi (`https://eeaao.domain-anda.com`, script `scripts/set_tunnel_url.sh`, `EEAAO_ALLOWED_ORIGINS`, WS `Ping` 30s keepalive, `TLS 1.2` di Windows, `usesCleartextTraffic="false"` di release Android App & Service) + panduan lengkap AI deployer **[docs/DEPLOY_CLOUDFLARED.md](docs/DEPLOY_CLOUDFLARED.md)**
- [x] Build & test **`clients/android-service`** (`testDebugUnitTest` **3/3 PASSED** termasuk `rejectsPlainHttpForRemoteHost`, `assembleDebug` **3.26 MB**, `assembleRelease` **0.43 MB**)
- [x] **76 Tool AI/MCP CRUD Penuh & Tanpa Batas 4-Round (`services/ai`, `services/gateway`)**: hapus `for _ in 0..4` (open `loop` + rem otomatis hanya jika panggilan identik berulang 3× berturut-turut, opsional `max_tool_rounds`, `tool_rounds` di respons, riwayat `60` pesan, timeout `120s`), self-tools in-process (`ai.list_approvals`, `ai.list_reports`, `ai.generate_report`, `ai.get_config`, `ai.list_audit`), perkuat system prompt (UTC timestamp, timezone, jumlah tool, instruksi CRUD), preserve boolean `has_api_key`/`has_secret` pada `redact_secrets`, lepas rate limit pada route `ai`/`mcp` **setelah** autentikasi (kuota API umum `600/min`, login `20/min`, register `12/min`).
- [x] **Pematangan Backend Planner (`services/planner`)**: tambah `POST /alarms/:id/snooze`, `POST /alarms/:id/ring`, `DELETE /holidays/:id`, validasi ketat `priority`/`status` tugas, `end_at >= start_at` jadwal, `progress_pct` + `description` + `unit` + non-negatif pada target/goals.
- [x] **Android Agenda v0.4 (Sub-Tab di Bawah + 5 Sub-Aplikasi Kompleks)**: pindah bar **`Kalender | Alarm | Todo | Catatan | Target`** ke bawah (di atas `NavigationBar`), pecah ke `CalendarTab.kt` (Bulan/Minggu/Hari 24j/Agenda + search + filter + holiday CRUD + edit jadwal), `AlarmTab.kt` (jam digital live + countdown + preset cepat + snooze + tes dering + duplikat + edit `TimePicker` + batch toggle), `TodoTab.kt` (dashboard statistik + quick-add + filter/sort/tag + siklus status Kanban + bulk clear + rename todo), `NotesTab.kt` (Pin + Grid/List + FTS5 + tag + editor Markdown toolbar/pratinjau/word count/salin/share/duplikat), `GoalsTab.kt` (OKR ring Canvas + `-1/+1/+5/Set` + filter/sort + edit + deadline + duplikat).
- [x] **Web PC (`/pc`) & Admin (`/admin`) Diperkaya**: `pc.html` kini punya 5 app penuh (`Kalender` Bulan/Minggu/Agenda, `Alarm` jam live/preset/snooze/ring, `Todo` stats/filter/sort/status/tags, `Catatan` pin/grid-list/FTS5/pratinjau, `Target` OKR) + mobile bottom bar + badge `tool_rounds` AI; `index.html` ditambah `snooze`/`ring` alarm, siklus status tugas, hapus libur, dan toast `tool_rounds`.
- [x] **Verifikasi Penuh**: `cargo test --workspace` (**45/45 PASSED**), `cargo build --locked --release --workspace` (6 binary `4.19–4.69 MB`), `node tests/isolated-smoke.mjs` (**PASS** incl. CRUD AI tools), `node --test tests/dashboard.test.cjs` (**2/2**), JS syntax `pc.html`/`index.html` OK, Android `testDebugUnitTest assembleDebug assembleRelease` (**4/4 PASSED**, `17.84 MB` debug / `2.16 MB` release R8, **0 warning**).
- [x] **Redesign Target/Goals Relasional bergaya Notion (v0.5, Lintas Backend + AI + Android + Web `/pc` & `/admin`)**:
  - `services/planner`: migrasi idempoten `ensure_column` (`goals.{status,priority,category,progress_mode,cover_color}` + `{alarms,schedules,tasks,todos,notes}.goal_id` + index), endpoint `GET /goals/:id` (detail relasional 5 grup), live rollup otomatis `progress_pct` dari checklist Todo + Tugas (`progress_mode: "auto"` default / `"manual"`), metadata tenggat (`days_remaining`, `is_overdue`, `health`), serta `DELETE /goals/:id?cascade=true` (default lepas tautan `NULL`, `cascade=true` hapus anak).
  - `services/ai`: katalog diperluas **76 → 77 tool** (`planner.get_goal_detail`), parameter `goal_id` di CRUD alarm/jadwal/tugas/todo/catatan, properti Notion di `create_goal`/`update_goal`, `cascade` di `delete_goal`, serta update system prompt default.
  - `clients/android-app`: `Models.kt`, `EeaaoApiClient.kt`, `LocalWorkspace.kt` (2 contoh target terhubung), `WorkspaceState.kt` (rollup lokal + online sync), `GoalsTab.kt` (Overview dashboard + filter/sort/kategori + `GoalDetailPage` properti, live rollup bar, 5 koleksi dengan inline quick-add, `Tautkan`, unlink, hapus lepas-vs-cascade), dan `PlannerScreen.kt` (pemilih `goal_id` di semua sheet CRUD).
  - `services/gateway/src/ui/pc.html` & `index.html`: `pc.html` dirombak ke Target Hub bergaya Notion (properti inline, 5 grup koleksi + inline add, modal `Tautkan`, modal hapus lepas-vs-cascade, pemilih `goal_id` + badge klik-ke-target di Kalender/Alarm/Todo/Catatan); `index.html` menampilkan rollup relasi, kategori, tenggat, health badge, dan placeholder statis `MCP 77 tools`.
  - **Verifikasi v0.5**: `cargo test --workspace` (**46/46 PASSED**, 0 warning), `cargo build --locked --release --workspace` (6 binary `4.19–4.73 MB`), `node tests/isolated-smoke.mjs` (**PASS** incl. rollup `50%`, default unlink & `?cascade=true`), `node --test tests/dashboard.test.cjs` (**2/2**), JS `vm.Script` OK (`pc.html`/`index.html`), Android `testDebugUnitTest assembleDebug assembleRelease` (**4/4 PASSED** `0.242s`, **`17.66 MB` debug / `2.19 MB` release R8**, 0 warning).
- [x] **Implementasi Desain Google Stitch `EEAAO Workspace PC` pada Web `/pc` (`services/gateway/src/ui/pc.html`)**: mengadopsi penuh Design System proyek `16229539649837166290` (7 layar, pure CSS tanpa Tailwind CDN, `Plus Jakarta Sans` + `JetBrains Mono` `tabular-nums`, palet `#F6F7FA` / `#FFFFFF` / `#101420` / `#3E46C9`, 1px hairline border, ikon SVG 1.5px monokrom, **0 emoji**, **0 ID duplikat**). Mencakup Auth split (`#101420` orbit), Topbar sticky (`Ctrl+K` command palette, `Tersinkron · Xms`, `Sync`, avatar), Rail kiri (`PRODUKTIVITAS`, **Mini Kalender**, checkbox layer **Kalender Saya**), Rail kanan **Asisten AI EEAAO** (`77 tools · MCP`), serta 5 aplikasi penuh (**Kalender** KPI + Bulan/Minggu/Agenda + tabel, **Alarm** KPI + `#141926` dark clock + switch + tabel, **Todo & Tugas** Kanban 3 kolom + checklist, **Catatan FTS5** split pohon halaman ala Notion + kanvas dokumen + Markdown preview, **Target & OKR** KPI + kartu 5 metrik + `GoalDetailPage` relasional + modal `Tautkan` & hapus lepas-vs-cascade). `identity.css` dan `/admin` tidak diubah.
  - **Verifikasi**: JS `vm.Script` OK (45 ID, 0 duplikat, 0 emoji, `137521 B`), `dashboard.test.cjs` (**2/2**), `cargo test -p eeaao-gateway` (**4/4 PASSED**), release `eeaao-gateway.exe` (**`4.77 MB`**), `node tests/isolated-smoke.mjs` (**PASS**), HTTP `GET /pc` **`200 text/html; charset=utf-8`**. (Inspeksi visual Chrome tertunda karena `DevToolsActivePort` belum aktif.)
- [x] **Implementasi Desain Google Stitch `EEAAO Mobile` pada `clients/android-app` (v0.5.2)**: menerapkan token warna, tipografi, radius `10.dp`, pembatas hairline flat, dan `#101420` / `#141926` dark anchors dari 6 layar mobile proyek `16229539649837166290` ke 10 file Compose (`Theme.kt`, `Components.kt`, `LoginScreen.kt`, `HomeScreen.kt`, `AlarmTab.kt`, `PlannerScreen.kt`, `CalendarTab.kt`, `AiStudioScreen.kt`, `MonitorScreen.kt`, `HubScreen.kt`) — menghapus gradien ungu, `shadowElevation`, dan sudut bubbly tanpa menghapus fitur.
  - **Verifikasi Android v0.5.2**: `testDebugUnitTest` **4/4 PASSED** (`0.138s`), `app-debug.apk` **`17.66 MB`**, `app-release-unsigned.apk` **`2.19 MB`** (R8 + `shrinkResources` + `lintVitalRelease`, 0 warning). **Terpasang & terverifikasi live di `22071219CG` (`dy4ljvguuwkzsc8p`)**: `adb install -r` **`Success`**, `mCurrentFocus=com.eeaao.app/com.eeaao.app.MainActivity`, `mWakefulness=Awake`, **0 crash `logcat`**, screenshot Beranda Stitch terverifikasi tajam (`#F6F7FA`, `#141926`, `#3E46C9`, hairline nav bar).
- [x] Poles minor `HomeScreen.kt`: set `drawStopIndicator = {}` & `gapSize = 0.dp` pada `LinearProgressIndicator` agar progress `0%` tanpa titik hijau ujung, dan perpendek sapaan bila nama pengguna panjang (`Administrator` → `Admin`).
- [x] Perbaikan diagnostik `WorkspaceState.kt` (`describeLoadError`): menampilkan penyebab asli saat sinkron gagal (`HTTP 401` sesi kedaluwarsa, host tidak terjangkau / Mode Pesawat / URL, `SSLException`, `HTTP 5xx`, atau `SerializationException`) beserta snackbar saat refresh manual — menggantikan pesan generik `"Sebagian belum termuat"` yang menyembunyikan error. Build ulang `app-debug.apk` **`17.61 MB`** (**4/4 PASSED**, `0.217s`).
- [x] **Declutter & Penyederhanaan UX Android (v0.6, Sesuai Stitch Mobile)**:
  - `HomeScreen.kt`: hapus 3 kartu KPI duplikat, 4 kartu angka modul ganda, dan blok kosong berulang; diganti layout tenang 4 blok (`18:57 | ALARM · 05:00` dark anchor, `AKSI CEPAT` 4 ikon, `Agenda Hari Ini` terpadu, `Target Aktif` maks 2, `Catatan Terbaru` maks 2), kartu approval AI hanya tampil bila ada pending, tombol 1-ketuk **`Masuk ulang`** pada error `HTTP 401` (`MainActivity.kt`).
  - `AlarmTab.kt`: hapus pill `Server Sync` redundan, rapikan aksi sekunder (`+5m`/`+10m`/`Tes dering`/`Duplikat`/`Edit`/`Hapus`) ke menu `⋯`.
  - `TodoTab.kt`: hapus 4 kotak `StatChip` redundan → 1 baris ringkas (`aktif · selesai`) + bar progres tipis.
  - `NotesTab.kt`: rapikan 4 tombol ikon di kartu catatan ke menu `⋯`.
  - `HubScreen.kt`: sembunyikan detail teknis ADB / `com.eeaao.service` & daftar modul mendatang ke Bottom Sheet klik-untuk-buka.
  - **Verifikasi v0.6**: `testDebugUnitTest assembleDebug` **`BUILD SUCCESSFUL`** (**4/4 PASSED** `0.333s`, **`17.71 MB`**), terpasang & terverifikasi live di `22071219CG` (`mWakefulness=Awake`, 0 crash, **`● Online`** tersinkron data VPS asli).
- [ ] Tambahkan unit test JVM untuk rollup lokal `GoalItem` & `LocalWorkspaceStore` (seed/save/load) serta helper `WorkspaceController` di `clients/android-app`.
- [/] Instal & uji visual **`clients/android-app` (terbaru, `17.44 MB`)** di perangkat fisik Xiaomi `22071219CG` — `adb install -r` **`Success`** & diluncurkan tanpa crash (`mFocusedApp=com.eeaao.app/.MainActivity`); menunggu layar dibuka kuncinya (`mWakefulness=Asleep`) untuk inspeksi visual Login, Beranda 4 kartu pintasan, Agenda `Kalender`/`Alarm`/`Todo`/`Catatan`/`Target`, AI Studio, Monitor, Hub.
- [ ] Retry instal **`clients/android-service`** di HP fisik (sebelumnya `INSTALL_FAILED_USER_RESTRICTED`, perlu layar terbuka & konfirmasi popup MIUI/HyperOS)
- [ ] Tambahkan unit test JVM untuk `LocalWorkspaceStore` (seed/save/load) & helper `WorkspaceController` / rendering Markdown di `clients/android-app`
- [x] Verifikasi end-to-end live seluruh 6 service Fase 1–3 (`UI HTTP 200`, JWT, WS notify, FTS5, telemetry, FMP, OAuth zero-leak, AI `pending_approval`, MCP 32 tools; total RSS debug build **98.69 MB**)

---

## Fase 1 — Workspace Foundation & Core Microservices (MVP)

### 1.1 Environment & Workspace Setup
- [x] Cek/install toolchain Rust (`rustup 1.29.3`, `rustc 1.101.0`, `cargo 1.101.0` `stable-x86_64-pc-windows-gnu`) + WinLibs MinGW-w64 (`gcc 16.2.0`)
- [x] Inisialisasi `Cargo.toml` workspace root dengan release profile hemat ukuran (`opt-level = "z"`, `lto = "thin"`, `strip = true`, `panic = "abort"`) & bersihkan warning unused deps (`anyhow`, `tower`)
- [x] `cargo fetch` (294 crate berhasil diunduh)

### 1.2 Shared Crate: `crates/eeaao-common`
- [x] Loader konfigurasi (`eeaao.toml` + override env per service)
- [x] Tracing/logging JSON terstruktur yang ringan
- [x] Error envelope & HTTP error mapping standar
- [x] SQLite WAL bootstrap helper (`journal_mode=WAL`, `synchronous=NORMAL`, `busy_timeout=5000`, `cache_size=-4000`)
- [x] Crypto vault **AES-256-GCM** (encrypt/decrypt OAuth tokens & API keys)
- [x] Auth helpers: JWT signing/verification + **Scoped Device API Key** helpers + internal header verification
- [x] Kontrak event envelope & AI tool descriptor (JSON Schema + risk tier enum)
- [x] Verifikasi compile & unit tests `eeaao-common` (`cargo test --workspace` — **8/8 PASSED** termasuk PBKDF2 password hash)

### 1.3 Service: `services/gateway` (`eeaao-gateway`)
- [x] HTTP router tunggal `/api/v1/*` + `/healthz` + `/metrics` ringkas
- [x] Auth endpoints (`POST /api/v1/auth/login`, `GET/POST/DELETE /api/v1/auth/tokens`) + middleware JWT & scoped device tokens
- [x] Rate limiting ringan in-memory (mendukung `CF-Connecting-IP` dari Cloudflare Tunnel)
- [x] Internal reverse proxy ke tiap microservice (loopback HTTP; scope check per service/method)
- [x] WebSocket hub (`/api/v1/ws`) untuk push event real-time (alarm, FMP, IoT, Spotify)
- [x] Internal publish endpoint (`/internal/events`) untuk fan-out event ke WS klien
- [x] Verifikasi compile & tests routing + auth scope (`cargo test --workspace` — **4/4 PASSED** termasuk register/login/me/logout/invite guard)

### 1.4 Service: `services/notify` (`eeaao-notify`)
- [x] Skema SQLite: `scheduled_jobs`, `notifications_log`
- [x] Persistent scheduler (ticker tahan restart + retry exponential backoff)
- [x] Integrasi **ntfy** publisher (support self-hosted URL & auth token)
- [x] Integrasi **FCM / Web Push** (adapter interface siap isi kredensial)
- [x] Fan-out event ke `eeaao-gateway` WebSocket hub
- [x] CRUD API `/jobs`, `/send`, `/logs`, `/internal/notify`
- [x] Verifikasi compile & tests scheduler (`cargo test --workspace` — **2/2 PASSED**)

### 1.5 Service: `services/planner` (`eeaao-planner`)
- [x] Skema SQLite: `alarms`, `schedules`, `tasks`, `todos`, `goals`, `notes`, `notes_fts` (FTS5 + triggers), `holidays`, `external_sync_state`
- [x] CRUD `alarms` (dengan background loop trigger ke `eeaao-notify`)
- [x] CRUD `schedules` + ekspansi **RRULE** (`DAILY`, `WEEKLY`, `MONTHLY`, `YEARLY` + `INTERVAL`/`COUNT`/`UNTIL`)
- [x] CRUD `tasks`, `todos`, `goals` (dengan tracking progres `progress_pct`)
- [x] CRUD `notes` + pencarian teks penuh **FTS5** (`GET /notes/search?q=` dengan sanitasi query)
- [x] Modul **Data Libur Nasional** (`GET/POST /holidays`, `POST /holidays/sync` dari feed JSON/API)
- [x] Adaptor sinkronisasi **Google Calendar** (scaffold token-based `EEAAO_GOOGLE_CAL_ACCESS_TOKEN`, siap disambung vault Fase 2)
- [x] Adaptor sinkronisasi **Notion** (database query API via `EEAAO_NOTION_TOKEN` + `EEAAO_NOTION_DATABASE_ID`)
- [x] Verifikasi compile & tests (`cargo test --workspace` — **4/4 PASSED**)

---

## Fase 2 — Telemetry, Find My Phone, Android Headless Service & Accounts

### 2.1 Service: `services/telemetry` (`eeaao-telemetry`)
- [x] Skema SQLite: `device_telemetry`, `daily_usage_summary`, `device_locations`, `fmp_commands`, `geofences`
- [x] Endpoint `POST /batch` (via gateway `/api/v1/telemetry/batch`) untuk app usage, screen time, baterai, CPU/RAM/network + rollup `daily_usage_summary`
- [x] Endpoint agregasi `GET /usage` & `GET /summary?range=7d`
- [x] Retention job otomatis harian (`raw` telemetry 30 hari, lokasi 90 hari, agregasi harian permanen) + `POST /retention/run`
- [x] Endpoint **Find My Phone**: `POST /fmp/:device_id/location`, `GET /latest`, `GET /history`, `POST /command` (`locate`, `ring`, `lost_mode`, `clear_lost_mode`), `GET /commands`, `POST /commands/:cmd_id/ack`, geofence Haversine enter/exit alerts
- [x] Verifikasi compile & tests (`cargo test --workspace` — **4/4 PASSED**)

### 2.2 Service: `services/accounts` (`eeaao-accounts`)
- [x] Skema SQLite: `devices`, `sessions`, `oauth_connections` (encrypted secret via AES-256-GCM vault, metadata-only on read!), `login_alerts`
- [x] Registrasi, list, dan revoke perangkat EEAAO (+ cascade revoke sesi aktif)
- [x] Manajemen sesi aktif perangkat EEAAO (`GET/POST /sessions`, `DELETE /sessions/:id`)
- [x] Status kesehatan & masa berlaku OAuth token (`GET /oauth`, `GET /health` tanpa expose raw secret)
- [x] Endpoint `POST /alerts/ingest` (+ inferensi severity otomatis & trigger `ntfy`/WS untuk `high`/`critical`), `GET /alerts`, `POST /alerts/:id/ack`
- [x] Verifikasi compile & tests (`cargo test --workspace` — **3/3 PASSED**)

### 2.3 Client: `clients/android-service` (Kotlin, Tanpa UI)
- [x] Inisialisasi proyek Gradle Kotlin Android (`minSdk 26`, tanpa launcher Activity / UI)
- [x] Provisioning konfigurasi tanpa UI (`ConfigProvisionReceiver` signature-protected + `eeaao_config.json`)
- [x] `BootReceiver` untuk auto-start setelah HP restart / update paket
- [x] `EeaaoTelemetryWorker` (`WorkManager`) untuk batch kirim `UsageStats` & baterai
- [x] `EeaaoFmpService` (`ForegroundService` + OkHttp WebSocket + polling fallback + alarm-stream `Ringtone` + dynamic 1m interval saat `lost_mode`)
- [x] Build & unit test Gradle lokal di Windows (`testDebugUnitTest` **2/2 PASSED**, `assembleDebug` **3.24 MB**, `assembleRelease` R8 **0.43 MB**; komentar `--es` di `AndroidManifest.xml` sudah diperbaiki)

---

## Fase 3 — AI Control Plane & MCP Server (`services/ai`)

- [x] Skema SQLite: `ai_action_logs`, `ai_pending_approvals`, `ai_reports`, `ai_runtime_settings`
- [x] Client **Custom OpenAI-Compatible API** (`base_url`, `api_key` dari env `EEAAO_AI_API_KEY`, `model`, `extra_headers`, tool calling loop maks 4 round)
- [x] **Tool Registry** lintas microservice (32 tool mencakup read, report, execute, connect, configure/high-risk) dengan validasi required JSON Schema & risk tiers (`read`, `low_write`, `confirm`, `high_risk`)
- [x] **Secret Redaction** middleware rekursif sebelum data masuk context LLM & audit log
- [x] **Global Kill Switch** (`ai.mode: off | read_only | confirm_high_risk | full` + proteksi agar AI tidak bisa mengaktifkan `full`)
- [x] Antrean **Human-in-the-loop Approval** (TTL default 10 menit, endpoint `/approvals` & `/approvals/:id/decision`, notifikasi via `ntfy`/WS)
- [x] Built-in **MCP Server** (`POST /mcp` JSON-RPC 2.0: `initialize`, `notifications/initialized`, `tools/list`, `tools/call`)
- [x] Endpoint `POST /chat`, `POST /reports/generate`, `GET /reports` (daily_digest, security_audit, system_health + optional AI summary & push `ntfy`)
- [x] Verifikasi compile & unit tests (`cargo test -p eeaao-ai` — **12/12 PASSED** termasuk codec tool-name `.` ↔ `__`)
- [x] Tambah panel UI + endpoint `GET/POST /api/v1/ai/config` & `POST /api/v1/ai/models/fetch` (input `base_url` + `api_key` terenkripsi AES-256-GCM, fetch daftar model OpenAI/Ollama, dropdown pilih model + input manual)

---

## Fase 4 — Health & Spotify

### 4.1 Service: `services/health` (`eeaao-health`)
- [ ] Skema SQLite: `health_metrics`, `workouts`, `health_sync_logs`
- [ ] CRUD log kesehatan & olahraga
- [ ] Endpoint sinkronisasi `POST /health/sync/health-connect`
- [ ] Adaptor opsional `POST /health/sync/google-fit`
- [ ] Tambahkan `EeaaoHealthSyncWorker` pada `clients/android-service`
- [ ] Unit & integration tests

### 4.2 Service: `services/spotify` (`eeaao-spotify`)
- [ ] OAuth2 PKCE flow & penyimpanan token terenkripsi via vault
- [ ] Endpoint `now-playing`, `control`, `history`, `stats`
- [ ] **Playlist Builder**: `POST /spotify/playlists`, `POST /spotify/playlists/{id}/tracks`, `POST /spotify/playlists/generate`
- [ ] Background poller ringan untuk merekam histori lagu
- [ ] Unit & integration tests

---

## Fase 5 — IoT Ecosystem (`services/iot`)

- [ ] Skema SQLite: `iot_devices`, `iot_readings`, `iot_commands`, `iot_rules`
- [ ] Device registry & HTTP ingest endpoint (`POST /iot/ingest`)
- [ ] Integrasi **MQTT** opsional (`rumqttc` → Mosquitto lokal)
- [ ] Command queue & state sync ke perangkat IoT
- [ ] Automation rule engine sederhana (`if sensor > threshold then action`)
- [ ] Unit & integration tests

---

## Fase 6 — Social Media & Scheduling Upload (Terakhir) (`services/social`)

- [ ] Skema SQLite: `social_accounts`, `social_metric_snapshots`, `content_plans`, `scheduled_posts`
- [ ] Multi-account registry & status token
- [ ] Laporan `views`, `trends`, `visitors` (agregasi harian permanen)
- [ ] Adaptor analitik bertahap: YouTube → Instagram/Facebook/Threads → X/TikTok
- [ ] **Content Upload Scheduler**: CRUD `scheduled_posts` (`draft | scheduled | uploading | published | failed_manual_fallback`)
- [ ] Worker publisher otomatis + fallback pengingat `ntfy`/FCM untuk publish manual
- [ ] Unit & integration tests

---

## Fase 7 — Native Arch Linux Packaging, Deployment & Verification

- [ ] Build/cross-compile release seluruh binary (`cargo build --release --workspace`)
- [ ] Verifikasi ukuran binary & RAM idle tiap service (target ~6–16 MB RSS)
- [x] Buat `deploy/systemd/eeaao.target` + unit `eeaao@.service` + `eeaao.slice` + `eeaao-tunnel.service` + skrip `deploy/{setup,backup,package}.sh`
- [x] Buat `deploy/systemd/eeaao-backup.service` & `eeaao-backup.timer` *(ditambah `ReadWritePaths` direktori DB agar backup WAL `-shm` aman di bawah `ProtectSystem=strict`)*
- [ ] Verifikasi end-to-end di Arch Linux (2 GB RAM) dengan Cloudflare Tunnel
- [ ] Finalisasi dokumentasi `docs/*.md` & `TODO.md`

---

## Backlog / Tugas Tambahan (Diisi Dinamis Saat Ditemukan)

- [ ] Tambahkan `POST /api/v1/auth/refresh` (rotating refresh token) di `eeaao-gateway`
- [ ] Tambahkan support Unix Domain Socket (`/run/eeaao/*.sock`) opsional di `eeaao-gateway` & semua service untuk deployment Arch Linux
- [ ] Sambungkan Google Calendar OAuth2 token refresh ke vault `eeaao-accounts` pada Fase 2
- [x] Cegah job terjadwal berstatus `sent` saat semua kanal dilewati. Uji juga kombinasi kanal berhasil dan dilewati.
- [x] Hindari pengiriman ulang ke kanal sukses jika kanal lain gagal ketika scheduler mencoba ulang (`channels_json` diperbarui ke `failed_channels`, test `partial_failure_retries_only_failed_channels` lulus).
- [ ] Implementasikan pengiriman nyata FCM HTTP v1 & Web Push VAPID di `eeaao-notify` setelah kredensial siap
- [ ] Tambahkan parser IMAP email opsional di `eeaao-accounts` untuk menarik email peringatan login otomatis ke `/alerts/ingest`
- [ ] Tambahkan `gradlew` wrapper di `clients/android-service` & `clients/android-app` untuk portabilitas Linux/CI
- [ ] Tambahkan release signing config (via env/keystore lokal, jangan di-commit) untuk `app-release-unsigned.apk` di kedua proyek Android
- [ ] Perbarui `clients/windows-app` dengan *toggle* opsional `auto-build` release / icon `.ico` khusus bila diperlukan
- [ ] Tambahkan `DELETE /api/v1/auth/users/:id` (hapus permanen user yang sudah dinonaktifkan) di `eeaao-gateway`
- [ ] Catatan dev Windows: karena path `d:\Project's\Cloud\EEAAO` memiliki apostrof `'`, arahkan build dir ke folder tanpa apostrof (`CARGO_TARGET_DIR` & Gradle `-I C:\Users\fpaas\.eeaao-android-build\redirect-build.gradle`)
- [ ] Perluas tool `system.services_status` di `eeaao-ai` untuk mengecek `/healthz` seluruh 9 microservice sekaligus (saat ini mengecek gateway `/healthz`)
- [ ] Izinkan `eeaao-ai` membaca `EEAAO_AI_API_KEY` langsung dari vault `eeaao-accounts` selain env var
