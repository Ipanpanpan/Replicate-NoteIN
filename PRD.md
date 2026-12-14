# PRD PenaRingan

PenaRingan membantu pengguna Redmi Pad 2 RAM 4 GB menulis dengan Redmi Smart Pen. Respons tinta dari halaman kosong adalah prioritas utama, disusul keandalan penyimpanan. Pengalaman berbasis buku dan toolbar mengambil inspirasi dari Notein dengan aset dan tampilan sendiri. Aplikasi Android berjalan offline tanpa akun, iklan, analitik, langganan, atau izin internet.

## Produk MVP

| Bagian | Kebutuhan |
|---|---|
| Perpustakaan | Buku diurutkan menurut terakhir dibuka. Pengguna dapat membuat, membuka, mengganti judul, mencari judul, atau menghapus dengan konfirmasi. Tiap buku menampilkan judul, jumlah halaman, dan pratinjau. Pembukaan kembali menuju halaman terakhir. |
| Editor | Tampilan Bahasa Indonesia di portrait dan landscape dengan toolbar, status simpan, pengatur halaman, dan mode fokus. Target sentuh 48 dp. |
| Pena | Pena aktif saja untuk menulis. Enam warna, tiga ukuran, tekanan opsional, pengaturan terakhir tersimpan. Titik, garis pendek, dan tulisan cepat harus tetap muncul. Gunakan ketebalan konstan bila tekanan tidak berguna. Tombol fisik pena menunggu verifikasi perangkat. |
| Gestur | Jari tidak membuat tinta. Dua jari bisa zoom dan geser ketika pena tidak menyentuh layar. Rentang mulai dari pas halaman hingga 400%. Satu jari pada halaman tidak beraksi. Pembatalan oleh sistem membuang aksi yang belum selesai. |
| Penghapus | Dua ukuran. Satu sentuhan tinta menghapus seluruh coretan. Satu gestur adalah satu tindakan undo. Perubahan sementara dibatalkan bila gestur dibatalkan. |
| Lasso | Pena melingkari tulisan. Poligon ditutup otomatis dan memilih coretan yang garis tengahnya menyentuh atau berada di dalam poligon. Hasilnya boleh dipindah, diubah ukuran secara proporsional, diduplikasi, atau dihapus. Batasi hasil ke halaman. Satu aksi dapat diurungkan. |
| Undo dan redo | Mencakup pena, penghapus, dan tindakan lasso. Berlaku untuk halaman aktif sampai berganti halaman atau keluar dari buku. Maksimal 100 aksi atau 16 MB. Aksi baru menghapus redo. |
| Halaman | A4 portrait dengan pilihan polos, bergaris, kotak, atau titik. Tambah setelah halaman aktif. Duplikasi dan hapus halaman. Halaman terakhir hanya bisa dikosongkan dengan konfirmasi. |
| Penyimpanan | Simpan tindakan secara atomik di luar thread input. Target satu detik sejak tindakan selesai dalam kondisi normal. Tampilkan status menyimpan, tersimpan, atau gagal. Perpindahan halaman menunggu penyimpanan. Tindakan berstatus tersimpan harus pulih setelah proses dihentikan. Sediakan coba lagi dan opsi penyelamatan jika gagal. |
| PDF | Ekspor seluruh buku ke PDF A4 dengan urutan, warna, posisi, dan pola kertas yang sama. Render 150 dpi, satu halaman pada satu waktu. Tampilkan progres dan pembatalan. |
| Backup | Arsip per buku `.penaringan` berversi yang bisa diedit setelah diimpor. Impor membuat buku baru. Periksa versi, integritas, dan batas ukuran. Gunakan pemilih file Android. Jelaskan bahwa penghapusan aplikasi dapat menghapus catatan lokal. |

Di luar cakupan ada stabilo, kanvas tanpa batas, migrasi Notein, gambar dan stiker sebagai objek editor, layer yang dapat diatur pengguna, OCR, AI, audio, sinkronisasi, dan kolaborasi.

## Perluasan 0.2.0

- Mode **Lasso hapus** langsung menghapus coretan yang dipilih sebagai satu tindakan undo. Pemindahan, ubah ukuran, dan duplikasi lasso tetap menjadi pekerjaan tahap berikutnya.
- Impor PDF menyimpan salinan lokal dan mendukung coretan terpisah per halaman. Impor PPT, PPTX, dan DOCX menata ulang teks secara lokal. File yang perlu mempertahankan gambar dan tata letak harus diimpor sebagai PDF.
- PDF ekspor mencakup semua halaman. PNG ekspor mencakup halaman aktif. Keduanya menggabungkan latar dan coretan. PDF ekspor berbasis gambar dan ditulis secara bertahap agar penggunaan memori tidak bertambah bersama jumlah halaman.
- Pembaruan mempertahankan catatan 0.1.0 pada dokumen **Catatan**. Beralih halaman dan ekspor menunggu penyimpanan tinta selesai.

## Rilis pemakaian harian 1.0.0

- Perpustakaan menjadi layar awal. Pengguna dapat membuat buku A4 bergaris, menambah halaman, mengatur satu tingkat folder, mencari judul, dan kembali ke halaman terakhir tiap buku atau dokumen.
- Lasso Pindah memilih coretan lalu memindahkan semuanya dengan pena. Satu perpindahan adalah satu tindakan Undo. Data posisi tersimpan dalam koordinat halaman yang juga dipakai untuk lasso dan ekspor.
- Cubit dan geser dengan dua jari, atau gunakan tombol zoom dan Pas Halaman. Zoom 100–400% hanya memengaruhi tampilan editor. Buku lama dan dokumen impor tetap tersimpan saat memasang pembaruan.

## Rilis 1.2.0

- Halaman tersusun menerus ke bawah dengan lebar yang sama. Satu jari menggulir, dan zoom 100% berarti selebar layar. Hanya halaman di sekitar layar yang dimuat. Ini menggantikan aturan sebelumnya bahwa satu jari tidak beraksi. Undo berlaku untuk seluruh dokumen sampai dokumen ditutup atau ada halaman yang dihapus.
- Alat **Garis** menyimpan garis lurus sebagai coretan biasa, sehingga lasso, Undo, dan ekspor berlaku sama.
- Tebal pena selalu tetap. Coretan lama yang memakai tekanan tetap tampil seperti semula.
- Dokumen di dalam folder tidak lagi tampil di halaman utama perpustakaan.

## Teknis dan kelulusan

- Kotlin native dengan minimum Android 10. Jetpack Ink 1.0.0 pada permukaan tulis berbasis View. Gunakan Compose untuk perpustakaan dan kontrol MVP, Room untuk buku dan halaman, coroutines untuk kerja asinkron, serta Storage Access Framework untuk file.
- Pisahkan tinta aktif dan selesai. Simpan input aktual dan metadata brush dalam koordinat halaman. Jangan menyimpan prediksi. Gunakan indeks spasial untuk lasso dan penghapus, muat satu halaman aktif, dan batasi cache. Render thumbnail di luar waktu menulis.
- Target pada Redmi Pad 2 mencakup cold start ≤2,5 detik, membuka halaman 2.000 coretan ≤1,5 detik, P95 pemrosesan input aplikasi ≤4 ms, PSS normal ≤250 MB dan puncak uji beban ≤350 MB. Angka input aplikasi berbeda dari latensi pena sampai tinta terlihat.
- Gunakan halaman kosong, halaman dengan 2.000 dan 10.000 coretan sekitar 50 sampel per coretan, buku 100 halaman, dan lasso hingga 1.000 coretan. Periksa 100 perpindahan halaman dan sesi menulis 60 menit tanpa crash atau ANR. Bandingkan secara langsung dengan Notein pada perangkat dan pengaturan yang sama.
- Pastikan tindakan tersimpan pulih setelah aplikasi dihentikan, backup dapat diimpor kembali, dan PDF dapat dibaca. Uji tekanan, telapak tangan, rotasi, penyimpanan penuh, pembatalan ekspor, dan arsip rusak.

## Tahapan

1. APK satu halaman untuk menguji respons pena, tekanan, dan telapak tangan. Pengguna menguji di Redmi Pad 2. Jika menulis sejak halaman kosong masih terasa lag, diagnosis input dan rendering didahulukan.
2. Buku, halaman, penyimpanan penuh, penghapus, dan undo/redo.
3. Lasso dan optimasi halaman padat.
4. PDF, backup, impor, dan penanganan kegagalan.
5. Profiling pada tablet, penyelesaian MVP, dan APK bertanda tangan dengan panduan serta laporan uji. Pertahankan identitas aplikasi dan kunci yang sama agar pembaruan terpasang tanpa menghapus data.

Versi 1.0.0 menggunakan Android Views dan SQLite langsung. Dokumen impor dan buku memakai halaman terpisah. Backup yang dapat diedit, lasso ubah ukuran dan duplikasi, serta penghapus terpisah belum menjadi bagian dari rilis ini.
