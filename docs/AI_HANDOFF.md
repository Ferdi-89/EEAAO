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

- [x] Verifikasi inventaris 77 tool dari registri. Enam entri Health, Spotify, IoT dan Social menunggu implementasi layanan. Inventaris tidak mengubah hak akses atau status deployment.

- **Last Updated**: 2026-12-26
- [x] Tambah skill dan panduan operator AI. `operator:inspect` dan `operator:request` dapat diberikan lewat token MCP tanpa scope admin. Keputusan persetujuan menolak token perangkat. Tes workspace, build release dan smoke integrasi Windows lulus.
- **Blocker / Verification Pending**: Runtime dan token operator produksi belum dikonfigurasi. Pengujian Arch Linux dan Cloudflare masih tertunda.
- **Next Exact Step**: Pasang skill pada runtime tujuan dan verifikasi katalog MCP dengan token operator terpisah pada gateway produksi.

- **Last Updated**: 2026-12-26
- [x] Audit perubahan Antigravity (2026-12-26). Tes workspace Rust, build release Windows, smoke terisolasi enam layanan, 2 tes dashboard dan pemeriksaan skrip deployment lulus. Migrasi port 5555–5560 konsisten pada installer dan tunnel.
- [ ] Tetapkan anggaran jumlah pemanggilan tool, durasi, dan ukuran konteks per permintaan AI. Batas duplikasi saat ini hanya menghentikan pengulangan identik berturut-turut.
- [ ] Kurangi beban sinkronisasi planner. Gabungkan event WebSocket beruntun, agregasikan hitungan Goals dalam SQL, serta pisahkan status sinkronisasi HTTP dari status koneksi WS.
- **Blocker / Verification Pending**: Login browser live, pengukuran Atom, systemd dan Cloudflare di server belum diverifikasi pada sesi audit.
- **Next Exact Step**: Tambahkan batas kerja chat AI dan ukur sinkronisasi workspaces berisi banyak Goals pada server target.

### Catatan Antigravity sebelumnya

- **Last Updated**: 2026-12-26 (v0.6: Decluttered, Calm Android UI Verified Live Online on `22071219CG`)
- [x] **Declutter & Penyederhanaan UX `clients/android-app` (v0.6)**:
  - `HomeScreen.kt` + `MainActivity.kt`: dirombak mengikuti kesederhanaan Stitch `home.html` (hapus duplikasi KPI & count tiles, fokus 1 kartu gelap `#141926` jam + agenda terdekat, `AKSI CEPAT` 4 ikon, `Agenda Hari Ini` terpadu, `Target Aktif` maks 2, `Catatan Terbaru` maks 2, conditional AI approval card, dan 1-tap `Masuk ulang` pada `HTTP 401`).
  - `AlarmTab.kt` (hapus `Server Sync` redundan, menu `⋯`), `TodoTab.kt` (hapus 4 `StatChip` → 1 baris ringkas), `NotesTab.kt` (menu `⋯`), `HubScreen.kt` (detail ADB `com.eeaao.service` & modul Fase 4–6 dipindah ke sheet klik-untuk-buka).
  - **Verifikasi v0.6**: `testDebugUnitTest assembleDebug` **`BUILD SUCCESSFUL`** (**4/4 PASSED** `0.333s`, **`17.71 MB`**, 0 warning). Terpasang live di `22071219CG` (`mWakefulness=Awake`, 0 crash, status **`● Online`** memuat data VPS asli: `05:00 jadwal`, `Menurunkan berat badan`, `Target diet`).
- [x] **Diagnostik Error Sinkronisasi & Poles `HomeScreen.kt` (`clients/android-app`, v0.5.3)**:
  - `WorkspaceState.kt`: tambah `describeLoadError` agar pesan error menampilkan penyebab asli (`HTTP 401` sesi kedaluwarsa, host tidak terjangkau/Mode Pesawat/URL, `SSLException`, `IOException`, `HTTP 5xx`, `SerializationException`) + snackbar saat refresh manual.
  - `HomeScreen.kt`: `drawStopIndicator = {}` & `gapSize = 0.dp` pada `LinearProgressIndicator`, ringkas `Administrator` → `Admin`, `fontSize = 19.sp` SemiBold.
  - Terverifikasi: `testDebugUnitTest assembleDebug` **`BUILD SUCCESSFUL`** (**4/4 PASSED** `0.217s`, `app-debug.apk` **`17.61 MB`**, 0 error). Skema `Models.kt` dan migrasi `ensure_column` `services/planner` sudah dicek aman/backward-compatible.
- [x] **Implementasi Desain Google Stitch `EEAAO Mobile` (`projects/16229539649837166290`) di `clients/android-app` (v0.5.2)**:
  - `Theme.kt`: token persis Stitch (`#F6F7FA` / `#FFFFFF` / `#EFF1F6` / `#E4E7EE` / `#111827` / `#5B6472` / `#3E46C9` / `#EEF0FF` / `#15803D` / `#B45309` / `#B91C1C` / `#2563EB`) + dark anchor tokens (`darkPanel #101420`, `darkClock #141926`, `onDark #F8FAFC`, `onDarkMuted #94A3B8`, `darkOutline #232A3B`), Soft Dark selaras, skala tipografi compact.
  - `Components.kt`: `SoftCard` `10.dp` flat hairline, `DarkAnchorCard`, `BrandMark` dark `#101420` 3-bar, `CompactNavigationBar` flat (`0.dp` elevation + hairline divider), `FloatingBottomNav` & `SkeletonCard` `10.dp`.
  - `LoginScreen.kt` (header flat `#101420` orbit SVG + dark latency pill + `10.dp` card), `HomeScreen.kt` (`DarkAnchorCard` `#141926` + monospace progress), `AlarmTab.kt` (`DarkAnchorCard` `#141926` jam monospace), `PlannerScreen.kt` (dock sub-tab bawah flat `#FFFFFF` + FAB `10.dp` tanpa elevation), `CalendarTab.kt` & `AiStudioScreen.kt` (`10.dp` radius), `MonitorScreen.kt` (`BrandMark` + `DarkAnchorCard` ringkasan koneksi), `HubScreen.kt` (`BrandMark` + header `20.sp`). Seluruh fitur & RBAC tetap utuh.
  - **Verifikasi Android v0.5.2**: `testDebugUnitTest assembleDebug assembleRelease` **`BUILD SUCCESSFUL`** (**4/4 PASSED** `0.138s`, **`17.66 MB` debug / `2.19 MB` release R8**, 0 warning). **Terpasang live di HP `22071219CG` (`dy4ljvguuwkzsc8p`)**: `adb install -r` `Success`, `mWakefulness=Awake`, 0 crash `logcat`, screenshot Beranda Stitch terverifikasi tajam (tercatat minor polish `LinearProgressIndicator` stop indicator dot di `TODO.md`).
- [x] **Implementasi Desain Google Stitch `EEAAO Workspace PC` (`projects/16229539649837166290`) di `services/gateway/src/ui/pc.html`**:
  - Mengadopsi penuh token `EEAAO — Design System` (`Plus Jakarta Sans` + `JetBrains Mono` `tabular-nums`, `#F6F7FA` canvas, `#FFFFFF` surface, `#101420` dark panel, `#141926` dark clock, `#3E46C9` accent, 1px hairline border, flat elevation, ikon SVG 1.5px monokrom, **0 emoji**, **tanpa Tailwind CDN**, tanpa mengubah `identity.css` atau `/admin`).
  - Auth split (`#101420` orbit SVG, pil `Server aktif`, slot error inline, eye toggle password, conditional register fields), Topbar sticky (`Ctrl+K` command palette live, `Tersinkron · Xms`, `Sync`, avatar modal), Rail kiri (`PRODUKTIVITAS`, **Mini Kalender** interaktif, checkbox layer **Kalender Saya**, footer `SQLite FTS5 · Lokal`), Rail kanan **Asisten AI EEAAO** (`Perintah Cepat`, `77 tools · MCP`).
  - 5 view penuh: **Kalender** (KPI strip + Bulan/Minggu/Agenda + tabel item terjadwal), **Alarm** (KPI strip + `#141926` dark clock anchor + preset + switch toggle + tabel), **Todo & Tugas** (Kanban 3 kolom `Akan Datang | Dalam Proses | Selesai` + checklist todo cepat), **Catatan FTS5** (split pohon halaman ala Notion + kanvas dokumen + Markdown preview), dan **Target & OKR** (KPI strip + kartu 5 metrik + `GoalDetailPage` relasional, modal `Tautkan`, hapus lepas-vs-cascade).
  - **Verifikasi**: `vm.Script` OK (45 ID, 0 duplikat, 0 emoji, `137521 B`), `dashboard.test.cjs` (**2/2**), `cargo test -p eeaao-gateway` (**4/4 PASSED**), release `eeaao-gateway.exe` (**`4.77 MB`**), `node tests/isolated-smoke.mjs` (**PASS**), `GET /pc` **`HTTP 200`**. Inspeksi visual Chrome tertunda karena Chrome remote debugging belum aktif.
- [x] **Redesign Target/Goals Relasional bergaya Notion (v0.5)**:
  - `services/planner/src/main.rs`: migrasi SQLite idempoten `ensure_column` untuk `goals.{status,priority,category,progress_mode,cover_color}` dan `{alarms,schedules,tasks,todos,notes}.goal_id` + index; tambah `GET /goals/:id` (`{ goal, todos, tasks, schedules, alarms, notes }`); `enrich_goal_row` menghitung live rollup (`todos_total/done`, `tasks_total/done/in_progress`, `checklist_total/done`, `schedules_count`, `alarms_count/active_count`, `notes_count`, `progress_pct` otomatis pada `progress_mode="auto"`, `days_remaining`, `is_overdue`, `health`); `DELETE /goals/:id?cascade=bool` (default `NULL` unlink, `cascade=true` hapus seluruh anak); unit test `goal_rollup_computes_from_linked_todos_tasks_and_deadline`.
  - `services/ai/src/{tools,main}.rs`: katalog naik **76 → 77 tool** (tambah `planner.get_goal_detail`), tambah `goal_id` pada create/update alarms/schedules/tasks/todos/notes, properti Notion pada `create_goal`/`update_goal`, `cascade` pada `delete_goal`, dan update system prompt default.
  - `clients/android-app`: update `Models.kt`, `EeaaoApiClient.kt`, `LocalWorkspace.kt` (seed 2 target terhubung), `WorkspaceState.kt` (`withRollups`, `linkItemToGoal`, `deleteGoal(id, cascade)`), rewrite `GoalsTab.kt` (Overview + filter/sort/kategori + `GoalDetailPage` penuh dengan properti, rollup bar, 5 koleksi tertaut, inline quick-add, dialog `Tautkan`, unlink, hapus lepas-vs-cascade), dan `PlannerScreen.kt` (pemilih `GoalLinkSelector` pada sheet create/edit).
  - `services/gateway/src/ui/pc.html`: rewrite `renderGoalsView()` menjadi Target Hub bergaya Notion (KPI, filter/kategori/sort, kartu ringkas 5 metrik, `GoalDetailPage` dengan tabel properti inline, mode `auto`/`manual`, 5 grup koleksi + inline quick-add, modal `Tautkan`, modal hapus lepas-vs-cascade) + `<select>` `goal_id` & `.goal-badge` klik-ke-target di Kalender, Alarm, Todo/Tugas, dan Catatan.
  - `services/gateway/src/ui/index.html`: tampilkan `category`, `checklist_done/total`, `schedules_count`, `alarms_count`, `notes_count`, `deadline`, `progress_pct`, dan `health` badge pada `goalsList`, serta perbarui placeholder statis `MCP 77 tools`.
  - `tests/isolated-smoke.mjs`: ditambah verifikasi `planner.get_goal_detail`, auto-rollup `progress_pct === 50`, default unlink delete, dan `?cascade=true`.
  - **Verifikasi v0.5**: `cargo test --workspace` (**46/46 PASSED**, 0 warning), `cargo build --locked --release --workspace` (`accounts` `4.26 MB`, `ai` `4.44 MB`, `gateway` `4.73 MB`, `notify` `4.19 MB`, `planner` `4.46 MB`, `telemetry` `4.27 MB`), `node tests/isolated-smoke.mjs` (**PASS**), `node --test tests/dashboard.test.cjs` (**2/2**), JS `vm.Script` OK (`pc.html`/`index.html`), Android `testDebugUnitTest assembleDebug assembleRelease` (**4/4 PASSED** `0.242s`, **`17.66 MB` debug / `2.19 MB` release R8**, 0 warning).
- [x] **AI Tanpa Limit 4-Round & 76 Tool CRUD Penuh** (`services/ai`, `services/gateway`):
  - `services/ai/src/tools.rs`: katalog diperluas 34 → **76 tool** (CRUD penuh `alarms` + `snooze`/`ring`, `schedules` + `expand`, `tasks`, `todos`, `goals`, `notes` `list`/`search`/`create`/`update`/`delete`, `holidays` `create`/`delete`/`sync`, `integrations_status`, `notify` `jobs`/`cancel`/`send`, `telemetry` `usage`/`retention`, `fmp` `history`/`commands`/`geofences`, `accounts` `devices`/`sessions`/`oauth`/`alerts`, in-process `ai.*` self-tools, plus stub Fase 4–6). Return `204 DELETE` dinormalisasi ke `{ ok: true, deleted: true, http_status: 204 }`.
  - `services/ai/src/main.rs`: hapus `for _ in 0..4` → open `loop` (`max_tool_rounds` opsional, `0` = unlimited) dengan rem anti-stuck 3× panggilan identik berurutan, `tool_rounds` di respons, riwayat `60` pesan, client timeout `120s`, system prompt menyuntikkan UTC timestamp + timezone + jumlah tool + instruksi CRUD.
  - `services/ai/src/guardrails.rs`: boolean metadata `has_api_key`/`has_secret` dipertahankan tanpa membocorkan nilai secret.
  - `services/gateway/src/main.rs`: autentikasi dijalankan terlebih dahulu; **rate limit dilepas** pada `ai`/`mcp` terautentikasi (API umum `600/min`, login `20/min`, register `12/min`, pembersihan map pada `1024`).
- [x] **Pematangan `services/planner`**: tambah `POST /alarms/:id/snooze`, `POST /alarms/:id/ring`, `DELETE /holidays/:id`, validasi ketat `priority`/`status` tugas, `end_at >= start_at` jadwal, serta `progress_pct`/`description`/`unit` + validasi non-negatif pada goals.
- [x] **Android Agenda v0.4 (`clients/android-app`)**: sub-tab bar **`Kalender | Alarm | Todo | Catatan | Target`** dipindah ke **bawah** (di atas `NavigationBar`) dengan badge count; dipecah menjadi 5 sub-aplikasi kompleks (`CalendarTab.kt`, `AlarmTab.kt`, `TodoTab.kt`, `NotesTab.kt`, `GoalsTab.kt`) + `PlannerScreen.kt` (sheet edit/create penuh, Markdown toolbar & pratinjau, OKR ring Canvas, jam live & countdown, Kanban status cycle, fix `Icons.AutoMirrored.Outlined.Sort`).
- [x] **Web PC (`/pc`) & Admin (`/admin`)**: `pc.html` dirombak ke 5 aplikasi kaya (Kalender Bulan/Minggu/Agenda, Alarm jam live/preset/snooze/ring, Todo stats/filter/sort/tags/status, Catatan pin/grid-list/FTS5/pratinjau, Target OKR) + mobile bottom bar + info `tool_rounds` AI; `index.html` ditambah `snooze`/`ring`, status cycle tugas, hapus libur, toast `tool_rounds`.
- [x] **Verifikasi Penuh**: `cargo test --workspace` (**45/45 PASSED**), `cargo build --locked --release --workspace` (6 binary `4.19–4.69 MB`), `node tests/isolated-smoke.mjs` (**PASS**), `node --test tests/dashboard.test.cjs` (**2/2**), JS syntax `pc.html`/`index.html` OK, Android `testDebugUnitTest assembleDebug assembleRelease` (**4/4 PASSED** `0.794s`, **`17.84 MB` debug / `2.16 MB` release R8**, **0 warning**).
- [x] **Kesetaraan Fitur & Sinkronisasi Real-Time Lintas Platform (`planner.changed`)**:
  - `services/planner/src/main.rs`: tambah helper non-blocking `publish_planner_change` ke `http://{gateway_bind}/internal/events` (`EventEnvelope`, `topic: "planner.changed"`) pada seluruh mutasi `alarms`, `schedules`, `tasks`, `todos`, `goals`, `notes`, dan `holidays` + `sync_holidays`.
  - `clients/android-app`: `Formatters.kt` (`matchesRruleOnDate`, `rruleLabelId`), `PlannerScreen.kt` dirombak ke **5 tab langsung (`Kalender | Alarm | Todo | Catatan | Target`)** dengan **Month Calendar Grid** default + toggle `Bulan ⇄ Hari`, `Alarm` ala Google Clock, `Todo` quick-add + filter, `Catatan` penuh + tag + FTS5, `Target` progres; `HomeScreen.kt` menampilkan 4 kartu pintasan langsung (`Kalender`, `Alarm`, `Todo`, `Catatan` + jumlah live) & pratinjau catatan; `WorkspaceState.kt` auto-refresh saat WS menerima `planner.changed`.
  - `services/gateway/src/ui/pc.html` (juga dipakai `EEAAO-Desktop.exe` melalui Edge `--app`): dirombak menjadi 5 tab (`Kalender | Alarm | Todo | Catatan | Tugas`) dengan Month Grid + libur nasional + RRULE, toggle/RRULE alarm, edit & FTS5 search catatan, serta auto-reconnect WS `planner.changed` (`Tersinkron`).
  - `services/gateway/src/ui/index.html` (Admin): tambah kartu **Kalender / Jadwal** (`schedules`), tombol toggle aktif/nonaktif alarm, dan auto-refresh tab Agenda pada event WS `planner.changed`.
  - `clients/windows-app/EeaaoDesktop.cs`: label diperjelas bahwa ruang kerja PC memuat Kalender, Alarm, Todo, Catatan & Tugas tersinkron real-time.
  - **Verifikasi**: `cargo test -p eeaao-planner -p eeaao-gateway` (**4/4** & **4/4**, 0 warning), `node --test tests/dashboard.test.cjs` (**2/2**), `vm.Script` JS OK (`pc.html` & `index.html`), `EEAAO-Desktop.exe` (**38.0 KB**), Android `testDebugUnitTest assembleDebug` (**4/4 PASSED** `0.268s`, **`17.44 MB`**).
- [x] **Redesign Menyeluruh `clients/android-app` v0.2 (Material 3 + Offline-First)**:
  - `core/data/LocalWorkspace.kt` & `WorkspaceState.kt`: persistensi JSON lokal ringan (`eeaao_workspace_cache.json`, tanpa Room) dengan data contoh Mode Lokal + `WorkspaceController` berbasis `StateFlow`/`SharedFlow` lintas tab.
  - `LoginScreen.kt`: tab **Masuk | Daftar Akun** selalu terlihat, tombol **Tes** koneksi dengan latensi `ms`, preset URL (`HTTPS Tunnel`, `LAN :5555`, `Emulator :5555`), serta tombol **Masuk Mode Lokal (Offline)**.
  - `HomeScreen.kt`: `PullToRefreshBox`, shimmer skeleton, banner offline, Hero focus & alarm berikutnya, quick-action carousel, toggle task/todo, `+1` goal, kartu approval AI sesuai role.
  - `PlannerScreen.kt`: navigasi minggu `<`/`>`, M3 `DatePickerDialog` & `TimePicker`, chip prioritas & RRULE, CRUD penuh jadwal/tugas/target/catatan + pencarian lokal/FTS5.
  - `AiStudioScreen.kt`: riwayat chat persisten, rendering Markdown ringan, tombol salin, fallback lokal, serta Inspector berbasis role (`Config`/`Fetch Models` & `Audit` khusus `admin`).
  - `MonitorScreen.kt`: peta OSM + sheet tambah/hapus Geofence (radius `50–2000m`), tab `Perangkat` berbasis role (revoke sesi & kelola device tokens untuk `admin`), `Telemetri`, `Keamanan`, dan `Notifikasi`.
  - `HubScreen.kt` & `MainActivity.kt`: banner akun + konfirmasi logout, live ping server, deteksi `com.eeaao.service` via `PackageManager`, `CompactNavigationBar`, `SnackbarHost`, `AnimatedContent`, `BackHandler`, dan sheet Quick Capture; fix deprecation `Icons.AutoMirrored.Outlined.Login`.
  - **Verifikasi Gradle Android v0.2**: `testDebugUnitTest` **3/3 PASSED** (`0.124s`), `assembleDebug` **17.31 MB**, `assembleRelease` R8 **2.08 MB** (`shrinkResources` + `lintVitalRelease`, 0 warning).
- [x] **Port Move `8080–8090` → `5555–5564`** (commit `a9d1c76`, `8a6bdf7`): seluruh service & konfigurasi bebas dari rentang port `8080–8090`.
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
- **Blocker / Verification Pending**: Verifikasi visual browser live `/pc` tertunda (Chrome remote debugging di `chrome://inspect/#remote-debugging` belum aktif). `com.eeaao.service` belum terpasang (`INSTALL_FAILED_USER_RESTRICTED` sebelumnya). Verifikasi Linux/Arch Linux (`bash tests/deployment.sh`, `tests/smoke_test.sh`, pengukuran RSS live, dan aktivasi tunnel Cloudflare) belum dijalankan di VPS.
- **Next Exact Step**: Uji tab `Agenda` (`Kalender`/`Alarm`/`Todo`/`Catatan`/`Target`) dan `Pengaturan` v0.6 di HP fisik `22071219CG`, aktifkan Chrome remote debugging untuk inspeksi `/pc`, lalu tinjau perubahan lain yang belum di-commit di repo bila siap.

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
