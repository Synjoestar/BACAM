<p align="center">
  <img src="assets/bacam.svg" width="88" height="88" alt="">
</p>

<h1 align="center">BACAM</h1>

<p align="center">
  Teleprompter dan perekam video offline untuk Android.<br>
  Baca naskah sambil melihat kamera. Hasil video tetap bersih tanpa teks.
</p>

<p align="center">
  <strong><a href="https://github.com/Synjoestar/BACAM/releases/download/v1.0.0/BACAM-1.0.0-Stable.apk">Unduh APK Android · v1.0.0 Stable</a></strong><br>
  21,8 MB · Android 10 ke atas · Bahasa Indonesia
</p>

<p align="center">
  <a href="https://github.com/Synjoestar/BACAM/releases/tag/v1.0.0">Catatan rilis</a> ·
  <a href="#cara-pakai">Cara pakai</a> ·
  <a href="https://github.com/Synjoestar/BACAM/issues">Laporkan masalah</a>
</p>

## Instalasi

1. [Unduh BACAM-1.0.0-Stable.apk](https://github.com/Synjoestar/BACAM/releases/download/v1.0.0/BACAM-1.0.0-Stable.apk) dari GitHub Releases.
2. Buka berkas APK di HP. Jika Android meminta izin pemasangan, berikan hanya untuk aplikasi yang kamu gunakan untuk membuka APK. Izin ini bisa dimatikan lagi setelah instalasi.
3. Pilih **Instal** atau **Update** jika BACAM sudah terpasang.

> **Penting untuk pengguna lama**
> Jika pembaruan ditolak, jangan langsung menghapus BACAM. Cadangkan naskah dan periksa rekaman yang belum masuk galeri terlebih dahulu. Android memerlukan kunci penandatanganan yang sama untuk memperbarui aplikasi.

<details>
<summary>Verifikasi APK v1.0.0</summary>

| Identitas | Nilai |
| --- | --- |
| Paket | `id.surya.bacam` |
| Kode versi | `38` |
| Ukuran | 21.832.281 byte |

SHA-256 berkas APK

```text
194630b5068c235ad700c69506e77aa133b02efd1248695e5f57ae00caeb41ac
```

</details>

## Cara pakai

| Langkah | Kontrol |
| --- | --- |
| Siapkan naskah | Buka **Skrip** untuk menulis atau mengimpor TXT, DOCX, dan PDF. |
| Atur tampilan | Di **Atur teks**, sesuaikan ukuran, jarak baris, warna, perataan, dan transparansi latar. |
| Latihan | Tekan **Putar** atau tombol spasi. Geser pengatur tempo sesuai kecepatan bicara. |
| Rekam | Pilih kamera depan atau belakang, lalu ketuk tombol merah untuk mulai dan berhenti. |
| Lihat hasil | Buka album **BACAM** di galeri atau folder `Movies/BACAM`. |

Jika rekaman belum masuk galeri, buka **Menu → Pulihkan rekaman**. BACAM memeriksa gambar dan suara sebelum menawarkan penyimpanan. Mematikan pengingat tetap menyimpan berkas asli di ruang privat aplikasi.

## Privasi

BACAM tidak meminta izin internet. Kamu bisa latihan membaca tanpa mikrofon. Kamera digunakan untuk pratinjau dan mikrofon untuk merekam suara. Aplikasi galeri di HP bisa mencadangkan video sesuai pengaturan perangkat. **Buka GitHub** membuka peramban eksternal.

## Build from source

BACAM uses Kotlin, Android Views, CameraX, Room and DataStore. The Indonesian interface uses [Inter 4.1](THIRD_PARTY_NOTICES.md), bundled for offline use.

Install JDK 17 and Android SDK Platform 37 with Build Tools 36.0.0. Set `ANDROID_HOME` or configure `sdk.dir` in a local `local.properties`. The Gradle wrapper uses Gradle 9.4.1. Use both project flags to select the BACAM application instead of the development control.

```sh
./gradlew -PaudioExperiment=live -PbacamPackage :app:assembleDebug
./gradlew -PaudioExperiment=live -PbacamPackage :app:assembleRelease
```

On Windows use `gradlew.bat`. The first build needs access to the Gradle distribution and dependencies. Add `--offline` once they are cached.

| Variant | Output |
| --- | --- |
| Debug | `build/bacam/outputs/apk/debug/app-debug.apk` |
| Unsigned release | `build/bacam/outputs/apk/release/app-release-unsigned.apk` |

Use the debug APK for a separate development install. An in-place update requires the same signing identity and a compatible version code. This repository contains no release key.

## Development

```sh
./gradlew -PaudioExperiment=live -PbacamPackage :app:testDebugUnitTest :app:lintDebug :app:lintRelease
python -m unittest discover -s tools
```

The host checks use Python 3.11 or later. Audio timing analysis uses NumPy and PyAV.

- `app/src/main` contains the recording engine, validation and publication logic.
- `experiment/library` contains the studio, editor, script library and UI resources.
- `experiment/tempo` provides the BACAM manifest. The development speech experiments are separate from the personal Tempo build.
- `app/schemas` contains the exported Room schemas.
