# BacaPDF (Capacitor)

File ini sengaja dibuat flat (tanpa folder) agar bisa diupload dari HP.

## Isi repo (di root)
- index.html — aplikasi web (dibaca dari sini, dicopy ke www/ saat build)
- package.json — dependensi Capacitor + plugin kamera
- capacitor.config.json — konfigurasi Capacitor (webDir: www)
- patch_android.py — menambah izin kamera ke AndroidManifest
- build-apk.yml — workflow build APK (harus dipindah ke .github/workflows/)

## Langkah sekali saja
1. Upload semua file di atas ke repo GitHub (root).
2. Buat workflow: Add file -> Create new file, ketik nama
   `.github/workflows/build-apk.yml`, lalu paste isi build-apk.yml.
   Commit. Lalu hapus build-apk.yml di root (opsional).
3. Buka tab Actions -> Build APK -> tunggu hijau.
4. Unduh artifact `BacaPDF-debug-apk`, ekstrak, install APK di HP.

## Update aplikasi
Ganti index.html di repo (Upload files / Edit). Build berjalan otomatis setiap commit.
