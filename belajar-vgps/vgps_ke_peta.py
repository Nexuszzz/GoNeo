#!/usr/bin/env python3
"""
VGPS: menempelkan posisi lokal drone ke peta bumi, memakai GPS dan kompas HP. Cuma butuh Python 3.

    python vgps_ke_peta.py        contoh
    python vgps_ke_peta.py --uji  periksa hitungannya

RTH tidak membutuhkan ini. RTH cukup tahu "H ada 5 meter di sebelah sana"; VGPS dipakai untuk menggambar drone di peta
dan menerbangkan rute yang dibuat di peta. Kode asli: ../aplikasi/tello/src/main/java/id/naufal/tellotouch/core/Vgps.java
"""
import math
import sys

BUMI = 6378137.0     # jari-jari bumi, meter


def bungkus(derajat):
    return (derajat + 180) % 360 - 180


class Vgps:
    """
    Pilot berdiri di H (titik lepas landas) memegang HP, drone melayang 4 sampai 20 meter dari situ, dan kamera belakang HP
    diarahkan ke drone. Saat itu dua arah yang sama diketahui dalam dua rangka:

        kompas HP      : H -> drone menurut utara bumi        (azimut)
        posisi drone   : H -> drone menurut "utara" drone     (atan2 dari posisinya)

    Selisih keduanya adalah putaran antara rangka drone dan bumi. Setelah itu semua posisi bisa dipindah ke peta.
    """

    def __init__(self, lat_h, lon_h, azimut_ke_drone, posisi_drone, h=(0.0, 0.0)):
        n, e = posisi_drone[0] - h[0], posisi_drone[1] - h[1]
        jarak = math.hypot(n, e)
        if not 4 <= jarak <= 20:
            raise ValueError(f"drone {jarak:.1f} m dari H; terbangkan 4 sampai 20 m supaya arahnya teliti")
        self.lat_h, self.lon_h, self.h = lat_h, lon_h, h
        self.putaran = bungkus(azimut_ke_drone - math.degrees(math.atan2(e, n)))

    def ke_peta(self, n, e):
        """Posisi lokal (utara, timur) dalam meter -> (lintang, bujur)."""
        a = math.radians(self.putaran)
        dn, de = n - self.h[0], e - self.h[1]
        utara, timur = dn * math.cos(a) - de * math.sin(a), dn * math.sin(a) + de * math.cos(a)
        return (self.lat_h + math.degrees(utara / BUMI),
                self.lon_h + math.degrees(timur / (BUMI * math.cos(math.radians(self.lat_h)))))

    def dari_peta(self, lat, lon):
        """(lintang, bujur) -> posisi lokal (utara, timur) dalam meter."""
        utara = math.radians(lat - self.lat_h) * BUMI
        timur = math.radians(lon - self.lon_h) * BUMI * math.cos(math.radians(self.lat_h))
        a = math.radians(-self.putaran)
        return (self.h[0] + utara * math.cos(a) - timur * math.sin(a), self.h[1] + utara * math.sin(a) + timur * math.cos(a))


def uji():
    monas = (-6.175400, 106.827200)
    # Menurut drone ia 10 m "di utara" H, tapi kompas HP bilang drone ada di timur: rangkanya terputar 90 derajat.
    v = Vgps(*monas, azimut_ke_drone=90, posisi_drone=(10, 0))
    assert abs(v.putaran - 90) < 1e-9
    lat, lon = v.ke_peta(10, 0)
    assert abs(lat - monas[0]) < 1e-9 and lon > monas[1], "10 m ke timur: lintang tetap, bujur bertambah"
    assert abs((lon - monas[1]) * 111320 * math.cos(math.radians(monas[0])) - 10) < 0.05
    for titik in ((10, 0), (-3, 7.5), (0, 0), (25, -40)):   # bolak-balik harus kembali ke angka semula
        balik = v.dari_peta(*v.ke_peta(*titik))
        assert math.dist(balik, titik) < 1e-6, (titik, balik)
    for jarak in (1, 30):
        try:
            Vgps(*monas, 0, (jarak, 0))
            raise AssertionError("harus ditolak")
        except ValueError:
            pass
    print("VGPS: semua hitungan cocok")


if __name__ == "__main__":
    if "--uji" in sys.argv:
        uji()
    else:
        v = Vgps(-6.175400, 106.827200, azimut_ke_drone=132, posisi_drone=(8.0, 3.0))
        print(f"Rangka drone terputar {v.putaran:.0f} derajat dari utara bumi.")
        for n, e in ((0, 0), (8, 3), (20, -5)):
            print("posisi lokal (%5.1f, %5.1f) m  ->  %.6f, %.6f" % (n, e, *v.ke_peta(n, e)))
        print("Kompas meleset 5 derajat menggeser titik sejauh 20 m sekitar %.1f m di peta." % (2 * 20 * math.sin(math.radians(2.5))))
