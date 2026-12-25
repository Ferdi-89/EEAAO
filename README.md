# EEAAO — Personal Assistant Microservices (Rust)

## Pemasangan di Intel Atom 2 GB

Gunakan [paket Linux x86_64](docs/DEPLOY_ARCH.md) dan [panduan untuk AI pemasang](docs/DEPLOY_CLOUDFLARED.md). Paket mencakup enam layanan, instalasi systemd, pencadangan SQLite dan konfigurasi Cloudflare Tunnel. Verifikasi lokal dilakukan sebelum publikasi.

## Antarmuka

| Antarmuka | Akses | Fungsi |
|---|---|---|
| Dashboard Admin | `/admin` | Pemantauan server, pengguna, token, sesi dan pengaturan AI |
| Klien PC | `/pc`, `/`, `/ui` atau aplikasi Windows | Tugas, daftar cek, catatan, alarm, percakapan AI |
| Klien Android | `clients/android-app` | Agenda, persetujuan AI, lokasi perangkat dan notifikasi |

Masukkan URL dasar gateway pada klien native. Sesi Windows, PC web, Android dan admin terpisah. Layanan latar belakang `clients/android-service` tetap tanpa UI. Data planner masih dibagikan dalam satu instalasi.

**EEAAO** (*Everything Everywhere All At Once*) adalah server asisten pribadi berbasis **native Rust microservices** yang dirancang sangat ringan untuk **Arch Linux (Intel CPU, 2 GB RAM)** tanpa Docker dan diekspos aman melalui **Cloudflare Tunnel**.

## Untuk AI Agent yang Meng-clone Repo Ini

Mulai dari **[AGENTS.md](AGENTS.md)** → lanjut baca **[TODO.md](TODO.md)** (**Current State**) dan **[docs/AI_HANDOFF.md](docs/AI_HANDOFF.md)** sebelum mengubah kode. Centang `[x]` setiap task yang selesai, tambahkan `[ ]` jika ada tugas baru, dan perbarui **Latest Handoff Log** sebelum sesi berakhir.

## Dokumentasi

- [AGENTS.md](AGENTS.md) — Panduan entrypoint universal untuk semua AI agent (`CLAUDE.md`, `GEMINI.md`, `.cursorrules` mengarah ke sini)
- [TODO.md](TODO.md) — Checklist pembangunan dinamis & status progres terbaru
- [docs/AI_HANDOFF.md](docs/AI_HANDOFF.md) — Panduan melanjutkan pekerjaan untuk AI / developer lain
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — Arsitektur microservice & budget RAM 2 GB
- [docs/API.md](docs/API.md) — Referensi endpoint `/api/v1/*`
- [docs/AI_MCP.md](docs/AI_MCP.md) — AI Control Plane, Custom API, Guardrails & MCP Server
- [docs/ANDROID_SERVICE.md](docs/ANDROID_SERVICE.md) — Android Headless Background Service (tanpa UI)
- [docs/DEPLOY_ARCH.md](docs/DEPLOY_ARCH.md) — Panduan deploy native Arch Linux (`systemd` + `cloudflared`)
- [docs/DEPLOY_CLOUDFLARED.md](docs/DEPLOY_CLOUDFLARED.md) — Panduan AI deployer untuk VPS + Cloudflare Tunnel HTTPS statis & sinkronisasi URL semua klien
- [docs/TESTING.md](docs/TESTING.md) — Panduan pengujian & smoke test end-to-end

## Layanan (Microservices)

1. `eeaao-gateway` (`:8080`) — Entry point publik tunggal, Auth/JWT/Device Scope, Rate Limit, WebSocket Hub, Proxy
2. `eeaao-planner` (`:8081`) — Alarm, jadwal (RRULE), tugas, todo, target, catatan (FTS5), libur nasional, Google Calendar, Notion
3. `eeaao-notify` (`:8082`) — Persistent scheduler, **ntfy**, FCM/Web Push (tanpa Telegram)
4. `eeaao-telemetry` (`:8083`) — Device telemetry & Find My Phone *(Fase 2)*
5. `eeaao-accounts` (`:8084`) — Perangkat EEAAO, sesi, kesehatan OAuth, login alerts *(Fase 2)*
6. `eeaao-ai` (`:8085`) — Custom OpenAI-compatible API, Tool Registry, MCP Server, approval & audit *(Fase 3)*
7. `eeaao-health` (`:8086`) — Log kesehatan, olahraga, Health Connect / Google Fit *(Fase 4)*
8. `eeaao-spotify` (`:8087`) — Playback, histori, statistik, **pembuatan playlist** *(Fase 4)*
9. `eeaao-iot` (`:8088`) — MQTT/HTTP bridge, perintah & rules *(Fase 5)*
10. `eeaao-social` (`:8089`) — Analitik multi-akun & **scheduling upload konten** *(Fase 6 — terakhir)*
