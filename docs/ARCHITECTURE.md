# EEAAO — System Architecture

## Antarmuka gateway dan klien

- `/admin` menyajikan halaman masuk dashboard. Gateway memeriksa scope admin pada metrik, status layanan, koneksi, manajemen pengguna dan token, konfigurasi AI, pengambilan model dan audit AI. Klien lama dengan scope baca biasa akan menerima HTTP 403 pada rute ini.
- `/pc`, `/` dan `/ui` menyajikan ruang kerja PC. Aplikasi Windows membuka `/pc` tanpa meneruskan JWT desktop ke browser. Sesi admin dan sesi PC memakai kunci sessionStorage terpisah di origin yang sama.
- Klien Android memakai API langsung dan tetap terpisah dari layanan Android tanpa UI. Pemisahan tampilan ini tidak mengubah kepemilikan data planner. Satu instalasi masih menggunakan agenda bersama.

## 1. Tujuan & Prinsip Desain

**EEAAO** (*Everything Everywhere All At Once*) adalah platform asisten pribadi berbasis **native Rust microservices** yang dirancang khusus agar berjalan sangat ringan di **Arch Linux (Intel CPU, 2 GB RAM)** tanpa Docker dan tanpa broker berat.

Prinsip utama:
1. **Database-per-service (SQLite WAL)** — isolasi data bersih, zero daemon DB terpisah, backup mudah dengan `.backup` + `zstd`.
2. **Zero Heavy Middleware** — tidak ada Kafka, RabbitMQ, Redis, Consul, Elasticsearch, atau Kubernetes.
3. **Single Public Entry** — hanya `eeaao-gateway` yang diekspos ke **Cloudflare Tunnel (`cloudflared`)**; seluruh microservice lain hanya bind ke loopback (`127.0.0.1`) atau Unix Domain Socket (`/run/eeaao/*.sock`).
4. **Scoped Zero-Trust Auth** — setiap perangkat (HP headless, PC agent, ESP32/IoT, UI) memiliki token sendiri dengan daftar *scope* minimal.
5. **AI-Native with Guardrails** — seluruh kapabilitas diekspos melalui Tool Registry & MCP Server dengan secret redaction, risk tiers, dan human approval untuk aksi `high_risk`.

## 2. Diagram Arsitektur

```mermaid
flowchart TB
    subgraph Clients["Clients & Devices"]
        Android["Android Headless Service\n(Kotlin, No UI: FMP + Telemetry + Health Connect)"]
        Web["Web / Mobile / CLI Clients"]
        PC["Desktop Telemetry Agent"]
        IoT["IoT Devices (ESP32 / Sensors)"]
    end

    CF["Cloudflare Tunnel (cloudflared)"]

    subgraph Arch["Arch Linux (2 GB RAM) — systemd eeaao.target"]
        GW["eeaao-gateway (:5555)\nAuth, Rate Limit, Proxy, WS Hub"]
        PLAN["eeaao-planner (:8081)\nAlarm, RRULE, Google Cal, Notion, Holidays, Notes"]
        NOTIF["eeaao-notify (:8082)\nScheduler, ntfy, FCM/WebPush"]
        TELEM["eeaao-telemetry (:8083)\nUsage Logs, Find My Phone, Geofence"]
        ACCT["eeaao-accounts (:8084)\nDevices, Sessions, OAuth Health, Login Alerts"]
        AI["eeaao-ai (:8085)\nCustom LLM API, MCP Server, Approvals, Reports"]
        HEALTH["eeaao-health (:8086)\nHealth Logs, Workouts, Health Connect"]
        SPOT["eeaao-spotify (:8087)\nPlayback, History, Playlist Builder"]
        IOT["eeaao-iot (:8088)\nMQTT/HTTP Bridge, Rules, Commands"]
        SOC["eeaao-social (:8089, Fase 6)\nAnalytics, Content Plan, Upload Scheduler"]
        MQTT["Mosquitto (Opsional, ~5 MB)"]
    end

    Android & Web & PC --> CF --> GW
    IoT --> MQTT --> IOT
    GW --> PLAN & NOTIF & TELEM & ACCT & AI & HEALTH & SPOT & IOT & SOC
    AI -.->|Scoped Internal Call| GW
```

## 3. Anggaran memori dan operasi di Arch Linux

Enam unit `eeaao@.service` di bawah `eeaao.slice` berbagi batas tekanan memori 400 MiB dan batas maksimum 460 MiB. Setiap proses memakai dua worker Tokio, maksimal dua koneksi SQLite dan cache 4.000 KiB per koneksi. Pembaruan waktu aktivitas sesi dibatasi per 30 detik jika IP dan user agent tidak berubah.

Dasbor admin membaca RSS dari `/proc/self/status` tiap layanan. Angka gabungan hanya ditampilkan bila keenam pengukuran tersedia. Cgroup juga menghitung cache, sedangkan RSS dapat menghitung halaman bersama beberapa kali. Ukur penggunaan total host termasuk cloudflared, backup dan OS saat uji beban. Anggaran bukan hasil pengukuran di Intel Atom.

Lihat [operasi dan pemulihan](DEPLOY_CLOUDFLARED.md). Unit aplikasi memakai akun terpisah serta `KillSignal=SIGINT` agar cocok dengan penanganan shutdown Tokio.

## 4. Alur Autentikasi & Keamanan

- **Master User Auth**: `POST /api/v1/auth/login` menghasilkan JWT HS256 berumur pendek (`access_token`).
- **Device Auth**: Header `Authorization: Bearer eeaao_dev_<id>.<secret>` atau `X-API-Key`. Token di-hash (SHA-256) saat disimpan di DB.
- **Internal Service Trust**: Gateway menyuntikkan header internal `X-Internal-Token` (shared secret dari config/env) serta `X-Auth-Subject` dan `X-Auth-Scopes` ke service di belakangnya. Microservice hanya menerima request yang memiliki `X-Internal-Token` valid (kecuali `/healthz`).
- **Secret Vault**: Token OAuth eksternal & AI API key dienkripsi memakai AES-256-GCM dengan master key 32-byte (`EEAAO_MASTER_KEY`).

## 5. Alur Event Real-Time & Notifikasi

1. Service sumber (misal `eeaao-planner` saat alarm jatuh tempo, atau `eeaao-telemetry` saat geofence terpicu) mengirim event ke `eeaao-notify` (`POST /internal/notify`).
2. `eeaao-notify` mencatat job/log ke SQLite, mengirim push via **ntfy** dan/atau **FCM / Web Push**, serta memanggil `eeaao-gateway` (`POST /internal/events`) untuk meneruskan event ke klien yang terhubung via WebSocket (`/api/v1/ws`).
