# Dark Angel PALZzz AI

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

## Metode Tangkap Layar (Transmisi Layar / ADB Nirkabel)
Scan, INJECT dan Scanning AI perlu memotret layar. Ada 2 cara, pilih sesuka hati:
- **Transmisi Layar** (bawaan): memakai izin rekam/tangkap layar Android. Kekurangan: bisa bentrok dengan perekam layar aplikasi lain.
- **ADB Nirkabel**: memotret lewat `screencap` melalui Debugging nirkabel, **tanpa transmisi layar**. Rekam layar aplikasi lain tidak ikut berhenti saat Scan.

Memilih: halaman **Fitur > Metode Tangkap Layar**, atau di menu ikon bulat baris **Tangkap Layar** (panah < >).
Pertama kali memilih ADB: lakukan **Pairing ADB** sekali (Opsi Developer > Debugging nirkabel > Pasangkan dengan kode pairing, isi port + kode di panel), lalu **Hubungkan ADB**.
Syarat: WiFi harus tersambung (Debugging nirkabel mati bila WiFi putus), dan setelah HP restart / Debugging nirkabel dimatikan-dinyalakan, tekan Hubungkan ADB lagi (pairing tidak perlu diulang).
Catatan: layar aplikasi yang diproteksi (FLAG_SECURE, mis. banking/DRM) tetap tampil hitam di kedua metode.

## AURALYX (pemutar musik)
Buka dari kartu **AURALYX** di Home atau tombol di halaman Fitur. Musik tetap menyala setelah aplikasi ditutup (foreground service + notifikasi kontrol + tombol headset/layar kunci).

Fitur: Music Player (antrean, acak, ulangi, seek, kecepatan, timer tidur) · Playlist Manager · Lyrics Finder (LRCLIB, lirik berwaktu menyorot baris aktif) · Music Search · Music Recommendation (dari favorit + riwayat) · Podcast Player (RSS, posisi terakhir diingat) · Mood-Based Music · Favorit · Musik lokal di perangkat.

Sumber (gratis, tanpa kunci API): Audius = lagu penuh dari musisi independen; Deezer = katalog besar tetapi HANYA cuplikan 30 detik; iTunes Search + RSS = podcast; LRCLIB = lirik; MediaStore = file musik di HP.
Catatan: tidak ada sumber yang mengambil lagu komersial penuh dari layanan streaming berlisensi.
`usesCleartextTraffic=true` ditambahkan karena sebagian feed/episode podcast masih http.
Beberapa HP (Xiaomi, Oppo, Vivo, Samsung hemat daya) mematikan layanan latar: set baterai aplikasi ke "Tanpa batasan" bila musik berhenti sendiri.

## ADB Nirkabel: pairing & koneksi
- **Dua cara mengisi pairing** (pilih di halaman Fitur > Auto Jawab (ADB)): *Layar Mengambang* (panel kecil yang bisa digeser dengan menahan judul, diperkecil dengan tombol –) atau *Notifikasi* (seperti Shizuku: ketuk "Masukkan kode" di notifikasi lalu ketik 6 digit; port pairing terdeteksi otomatis lewat mDNS, bila tidak ketik "PORT KODE").
- **Menyambung tidak lagi bergantung pada mDNS saja**: port terakhir yang berhasil -> mDNS (dengan MulticastLock) -> pindai port loopback. Semua lewat 127.0.0.1.
- Status "sudah dipasangkan" disimpan. Scan tidak akan meminta pairing lagi kecuali HP belum pernah dipasangkan atau izinnya dicabut di Pengaturan.

## Tangkap layar ADB: cara kerja & diagnosis
`AdbHelper.screenshot` mencoba berurutan: `exec:screencap -p` (aliran mentah) -> screencap ke folder milik aplikasi lalu dibaca langsung -> `shell:screencap -p` (perbaikan CRLF) -> `screencap` mentah RGBA. Bila semua gagal, pesan di layar dan kartu "Auto Jawab (ADB)" berisi alasan tiap cara (mis. `exec: bukan PNG (… byte: teks galat)`). Flag "terhubung" hanya diturunkan bila tes `echo ok` ikut gagal.

## Izin Aplikasi
Halaman Fitur > Izin Aplikasi: "Ubah setelan sistem" (WRITE_SETTINGS) dan "Tampil di atas aplikasi lain", dengan status aktif/tidak.

## Game Booster
Buka dari kartu **GAME BOOSTER** di Home atau tombol di halaman Fitur. Tab: Beranda, Game, Baterai, Setelan.
- **Game saya + profil per game**: mode (hemat/seimbang/performa), refresh rate yang diminta, Mode Fokus (Jangan Ganggu), kunci kecerahan, jeda sinkronisasi, bersihkan RAM, dan "balik normal" setelah game ditutup. Tombol **MAIN** menerapkan profil lalu membuka game.
- **Auto-Boost**: mendeteksi game yang dibuka (izin Akses Penggunaan) dan menerapkan/mengembalikan profil otomatis. Keadaan awal disimpan di disk, jadi tetap bisa dikembalikan walau aplikasi mati.
- **Optimalkan**: `killBackgroundProcesses` untuk aplikasi lain (tanpa root; hasil bisa kecil), selisih RAM ditampilkan dan dicatat di Riwayat. Pembersih cache otomatis untuk cache aplikasi ini.
- **Mini HUD + Crosshair** di atas game: RAM, suhu, ping, dan FPS. FPS dibaca lewat ADB nirkabel (`dumpsys SurfaceFlinger --latency`), tanpa ADB tampil "—".
- **Baterai**: persen, daya (W), arus, suhu, kesehatan, estimasi pakai, grafik, dan peringatan suhu.
- **Pintasan** ke AI mengambang (OverlayService) dan pemutar AURALYX langsung dari Beranda, jadi bisa main sambil bertanya AI dan memutar musik.
Tidak termasuk: mengubah grafik/FPS di dalam game, widget layar utama, perekam layar, ikon kustom, jendela freeform.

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

## Tampilan
Halaman utama: bar atas (menu, judul, setting), kartu profil, kartu utama 16:9 (video/gambar kustom), Model AI, Jendela Mengambang, Akun Saya, Status Bot, Mulai Bot. Menu bawah: Home, API, Bot, Fitur, Profil.
Setting > Tampilan: warna tombol (pilihan atau kode #RRGGBB), foto profil, kartu utama, wallpaper foto/video (juga tampil di layar login), kekuatan wallpaper, kepekatan kartu & menu.
File yang dipilih disalin ke penyimpanan internal app. Video hanya berjalan saat app terbuka.
