# Seon

Asisten suara sederhana ala Jarvis untuk Android. Ucapkan **"Seon aktif"**, lalu tanyakan
**"jam berapa?"**, dan Seon menjawab waktu sekarang dengan suara. Berjalan di latar belakang,
dan bisa dipakai lewat mikrofon TWS.

## Cara kerja

Seon punya dua mode:

| Mode | Yang dilakukan | Cara masuk |
|------|----------------|------------|
| **Siaga** | Hanya menunggu kata "Seon aktif". Tidak menjawab hal lain. | Saat layanan dimulai, atau ucapkan **"Seon off"** |
| **Aktif** | Menjawab "jam berapa?" dengan suara. | Ucapkan **"Seon aktif"** |

Seon membalas dengan suara setiap kali pindah mode ("Seon aktif. Silakan bertanya." / "Seon off.").

## Fitur

- Perintah suara (bukan ketikan) dalam bahasa Indonesia
- Menjawab dengan suara, contoh: *"Sekarang jam 12 lewat 40 menit, siang."*
- Berjalan di latar belakang sebagai foreground service (notifikasi tetap + tombol Matikan)
- Mikrofon dan suara dialihkan ke **TWS / headset Bluetooth** saat terhubung (saklar di aplikasi)
- Tombol **Optimasi baterai** agar aplikasi tidak dimatikan sistem di latar belakang

## Install APK

APK dibuild otomatis oleh GitHub Actions setiap ada push, dan disimpan di
[`apk/Seon.apk`](apk/Seon.apk). Unduh ke HP, lalu install (izinkan "install dari sumber tidak dikenal").

Bisa juga ambil dari tab **Actions** → build terbaru → **Artifacts** → `Seon-APK`.

## Cara pakai

1. Buka aplikasi **Seon**, tekan **Mulai layanan**, izinkan mikrofon, notifikasi, dan Bluetooth.
2. Tekan **Optimasi baterai** → pilih **Izinkan** supaya tidak dimatikan di latar belakang.
3. Tutup aplikasi, lalu ucapkan **"Seon aktif"**, kemudian **"jam berapa?"**.
4. Ucapkan **"Seon off"** untuk kembali siaga. Ucapkan **"Seon aktif"** lagi kapan saja.

Untuk mematikan layanan sepenuhnya: tekan **Matikan layanan** di aplikasi atau **Matikan** di notifikasi.

## Catatan

- Butuh Android 8.0+ dan aplikasi **Google** (pengenal suara) terpasang.
- Mode siaga tetap mendengarkan (itu satu-satunya cara Android bisa mendengar "Seon aktif"),
  tapi tidak menjawab apa pun sampai kamu mengaktifkannya. Kalau mau benar-benar berhenti, matikan layanannya.
- Mesin suara kadang salah dengar nama "Seon" (misalnya "Sion"); variasi umum sudah ditangani.
- **TWS:** untuk memakai mic TWS, Android harus mengalihkan headset ke mode panggilan (kualitas suara
  lebih rendah selama Seon berjalan dan musik bisa terasa teredam). Matikan saklar "Pakai mikrofon TWS"
  kalau tidak mau.
- Bunyi "bip" saat mulai mendengar diredam semampunya; di sebagian HP bunyinya tetap terdengar.
- Di HP tertentu (Xiaomi, Oppo, Vivo, Samsung) mungkin perlu juga mengaktifkan **Autostart** /
  **Tanpa batasan** di pengaturan baterai bawaan.

## Build sendiri

```bash
./gradlew assembleDebug
# hasil: app/build/outputs/apk/debug/app-debug.apk
```
