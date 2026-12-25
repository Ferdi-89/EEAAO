# EEAAO — Panduan Deployment Arch Linux (Native, Tanpa Docker)

Panduan menjalankan seluruh microservice **EEAAO** secara native di **Arch Linux (Intel CPU, 2 GB RAM)** menggunakan `systemd` dan **Cloudflare Tunnel (`cloudflared`)**.

## 1. Struktur Direktori Server

```text
/opt/eeaao/bin/         # Binary hasil release build (eeaao-gateway, eeaao-planner, ...)
/etc/eeaao/eeaao.toml   # Konfigurasi produksi (chmod 640, owner root:eeaao)
/etc/eeaao/secrets.env  # EEAAO_MASTER_KEY, EEAAO_JWT_SECRET, EEAAO_INTERNAL_TOKEN, dll. (chmod 600)
/var/lib/eeaao/         # File SQLite WAL per service (planner.db, notify.db, ...)
/var/backups/eeaao/     # Backup harian terkompresi zstd
```

## 2. Pembuatan User & Build

```bash
sudo useradd --system --home-dir /var/lib/eeaao --shell /usr/bin/nologin eeaao
sudo mkdir -p /opt/eeaao/bin /etc/eeaao /var/lib/eeaao /var/backups/eeaao
sudo chown -R eeaao:eeaao /var/lib/eeaao /var/backups/eeaao

# Build release di mesin build / server
cargo build --release --workspace
sudo cp target/release/eeaao-* /opt/eeaao/bin/
```

## 3. Systemd Units & `eeaao.target`

Semua file unit akan tersedia di `deploy/systemd/` pada **Fase 7**:
- `eeaao.target` mengelompokkan seluruh service sehingga cukup satu perintah:
  ```bash
  sudo systemctl enable --now eeaao.target
  sudo systemctl status 'eeaao-*'
  ```
- Setiap unit memakai hardening: `NoNewPrivileges=true`, `PrivateTmp=true`, `ProtectSystem=strict`, `ProtectHome=true`, `ReadWritePaths=/var/lib/eeaao`, serta `MemoryMax=64M`–`128M`.

## 4. Cloudflare Tunnel (`cloudflared`)

> Untuk panduan langkah-demi-langkah lengkap khusus **AI deployer VPS** (termasuk firewall, `secrets.env`, `scripts/set_tunnel_url.sh`, sinkronisasi URL semua klien, dan troubleshooting), lihat **[DEPLOY_CLOUDFLARED.md](DEPLOY_CLOUDFLARED.md)**.

1. Install paket di Arch Linux: `sudo pacman -S cloudflared`
2. Login & buat tunnel:
   ```bash
   cloudflared tunnel login
   cloudflared tunnel create eeaao
   ```
3. Salin `config/cloudflared.yml.example` ke `/etc/cloudflared/config.yml`, arahkan hostname publik Anda ke `http://127.0.0.1:8080` (`eeaao-gateway`).
4. Route DNS & jalankan:
   ```bash
   cloudflared tunnel route dns eeaao eeaao.domain-anda.com
   sudo systemctl enable --now cloudflared
   ```

## 5. Backup SQLite Aman (Hot Backup)

Gunakan `sqlite3 <db> ".backup '<dest>'"` (aman saat mode WAL aktif) lalu kompres dengan `zstd -10` dan hapus file lebih tua dari 14 hari melalui `eeaao-backup.timer`.

## 6. Monitoring RAM di 2 GB Server

```bash
systemd-cgtop --depth=2
free -h
```
