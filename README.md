# PenaRingan

Aplikasi Android untuk menulis dengan Redmi Smart Pen. Versi **1.5.0** menambahkan **Penghapus** dan **Cadangan**. Cadangan menyimpan seluruh perpustakaan ke satu file yang bisa dipulihkan lagi, lengkap dengan coretan yang tetap bisa diedit. Versi sebelumnya menambahkan salin, tempel, dan ubah ukuran tulisan dengan lasso, serta tambah dan hapus halaman di setiap buku dan dokumen impor. Pena mendukung enam warna dan tiga ukuran dengan tebal tetap. Jari tidak menghasilkan tinta.

## Instal dan uji pada Redmi Pad 2

1. Salin `dist/PenaRingan-1.5.0.apk` ke Redmi Pad 2. Buka dari aplikasi File dan pasang langsung di atas versi lama agar data tersimpan. Buku lama **Catatan** dan dokumen impor muncul di **Perpustakaan**.
2. Gunakan **+ Buku baru**, **Impor PDF / slide**, atau **+ Folder**. Menu **⋮** pada baris buku atau dokumen berisi tindakan ganti judul, pindah folder, dan hapus. Dokumen yang dipindah ke folder hanya muncul di dalam folder itu. Ketuk **‹ Perpustakaan** untuk keluar dari folder. Pencarian dari halaman utama juga mencari di dalam folder.
3. Ketuk nama alat tulis dan pilih **Penghapus**, lalu gosok coretan dengan pena. Setiap coretan yang tersentuh langsung hilang seluruhnya. Lingkaran abu-abu menunjukkan jangkauan penghapus. Tombol di sebelah warna berganti menjadi ukuran penghapus, **Kecil** atau **Besar**. Satu gosokan adalah satu langkah **Urungkan**. Pilih **Garis** untuk membuat garis lurus dari titik pena menyentuh sampai titik pena diangkat. Pilih **Lasso Pilih**, lalu lingkari coretan dengan pena. Seret isi kotak untuk memindahkannya. Seret titik bulat di sudut kanan bawah untuk memperbesar atau memperkecil. Ukuran tetap proporsional dan tebal garis ikut menyesuaikan. Bilah di atas halaman berisi **Salin**, **Tempel**, dan **Hapus**. **Tempel** menaruh salinan di tengah layar, juga di halaman atau dokumen lain, lalu langsung memilihnya. **Tempel tulisan** juga ada di menu **⋮**. Pilih **Lasso Hapus** untuk menghapus dengan cara melingkari. **Urungkan** membatalkan tindakan terakhir dan menggulir ke halamannya. Ketuk layar sekali dengan dua jari untuk mengurungkan tanpa menekan tombol. Tablet bergetar singkat sebagai tanda. Ketukan tidak dihitung bila jari bergeser (cubit atau gulir) atau bila pena baru saja menulis.
4. Geser dengan satu jari ke atas atau bawah untuk menggulir semua halaman. Cubit dengan dua jari atau gunakan **−** dan **+** untuk mengatur zoom hingga 400%. Zoom 100% berarti selebar layar. Sentuhan jari tidak menggeser halaman selama pena menulis dan sesaat sesudahnya. Gunakan panah untuk melompat satu halaman, atau **Pas Halaman** untuk melihat satu halaman utuh.
5. Ketuk **Layar penuh** untuk menyembunyikan bilah Android dan memakai toolbar ringkas. Pilihan warna pena tetap ada di toolbar ringkas, dan ukuran pena atau penghapus ada di menu **⋮**. Ketuk **Keluar** atau tombol Kembali untuk menampilkan editor biasa.
6. Ketuk **Ekspor**. PDF mencakup semua halaman dalam satu file. PNG mencakup halaman aktif. Keduanya menyertakan tulisan tangan dan menggunakan halaman penuh. PDF ekspor berbasis gambar. Ketuk status **Batal** untuk membatalkan ekspor yang sedang berlangsung.
7. Di bilah bawah editor, ketuk **+ Halaman** untuk menambah halaman kosong sesudah atau sebelum halaman aktif, atau di akhir. Ini berlaku untuk buku dan dokumen impor (PDF, PowerPoint, Word). Halaman kosong di dokumen impor mengikuti ukuran halaman yang sedang dilihat, jadi slide mendapat halaman melebar. Ketuk **Hapus halaman** untuk menghapus halaman aktif beserta coretannya. Kedua tindakan juga ada di menu **⋮**. Buku atau dokumen harus tetap memiliki minimal satu halaman. Dokumen impor menyimpan perubahan pada salinan PenaRingan. File asli tidak berubah.
8. Pasang juga `dist/Konverter-PenaRingan-1.0.0-uji-arm64.apk` untuk memakai **Impor → PowerPoint (layout slide)**. Konverter mengubah PPT/PPTX menjadi PDF di perangkat. APK ARM64 ini sudah lolos build, lint, pemeriksaan izin, dan tanda tangan. Pengujian langsung pada Redmi Pad 2 masih diperlukan. Impor **Word (teks)** tetap menata ulang isi DOCX. [Panduan build konverter](tools/slide-engine/README.md)
9. Ketuk **Cadangan** di Perpustakaan, lalu **Cadangkan sekarang**. Semua folder, buku, dokumen impor, dan coretan tersimpan dalam satu file `.penaringan`. Pemilih file juga menampilkan Google Drive, jadi cadangan bisa langsung disimpan di sana. **Pulihkan dari file** menambahkan isi cadangan di samping catatan yang sudah ada tanpa mengubah atau menghapus apa pun. Folder dengan judul yang sama dipakai bersama. Dialog Cadangan menampilkan tanggal pencadangan terakhir. File cadangan diperiksa sebelum dipulihkan. File yang rusak, terpotong, atau dibuat versi yang lebih baru ditolak tanpa mengubah perpustakaan.

PDF impor dibatasi 64 MB, Office 16 MB, dan tiap dokumen maksimal 300 halaman. Dokumen terkunci perlu dibuka dan disimpan tanpa kata sandi oleh pemiliknya sebelum diimpor.

Catatan dan salinan impor disimpan di penyimpanan privat aplikasi. Tidak ada akun, langganan, atau izin internet. Android membuka pemilih file dengan opsi penyimpanan lokal untuk impor dan ekspor. Menghapus aplikasi atau datanya menghapus catatan lokal, jadi buat cadangan secara rutin dan simpan di luar tablet. Bila cadangan disimpan ke Google Drive, Android yang mengirimkannya, bukan PenaRingan. [PRD dan cakupan MVP](PRD.md)

## Build lokal

Butuh JDK 17 atau lebih baru, Android SDK Platform 36, dan Build Tools 36.1.0. Set `JAVA_HOME` dan `ANDROID_HOME` bila belum diatur. Build awal mengunduh dependensi publik. Aplikasi terpasang berjalan offline.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease :app:lintDebug
.\scripts\sign-apk.ps1
```

Skrip menyimpan kunci rilis dan berkas sandi di `%LOCALAPPDATA%\PenaRingan\signing`. Simpan kedua berkas tersebut secara privat agar pembaruan bisa dipasang di atas versi lama. APK debug memakai identitas terpisah `app.penaringan.debug`.

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
```

Tes instrumentasi memakai sentuhan sintetis pada APK debug dan mengosongkan halaman uji debug. Tes tersebut memeriksa alur input dan penyimpanan. Rasa menulis dan perilaku Redmi Smart Pen perlu diuji secara langsung.

## Validasi 0.2.0

- Empat tes JVM dan tiga tes emulator Android lulus. Pengujian mencakup migrasi data 0.1.0, pemilihan dan penghapusan lasso, pemulihan Undo, impor PDF/DOCX/PPTX, dan ekspor PDF/PNG dengan coretan.
- APK rilis berhasil dipasang di atas 0.1.0. Sampel PowerPoint 97–2003 dari [Apache POI](https://github.com/apache/poi/blob/trunk/test-data/slideshow/basic_test_ppt_file.ppt) berhasil dibuka dari pemilih file menjadi dua halaman.
- Verifikasi APK, checksum, dan lint lulus. APK menggunakan sertifikat penandatanganan lama dan tidak meminta izin internet.

## Validasi 1.0.0

- Lima tes JVM dan empat tes emulator Android lulus, termasuk migrasi 0.1.0 dan 0.2.0, folder dan halaman terakhir, pinch zoom, perpindahan coretan, pembatalan, serta buka ulang dan ekspor dengan posisi baru.
- Build release, lint, dan penandatanganan lulus. APK rilis berhasil dipasang di atas 0.2.0 di emulator, dan coretan yang dibuat di versi lama terlihat kembali di buku **Catatan**. Sertifikat sama dengan 0.2.0 dan paket tidak meminta izin internet. Berkas `.sha256` tersedia di samping APK.
- Pengukuran kelancaran dan memori di Redmi Pad 2 fisik masih perlu dilakukan di tablet.

## Validasi 1.0.1

- Enam tes JVM lulus, termasuk gulir vertikal dua arah dan batas tepi halaman. APK rilis lolos lint, verifikasi tanda tangan, dan pemeriksaan checksum. Sertifikatnya sama dengan 1.0.0.
- Tes gestur Android berhasil dikompilasi. Emulator tidak menyelesaikan startup dalam batas waktu pengujian, sehingga tes gestur belum berjalan.

## Validasi 1.1.0

- Enam tes JVM dan tujuh tes emulator Android lulus. Pengujian mencakup zoom dan gulir, mode layar penuh, penghapusan halaman buku dan PDF, serta ekspor sesudah penghapusan.
- APK rilis lolos lint dan verifikasi tanda tangan, berhasil dipasang di atas 1.0.1 di emulator, dan tidak meminta izin internet.
- Dua sampel sintetis PPT dan PPTX berhasil dikonversi dalam mode pesawat dengan mesin diagnostik x86_64. Tes memeriksa bentuk, gambar, dan urutan slide pada hasil impor. Konverter rilis memakai mesin ARM64 terpisah dan perlu diuji di Redmi Pad 2.
- Konverter ARM64 sudah dibangun dari sumber LibreOffice 26.8.3.1 dengan makro dan pembaruan tautan dokumen dinonaktifkan. APK pendamping sekitar 86 MB, ditandatangani dengan sertifikat aplikasi utama, dan tidak meminta izin internet. Berkas checksum tersedia di samping APK.
- Ketujuh tes instrumentasi juga lulus dengan APK konverter ARM64 tersebut di emulator Android 16 melalui translasi ARM64, dalam mode pesawat dan Wi-Fi mati. Tes PPT/PPTX memeriksa gambar tertanam, bentuk, urutan dua slide, dan ukuran halaman. Pengukuran kelancaran serta memori pada Redmi Pad 2 fisik masih perlu dilakukan.

## Validasi 1.2.0

- Delapan tes JVM dan sembilan tes emulator Android 16 (1600×2560, RAM 4 GB) lulus. Pengujian mencakup gulir menerus, tinta per halaman, Undo lintas halaman, alat garis, isi folder, dan ukuran halaman PDF. Tes konversi slide dilewati karena konverter tidak terpasang di emulator.
- APK rilis lolos lint dan verifikasi tanda tangan, lalu dipasang di atas 1.1.0 di emulator. Folder, buku, dan coretan bertekanan dari versi lama tetap utuh.
- PDF 40 halaman campuran potret dan lanskap memakai sekitar 100 MB memori (PSS) setelah digulir sampai akhir. Kelancaran gulir dan penolakan telapak tangan di Redmi Pad 2 fisik masih perlu diuji.

## Validasi 1.5.0

- Sembilan tes JVM dan delapan belas tes instrumentasi lulus di Redmi Pad 2 fisik (Android 16, posisi potret). Tes konversi slide dilewati karena konverter tidak terpasang.
- Tes Penghapus menggosok dua dari tiga garis. Coretan hilang saat itu juga, dan sekali Urungkan mengembalikan keduanya. Gestur yang dibatalkan sistem mengembalikan coretan tanpa mencatat langkah undo. Ujung penghapus pena (`TOOL_TYPE_ERASER`) dan pena dengan tombol samping (`BUTTON_STYLUS_PRIMARY`) ikut menghapus tanpa mengganti alat. Keduanya diuji dengan sentuhan sintetis. Di Redmi Pad 2, tombol samping Redmi Smart Pen tidak menghapus. Kemungkinan besar HyperOS memakai tombol itu lewat Bluetooth untuk shortcut sendiri. Sinyalnya tidak diperiksa lebih lanjut. Pilih **Penghapus** dari menu alat tulis.
- Tes cadangan mencadangkan buku berisi coretan dan PDF impor dengan halaman kosong tambahan, lalu memulihkannya ke perpustakaan kosong dan ke perpustakaan yang sama. Judul, folder, halaman terakhir, susunan dan ukuran halaman, serta setiap coretan identik sampai ke byte. Catatan yang sudah ada tidak berubah. File bukan cadangan, file terpotong, cadangan versi baru, PDF yang diubah, dan coretan yang tidak bisa dibaca semuanya ditolak. Perpustakaan tetap sama dan tidak ada PDF tersisa.
- Dicek di layar tablet: lingkaran penghapus, pilihan ukuran, bilah bawah yang tetap muat, dialog Cadangan, pemilih file dengan Google Drive, simpan ke Downloads, lalu pulihkan dengan konfirmasi. Buku hasil pemulihan berisi coretan yang sama.
- Build debug dan lint lulus tanpa error. Struktur database tidak berubah dari 1.4.0.

## Validasi 1.4.0

- Delapan tes JVM dan tiga belas tes instrumentasi lulus di Redmi Pad 2 fisik (Android 16, posisi potret). Tes konversi slide dilewati karena konverter tidak terpasang. Tes baru memilih garis dengan Lasso Pilih, menyalin dan menempelnya, lalu memperbesar salinan 1,5 kali lewat titik sudut. Sudut kiri atas tetap di tempat dan tebal coretan ikut membesar. Dua kali Urungkan mengembalikan halaman seperti semula, dan salinan masih bisa ditempel lagi. Tes layar penuh memastikan tombol warna tetap terlihat.
- Dicek langsung di layar tablet dengan pena simulasi: kotak pilihan dan titik sudutnya, bilah Salin, Tempel, dan Hapus, salinan yang muncul di tengah layar, dan tombol warna di bilah layar penuh. Bilah halaman di bawah muat di layar potret dengan alat apa pun.
- Build debug dan lint lulus tanpa error. APK rilis ditandatangani dengan sertifikat yang sama dengan 1.3.0 dan dipasang di atasnya. Aplikasi terbuka tanpa crash. Struktur database tidak berubah dari 1.3.0.

## Validasi 1.3.0

- Delapan tes JVM dan dua belas tes instrumentasi lulus langsung di Redmi Pad 2 fisik (Android 16, posisi potret). Pengujian mencakup undo dengan ketukan dua jari (cubit tidak dihitung), sisip halaman di awal, tengah, dan akhir buku, halaman kosong di tengah PDF impor beserta ukurannya, ekspor PDF dengan halaman tambahan, dan migrasi data 1.2.0 (halaman yang pernah dihapus tetap tersembunyi). Tes konversi slide dilewati karena konverter tidak terpasang.
- Tes gulir mengandaikan tablet dalam posisi potret. Dalam posisi lanskap satu halaman lebih tinggi dari layar, sehingga dua usapan belum mencapai halaman berikutnya.
- Build debug dan lint lulus tanpa error. APK rilis ditandatangani dengan sertifikat yang sama dengan 1.2.0 dan dipasang di atas 1.2.0 di Redmi Pad 2. Folder, buku, dan coretan lama tetap utuh dan aplikasi berjalan tanpa crash.
