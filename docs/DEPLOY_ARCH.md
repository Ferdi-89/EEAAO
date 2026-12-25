# Menyiapkan paket Arch Linux untuk EEAAO

Gunakan [panduan instalasi AI dan Cloudflare](DEPLOY_CLOUDFLARED.md) pada server. Halaman ini ditujukan untuk mesin build atau CI.

## Membuat paket

Target server adalah Arch Linux x86_64 dengan systemd dan cgroup v2. Untuk Intel Atom 2 GB, kompilasi di mesin Linux terpisah. Hindari optimasi `target-cpu=native` saat mesin build lebih baru. Kompilasi standar memakai Rust stable, gcc, GNU tar dan Node.js untuk pengujian.

```bash
cargo test --locked --workspace
node --test tests/dashboard.test.cjs
cargo build --locked --release --workspace
node tests/isolated-smoke.mjs target/release
bash tests/deployment.sh
bash deploy/package.sh
```

Hasilnya berupa `target/eeaao-linux-x86_64.tar.gz` dan file SHA-256. Workflow CI menyimpan keduanya sebagai satu artefak. Gunakan hasil dari commit yang telah diperiksa. Paket memuat enam executable ELF, unit systemd, template tunnel, skrip instalasi, backup, dan panduan operator. Tidak ada basis data, rahasia, source tree, JDK atau runtime Node yang perlu disalin ke server.

Untuk build lintas platform dengan target musl siapkan target Rust `x86_64-unknown-linux-musl`, linker dan kompiler C untuk SQLite dan ring. Jalankan `bash deploy/package.sh <direktori-release-linux>` pada direktori yang berisi keenam executable Linux. Skrip memeriksa header ELF sebelum pengemasan. Uji eksekusi di Linux tetap diperlukan untuk hasil kompilasi silang.

## Tata letak

| Lokasi | Isi |
|---|---|
| `/opt/eeaao/current` | Tautan rilis aktif |
| `/etc/eeaao` | EnvironmentFile khusus root per layanan |
| `/var/lib/eeaao-NAMA` | SQLite milik akun layanan |
| `/var/backups/eeaao` | Arsip lokal hasil backup harian |
| `/etc/eeaao-tunnel` | Konfigurasi konektor dan kredensial tunnel khusus EEAAO |

## Verifikasi minimum

`setup.sh verify` memeriksa layanan lokal. Tes integrasi Node membuat data baru dalam direktori sementara pada port terpisah. Jangan menjalankan skrip smoke lama yang menulis data pada instalasi produksi. Uji cadangan dan pemulihan pada salinan terisolasi sebelum menyimpan data penting.
