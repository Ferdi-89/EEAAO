# EEAAO — API Reference

Gateway menyajikan ruang kerja PC di `/`, `/ui` dan `/pc`. Halaman masuk administrator tersedia di `/admin`. API memakai awalan `/api/v1`, kecuali `/healthz` dan `/metrics`.

Aset antarmuka berasal dari gateway sendiri melalui `GET /assets/identity.css` dan `GET /assets/orbit.svg`.

## 1. Standar Header & Error

- Auth header: `Authorization: Bearer <jwt_or_device_token>`
- Content-Type: `application/json`
- Format error standar:
  ```json
  {
    "error": {
      "code": "bad_request",
      "message": "Penjelasan singkat error",
      "details": null
    }
  }
  ```

## 2. System & Auth (`eeaao-gateway`)

| Method | Path | Scope | Deskripsi |
|---|---|---|---|
| `GET` | `/healthz` | public | Liveness check gateway |
| `GET` | `/api/v1/system/services` | `admin` | Status kesehatan, `gateway_bind`, dan `services.<nama>.rss_kib` jika tersedia |
| `GET` | `/api/v1/system/connections` | `admin` | Daftar koneksi WebSocket live, sesi login JWT aktif, dan aktivitas `device_tokens` |
| `POST` | `/api/v1/system/connections/:id/revoke` | `admin` | Putuskan / revoke sesi login aktif atau device token secara paksa (langsung menutup WS) |
| `GET` | `/metrics` | `admin` | Waktu aktif, permintaan, klien WS dan `rss_kib` proses gateway |
| `GET` | `/api/v1/auth/registration-status` | public | Cek apakah registrasi aktif (`enabled`) & butuh kode undangan (`invite_required`) |
| `POST` | `/api/v1/auth/register` | public | Daftar akun baru (`PBKDF2-HMAC-SHA256`), langsung mengembalikan JWT + sesi |
| `POST` | `/api/v1/auth/login` | public | Login master admin atau user terdaftar, mengembalikan JWT + sesi |
| `GET` | `/api/v1/auth/me` | authenticated | Profil akun aktif (`username`, `display_name`, `email`, `role`, `scopes`) |
| `POST` | `/api/v1/auth/logout` | authenticated | Revoke sesi JWT aktif di server & tutup WebSocket terkait |
| `GET` | `/api/v1/auth/users` | `admin` | Daftar akun terdaftar (metadata only, tanpa `password_hash`) |
| `POST` | `/api/v1/auth/users/:id/disable` | `admin` | Nonaktifkan akun user & cabut seluruh sesi aktifnya |
| `POST` | `/api/v1/auth/tokens` | `admin` | Buat scoped device token baru |
| `GET` | `/api/v1/ws` | authenticated | WebSocket real-time untuk alarm, FMP, Spotify, IoT |

## 3. Planner & Notes (`eeaao-planner`)

| Method | Path | Scope | Deskripsi |
|---|---|---|---|
| `GET/POST` | `/api/v1/planner/alarms` | `planner:*` | List / buat alarm |
| `PATCH/DELETE` | `/api/v1/planner/alarms/:id` | `planner:write` | Update / hapus alarm |
| `GET/POST` | `/api/v1/planner/schedules` | `planner:*` | Jadwal / kalender (mendukung `rrule`) |
| `GET` | `/api/v1/planner/schedules/expand?from=&to=` | `planner:read` | Ekspansi event berulang dalam rentang waktu |
| `GET/POST` | `/api/v1/planner/tasks` | `planner:*` | Tugas dengan prioritas, due date, dan status |
| `PATCH/DELETE` | `/api/v1/planner/tasks/:id` | `planner:write` | Update / hapus tugas |
| `GET/POST` | `/api/v1/planner/todos` | `planner:*` | Checklist todo cepat |
| `PATCH/DELETE` | `/api/v1/planner/todos/:id` | `planner:write` | Toggle / hapus todo |
| `GET/POST` | `/api/v1/planner/goals` | `planner:*` | Target relasional bergaya Notion (properti `status`, `priority`, `category`, `progress_mode`, `cover_color`, `deadline`, live rollup todo/tugas/jadwal/alarm/catatan) |
| `GET/PATCH/DELETE` | `/api/v1/planner/goals/:id` | `planner:*` | Detail 5 grup item tertaut (`{ goal, todos, tasks, schedules, alarms, notes }`), update properti/progres, hapus (`?cascade=true` hapus anak; default lepas `goal_id = NULL`) |
| `GET/POST` | `/api/v1/planner/notes` | `planner:*` | Catatan dengan tag |
| `GET` | `/api/v1/planner/notes/search?q=` | `planner:read` | Pencarian teks penuh SQLite **FTS5** |
| `GET/POST` | `/api/v1/planner/holidays` | `planner:*` | Daftar / tambah libur nasional & kustom |
| `POST` | `/api/v1/planner/holidays/sync` | `planner:write` | Sinkronisasi libur nasional dari sumber ICS/API |
| `POST` | `/api/v1/planner/integrations/google-calendar/sync` | `planner:write` | Sinkronisasi Google Calendar (OAuth2) |
| `POST` | `/api/v1/planner/integrations/notion/sync` | `planner:write` | Sinkronisasi database Notion |

Pada Linux, RSS dibaca dari `VmRSS` dalam KiB saat diminta. Gateway mengembalikan `null` untuk data yang tidak tersedia. Endpoint kesehatan gateway publik tidak menyertakan memori.

## 4. Notifications & Scheduler (`eeaao-notify`)

Pengiriman berhasil (`ok=true`) bila minimal satu kanal menerima pesan dan tidak ada kegagalan. FCM dan Web Push masih dilewati. Produksi juga melewati ntfy jika `EEAAO_NTFY_ENABLED=false`. Jika semua kanal dilewati, `ok=false`, `errors=["no_available_channel"]` dan scheduler mengikuti kebijakan retry biasa.

| Method | Path | Scope | Deskripsi |
|---|---|---|---|
| `GET/POST` | `/api/v1/notify/jobs` | `notify:*` | List / jadwalkan job notifikasi |
| `DELETE` | `/api/v1/notify/jobs/:id` | `notify:write` | Batalkan job |
| `POST` | `/api/v1/notify/send` | `notify:write` | Kirim notifikasi instan (`ntfy`, `fcm`, `ws`) |
| `GET` | `/api/v1/notify/logs` | `notify:read` | Histori pengiriman notifikasi |

## 5. Telemetry & Find My Phone (`eeaao-telemetry` — Fase 2)

- `POST /api/v1/telemetry/batch`, `POST /api/v1/telemetry/retention/run`
- `GET /api/v1/telemetry/usage`, `GET /api/v1/telemetry/summary?range=7d`
- `POST /api/v1/fmp/:device_id/location`, `GET /api/v1/fmp/:device_id/latest`, `GET /api/v1/fmp/:device_id/history`
- `POST /api/v1/fmp/:device_id/command` (`locate`, `ring`, `lost_mode`, `clear_lost_mode`)
- `GET /api/v1/fmp/:device_id/commands?status=pending`, `POST /api/v1/fmp/:device_id/commands/:cmd_id/ack`
- `GET/POST /api/v1/fmp/geofences`, `DELETE /api/v1/fmp/geofences/:id`

## 6. Accounts & Logins (`eeaao-accounts` — Fase 2)

- `GET/POST /api/v1/accounts/devices`, `DELETE /api/v1/accounts/devices/:id`
- `GET/POST /api/v1/accounts/sessions`, `DELETE /api/v1/accounts/sessions/:id`
- `GET/POST /api/v1/accounts/oauth`, `DELETE /api/v1/accounts/oauth/:id` *(metadata-only on read, secrets encrypted via AES-256-GCM)*
- `GET /api/v1/accounts/health`
- `POST /api/v1/accounts/alerts/ingest`, `GET /api/v1/accounts/alerts`, `POST /api/v1/accounts/alerts/:id/ack`

## 7. AI & MCP (`eeaao-ai` — Fase 3)

- `GET/POST /api/v1/ai/config` (admin) *(simpan `base_url`, `model`, dan `api_key` terenkripsi AES-256-GCM; read hanya mengembalikan `has_api_key`)*
- `POST /api/v1/ai/models/fetch` (admin) *(ambil daftar model dari `{base_url}/models` OpenAI-compatible / Ollama)*
- `POST /api/v1/ai/chat`, `POST /api/v1/ai/reports/generate`, `GET /api/v1/ai/reports`
- `GET /api/v1/ai/tools`, `POST /api/v1/ai/tools/:name/invoke`
- `GET /api/v1/ai/approvals`, `POST /api/v1/ai/approvals/:id/decision`
- `GET /api/v1/ai/audit` (admin)
- `POST /api/v1/mcp` (Model Context Protocol — Streamable HTTP)

## 8. Health, Spotify, IoT & Social (Fase 4–6)

- **Health**: `/api/v1/health/metrics`, `/workouts`, `/sync/health-connect`, `/sync/google-fit`
- **Spotify**: `/api/v1/spotify/now-playing`, `/control`, `/history`, `/stats`, `/playlists`, `/playlists/:id/tracks`, `/playlists/generate`
- **IoT**: `/api/v1/iot/devices`, `/ingest`, `/devices/:id/command`, `/rules`
- **Social (Fase 6)**: `/api/v1/social/accounts`, `/reports/views`, `/reports/trends`, `/reports/visitors`, `/posts` (scheduling upload)
