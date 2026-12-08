# WA Bot AI

Bot AI gabungan (Groq + Gemini + Cohere + OpenRouter + V5 AI bebas) untuk WhatsApp (perangkat tertaut, chat ke diri sendiri)
dan jendela mengambang dengan scan area layar. Inti ditulis dengan Rust (`src/`), cangkang Android tipis (`android/`).

## Build di GitHub
1. Buat repo baru (sebaiknya PRIVATE), upload seluruh isi folder ini.
2. Buka tab Actions > "Build APK" > Run workflow.
3. Selesai: unduh artifact `WABotAI-apk` (berisi app-debug.apk), pasang di HP.

## Pakai
- Buka app, isi API Key V1-V5 (V5 = key AI apa saja: OpenAI, Claude, DeepSeek, Mistral, xAI, dll; jenis AI dideteksi otomatis dari key, atau pilih manual / isi Base URL + Model) dan nomor WhatsApp kamu, tekan Simpan.
- Bot WhatsApp: tekan "Mulai Bot", masukkan kode tautan di WhatsApp > Perangkat tertaut > Tautkan dengan nomor telepon.
  Lalu chat di "Kirim pesan ke diri sendiri". Balasan bot diawali emoji robot. /reset menghapus riwayat.
- Jendela mengambang: tekan tombol 2, izinkan tampil di atas aplikasi lain + rekam layar.
  Geser kotak hijau, tarik sudut kanan-bawah untuk memperbesar area, tekan Scan.

API Key JANGAN ditulis di kode / repo. Isi lewat app saja.

## Owner
Menu garis tiga (pojok kiri atas) hanya muncul untuk akun Owner; di dalamnya ada menu "Buat KEY".

## Auto Klicker & Auto Shift
Di menu ikon bulat > "Auto Klik & Shift":
- **Klicker V1**: bulatan bernomor diklik berurutan, kecepatan klik/detik bebas (0.1-30), jumlah ulang bebas.
- **Klicker V2**: klik terjadwal pada jam tertentu; tiap bulatan punya jumlah klik dan laju sendiri (mis. 10 klik per 1 detik, 1 klik per 1 jam).
- **Auto Shift**: geser layar atas/bawah/kiri/kanan berulang dengan jeda dan durasi yang bisa diatur.

Aktifkan dulu layanan Aksesibilitas "AI PALZzz Auto Klik" (tombol di halaman utama). Tanpa itu, ADB nirkabel dipakai sebagai cadangan.

## Scanning Google AI
Menu ikon bulat > "Scanning Google AI" > AKTIFKAN:
- Kotak area dengan 4 titik biru muncul di atas aplikasi lain. Geser kotaknya, tarik titik biru untuk mengubah ukuran sesuai soal.
- Tekan ✓: area difoto, teks dibaca di HP (ML Kit OCR), lalu jendela mengambang "Google AI Mode" terbuka dan langsung menjawab.
- Tekan ✕ untuk batal. Jendela jawaban bisa digeser lewat judul, diperbesar lewat pojok kanan-bawah, ditutup dengan tombol ✕ merah.
- Ketuk kolom di jendela Google untuk bertanya lanjutan (login Google juga bisa).

### Versi Scanning AI
Di menu: baris "Versi Scanning" (panah < >) memilih jendela jawaban, lalu "Scanning AI" > AKTIFKAN:
- V1 Google AI Mode (jawaban langsung lewat alamat pencarian)
- V2 ChatGPT, V3 Gemini, V4 Claude (halaman chat dibuka, pertanyaan diisi & dikirim otomatis lewat skrip)
V2-V4 butuh internet dan mungkin perlu login sekali di jendela itu. Bila situs mengubah tampilannya, pertanyaan tetap terisi dan bisa dikirim manual.

## Dashboard & Kustomisasi Tampilan
Setelah login, halaman utama menampilkan banner video (LIVE FEED) dan kartu profil dengan jam. Atur di Setting > Kustomisasi Tampilan:
- Video Banner (.mp4), teks banner, tombol suara 🔊/🔇 langsung di banner (bawaan: senyap).
- Gambar Dashboard (latar kartu profil).
- Wallpaper aplikasi: foto atau video .mp4 (tanpa suara). Atur "Kekuatan wallpaper" (5-100%) supaya samar dan tidak menghalangi menu.
File yang dipilih disalin ke penyimpanan internal app. Video berjalan hanya saat app terbuka.
