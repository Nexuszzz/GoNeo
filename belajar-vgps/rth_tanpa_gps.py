#!/usr/bin/env python3
"""
RTH tanpa GPS, versi belajar. Cuma butuh Python 3, tanpa pustaka lain dan tanpa drone.

    python rth_tanpa_gps.py                      terbang keliling, lalu pulang; gambarnya di jalur.svg
    python rth_tanpa_gps.py --putar 90           drone melaporkan kecepatan dengan sumbu yang terputar 90 derajat
    python rth_tanpa_gps.py --cermin             sumbu keduanya terbalik
    python rth_tanpa_gps.py --percaya-saja       TANPA belajar arah: lihat apa yang salah
    python rth_tanpa_gps.py --bias 0.15          kecepatan yang dilaporkan meleset 0,15 m/s
    python rth_tanpa_gps.py --uji                terbang ratusan kali dan periksa hasilnya

Ini versi ringkas dari kode asli di ../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/ :
FrameFit.java, StickLag.java, SdkPosition.java, VgpsPilot.java. Rumus dan angkanya sama.
Kesepakatan: utara (n) dan timur (e) dalam meter, sudut dalam derajat searah jarum jam dari utara, stik -100..100.
"""
import argparse
import math
import random

DT = 0.05            # otak berjalan 20 kali per detik
TAU = 0.4            # drone butuh sekitar 0,4 detik untuk mencapai kecepatan yang diminta
LANGKAH = 0.1        # drone melaporkan kecepatan dalam langkah 0,1 m/s


def bungkus(derajat):
    """Sudut ke -180..180."""
    return (derajat + 180) % 360 - 180


def putar(n, e, derajat):
    """Memutar vektor (utara, timur) searah jarum jam."""
    a = math.radians(derajat)
    return n * math.cos(a) - e * math.sin(a), n * math.sin(a) + e * math.cos(a)


def batas(nilai, maks):
    return max(-maks, min(maks, nilai))


# ------------------------------------------------------------------ drone tiruan
class Drone:
    """Dunia nyata. Otak TIDAK boleh membaca n dan e; ia hanya mendapat isi laporan()."""

    def __init__(self, acak, putar_sumbu=180, cermin=False, laju_penuh=2.5, bias=0.0):
        self.n = self.e = self.vn = self.ve = self.vputar = 0.0
        self.arah = acak.uniform(-180, 180)
        self.putar_sumbu, self.cermin, self.laju_penuh, self.bias = putar_sumbu, cermin, laju_penuh, bias

    def gerak(self, kanan, maju, belok):
        for _ in range(5):
            dt = DT / 5
            mau_n, mau_e = putar(maju / 100 * self.laju_penuh, kanan / 100 * self.laju_penuh, self.arah)
            self.vn += (mau_n - self.vn) * dt / TAU
            self.ve += (mau_e - self.ve) * dt / TAU
            self.vputar += (belok - self.vputar) * dt / 0.15
            self.n += self.vn * dt
            self.e += self.ve * dt
            self.arah = bungkus(self.arah + self.vputar * dt)

    def laporan(self):
        """Seperti paket status Tello: dua kecepatan bulat (langkah 0,1 m/s) dan arah. Sumbunya tidak dijelaskan pabrik."""
        x, y = putar(self.vn + self.bias, self.ve, self.putar_sumbu)
        if self.cermin:
            y = -y
        return round(x / LANGKAH), round(y / LANGKAH), round(self.arah)


# ------------------------------------------------------------------ 1. belajar arti sumbu dari stik pilot
class BelajarArah:
    """
    Bandingkan arah yang DISURUH stik (u) dengan arah yang DILAPORKAN drone (v).
    Kalau "maju" selalu muncul sebagai "ke samping", berarti sumbunya terputar 90 derajat.
    """

    def __init__(self):
        self.titik = self.silang = self.uu = self.vv = self.detik = 0.0

    def tambah(self, un, ue, vn, ve, dt):
        self.titik += (un * vn + ue * ve) * dt
        self.silang += (un * ve - ue * vn) * dt
        self.uu += (un * un + ue * ue) * dt
        self.vv += (vn * vn + ve * ve) * dt
        self.detik += dt

    def sudut(self):
        return math.degrees(math.atan2(self.silang, self.titik))

    def cocok(self):
        """1 = gerak drone persis mengikuti stik, 0 = tidak ada hubungannya."""
        return math.hypot(self.titik, self.silang) / math.sqrt(self.uu * self.vv) if self.uu * self.vv > 0 else 0

    def laju_penuh(self):
        return math.hypot(self.titik, self.silang) / self.uu if self.uu > 0 else 0

    def yakin(self):
        return self.detik >= 1 and self.cocok() >= 0.6


# ------------------------------------------------------------------ 2. posisi = jumlah dari kecepatan
class Posisi:
    """
    posisi += kecepatan * waktu, dimulai dari (0, 0) saat lepas landas. Titik itulah H.

    Posisinya dibiarkan di rangka laporan drone, apa pun artinya. Yang dibetulkan justru arah hidung drone:
    arah_rangka = arah + sudut hasil belajar. Jadi semua angka memakai "utara" yang sama, walau bukan utara bumi.
    """

    def __init__(self, belajar=True):
        self.belajar = belajar
        self.fit = [BelajarArah(), BelajarArah()]          # dua dugaan: sumbu biasa, sumbu tercermin
        self.pos = [[0.0, 0.0], [0.0, 0.0]]
        self.vel = [[0.0, 0.0], [0.0, 0.0]]
        self.maju = self.kanan = 0.0                       # stik setelah ikut "telat" seperti drone
        self.arah = 0.0
        self.tempuh = 0.0

    def stik(self, kanan, maju, dt):
        k = 1 - math.exp(-dt / TAU)
        self.maju += (maju / 100 - self.maju) * k
        self.kanan += (kanan / 100 - self.kanan) * k

    def terima(self, vx, vy, arah, dt):
        self.arah = arah
        un, ue = putar(self.maju, self.kanan, arah)        # arah yang disuruh stik
        bergerak = math.hypot(un, ue) > 0.08 and math.hypot(vx, vy) >= 2
        for i, (fit, pos, vel) in enumerate(zip(self.fit, self.pos, self.vel)):
            x, y = vx, -vy if i else vy
            if bergerak:
                fit.tambah(un, ue, x, y, dt)
            if self.belajar and fit.yakin():
                # Laporan bulat ke 0,1 m/s. Stik dipakai mengisi angka di belakang koma, paling banyak satu langkah.
                g = fit.laju_penuh()
                px, py = putar(un * g, ue * g, fit.sudut())
                x, y = max(x - 1, min(x + 1, px)), max(y - 1, min(y + 1, py))
            vel[0], vel[1] = x * LANGKAH, y * LANGKAH
            pos[0] += vel[0] * dt
            pos[1] += vel[1] * dt
        self.tempuh += math.hypot(*self.vel[self.pilih()]) * dt

    def pilih(self):
        """Dugaan yang paling cocok dengan stik menang; sumbu biasa menang kalau hampir seri."""
        a, b = self.fit
        return 1 if self.belajar and b.detik >= 1 and b.cocok() > a.cocok() + 0.05 else 0

    def baca(self):
        i = self.pilih()
        tambahan = self.fit[i].sudut() if self.belajar and self.fit[i].detik >= 1 else 0
        return (*self.pos[i], *self.vel[i], bungkus(self.arah + tambahan))

    def galat(self):
        return 0.3 + 0.08 * self.tempuh

    def masalah(self):
        if not self.belajar:
            return None
        fit = self.fit[self.pilih()]
        if fit.detik < 1:
            return "arah gerak drone belum terbaca; terbangkan maju sekitar 2 detik dulu"
        if fit.cocok() < 0.6:
            return "gerak drone tidak cocok dengan stik; RTH tidak aman"
        return None


# ------------------------------------------------------------------ 3. pilot RTH
class PilotRth:
    """PUTAR menghadap H, lalu PERGI ke sana sambil mengerem. Berhenti sendiri kalau ada yang tidak masuk akal."""

    KP, KD, KPUTAR, STIK_MAKS = 28, 30, 1.2, 40

    def __init__(self, posisi, h=(0.0, 0.0)):
        self.posisi, self.h = posisi, h
        self.tahap, self.hasil = "PUTAR", None
        self.t = self.t_tahap = 0.0
        self.terdekat = math.inf
        self.maju = self.kanan = 0.0
        self.dorong = None                                 # (waktu, n, e) saat terakhir posisinya berubah
        self.arah_beku = None

    def _selesai(self, hasil):
        self.hasil = hasil
        return 0, 0, 0

    def _naik(self, sekarang, mau, laju):
        """Stik naik pelan supaya tidak menyentak, tapi boleh turun dan mengerem cepat."""
        cepat = (abs(mau) < abs(sekarang) and mau * sekarang >= 0) or (mau * laju < 0 and abs(laju) > 0.1)
        return sekarang + batas(mau - sekarang, (300 if cepat else 80) * DT)

    def perintah(self):
        """-> (kanan, maju, belok)"""
        self.t += DT
        n, e, vn, ve, arah = self.posisi.baca()
        dn, de = self.h[0] - n, self.h[1] - e
        jarak, laju = math.hypot(dn, de), math.hypot(vn, ve)

        if jarak > 1.5:                                    # dekat H hidungnya dikunci, tinggal bergeser
            self.arah_beku, tuju = None, math.degrees(math.atan2(de, dn))
        else:
            self.arah_beku = tuju = arah if self.arah_beku is None else self.arah_beku
        salah_arah = bungkus(tuju - arah)
        belok = 0 if abs(salah_arah) < 2 else batas(self.KPUTAR * salah_arah, 50)

        if self.tahap == "PUTAR":
            if abs(salah_arah) < 12:
                self.tahap, self.t_tahap = "PERGI", self.t
            elif self.t - self.t_tahap > 15:
                return self._selesai("BATAL: drone tidak mau berputar")
            return 0, 0, belok

        self.terdekat = min(self.terdekat, jarak)
        if jarak > self.terdekat + 2:
            return self._selesai("BATAL: drone malah menjauh, arah posisinya tidak cocok atau angin terlalu kuat")
        if self.t - self.t_tahap > 20 + 40 / 0.15:
            return self._selesai("BATAL: terlalu lama")
        if jarak < 0.3 and laju < 0.25:
            return self._selesai("SAMPAI")

        # Selisih posisi dan kecepatan diputar ke badan drone: depan-belakang dan kanan-kiri.
        depan, samping = putar(dn, de, -arah)
        v_depan, v_samping = putar(vn, ve, -arah)
        maju = self.KP * depan - self.KD * v_depan         # P menarik ke H, D mengerem
        kanan = self.KP * samping - self.KD * v_samping
        besar = math.hypot(maju, kanan)
        if besar > self.STIK_MAKS:
            maju, kanan = maju * self.STIK_MAKS / besar, kanan * self.STIK_MAKS / besar
        hadap = max(0, 1 - abs(salah_arah) / 35)           # belum menghadap tujuan = jangan ngebut
        self.maju = self._naik(self.maju, maju * hadap, v_depan)
        self.kanan = self._naik(self.kanan, kanan * hadap, v_samping)

        if math.hypot(self.maju, self.kanan) < 10:
            self.dorong = None
        elif self.dorong is None or math.hypot(n - self.dorong[1], e - self.dorong[2]) > 0.15:
            self.dorong = (self.t, n, e)
        elif self.t - self.dorong[0] > 3:
            return self._selesai("BATAL: sudah didorong 3 detik tapi posisinya diam")
        return self.kanan, self.maju, belok


# ------------------------------------------------------------------ satu penerbangan
PILOT_MANUSIA = [(0, 40, 0, 3.0), (0, 0, 45, 1.6), (0, 40, 0, 2.5), (35, 0, 0, 1.5), (0, 40, 0, 1.5), (0, 0, 0, 1.0)]


def terbang(benih=1, putar_sumbu=180, cermin=False, belajar=True, laju_penuh=2.5, bias=0.0, rute=PILOT_MANUSIA):
    drone = Drone(random.Random(benih), putar_sumbu, cermin, laju_penuh, bias)
    posisi, asli, dugaan = Posisi(belajar), [], []

    def tik(kanan, maju, belok, ke):
        posisi.stik(kanan, maju, DT)
        drone.gerak(kanan, maju, belok)
        if ke % 2 == 0:                                    # laporan datang 10 kali per detik
            posisi.terima(*drone.laporan(), DT * 2)
        asli.append((drone.n, drone.e))
        dugaan.append(tuple(posisi.pos[posisi.pilih()]))

    ke = 0
    for kanan, maju, belok, lama in rute:
        for _ in range(int(lama / DT)):
            ke += 1
            tik(kanan, maju, belok, ke)
    mulai, jauh = len(asli), math.hypot(drone.n, drone.e)
    hasil, tempuh = posisi.masalah(), posisi.tempuh
    if hasil is None:
        pilot = PilotRth(posisi)
        while pilot.hasil is None:
            ke += 1
            tik(*pilot.perintah(), ke)
        for _ in range(30):
            ke += 1
            tik(0, 0, 0, ke)
        hasil = pilot.hasil
    else:
        hasil = "DITOLAK: " + hasil
    fit = posisi.fit[posisi.pilih()]
    return dict(hasil=hasil, jauh=jauh, sisa=math.hypot(drone.n, drone.e), tempuh=tempuh, galat=posisi.galat(), asli=asli, dugaan=dugaan, mulai=mulai,
                sudut=fit.sudut(), cocok=fit.cocok(), cermin=posisi.pilih() == 1, laju=fit.laju_penuh() * LANGKAH, terjauh=max(math.hypot(*p) for p in asli[mulai - 1:]))


# ------------------------------------------------------------------ gambar
def gambar(r, berkas, sumbu_rangka, cermin):
    """Jalur asli dan jalur menurut otak, dari atas, utara ke atas. Posisi otak diputar balik supaya bisa dibandingkan."""
    dugaan = [putar(n, -e if cermin and not r["cermin"] else e, -sumbu_rangka) for n, e in r["dugaan"]]
    semua = r["asli"] + dugaan
    n0, n1 = min(p[0] for p in semua), max(p[0] for p in semua)
    e0, e1 = min(p[1] for p in semua), max(p[1] for p in semua)
    skala = min(560 / max(1, e1 - e0), 330 / max(1, n1 - n0))
    x0, y0 = 40 + (560 - (e1 - e0) * skala) / 2, 70 + (330 - (n1 - n0) * skala) / 2

    def titik(p):
        return x0 + (p[1] - e0) * skala, y0 + (n1 - p[0]) * skala

    def garis(jalur, warna, tebal, putus=""):
        isi = " ".join("%.1f,%.1f" % titik(p) for p in jalur[::3] + jalur[-1:])
        return f'<polyline points="{isi}" fill="none" stroke="{warna}" stroke-width="{tebal}" stroke-linejoin="round" {putus}/>'

    hx, hy = titik((0, 0))
    ax, ay = titik(r["asli"][-1])
    m = r["mulai"]
    teks = 'font-family="Arial,sans-serif" font-size="14"'
    svg = [
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 640 450" width="640" height="450"><rect width="640" height="450" fill="#ffffff"/>',
        f'<text x="24" y="30" {teks} font-weight="bold" fill="#1b2733">RTH tanpa GPS: {r["hasil"].split(":")[0].lower()}, {r["sisa"]:.2f} m dari H</text>',
        garis(r["asli"][:m], "#2f6fde", 4), garis(r["asli"][m - 1:], "#1c9a5b", 4), garis(dugaan, "#e0762c", 2, 'stroke-dasharray="6 5"'),
        f'<circle cx="{hx:.1f}" cy="{hy:.1f}" r="11" fill="#1b2733"/><text x="{hx:.1f}" y="{hy + 5:.1f}" {teks} text-anchor="middle" font-weight="bold" fill="#ffffff">H</text>',
        f'<circle cx="{ax:.1f}" cy="{ay:.1f}" r="5" fill="#1c9a5b" stroke="#ffffff" stroke-width="2"/>',
    ]
    for x, warna, nama in ((24, "#2f6fde", "diterbangkan pilot"), (196, "#1c9a5b", "RTH sendiri"), (324, "#e0762c", "posisi menurut otak drone")):
        svg.append(f'<rect x="{x}" y="424" width="22" height="5" fill="{warna}"/><text x="{x + 30}" y="431" {teks} fill="#1b2733">{nama}</text>')
    with open(berkas, "w", encoding="utf-8") as f:
        f.write("\n".join(svg) + "\n</svg>\n")


# ------------------------------------------------------------------ uji
def uji():
    terburuk, jumlah = 0.0, 0
    for putar_sumbu in (0, 90, 180, -135):
        for cermin in (False, True):
            for laju in (1.5, 2.5, 4.0):
                for benih in range(1, 9):
                    r = terbang(benih, putar_sumbu, cermin, laju_penuh=laju)
                    ket = f"putar={putar_sumbu} cermin={cermin} laju={laju} benih={benih}: {r['hasil']} sisa {r['sisa']:.2f} m dari tempuh {r['tempuh']:.1f} m"
                    assert r["hasil"] == "SAMPAI", ket
                    assert r["sisa"] < max(1.2, 0.1 * r["tempuh"]), ket
                    assert r["cermin"] == cermin and abs(bungkus(r["sudut"] - putar_sumbu)) < 12, ket + f" sudut {r['sudut']:.0f}"
                    terburuk, jumlah = max(terburuk, r["sisa"]), jumlah + 1
    print(f"{jumlah} penerbangan: semuanya pulang, paling meleset {terburuk:.2f} m")

    for benih in range(1, 21):                             # tanpa belajar arah, sumbu terputar: harus berhenti, bukan kabur
        r = terbang(benih, 180, belajar=False)
        assert r["hasil"].startswith("BATAL"), r["hasil"]
        assert r["terjauh"] < r["jauh"] + 4, f"kabur sampai {r['terjauh']:.1f} m"
    print("20 penerbangan tanpa belajar arah: semuanya berhenti sendiri sebelum jauh")

    r = terbang(rute=[(0, 0, 0, 3)])
    assert r["hasil"].startswith("DITOLAK"), r["hasil"]
    print("RTH sebelum drone pernah maju: ditolak")


def main():
    p = argparse.ArgumentParser(description="RTH tanpa GPS, versi belajar")
    p.add_argument("--putar", type=float, default=180, help="sumbu laporan drone terputar sekian derajat (Tello sekitar 180)")
    p.add_argument("--cermin", action="store_true", help="sumbu kedua terbalik")
    p.add_argument("--percaya-saja", action="store_true", help="jangan belajar arah, percaya laporan apa adanya")
    p.add_argument("--laju", type=float, default=2.5, help="kecepatan drone pada stik penuh, m/s (tidak diketahui otaknya)")
    p.add_argument("--bias", type=float, default=0, help="kesalahan tetap pada kecepatan yang dilaporkan, m/s")
    p.add_argument("--benih", type=int, default=1, help="nomor acak")
    p.add_argument("--gambar", default="jalur.svg", help="berkas gambar")
    p.add_argument("--uji", action="store_true", help="periksa semuanya")
    a = p.parse_args()
    if a.uji:
        return uji()
    r = terbang(a.benih, a.putar, a.cermin, not a.percaya_saja, laju_penuh=a.laju, bias=a.bias)
    print(f"Pilot menerbangkan drone {r['tempuh']:.1f} m, sekarang {r['jauh']:.1f} m dari H.")
    if not a.percaya_saja:
        print(f"Hasil belajar : sumbu terputar {r['sudut']:.0f} derajat, {'tercermin' if r['cermin'] else 'tidak tercermin'}, cocok {r['cocok'] * 100:.0f}%, laju penuh {r['laju']:.1f} m/s")
        print(f"Perkiraan salah: sampai {r['galat']:.1f} m")
    print(f"RTH           : {r['hasil']} setelah {(len(r['asli']) - r['mulai']) * DT:.0f} detik")
    print(f"Sebenarnya    : {r['sisa']:.2f} m dari H")
    gambar(r, a.gambar, a.putar, a.cermin)
    print(f"Gambar        : {a.gambar}")


if __name__ == "__main__":
    main()
