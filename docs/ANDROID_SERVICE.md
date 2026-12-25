# EEAAO — Android Headless Service (Tanpa UI)

Dokumen panduan untuk `clients/android-service` (dibangun pada **Fase 2** & diperluas di **Fase 4**).

## 1. Karakteristik

- Native **Kotlin** (`minSdk 26`, target Android modern).
- **Tanpa UI** (tidak ada dashboard/screen utama; dijalankan murni sebagai background service).
- Komponen inti:
  1. `BootReceiver`: auto-start service setelah perangkat restart.
  2. `EeaaoTelemetryWorker` (`WorkManager`): mengumpulkan & mengirim batch `UsageStats` (screen time, pemakaian aplikasi), status baterai, jaringan ke `POST /api/v1/telemetry/batch`.
  3. `EeaaoFmpService` (`ForegroundService` dengan notifikasi sistem persisten minimal sesuai syarat Android): menjaga koneksi WebSocket/FCM untuk menerima perintah `locate`, `ring` (audio volume penuh), dan `lost_mode`.
  4. `EeaaoHealthSyncWorker` (`WorkManager`, Fase 4): membaca data langkah/tidur/detak jantung/olahraga dari **Health Connect** dan sinkronisasi ke `POST /api/v1/health/sync/health-connect`.

## 2. Provisioning Konfigurasi Tanpa UI

Konfigurasi disimpan di `filesDir/eeaao_config.json` (disuntikkan via ADB atau broadcast receiver terproteksi saat instalasi):

```json
{
  "server_url": "https://eeaao.domain-anda.com",
  "device_id": "pixel-utama",
  "device_token": "eeaao_dev_xxx.yyy",
  "telemetry_interval_minutes": 15,
  "location_interval_minutes": 10
}
```

## 3. Izin Runtime (Diberikan via ADB / Bootstrap Sekali Jalan)

- `ACCESS_FINE_LOCATION` + `ACCESS_BACKGROUND_LOCATION` (untuk Find My Phone).
- `PACKAGE_USAGE_STATS` (untuk telemetry pemakaian aplikasi).
- `POST_NOTIFICATIONS` (Android 13+, untuk persistent foreground service notification).
- `FOREGROUND_SERVICE_LOCATION` (Android 14+).
- Izin `Health Connect` (Fase 4).
- Pengecualian *Battery Optimization* agar service tidak dibunuh OS.
