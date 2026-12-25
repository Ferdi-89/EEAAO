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
- **Komunikasi Internal**: Loopback HTTP/JSON (`127.0.0.1:808x`) — mendukung migrasi ke Unix Domain Socket (`/run/eeaao/*.sock`) di Arch Linux via config.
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
  - `eeaao-gateway`: `127.0.0.1:8080` (publik via `cloudflared`)
  - `eeaao-planner`: `127.0.0.1:8081`
  - `eeaao-notify`: `127.0.0.1:8082`
  - `eeaao-telemetry`: `127.0.0.1:8083`
  - `eeaao-accounts`: `127.0.0.1:8084`
  - `eeaao-ai`: `127.0.0.1:8085`
  - `eeaao-health`: `127.0.0.1:8086`
  - `eeaao-spotify`: `127.0.0.1:8087`
  - `eeaao-iot`: `127.0.0.1:8088`
  - `eeaao-social`: `127.0.0.1:8089`

## 4. Latest Handoff Log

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
  - **GitHub & CI**: repo `https://github.com/Ferdi-89/EEAAO.git`, `.github/workflows/ci.yml`, `docs/TESTING.md`, `tests/smoke_test.sh`.
- **Blocker / Verification Pending**:
  - `cargo test --workspace` terblokir Windows *Application Control* (`os error 4551`) saat mengeksekusi `build_script_build` unsigned di mesin Windows ini.
  - `./gradlew testDebugUnitTest` untuk Android menunggu Android SDK/Gradle.
- **Next Exact Step**: Lanjut menulis **Fase 4** (`services/health` + `EeaaoHealthSyncWorker` Android, dan `services/spotify` dengan **Playlist Builder**). Verifikasi compile/test Cargo dilakukan di server Arch Linux atau setelah kebijakan Windows disesuaikan.
