# Spesifikasi RTH tanpa GPS, untuk AI atau programmer

> **English summary.** Return-to-home for small drones without GPS. Integrate the drone's self-reported ground velocity from take-off (H = origin), learn the unknown rotation/mirroring of the velocity axes by correlating them with the pilot's stick commands, then fly a velocity-damped P controller back to H with strict sanity checks. Works entirely in a local frame; no earth coordinates are needed. Runnable reference: `rth_tanpa_gps.py`. Production code: `../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/`. Verified in simulation only, not yet on real aircraft.

Berkas ini berisi semua yang dibutuhkan untuk menulis ulang metodenya di bahasa atau drone lain. Penjelasan santainya ada di [README](README.md).

## 1. Kesepakatan

- Rangka lokal: `n` (utara) dan `e` (timur) dalam meter. "Utara" adalah sumbu pertama laporan drone, **bukan** utara bumi.
- Sudut dalam derajat, **searah jarum jam** dari utara. `bungkus(x)` membawa sudut ke -180..180.
- Memutar vektor sebesar `a`: `n' = n cos a - e sin a`, `e' = n sin a + e cos a`.
- Stik: `kanan, maju, naik, putar`, masing-masing -100..100 (disebut RC).
- Pengendali jalan 20 Hz. Data drone datang sekitar 10 Hz dan bisa terlambat.

## 2. Data yang masuk

| Sumber | Isi | Letak |
|---|---|---|
| Tello SDK, UDP 8890, teks | `vgx`, `vgy` (bulat, langkah 0,1 m/s), `yaw` (derajat bulat), `h` (cm) | `...;yaw:12;vgx:-3;vgy:0;vgz:0;...;h:80;...` |
| Tello protokol FPV, pesan `0x1051` | Posisi kamera bawah (MVO), rekaman id 29 | kecepatan int16 / 100 m/s di byte 2, 4, 6; posisi float32 meter di byte 8, 12, 16; sah bila `byte76 & 0x30 == 0x30` |
| sama | Sikap (IMU), rekaman id 2048 | kuaternion float32 di byte 48, 52, 56, 60 |
| Neo 1 Wi-Fi, DUML set `03` id `43` | Kecepatan int16, langkah 0,1 m/s | byte 18 dan 20; arah int16 / 10 di byte 28; tinggi int16 / 10 di byte 16 |
| sama | GPS | bujur float64 radian di byte 0, lintang di byte 8, jumlah satelit di byte 36, mutu `(uint32 di byte 32 >> 18) & 15`, dipakai drone bila bit `0x8000` menyala |

Susunan rekaman pesan `0x1051` (little endian): `0x55`, panjang u16, checksum u8, id u16, tick u32, isi, CRC16. Isi di-XOR dengan byte pertama tick. Pesan log baru mengalir setelah kepala log (`0x1050`) dibalas.

**Belum terbukti:** letak kecepatan dan GPS Neo diambil dari dokumentasi umum paket DJI dan belum dicocokkan dengan Neo asli. Kalau dipakai di drone lain, anggap semua letak byte sebagai dugaan sampai diukur.

## 3. Model stik

Drone telat menuruti stik. Simpan stik yang sudah dihaluskan, dalam rangka badan, lalu putar dengan arah hidung:

```
u_badan += (stik / 100 - u_badan) * (1 - exp(-dt / 0.4))
u        = putar(u_badan.maju, u_badan.kanan, yaw)
```

## 4. Belajar arti sumbu

Untuk tiap dugaan, jumlahkan selama `|u| > 0.08` dan `|v| >= 2 langkah`:

```
titik  += (u.n v.n + u.e v.e) dt        uu += |u|^2 dt
silang += (u.n v.e - u.e v.n) dt        vv += |v|^2 dt
detik  += dt

sudut      = atan2(silang, titik)                   putaran sumbu laporan terhadap arah hidung
cocok      = hypot(titik, silang) / sqrt(uu vv)     0..1
laju_penuh = hypot(titik, silang) / uu              kecepatan pada stik penuh
```

Kode asli menjalankan **empat dugaan** sekaligus: {sumbu tetap, sumbu ikut badan} x {biasa, tercermin}. Nilai `cocok` tertinggi menang; dugaan "tetap dan biasa" diberi tambahan 0,05 supaya tidak berpindah-pindah saat seri. Contoh Python hanya memakai dua (biasa, tercermin).

Hasilnya sah bila `detik >= 1` dan `cocok >= 0.6`. Selama belum sah, pakai nilai awal: Tello SDK 180 derajat, Neo 0 derajat.

Hasil belajar **tidak dihapus** saat lepas landas lagi, karena drone tidak dinyalakan ulang. Selama autopilot terbang, hasilnya **dibekukan**.

## 5. Posisi

```
v_halus = v_laporan                                             bila belum belajar
v_halus = batasi(putar(u * laju_penuh, sudut), v_laporan +- 1 langkah)   bila sudah
pos    += v_halus * 0.1 * min(dt, 0.5)
arah    = bungkus(yaw + sudut)                                  arah hidung dalam rangka posisi
galat   = 0.3 + 0.08 * jarak_tempuh + kerugian_saat_data_putus
```

Yang diputar adalah **arah hidung, bukan posisinya**. Posisi tetap di rangka laporan, jadi hasil belajar yang berubah tidak memindahkan H.

**Khusus MVO (Tello FPV):** bila posisi melompat lebih dari `kecepatan * dt * 2 + 0.8 m`, kamera bawahnya mulai ulang. Geser semua angka baru supaya menyambung dengan posisi terakhir ditambah kecepatan terakhir, lalu naikkan `galat`. H tidak berubah. Putaran sumbu hanya dipakai bila lebih dari 15 derajat.

**Khusus GPS (Neo):** jangan dipakai sebelum terbukti.

1. Catat titik awal setelah GPS bagus selama 2 detik (minimal 8 satelit, mutu minimal 3).
2. Setelah odometri bergeser 6 m, bandingkan pergeseran GPS dan odometri. Cocok bila selisihnya di bawah `max(3 m, 30%)`, sepuluh kali berturut-turut. Dua puluh kali meleset berturut-turut: GPS dibuang untuk penerbangan ini.
3. Setelah terbukti, tarik posisi ke arah GPS pelan-pelan, paling cepat 0,3 m/s. Lompatan akan memicu pengaman.

## 6. H dan syarat mulai

H diambil dari posisi sah pertama dalam 20 detik setelah lepas landas. RTH ditolak bila:

- H belum ada, atau posisi lebih tua dari 0,8 detik,
- jarak ke H lebih dari 40 m (posisi perkiraan) atau 60 m (posisi terukur),
- arah sumbu belum dipelajari, atau `cocok < 0.6`.

## 7. Pengendali

Tahap: `NAIK` (opsional, ke tinggi minimum) -> `PUTAR` -> `PERGI` -> selesai.

```
d       = H - pos                       jarak = |d|
tuju    = atan2(d.e, d.n)               bila jarak > 1.5 m; kalau tidak, bekukan arah sekarang
salah   = bungkus(tuju - arah)
putar   = batasi(1.2 * salah, 50)       nol bila |salah| < 2 derajat

PUTAR -> PERGI saat |salah| < 12 derajat

(depan, samping) = putar(d, -arah)      (vd, vs) = putar(v, -arah)
maju   = 28 * depan   - 30 * vd
kanan  = 28 * samping - 30 * vs         panjang vektor dibatasi ke stik_maks (20..40; Neo 20)
maju, kanan *= max(0, 1 - |salah| / 35)
naik turunnya stik: paling cepat 80 RC/s saat menambah, 300 RC/s saat mengurangi atau mengerem

sampai: jarak < 0.30 m dan |v| < 0.25 m/s
```

Akhirnya **mendarat hanya bila** posisinya terukur dan `galat <= 1.5 m`. Selain itu diam di tempat dan serahkan ke pilot.

## 8. Pengaman wajib

| Kejadian | Batas | Tindakan |
|---|---|---|
| Posisi basi | 0,8 s | Stik nol sambil menunggu |
| Posisi hilang | 2,5 s | Batal, diam |
| Posisi melompat | `> kecepatan * dt * 2 + 1 m` | Batal, diam |
| Menjauh dari jarak terdekat | 2 m | Batal, diam |
| Didorong tapi posisi diam (stik >= 10) | 3 s, kurang dari 0,15 m | Batal, diam |
| Tidak ada kemajuan 0,2 m | 15 s | Batal, diam |
| Tidak mau menghadap tujuan | 15 s | Batal, diam |
| Di luar pagar | 60 m | Batal, diam |
| Pilot menyentuh stik, Hover, atau Land | seketika | Batal, pilot memegang kendali |

"Diam" berarti stik nol: drone menahan posisinya sendiri. Jangan pernah mendarat otomatis karena data hilang.

## 9. Kesalahan yang sering terjadi

1. **Menganggap `vgx` = maju.** Menurut pengukuran orang lain di Tello EDU, sumbunya tetap sejak dinyalakan dan tandanya terbalik. Selalu ukur dengan stik.
2. **Memutar posisi setelah belajar.** H ikut pindah. Putar arah hidungnya saja.
3. **Memakai stik mentah tanpa jeda 0,4 detik.** Sudut hasil belajar jadi miring setiap kali drone berbelok.
4. **Mengabaikan pembulatan 0,1 m/s.** Terbang pelan membuat posisi melenceng terus ke satu arah.
5. **Lupa pengaman "posisi diam".** Kalau datanya beku, pengendali mendorong terus dan drone kabur.
6. **Mencampur sudut searah dan berlawanan jarum jam.** Uji dengan arah awal acak, bukan nol.
7. **Menguji dengan posisi hasil hitungan.** Nilailah dengan posisi asli simulasinya, karena yang salah justru hitungannya.
8. **Menyebut ini SLAM atau mengklaim bisa menghindari halangan.** Dua-duanya tidak benar.

## 10. Tes minimum

- Putaran sumbu 0, 90, 180, -135 derajat, biasa dan tercermin, arah awal acak, laju penuh 1,5 sampai 4 m/s: sisa jarak `< max(1.2 m, 10% jarak tempuh)`.
- Tanpa pembelajaran sumbu dan sumbu terputar 180 derajat: harus batal sebelum menjauh lebih dari beberapa meter.
- Data beku saat RTH: berhenti dalam 4,5 detik.
- Data hilang: diam, tidak mendarat.
- Belum pernah maju: RTH ditolak.
- GPS nol, acak, sumbu tertukar, dan satelit sedikit: hasilnya sama seperti tanpa GPS.

`python rth_tanpa_gps.py --uji` menjalankan sebagian dari daftar ini. Tes lengkapnya di `PositionTest.java`, `VgpsPilotTest.java`, dan `RthIkutiNeoTest.java`.

## 11. VGPS (opsional, untuk peta)

```
putaran = bungkus(azimut_HP_ke_drone_dari_utara_asli - atan2(drone.e - H.e, drone.n - H.n))
(utara, timur) = putar(pos - H, putaran)
lintang = lintang_H + derajat(utara / 6378137)
bujur   = bujur_H   + derajat(timur / (6378137 cos(lintang_H)))
```

Syarat: pilot berdiri di H, drone 4 sampai 20 m dari H, akurasi GPS HP 15 m atau lebih baik, azimut kompas sudah ditambah deklinasi magnetik. Contohnya di `vgps_ke_peta.py`. VGPS hanya berlaku untuk satu penerbangan.

## 12. Batas metode

Salahnya menumpuk seiring jarak tempuh. Kode memakai perkiraan 2% untuk MVO dan 8% untuk kecepatan SDK. Butuh lantai bertekstur dan terang. Tidak ada peta, tidak ada pengenalan tempat, dan **tidak ada penghindar halangan**. Semua angka ketelitian berasal dari simulasi; angka di drone asli belum diukur.
