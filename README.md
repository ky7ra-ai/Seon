# Seon

Asisten suara sederhana ala Jarvis untuk Android. Cukup ucapkan **"jam berapa?"**
dan Seon akan menjawab waktu sekarang dengan suara. Berjalan di latar belakang.

## Fitur

- Mendengarkan lewat suara (bukan ketikan) dalam bahasa Indonesia
- Menjawab dengan suara (Text-to-Speech), contoh: *"Sekarang jam 12 lewat 40 menit, siang."*
- Berjalan di latar belakang sebagai foreground service (ada notifikasi tetap + tombol Berhenti)
- Tombol **Optimasi baterai** agar aplikasi tidak dimatikan sistem saat di latar belakang

## Install APK

APK dibuild otomatis oleh GitHub Actions setiap ada push, dan disimpan di
[`apk/Seon.apk`](apk/Seon.apk). Unduh ke HP, lalu install (izinkan "install dari sumber tidak dikenal").

Bisa juga ambil dari tab **Actions** → build terbaru → **Artifacts** → `Seon-APK`.

## Cara pakai

1. Buka aplikasi **Seon**, tekan **Aktifkan**, izinkan mikrofon dan notifikasi.
2. Tekan **Optimasi baterai** → pilih **Izinkan** supaya tidak dimatikan di latar belakang.
3. Tutup aplikasi, lalu ucapkan: *"jam berapa?"*

Untuk berhenti: tekan **Matikan** di aplikasi atau **Berhenti** di notifikasi.

## Catatan

- Butuh Android 8.0+ dan aplikasi **Google** (pengenal suara) terpasang.
- Aktifkan layanan dari dalam aplikasi (Android mewajibkan mikrofon latar belakang dimulai saat aplikasi terbuka).
- Beberapa HP membunyikan "bip" kecil tiap pengenal suara mulai mendengar; ini perilaku sistem.
- Di HP tertentu (Xiaomi, Oppo, Vivo, Samsung) mungkin perlu juga mengaktifkan **Autostart** / **Tanpa batasan** di pengaturan baterai bawaan.

## Build sendiri

```bash
./gradlew assembleDebug
# hasil: app/build/outputs/apk/debug/app-debug.apk
```
