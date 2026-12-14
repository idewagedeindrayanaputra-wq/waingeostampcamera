# GeoStamp Camera (Android Studio / Kotlin)

Aplikasi kamera Android mirip **Open Camera** dengan fitur:
- **Koordinat Real-time** berformat `-4.89876, 104.90987` (5 angka di belakang koma) menggunakan `FusedLocationProviderClient`
- **Terkoneksi Google Maps**: tombol **Maps** (atau ketuk stamp koordinat) langsung membuka lokasi di aplikasi Google Maps, dan bisa menempel link Google Maps di pengaturan untuk mengisi koordinat custom otomatis
- **Rekam Video**: tombol **Rekam** di sebelah tombol shutter untuk merekam video MP4 ke `Movies/GeoStampCamera`
- **Pilih Foto dari Galeri & Simpan**: ambil foto dari galeri HP, beri stamp koordinat/tanggal/remark, lalu tekan **Simpan Foto**
- **Custom Koordinat & Tanggal/Waktu** serta **Custom Remark / Catatan** + EXIF GPS

## Cara Build Menjadi File `.apk`

### Opsi 1: Menggunakan Android Studio (Lokal)
1. Ekstrak `GeoStampCamera_Android.zip`
2. Buka **Android Studio** -> **Open** -> pilih folder `GeoStampCamera`
3. Tunggu proses Gradle Sync selesai
4. Klik menu **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**
5. File `.apk` siap diinstal di HP Android!

### Opsi 2: Build Online Gratis via GitHub Actions (Tanpa Install Android Studio)
1. Buat repository baru di GitHub dan upload seluruh isi folder `GeoStampCamera`
2. Buka tab **Actions** -> jalankan workflow **Build Android APK**
3. Setelah selesai (~2-3 menit), unduh file `GeoStampCamera-debug-apk` dari bagian **Artifacts**
