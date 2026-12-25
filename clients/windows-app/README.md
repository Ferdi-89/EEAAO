# EEAAO Desktop Client (Windows)

Aplikasi PC Windows super ringan (~30 KB native binary, zero Electron/Node) untuk **Login**, **Register**, manajemen sesi terenkripsi **Windows DPAPI**, dan membuka dashboard EEAAO dalam mode aplikasi (`msedge --app`).

## Fitur
- **Masuk & Daftar Akun** terhubung ke `GET /api/v1/auth/registration-status`, `POST /api/v1/auth/login`, dan `POST /api/v1/auth/register`.
- Mendeteksi otomatis bila server menonaktifkan registrasi (`enabled: false`) atau mewajibkan **Kode Undangan** (`invite_required: true`).
- Token sesi terenkripsi memakai **Windows DPAPI** (`CurrentUser`) di `%LOCALAPPDATA%\EEAAO\desktop_session.dat`.
- Tombol **Keluar (Revoke Sesi)** memanggil `POST /api/v1/auth/logout` untuk mencabut sesi JWT di server.
- Tombol **Buka ruang kerja PC** membuka halaman `/pc` dalam jendela standalone tanpa URL bar. Masuk kembali di browser karena sesi Windows dan browser terpisah. Gunakan URL dasar server tanpa akhiran `/pc`.

## Build & Jalankan
```powershell
cd clients/windows-app
.\build.ps1
.\dist\EEAAO-Desktop.exe
```
Memakai compiler bawaan Windows (`.NET Framework 4.x csc.exe`) — tidak memerlukan instalasi tambahan.
