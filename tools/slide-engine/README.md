# Konverter PenaRingan

PenaRingan memakai layanan Android lokal untuk mengubah PPT/PPTX ke PDF. Aplikasi utama dan konverter ditandatangani memakai sertifikat yang sama. Layanan menerima deskriptor file, memproses satu dokumen, lalu membersihkan berkas sementara. Keduanya berjalan tanpa izin internet.

## Siapkan mesin rilis untuk Redmi Pad 2

1. Unduh sumber `libreoffice-26.8.3.1.tar.xz` dari [The Document Foundation](https://download.documentfoundation.org/libreoffice/src/26.8.3/) beserta checksum resminya ke sebuah direktori lokal. SHA-256 arsip tersebut adalah `83006a81376988d04a73eaa4dcf44f6f12774a81fd763726406a831905a9de28`.
2. Jalankan build Linux terisolasi dari root proyek. Ganti nilai `$stage` dengan folder unduhan sumber. Build native dapat memerlukan waktu lama dan puluhan GB ruang disk.

Image build menyediakan JDK 17 untuk build native dan JDK 21 untuk APK upstream. Build memakai 18 proses secara default. Tambahkan `-e JOBS=6` ke perintah `docker run` jika komputer memiliki lebih sedikit sumber daya. Volume menyimpan hasil kompilasi untuk melanjutkan build yang terputus.

```powershell
$stage = 'C:/path/to/libreoffice-source'
docker build -t penaringan-lo268-builder tools/slide-engine
docker run --name penaringan-lo268-arm64 --mount 'type=volume,src=penaringan-lo268-build,dst=/work' --mount "type=bind,src=$stage,dst=/input,readonly" penaringan-lo268-builder arm64-v8a
docker cp 'penaringan-lo268-arm64:/work/artifacts/arm64-v8a' "$stage/arm64"
New-Item -ItemType Directory -Force "$stage/adapter" | Out-Null
tar -xzf "$stage/arm64/adapter-sources.tar.gz" -C "$stage/adapter"
python tools/slide-engine/stage-engine.py --apk "$stage/arm64/libreoffice-runtime.apk" --version 26.8.3.1 --abi arm64-v8a --upstream-root "$stage/adapter" --output-dir converter/engine --hardened-checksum "$stage/arm64/hardened-runtime.sha256"
.\gradlew.bat :converter:assembleRelease
.\scripts\sign-apk.ps1 -Unsigned converter/build/outputs/apk/release/converter-release-unsigned.apk -Output dist/Konverter-PenaRingan-1.0.0.apk
```

Hasilkan `PenaRingan-1.1.0.apk` dengan tugas `:app:assembleRelease` dan skrip yang sama. Simpan APK bersama checksum, catatan lisensi yang dibundel, sumber LibreOffice tersemat pada tag di atas, dan skrip build ini. Perubahan sumber LibreOffice ada di `harden-engine.py` dan adaptor JNI yang dihasilkan `stage-engine.py`.

## Jalankan tes konversi

Gunakan kedua fixture sintetis `layout.ppt` dan `layout.pptx` dari `LayoutFixture.java` serta `create-modern-fixture.py`. APK tes mendapat akses melalui `-PslideFixtureDir=<folder-fixture>`. Test runner menjalankan tes layout dengan `-e verifySlideImport true`. Untuk emulator x86_64, build mesin dengan argumen `x86_64` dan gunakan APK debug aplikasi utama serta konverter dengan sertifikat debug yang sama.

Runtime diagnostik lama dapat dipentaskan dengan `stage-engine.py --proof` untuk memeriksa sambungan IPC saja. Build release menolak runtime tersebut. Sebelum mendistribusikan konverter rilis, uji versi ARM64 di tablet dalam mode pesawat pada kedua format.
