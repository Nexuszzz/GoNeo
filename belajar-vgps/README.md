# Kok bisa pulang sendiri tanpa GPS?

Penjelasan cara RTH di SKOM SIARAN: drone kecil tanpa GPS (DJI Tello) bisa pulang ke titik lepas landas. Ada contoh yang bisa langsung dijalankan di laptop tanpa drone.

**Jawaban singkatnya:** drone tidak perlu tahu dia ada di mana di bumi. Dia cukup tahu *seberapa jauh dan ke arah mana dia sudah bergeser sejak lepas landas*. Kalau sudah bergeser 5 meter ke utara dan 2 meter ke timur, berarti pulangnya 5 meter ke selatan dan 2 meter ke barat.

Mirip orang jalan dengan mata tertutup sambil menghitung langkah. Bisa pulang, tapi makin jauh jalannya, makin besar melesetnya.

![Drone diterbangkan memutar oleh pilot (biru), lalu pulang lurus sendiri ke H (hijau)](jalur.svg)

## Coba sendiri

Cukup Python 3, tanpa memasang apa pun.

```
git clone --depth 1 --filter=blob:none --sparse -b siaran-online https://github.com/Nexuszzz/GoNeo.git
cd GoNeo
git sparse-checkout set belajar-vgps
cd belajar-vgps
python rth_tanpa_gps.py
```

| Perintah | Yang terlihat |
|---|---|
| `python rth_tanpa_gps.py` | Pilot terbang memutar, lalu drone pulang. Gambarnya disimpan di `jalur.svg` |
| `python rth_tanpa_gps.py --putar 90` | Drone melapor dengan arah yang terputar 90 derajat, dan tetap bisa pulang |
| `python rth_tanpa_gps.py --percaya-saja` | Tanpa belajar arah: drone pergi ke arah yang salah, lalu berhenti sendiri |
| `python rth_tanpa_gps.py --bias 0.2` | Kecepatan yang dilaporkan sedikit salah: pulangnya meleset beberapa meter |
| `python rth_tanpa_gps.py --uji` | Ratusan penerbangan, diperiksa satu-satu |
| `python vgps_ke_peta.py` | Menempelkan posisi drone ke peta dengan GPS dan kompas HP |

## Empat langkahnya

### 1. Tahu kecepatan sendiri

Tello punya kamera kecil di perut yang melihat lantai. Kalau pola lantai bergeser ke belakang, berarti drone maju. Dari situ drone menghitung kecepatannya sendiri, dan ikut mengirimkannya ke HP sepuluh kali per detik bersama arah hidungnya.

Karena itu lantainya harus bertekstur dan terang. Di atas lantai polos, air, atau gelap, drone tidak bisa melihat pergeserannya.

### 2. Jumlahkan jadi posisi

```
posisi = posisi + kecepatan x waktu
```

Mulai dari (0, 0) saat lepas landas. Titik itu diberi nama **H**. Ini namanya *odometri*, atau *dead reckoning*.

### 3. Cari tahu arti angkanya

Ini bagian yang paling sering bikin gagal. Drone bilang "kecepatan x = -3", tapi x itu ke mana? Pabriknya tidak menjelaskan. Kalau salah tebak, drone pulang ke arah sebaliknya:

![Tanpa belajar arah, drone justru menjauh dari H lalu berhenti sendiri](jalur-tanpa-belajar.svg)

Cara kita: **bandingkan dengan stik pilot.** Pilot menekan maju, dan drone melaporkan gerak ke suatu arah. Selisih kedua arah itu adalah putaran sumbunya. Cukup terbang sekitar 2 detik untuk tahu. Itu sebabnya aplikasi kadang meminta "terbangkan maju sekitar 2 detik dulu".

Kalau gerak drone ternyata tidak mirip dengan stik sama sekali (misalnya terseret angin), RTH ditolak. Lebih baik menolak daripada kabur.

### 4. Terbang ke H

Setiap 0,05 detik:

1. Hitung arah dan jarak ke H.
2. Putar hidung drone menghadap H.
3. Dorong stik sebanding dengan jaraknya, lalu kurangi sebanding dengan kecepatannya. Yang pertama menarik drone ke H, yang kedua mengerem supaya tidak kebablasan.
4. Kalau jaraknya kurang dari 30 cm dan sudah hampir diam, berarti sampai.

```
dorongan = 28 x (jarak yang tersisa) - 30 x (kecepatan sekarang)     paling besar 40 dari 100
```

## Posisinya dari mana saja?

| Drone dan mode | Sumber posisi | Akhir RTH | Batas |
|---|---|---|---|
| Tello, mode SDK | Kecepatan yang dijumlahkan | Diam di sekitar H, pilot yang mendaratkan | 40 m |
| Tello, protokol FPV | Posisi dari kamera bawah, dihitung di dalam drone | Mendarat di H | 60 m |
| Neo 1, mode Wi-Fi | Kecepatan yang dijumlahkan, dibantu GPS bila GPS terbukti cocok | Diam di sekitar H | 40 m |

Mode SDK tidak mendarat sendiri karena posisinya cuma perkiraan: salahnya bisa sampai sekitar 8% dari jarak yang sudah ditempuh.

## Trik yang membuatnya bisa diandalkan

- **Angka dibulatkan drone ke 0,1 m/s.** Terbang pelan 0,14 m/s dilaporkan sebagai 0,1, dan lama-lama melesetnya jauh. Bagian yang hilang ditebak dari stik, paling banyak satu langkah.
- **Kamera bawah kadang "lupa" dan mulai dari nol lagi**, biasanya karena gelap. Posisinya mendadak melompat puluhan meter. Drone tidak mungkin bergerak secepat itu, jadi angka barunya disambung ke posisi terakhir dan H tetap di tempatnya.
- **GPS harus membuktikan diri.** Di Neo, GPS baru dipakai setelah pergeserannya cocok dengan gerak drone. Kalau tidak cocok, dibuang.
- **Stik naik pelan, tapi boleh turun cepat**, supaya berangkatnya tidak menyentak dan remnya tetap tajam.

## Kapan dia berhenti sendiri

RTH dibatalkan dan drone diam di tempat kalau:

- data posisi hilang lebih dari 2,5 detik,
- posisinya melompat tidak masuk akal,
- drone menjauh lebih dari 2 meter dari jarak terdekatnya ke H,
- sudah didorong 3 detik tapi posisinya tidak berubah,
- pilot menyentuh stik atau menekan Batal RTH.

**Tidak ada penghindar halangan.** RTH terbang lurus ke H. Kalau ada pohon atau tembok di jalurnya, dia akan menabrak.

## VGPS itu yang mana?

RTH-nya sendiri tidak butuh koordinat bumi. **VGPS** (GPS virtual) adalah langkah tambahan supaya posisi drone bisa digambar di peta. Caranya:

1. Pilot berdiri di H. GPS HP memberi koordinat H.
2. Drone terbang 4 sampai 20 meter dari situ, lalu kamera belakang HP diarahkan ke drone.
3. Kompas HP bilang "drone ada di arah 132 derajat". Posisi drone sendiri bilang "aku ada di arah 21 derajat". Selisihnya, 111 derajat, adalah putaran antara "utara" versi drone dan utara bumi.
4. Sekarang semua posisi drone bisa diputar dan ditempelkan ke peta.

Ketelitiannya tidak lebih baik dari GPS dan kompas HP, jadi ini alat bantu, bukan alat navigasi.

## Ini SLAM, bukan?

Bukan. SLAM membuat peta sekitarnya, lalu mengenali tempat yang pernah dilihat untuk membetulkan posisinya. Cara ini tidak membuat peta dan tidak mengenali tempat, jadi salahnya terus menumpuk. Kelebihannya: ringan, tidak perlu kamera depan, dan cukup untuk pulang dari beberapa puluh meter.

**Drone tanpa kamera bawah dan tanpa GPS** tidak bisa memakai cara ini begitu saja, karena tidak ada yang mengukur kecepatannya. Menebak kecepatan dari kemiringan badan memang bisa, tapi angin tidak kelihatan, jadi melesetnya jauh lebih cepat.

## Seberapa terbukti?

Yang sudah diuji, semuanya **simulasi**:

- Tello SDK: 64 penerbangan dengan berbagai arti sumbu, paling meleset 7,8% dari jarak tempuh.
- Tello FPV: pulang dari 10 sampai 29 meter, berhenti 0,23 sampai 0,32 meter dari H.
- Neo dengan laporan kecepatan yang sengaja dibuat salah: meleset 8,3 meter tanpa GPS, 1,3 meter dengan GPS.
- Contoh Python di folder ini: 192 penerbangan, paling meleset 0,3 meter. Dunia tiruannya lebih rapi dari aslinya, jadi angka ini jangan dijadikan janji.

**Belum diukur di Tello asli maupun Neo asli.** Letak data kecepatan dan GPS di paket Neo diambil dari dokumentasi publik dan belum dicocokkan dengan drone asli.

Kalau mau mencoba di drone: tempat lapang, lantai bertekstur dan terang, tinggi 1 meter, mulai dari jarak 3 sampai 5 meter, jari siap di tombol Hover.

## Kode aslinya

Semua ada di [`../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/`](../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/):

| Berkas | Tugasnya |
|---|---|
| [`FrameFit.java`](../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/FrameFit.java) | Belajar arti sumbu dari stik (langkah 3) |
| [`StickLag.java`](../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/StickLag.java) | Meniru drone yang telat 0,4 detik menuruti stik |
| [`SdkPosition.java`](../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/SdkPosition.java) | Posisi dari kecepatan (langkah 1 dan 2) |
| [`MvoPosition.java`](../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/MvoPosition.java) | Posisi dari kamera bawah, tahan kalau kameranya mulai ulang |
| [`VgpsPilot.java`](../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/VgpsPilot.java) | Pilot otomatisnya (langkah 4) dan semua pengamannya |
| [`VgpsSession.java`](../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/VgpsSession.java) | Menyimpan H dan memutuskan RTH boleh mulai atau tidak |
| [`Vgps.java`](../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/Vgps.java) | Menempelkan posisi ke peta |
| [`GpsNeo.java`](../aplikasi/neo/src/main/java/id/zekken/moontopia/suara/GpsNeo.java) | GPS yang harus membuktikan diri, untuk Neo |

Tesnya di [`PositionTest.java`](../aplikasi/tello/src/test/java/id/naufal/tellotouch/core/PositionTest.java) dan [`RthIkutiNeoTest.java`](../aplikasi/neo/src/test/java/id/zekken/moontopia/suara/RthIkutiNeoTest.java).

**Mau dikerjakan bareng AI?** Kasih dia [`SPEK-UNTUK-AI.md`](SPEK-UNTUK-AI.md): rumus, angka, format data, dan kesalahan yang harus dihindari.

## Latihan

1. Jalankan dengan `--laju 8` (drone kencang), lalu ubah `KD` dari 30 jadi 0 dan ulangi. Perhatikan gambarnya di dekat H: tanpa rem, drone kebablasan sekitar setengah meter.
2. Ubah `LANGKAH` jadi 0.5. Seberapa besar melesetnya sekarang?
3. Panjangkan `PILOT_MANUSIA` sampai tiga kali lipat, lalu jalankan dengan `--bias 0.1`. Kenapa hasilnya lebih buruk?
4. Tambahkan GPS tiruan yang salahnya sampai 2 meter tapi tidak menumpuk. Bagaimana cara menggabungkannya dengan odometri? Contekannya di `GpsNeo.java`.

## Sumber

- [Tello SDK 2.0 User Guide](https://dl-cdn.ryzerobotics.com/downloads/Tello/Tello%20SDK%202.0%20User%20Guide.pdf): isi paket status Tello. Satuan kecepatannya (0,1 m/s) ditulis di [panduan SDK 3.0](https://dl.djicdn.com/downloads/RoboMaster+TT/Tello_SDK_3.0_User_Guide_en.pdf).
- [TelloPy](https://github.com/hanyazou/TelloPy) (Apache-2.0): susunan log protokol tingkat rendah Tello, sumber posisi kamera bawah.
- [dji-firmware-tools](https://github.com/o-gs/dji-firmware-tools): susunan paket status DJI, dipakai untuk Neo.
