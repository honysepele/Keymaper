# Keymaper

Keymaper adalah aplikasi Android untuk membuat pemetaan kontrol sentuh pada game menggunakan keyboard, mouse, atau gamepad yang didukung perangkat.

## Fitur

- Menambahkan game dari daftar aplikasi yang terpasang.
- Membuat overlay kontrol di atas game.
- Menambahkan titik **Tap** dan **Tahan** serta kontrol **Stick** dan **Look**.
- Menambahkan kontrol kursor/panah dan klik.
- Memindahkan, mengganti nama, menghapus, dan mengatur posisi kontrol melalui mode edit.
- Menyimpan konfigurasi mapping secara lokal untuk tiap game dan orientasi layar.
- Mengatur tampilan penanda kontrol dan info overlay.
- Mengatur kecepatan kamera analog kanan (Look) dan kecepatan panah gamepad.
- Mengaktifkan atau menyembunyikan overlay saat bermain.

## Persyaratan

- Android 7.0 (API 24) atau lebih baru.
- Izin **Tampil di atas aplikasi lain** untuk overlay.
- Layanan **Aksesibilitas Keymaper** untuk menerima dan memproses input sesuai implementasi aplikasi.
- Perangkat input eksternal seperti keyboard, mouse, atau gamepad untuk menggunakan pemetaan tombol.

Pada Android 7–13, jendela penangkap fokus untuk input analog dan D-pad hanya aktif ketika gamepad fisik terhubung dan opsi **Input analog dan D-pad** di Pengaturan aktif. Android 14 ke atas tidak menggunakan jendela tersebut. Jika game kehilangan fokus atau macet, matikan opsi itu; analog dan D-pad pada Android 7–13 tidak akan terbaca.

Sebagian fungsi bergantung pada versi Android, perangkat, game, dan dukungan input yang tersedia. Aktifkan izin hanya setelah memahami fungsi yang diminta aplikasi.

## Build APK

Proyek menggunakan Gradle Kotlin DSL, Android Gradle Plugin, Kotlin, dan Jetpack Compose.

Build debug dapat dijalankan secara otomatis melalui GitHub Actions setiap kali ada push ke branch `main`.

1. Buka tab **Actions** pada repository.
2. Pilih workflow **Build APK**.
3. Tunggu sampai proses selesai dengan status sukses.
4. Buka hasil workflow dan unduh artifact bernama `keymaper-debug`.
5. Ekstrak ZIP artifact untuk mendapatkan APK debug.

Build lokal (dengan JDK 17 dan Android SDK terpasang):

```bash
gradle assembleDebug
```

APK debug akan tersedia di:

```
app/build/outputs/apk/debug/app-debug.apk
```

## Struktur Proyek

- `app/src/main/java/com/keymaper/app/` — kode aplikasi Kotlin.
- `app/src/main/res/` — ikon, drawable, dan resource Android.
- `.github/workflows/build.yml` — workflow build APK otomatis.

## Repository

[https://github.com/honysepele/Keymaper](https://github.com/honysepele/Keymaper)

## Catatan

README ini menjelaskan fungsi yang terlihat dari implementasi source saat ini. Kompatibilitas pemetaan input tidak dijamin untuk semua game atau perangkat.
