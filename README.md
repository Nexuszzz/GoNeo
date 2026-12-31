# SKOM SIARAN

Salinan SKOM DRONE 2.0.1 dengan tambahan siaran online untuk DJI Neo 1 dan DJI Tello. Operator atau teman menonton dari jauh lewat browser, tanpa kabel USB dan tanpa memasang aplikasi. Folder `skom_drone_hub` yang asli tidak diubah.

[Unduh SKOM SIARAN 2.6.0 arm64 debug (82 MB)](https://github.com/Nexuszzz/GoNeo/raw/refs/heads/siaran-online/aplikasi/dist/SKOM-SIARAN-2.6.0-arm64-debug.apk)

```
Drone --Wi-Fi / RC-N3--> HP pilot --data seluler--> LiveKit --> browser penonton
                              |                                   ^
                              +---- minta sesi ----> web/ --- PIN-+
```

**Mau belajar cara RTH-nya?** Buka [`belajar-vgps/`](belajar-vgps/README.md): penjelasan, contoh Python yang bisa dijalankan tanpa drone, dan [spesifikasi untuk AI](belajar-vgps/SPEK-UNTUK-AI.md).

| Folder | Isi |
|---|---|
| `belajar-vgps/` | Cara drone pulang tanpa GPS, untuk teman dan AI lain. |
| `aplikasi/` | Aplikasi Android. Modul baru: `siaran/`. Terpasang sebagai **SKOM SIARAN**, berdampingan dengan SKOM DRONE asli. |
| `web/` | Halaman nonton dan pembuat PIN/token. Bisa dipasang di Vercel atau VPS. |

## Yang harus disiapkan sekali

1. **LiveKit**: buat proyek di LiveKit Cloud, atau jalankan server sendiri di VPS. Catat URL `wss://…`, API key, dan API secret.
2. **Kunci pilot**: karang satu kata kunci, minimal 12 karakter. Hanya untuk HP pilot, jangan dibagikan ke penonton.
3. **Web**: pasang folder `web/`, lalu isi variabel dari `web/.env.example`.
   - Vercel (sudah disiapkan sebagai proyek `skom-siaran`, https://skom-siaran.vercel.app): jalankan `node isi-kunci.mjs` di folder `web`. Skrip itu memeriksa kunci LiveKit, menyimpannya ke Vercel, memasang web, lalu mengujinya. Jalankan lagi kapan pun mau mengganti kunci.
   - VPS/laptop: salin `.env.example` menjadi `.env`, lalu `npm install` dan `npm start`. Alamat publiknya wajib HTTPS.
4. **Aplikasi**: pasang APK, buka Neo > Menu > Siaran online > **Atur server**, lalu isi alamat web dan kunci pilot. Cukup sekali: Tello memakai pengaturan yang sama.

## Cara pakai

1. Sambungkan drone seperti biasa. Di mode Wi-Fi Neo dan di Tello, nyalakan juga data seluler HP, karena Wi-Fi drone tidak punya internet.
2. Menu > Siaran online > **Mulai siaran**. Di Tello: tombol **Siaran** di kanan atas. Muncul QR, link, dan PIN 6 angka.
3. **Bagikan link & PIN** sebelum terbang. Tombol ini ditahan saat terbang karena membuka aplikasi lain akan mengunci kontrol.
4. Penonton membuka link dan memasukkan PIN. Link berlaku 6 jam.

Mau coba tanpa drone? Mulai siaran dalam mode Simulator. Penonton melihat gambar berlabel SIMULATOR.

## Yang perlu diketahui

- Penonton hanya bisa menonton. Izin itu dibatasi di server, bukan cuma disembunyikan di layar.
- Yang dikirim: gambar, baterai, tinggi, posisi stik, status, dan perintah terakhir. SSID, sandi Wi-Fi, dan log tidak ikut.
- Kalau internet HP putus, aplikasi terus menyambung ulang ke link dan PIN yang sama. Kontrol drone tidak terpengaruh karena tidak lewat internet.
- Siaran selalu mengalah: melambat saat HP panas atau AI/rekaman berjalan, dan mati sendiri saat HP terlalu panas.
- Perkiraan kuota: sampai 1,8 Mbps, sekitar 13 MB per menit untuk satu siaran.
- Pembatas salah PIN disimpan di memori server. Di Vercel batas ini berlaku per instance.
- Saat RC-N3 dicolok, Android bisa bertanya mau membuka SKOM DRONE atau SKOM SIARAN.

## Ikuti orang dan RTH, Tello dan Neo 2.6

**Ikuti orang** (tombol **Ikuti**, atau bilang "ikuti saya"). Berdirilah di tengah kamera, sekitar 3 m di depan drone, lalu tekan. Orang yang diikuti diberi kotak oranye bertulis "Diikuti". Drone menoleh dan menjaga jarak (2,5, 3,5, atau 5 m, diatur di Menu).

- **Tello:** jalan di mode SDK **dan** protokol FPV. Dulu mode FPV selalu ditolak karena arah drone dikira tidak ada; arahnya ternyata ada di log IMU.
- **Tidak gampang salah orang:** warna baju orang yang dipilih diingat selama penerbangan (`ai/CiriOrang.java`). Orang berseragam sama tetap bisa tertukar. Tidak ada pengenalan wajah, dan cirinya tidak disimpan atau dikirim.
- **Kaki tertutup meja atau kepala terpotong** tidak lagi dikira orangnya jauh; lebar badan dipakai sebagai ukuran kedua.
- **Orang hilang dari gambar:** drone berhenti, menunggu, lalu berputar paling banyak satu lingkaran mencari baju yang sama, lalu diam.
- **Batas:** maju 1,6 m/s, mundur 0,8 m/s (sampai 1,2 m/s bila orangnya dekat), dan di luar 35 m dari titik lepas landas drone hanya menoleh. Bunyi tanda orang didiamkan selama mengikuti.
- **Berhenti:** Hover (Tello), Netral (Neo), sentuh stik, Land, atau bilang STOP. **Tidak ada penghindar halangan**, termasuk saat drone mundur.

**RTH Neo** (tombol **RTH**, muncul saat terbang). Pulang ke sekitar titik lepas landas lalu diam; pilot yang mendaratkan. Batas 40 m. Di Menu bisa dipilih naik dulu ke 2, 3, atau 5 m.

- Hanya mode Wi-Fi dan Simulator. Di mode RC-N3 pakai tombol RTH di remote.
- RTH bawaan Neo tidak dipakai: menurut manual DJI tidak tersedia saat Neo dikendalikan HP, dan ketinggian bawaannya 30 m.
- Posisinya dijumlahkan dari kecepatan (byte 18 dan 20 paket 03/43), jadi terbangkan maju sekitar 2 detik dulu supaya arahnya terbaca.
- **GPS** (byte 0 sampai 15) hanya dipakai setelah pergeserannya terbukti cocok dengan gerak drone di penerbangan itu. Kalau tidak cocok, GPS diabaikan. Koordinat tidak dicatat dan tidak dikirim.

**Yang sudah diuji:** 40 penerbangan acak per kejadian di lapangan tiruan (`LapanganIkuti`, `FollowFieldTest`), Neo tiruan lewat paket status dan stik yang asli (`RthIkutiNeoTest`), ciri baju pada 57 orang di video acara, dan layar Tello asli di emulator dengan model deteksi asli (`SiaranVideoInstrumentation -e ikuti 1`, mode SDK dan FPV). **Belum diuji di Tello asli maupun Neo asli.** Uji pertama: tempat lapang, tinggi 1 sampai 1,5 m, satu orang, jari siap di Hover atau Netral.

## Suruh drone pakai suara, Tello dan Neo 2.5

Tombol **Suruh** membuka percakapan langsung dengan Gemini Live. Butuh internet, kunci Gemini, dan mikrofon. Contoh: "maju satu meter", "putar ke kanan, cari tas merah", "ingat tempat ini sebagai rak buku", "pergi ke rak buku", "pulang".

- **Berhenti:** bilang **STOP** (dikenali di HP, tanpa internet), tekan Hover, atau sentuh stik mana pun. Selama AI bicara, mikrofon ke AI dimatikan, tetapi kata STOP tetap didengar.
- **Yang bisa disuruh:** gerak, putar, berhenti, pulang, mendarat, lepas landas (hanya setelah tombol Aktifkan kontrol), ikuti orang, foto, status, tandai tempat, dan pergi ke tempat. Motor stop tidak ada di daftar.
- **Batas yang dipaksa di HP** (`suruh/Pelaksana.java`): 2 m sekali gerak, 12 m dari titik awal, tinggi 0,5 sampai 3 m, RC paling besar 30, baterai minimal 25 persen. Sambungan putus berarti drone diam.
- **Tempat yang ditandai** hanya berlaku dalam satu penerbangan. Ketelitian terbaik di mode FPV; di mode SDK posisinya perkiraan.
- **Tidak ada penghindar halangan.** Uji pertama di ruang kosong dengan jari di Hover (Tello) atau Netral (Neo).
- **DJI Neo 1:** Suruh, Tanya, dan kopilot juga ada di layar Neo. Suruh hanya di mode Wi-Fi dan Simulator, karena di mode RC-N3 drone dikendalikan remote; Tanya dan kopilot tetap jalan di sana. Stik Suruh paling besar 20 persen, lewat `FlightInput` yang sama dengan tombol: kontrol harus aktif, layar harus hidup, dan stik pilot selalu menang.
- **Posisi Neo** dijumlahkan dari kecepatan di paket status 03/43 (byte 18 dan 20). Letaknya diambil dari keterangan umum paket DJI dan **belum dicocokkan di Neo asli**. Kalau angkanya ternyata diam atau tidak cocok, gerakannya berhenti sendiri dan pulang ditolak.
- **Kunci Gemini tidak ada di HP.** Server (`web/lib/live.js`) memberi token sekali pakai yang mati sendiri setelah 20 menit. Suara dan gambar kamera (tiap 1,5 detik) dikirim ke Google selama percakapan terbuka.
- `node isi-kunci.mjs gemini` di folder `web` sekaligus mencoba Gemini Live tanpa menggerakkan drone.
- Tes: `SuruhTest`, `NeoGerakTest`, dan `SiaranVideoInstrumentation -e suruh 1` dengan Gemini Live tiruan. **Belum diuji dengan Gemini Live asli, Tello asli, maupun Neo asli.**

## Tanya kopilot Tello 2.4

Tombol **Tanya** di bawah layar Tello: tekan, tanyakan sesuatu, lalu diam (atau tekan **Kirim**). Jawabannya diucapkan dan tampil sebagai teks. Tanpa suara, pertanyaannya dianggap "kamu lihat apa?".

| Keadaan | Yang menjawab |
|---|---|
| Ada internet dan kunci Gemini sudah diisi | Gemini: bebas, dari gambar, suara, dan data terbang |
| Tanpa internet, atau server gagal | Model kamera di HP: menyebut benda (80 jenis), jumlah, dan letaknya |

- **Mengisi kunci Gemini (sekali):** buat kunci di aistudio.google.com, lalu jalankan `node isi-kunci.mjs gemini` di folder `web`. Kuncinya disimpan di Vercel, tidak pernah masuk ke APK.
- HP memakai alamat dan kunci pilot yang sama dengan siaran.
- **Yang dikirim ke Google:** satu gambar, rekaman pertanyaan (paling lama 8 detik), dan angka terbang. Lokasi dan nama Wi-Fi tidak ikut. Di paket gratis Gemini, Google boleh memakai isinya untuk mengembangkan produknya.
- Jawabannya bisa salah dan tidak boleh dipakai untuk memastikan jalur aman. Jawaban tidak bisa menjadi perintah terbang.
- Batas: 60 pertanyaan per 10 menit. Model bawaan `gemini-3.5-flash-lite`, bisa diganti lewat `GEMINI_MODEL`.

## Kopilot bersuara Tello 2.3

HP memberi tahu sendiri saat ada yang penting: baterai (50, 35, 28, 23 persen, dan saat jaraknya tidak sebanding dengan sisa baterai), sinyal, data atau gambar putus, angin, titik pulang, dan jalannya RTH. Tanpa internet. Kalimatnya juga tampil sebagai teks.

- **Pertama kali:** Menu > KOPILOT SUARA. Bila muncul **Pasang suara Indonesia**, tekan saat ada internet, pilih Indonesian, lalu unduh (sekitar 5 MB, sekali saja).
- **Laporan sekarang** menyebutkan baterai, sisa waktu, tinggi, jarak, dan sinyal. **Kopilot: ON/OFF** untuk mendiamkannya.
- Kopilot hanya bicara; ia tidak bisa mengirim perintah terbang.
- Mikrofon perintah suara dijeda selama HP bicara, supaya suara HP tidak terbaca sebagai perintah. Selama itu pakai tombol.
- **Angin:** mode FPV memakai tanda dari drone. Mode SDK menebak dari drone yang miring 8 derajat atau hanyut saat stik dilepas.
- **Sinyal:** kekuatan Wi-Fi drone di HP (lemah -76 dBm, sangat lemah -84 dBm).
- Aturannya ada di `kopilot/Kopilot.java` dan tesnya di `KopilotTest`; uji di emulator: `SiaranVideoInstrumentation -e kopilot 1`.

## Tello 2.2

**Siaran.** Sama seperti Neo, dan tetap jalan di layar Misi. Gambar Tello dikirim utuh 4:3. Yang terkirim: gambar, baterai, tinggi, stik, status, dan nama kegiatan (RTH, misi, ikuti orang).

**Kontrol lebih halus.** Dulu tombol langsung melompat dari 0 ke kecepatan penuh. Sekarang naik bertahap (0,45 detik) dan turun lembut (0,2 detik); putar 70% dan naik/turun 80% dari angka kecepatan. Hover, Land, dan motor stop tetap langsung nol. Ganti di Menu > **Respons stik**: Halus, Sedang, atau Langsung (seperti versi lama).

**RTH di kedua mode:**

| Mode | Posisi dari | Akhir RTH | Batas |
|---|---|---|---|
| Tello asli, SDK | Kecepatan yang dilaporkan drone, dijumlahkan sejak take off (perkiraan) | Hover di sekitar H, pilot yang Land | 40 m |
| Tello asli, protokol FPV | Kamera bawah drone (VPS) | Mendarat di H; hover bila posisi kurang pasti | 60 m |

- H tersimpan otomatis saat take off. Di mode SDK, terbangkan maju sekitar 2 detik dulu supaya aplikasi mengenali arah gerak drone.
- Kalau VPS mulai ulang di tempat lain karena cahaya kurang, posisinya disambung lagi dan H tidak pindah.
- RTH berhenti dan drone hover bila data posisi hilang 2,5 detik, posisi diam padahal drone didorong, atau drone menjauh. Pilot bisa membatalkannya kapan saja dengan **Batal RTH**, Hover, tombol gerak, atau Land; H tetap tersimpan. Pendaratan yang sudah mulai tidak bisa dibatalkan.
- Tidak ada penghindar rintangan. Uji pertama: ruang terbuka, lantai bertekstur dan terang, tinggi 1 m, jarak 3 sampai 5 m, jari siap di Hover.
- **Belum diuji di Tello asli.** Yang sudah diuji: penerbangan simulasi (`PositionTest`), Tello tiruan lewat jaringan (`TelloFlightTest`), dan aplikasi di emulator dengan video H.264 tiruan (`SiaranVideoInstrumentation`, argumen `-e fpv 1` untuk mode FPV). Setelah tes, buka Menu > Info FPV > Salin untuk mengirim angka posisinya.

## Perbaikan video 2.1.1

- **Gambar RC-N3 rusak/abu-abu:** RC-N3 sering tidak mengirim ukuran video, jadi aplikasi memakai cache. Cache tegak (1080x1920) dulu dipakai untuk aliran mendatar. Sekarang gambar diperiksa otomatis, lalu ukurannya diganti atau diputar sampai layar terisi. Cache yang paling baru terbukti dari keyframe asli didahulukan.
- **Gambar membeku setelah beberapa frame hilang (Wi-Fi dan RC-N3):** decoder dimulai ulang sekitar 0,5 detik kemudian. Sebelumnya menunggu 5 detik lalu berhenti sampai ada keyframe.
- **RC-N3 harus dicabut-colok:** aplikasi dulu membaca nomor seri sebelum izin USB diberikan, sehingga permintaan izinnya batal.
- Tes: `neo/tests/O4PictureTests.java`, dan `O4RecoveryInstrumentation` di emulator/HP (`adb shell am instrument -w -e interval 66 -e drop 330 id.zekken.moontopia.test/id.zekken.moontopia.O4RecoveryInstrumentation`).

## Build dan tes

```powershell
cd aplikasi; .\build.ps1 -Test
cd web; npm test
```
