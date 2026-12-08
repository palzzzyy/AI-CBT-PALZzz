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
