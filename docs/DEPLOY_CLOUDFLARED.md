# EEAAO untuk Arch Linux dan Cloudflare Tunnel

Panduan operator dan AI pemasang. Paket ini untuk **Arch Linux x86_64, Intel Atom, RAM 2 GB, systemd dan cgroup v2**. Jika `uname -m` bukan `x86_64`, hentikan pemasangan. Jangan mencoba binary Windows atau membuka port publik sebagai pengganti tunnel.

## Batas pekerjaan AI

- Instal dari rilis tepercaya yang telah diverifikasi. Gunakan paket Linux tanpa mengompilasi di Atom. Jangan memindahkan konfigurasi dev ke server.
- Minta nama host DNS yang benar bila belum tersedia. Contoh di sini bukan domain pengguna. Operator mengotorisasi login Cloudflare dan perubahan DNS. Jangan membuat tunnel kedua untuk host yang sudah dikelola.
- Jangan membaca, mencetak, atau mengirim isi file kredensial, variabel rahasia, cookie, isi database atau token ke percakapan. Hindari `set -x`, `systemctl show` tanpa filter dan salinan log mentah. Laporan cukup memuat tahap, kode HTTP, status unit, RSS, dan hasil backup.
- Tidak ada akses publik sampai pemeriksaan lokal dan kebijakan akses disetujui. Jangan mengubah SSH atau firewall secara massal. Jika ada instalasi lama, buat dan uji cadangan database dan kunci sebelum migrasi.

## 1. Pemeriksaan awal

Jalankan dari direktori unduhan. Bandingkan SHA-256 dengan nilai dari saluran tepercaya. File checksum yang diambil bersama arsip hanya memeriksa integritas transfer.

```bash
uname -m
test -f /etc/arch-release && test -f /sys/fs/cgroup/cgroup.controllers
free -h
df -h /opt /var
sha256sum -c eeaao-linux-x86_64.tar.gz.sha256
tar -xzf eeaao-linux-x86_64.tar.gz
cd eeaao
sha256sum -c SHA256SUMS
HOST=asisten.example.org
bash setup.sh plan "$HOST"
```

Pilih hostname huruf kecil tanpa skema, port, garis miring atau path. `plan` memvalidasi nama host tanpa mengubah sistem. Pastikan paket Arch berikut tersedia pada instalasi yang mutakhir.

```bash
sudo pacman -S --needed curl jq sqlite zstd openssl iproute2 util-linux shadow cloudflared
```

Sediakan akses keluar DNS, HTTPS dan TCP/UDP port 7844 sesuai [panduan firewall Cloudflare](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/configure-tunnels/tunnel-with-firewall/). Jangan buka inbound 5555 maupun 8081–8089. Pertahankan akses administrasi server.

## 2. Instalasi lokal

```bash
sudo bash setup.sh install "$HOST"
sudo bash setup.sh verify
sudo systemctl start eeaao-backup.service
sudo systemctl show eeaao-backup.service -p Result
systemctl list-timers eeaao-backup.timer
```

`install` memeriksa paket, membuat enam akun sistem terpisah, membuat kredensial acak pada instalasi baru, memasang rilis di `/opt/eeaao/releases` dan mengalihkan `/opt/eeaao/current`. Layanan menggunakan `eeaao@NAMA.service` dan `eeaao.target`. Rilis yang sama diperiksa ulang tanpa membuat kunci baru. `verify` memeriksa PID, alamat loopback, identitas enam endpoint kesehatan, aset web, kebijakan registrasi, serta RSS gabungan saat itu. Jika perintah gagal, jangan lanjut ke DNS.

| Unit | Port lokal | Database |
|---|---|---|
| gateway | 5555 | /var/lib/eeaao-gateway/gateway.db |
| planner | 8081 | /var/lib/eeaao-planner/planner.db |
| notify | 8082 | /var/lib/eeaao-notify/notify.db |
| telemetry | 8083 | /var/lib/eeaao-telemetry/telemetry.db |
| accounts | 8084 | /var/lib/eeaao-accounts/accounts.db |
| ai | 8085 | /var/lib/eeaao-ai/ai.db |

### Konfigurasi pertama oleh pemilik

- File `/etc/eeaao/*.env` harus dimiliki root dengan mode 0600. Operator mengambil kata sandi akun `admin` dari `gateway.env` melalui terminal pribadi atau pengelola kata sandi. Jangan meminta AI menyalinnya. Jika diganti gunakan kata sandi acak yang panjang dan restart `eeaao@gateway`.
- Simpan salinan terenkripsi direktori konfigurasi secara terpisah. Kunci untuk AI dan accounts berbeda. Pemulihan data vault membutuhkan kunci asli. Jangan menghapus atau membuat ulang direktori ini saat memperbarui aplikasi.
- Registrasi ditutup. Agenda masih dipakai bersama dalam satu instalasi. Gunakan hanya untuk pemilik dan pengguna tepercaya. Bila perlu, operator dapat mengaktifkan pendaftaran dengan kode undangan di `gateway.env` dan menutupnya lagi setelah pembuatan akun.
- AI memakai `confirm_high_risk`. Atur penyedia melalui panel admin. Model dijalankan oleh penyedia eksternal. WebSocket tersedia secara lokal. ntfy dimatikan hingga operator mengatur `EEAAO_NTFY_BASE_URL`, `EEAAO_NTFY_TOPIC`, token bila diperlukan dan `EEAAO_NTFY_ENABLED=true` di `notify.env`. Restart unit terkait. FCM dan Web Push masih belum mengirim pesan.

## 3. Cloudflare Named Tunnel

Gunakan [tunnel yang dikelola secara lokal](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/do-more-with-tunnels/local-management/create-local-tunnel/). Jika sudah ada tunnel khusus EEAAO, pakai UUID serta file kredensial yang sesuai. Untuk tunnel baru, operator menjalankan langkah interaktif berikut tanpa menampilkan sertifikat di percakapan.

```bash
cloudflared tunnel login
cloudflared tunnel create eeaao
UUID=masukkan-uuid-tunnel
sudo bash setup.sh tunnel "$HOST" "$UUID" "$HOME/.cloudflared/$UUID.json"
```

Perintah terakhir hanya menyiapkan kredensial tunnel dan memvalidasi konfigurasi untuk pengguna sistem `eeaao-tunnel`. Sertifikat akun `cert.pem` tetap pada operator. Tidak perlu menjalankan `cloudflared service install`. Jangan mengganti layanan Cloudflare lain. Untuk tunnel yang dikelola dari dasbor Cloudflare, pakai aturan yang sama di sana dan lewati unit tunnel lokal agar tidak ada dua konektor yang dikonfigurasi berbeda.

Periksa [aturan ingress](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/do-more-with-tunnels/local-management/configuration-file/). Hanya hostname yang dipilih dan path publik dari template yang boleh menuju `http://127.0.0.1:5555`. Aturan terakhir harus memberikan 404 untuk semua permintaan lain.

```bash
for path in / /pc /admin /api/v1/ws /assets/identity.css /internal/events; do
  sudo -u eeaao-tunnel cloudflared tunnel --config /etc/eeaao-tunnel/config.yml ingress rule "https://$HOST$path"
done
```

Periksa khusus `/internal/events` harus cocok dengan 404. Jangan mengaktifkan cache untuk API, halaman yang memerlukan autentikasi, atau metrik. Bila mengaktifkan Cloudflare Access, lindungi panel admin sesuai kebijakan pemilik dan uji klien native serta WebSocket. Tantangan interaktif untuk seluruh hostname dapat menghalangi klien native. Pembatasan admin tetap diterapkan di gateway.

Setelah persetujuan publikasi dan pemeriksaan konflik DNS, tambahkan rute hanya bila belum ada.

```bash
cloudflared tunnel route dns "$UUID" "$HOST"
sudo systemctl enable --now eeaao-tunnel.service
systemctl is-active eeaao-tunnel.service
```

## 4. Uji dari jaringan lain

```bash
curl -fsS "https://$HOST/healthz" | jq -e '.service=="eeaao-gateway" and .status=="ok"'
curl -fsS "https://$HOST/api/v1/auth/registration-status" | jq -e '.enabled==false or .invite_required==true'
for path in /pc /admin /metrics /internal/events; do
  curl -sS -o /dev/null -w "$path %{http_code}\n" "https://$HOST$path"
done
```

Hasil biasa berturut-turut 200, 200, 401 dan 404. Jika ada kebijakan Access, periksa pengalihan identitas yang diharapkan sebelum masuk. Pemilik menguji login, enam layanan, koneksi WSS, pembuatan satu tugas dan logout. Periksa bahwa IP server tidak menerima koneksi langsung ke port aplikasi.

Gunakan `https://HOST` tanpa path untuk klien Windows dan Android. Browser menggunakan `/pc` dan `/admin`. Aplikasi Android headless tetap tanpa UI dan memerlukan provisioning perangkat melalui operator. Untuk mengganti URL bawaan pada kode sumber, jalankan `bash scripts/set_tunnel_url.sh "https://$HOST"` di mesin build, lalu bangun ulang klien. Ini opsional untuk aplikasi yang menerima URL saat login.

## 5. Operasi, pembaruan dan pemulihan

- Jalankan `sudo bash setup.sh verify` sesudah boot dan sesudah beban normal. Periksa `systemctl show eeaao.slice -p MemoryCurrent -p MemoryPeak -p MemoryHigh -p MemoryMax` dan `free -h`. Jumlah RSS dapat menghitung halaman bersama lebih dari sekali. Memori cgroup juga mencakup cache. Batas lunak 400 MiB dan batas keras 460 MiB berlaku untuk enam proses aplikasi, di luar cloudflared, backup dan OS. Lihat [systemd.resource-control](https://man.archlinux.org/man/systemd.resource-control.5).
- Backup harian pukul 03.15 waktu server dengan jeda acak hingga 15 menit menggunakan SQLite online backup per database, `quick_check`, dan zstd satu thread. Arsip di `/var/backups/eeaao` disimpan sekitar tujuh hari. Tidak ada snapshot atomik lintas layanan. Salin backup beserta kunci secara terpisah ke penyimpanan terenkripsi di luar host.
- Untuk pemulihan, uji di lingkungan terisolasi. Hentikan tunnel, timer, pekerjaan backup dan target. Pertahankan salinan data lama termasuk WAL dan SHM. Ekstrak ke direktori kosong, periksa setiap DB dengan `PRAGMA quick_check`, lalu pasang DB yang sesuai pada direktori bersih dengan pemilik akun layanan dan mode 0600. Jangan pasangkan WAL lama dengan hasil pemulihan. Pulihkan kunci asli. Jalankan target dan verifikasi ulang sebelum membuka tunnel.
- Untuk pembaruan terjadwal, gunakan `install` dari paket baru dengan hostname yang sama. Skrip mencadangkan data, menghentikan tunnel EEAAO bila aktif, mengganti rilis dan memeriksa kesehatan. Bila validasi layanan gagal, skrip mencoba mengembalikan binary dan unit lama, bukan skema database. Periksa kompatibilitas skema, status unit serta cadangan sebelum menyalakan tunnel lagi.
- Jika instalasi gagal di tengah langkah, periksa `systemctl --failed` dan `systemctl show eeaao@gateway -p Result -p ExecMainStatus`. Jangan mencetak log mentah. Jika ada konfigurasi lama di `/etc/eeaao/secrets.env` atau data di `/var/lib/eeaao`, hentikan instalasi dan rencanakan migrasi dengan pemilik.
- Saat tunnel bermasalah, pastikan `verify` lulus, konektor aktif dan host cocok. Untuk menutup akses publik tanpa mematikan aplikasi, gunakan `sudo systemctl disable --now eeaao-tunnel.service` bila menggunakan unit lokal.

## Ringkasan untuk serah terima

Catat versi artefak, arsitektur, layanan aktif, RSS gabungan saat diam dan saat digunakan, hasil pemeriksaan backup, status tunnel, hasil uji HTTPS dan langkah tertunda. Bedakan hasil yang diukur dari target. Jangan sertakan rahasia atau data pengguna.
