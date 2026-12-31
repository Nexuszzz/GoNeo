package id.naufal.tellotouch.core;

import id.naufal.tellotouch.LapanganIkuti;
import id.naufal.tellotouch.ai.CiriOrang;
import id.naufal.tellotouch.ai.PersonBox;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** Ikuti orang di lapangan tiruan yang mirip dunia nyata, untuk Tello dan Neo. */
public final class FollowFieldTest {
    static LapanganIkuti.Pengikut pengikut(FollowController f) {
        return new LapanganIkuti.Pengikut() {
            public void arah(long now, double derajat) { f.yaw(now, derajat); } public void laju(long now, double maju) { f.speed(now, maju); }
            public void lihat(List<PersonBox> yakin, List<PersonBox> samar, long now) { f.observe(yakin, samar, now, now); }
            public void mulai(long now) { f.start(now); } public Rc stik(long now) { return f.command(now); } public boolean jalan() { return f.active(); } public PersonBox sasaran() { return null; }
        };
    }
    private static void uji(String nama, LapanganIkuti.Drone drone, FollowController.Drone jenis, boolean laju, double benar, double galat, double terdekat) {
        for (int b = 1; b <= 5; b++) {
            LapanganIkuti.Suasana s = LapanganIkuti.suasana(nama); s.benih = b; s.adaLaju = laju;
            LapanganIkuti.Hasil h = LapanganIkuti.terbang(drone, s, pengikut(new FollowController(jenis))); String isi = nama + " " + drone.laju100() + " m/s laju=" + laju + " benih " + b + ": " + h;
            assertTrue(isi, h.benar >= benar && h.salahOrang < .02 && h.galatRms < galat && h.terdekat > terdekat && h.balikPerDetik < .8 && !h.selesaiSendiri);
        }
    }
    /** Laju asli drone per stik tidak diketahui pasti, jadi harus jalan di drone lambat maupun kencang, dan juga tanpa data laju. */
    @Test public void mengikutiOrangBerjalan() {
        for (boolean laju : new boolean[]{true, false}) for (String n : new String[]{"jalan pelan", "jalan normal", "belok tajam", "mendekat"}) {
            uji(n, LapanganIkuti.Drone.tello(4), FollowController.Drone.TELLO, laju, .9, .9, 1.2); uji(n, LapanganIkuti.Drone.neo(laju ? 8 : 5), FollowController.Drone.NEO, laju, .9, 1.4, 1.1);
        }
        uji("jalan pelan", LapanganIkuti.Drone.tello(1.5), FollowController.Drone.TELLO, true, .95, .7, 1.5);
    }
    @Test public void tidakPindahKeOrangLain() {
        for (String n : new String[]{"orang lewat di depan", "berpapasan", "orang berdiri di samping"}) { uji(n, LapanganIkuti.Drone.tello(4), FollowController.Drone.TELLO, true, .95, .9, 1.5); uji(n, LapanganIkuti.Drone.neo(8), FollowController.Drone.NEO, true, .95, .9, 1.5); }
    }
    @Test public void kakiTertutupTidakMembuatDroneMaju() {
        uji("kaki ketutup meja", LapanganIkuti.Drone.tello(4), FollowController.Drone.TELLO, true, .95, .6, 1.9); uji("kaki ketutup meja", LapanganIkuti.Drone.neo(8), FollowController.Drone.NEO, true, .95, .6, 1.8);
    }
    /** Orangnya lari keluar gambar: drone berhenti, berputar, lalu menemukan orang yang sama. */
    @Test public void menemukanLagiYangHilang() { uji("hilang lalu balik", LapanganIkuti.Drone.tello(4), FollowController.Drone.TELLO, true, .7, 2, 1.5); uji("hilang lalu balik", LapanganIkuti.Drone.neo(8), FollowController.Drone.NEO, true, .7, 2, 1.5); }

    @Test public void yangHilangTidakDigantiOrangBerbajuLain() {
        FollowController f = new FollowController(); long t = 10_000; f.start(t); float[] aku = LapanganIkuti.warna(1), lain = LapanganIkuti.warna(2); assertTrue(CiriOrang.alike(aku, lain) < .88);
        for (long at = t; at < t + 4000; at += 50) { f.yaw(at, 0); if (at % 200 == 0) f.observe(List.of(orang(.5, 3.5, aku)), at, at); f.command(at); }
        assertEquals(FollowController.State.TRACKING, f.state());
        for (long at = t + 4000; at < t + 9000; at += 50) { f.yaw(at, 0); if (at % 200 == 0) f.observe(List.of(orang(.64, 3.0, lain)), at, at); Rc rc = f.command(at); if (at > t + 6000) assertEquals("orang lain tidak didekati", 0, rc.pitch()); }
        assertEquals(FollowController.State.LOST, f.state());
        for (long at = t + 9000; at < t + 10000; at += 50) { f.yaw(at, 0); if (at % 200 == 0) f.observe(List.of(orang(.5, 3.0, lain), orang(.8, 4, aku)), at, at); f.command(at); }
        assertEquals("orang yang sama dikenali lagi", FollowController.State.TRACKING, f.state()); assertEquals(.8, (f.target(t + 9900).left() + f.target(t + 9900).right()) / 2, .01);
    }
    @Test public void satuDeteksiGagalDiAwalTidakMemilihOrangSebelah() {
        FollowController f = new FollowController(); long t = 10_000; f.start(t); float[] aku = LapanganIkuti.warna(1), lain = LapanganIkuti.warna(2);
        for (int i = 0; i < 8; i++) { long at = t + i * 200; f.yaw(at, 0); f.observe(i == 0 ? List.of(orang(.8, 5, lain)) : List.of(orang(.8, 5, lain), orang(.5, 3.5, aku)), at, at); f.command(at); }
        assertEquals(.5, (f.target(t + 1500).left() + f.target(t + 1500).right()) / 2, .01);
    }
    /** Yang kurang yakin hanya boleh menyambung kuncian, tidak boleh memulai. */
    @Test public void deteksiSamarHanyaMenyambung() {
        FollowController f = new FollowController(); long t = 10_000; f.start(t); float[] aku = LapanganIkuti.warna(1);
        for (long at = t; at < t + 2000; at += 50) { f.yaw(at, 0); if (at % 200 == 0) f.observe(List.of(), List.of(orang(.5, 3.5, aku)), at, at); f.command(at); }
        assertEquals(FollowController.State.SEARCHING, f.state());
        for (long at = t + 2000; at < t + 4000; at += 50) { f.yaw(at, 0); if (at % 200 == 0) f.observe(List.of(orang(.5, 3.5, aku)), at, at); f.command(at); }
        for (long at = t + 4000; at < t + 8000; at += 50) { f.yaw(at, 0); if (at % 200 == 0) f.observe(List.of(), List.of(orang(.5, 3.5, aku)), at, at); f.command(at); }
        assertEquals(FollowController.State.TRACKING, f.state());
    }
    @Test public void diLuarBatasJarakHanyaMenoleh() {
        FollowController f = new FollowController(); long t = 10_000; f.start(t); Rc rc = Rc.ZERO;
        for (long at = t; at < t + 5000; at += 50) { f.yaw(at, 0); f.home(at < t + 3000 ? 10 : FollowController.LEASH_M + 1); if (at % 200 == 0) f.observe(List.of(orang(.55, 8, null)), at, at); rc = f.command(at); if (at == t + 2950) assertTrue("maju dulu: " + rc, rc.pitch() > 20); }
        assertEquals(0, rc.pitch()); assertTrue(rc.yaw() > 0);
    }
    @Test public void warnaBajuDariGambar() {
        int w = 60, h = 120; int[] merahBiru = gambar(w, h, 0xffc02020, 0xff2030a0), agakGelap = gambar(w, h, 0xff901818, 0xff182478), hijauHitam = gambar(w, h, 0xff30a040, 0xff181818);
        float[] a = CiriOrang.of(merahBiru, w, h, 10, 5, 50, 115), b = CiriOrang.of(agakGelap, w, h, 12, 6, 49, 113), c = CiriOrang.of(hijauHitam, w, h, 10, 5, 50, 115);
        assertTrue("cahaya berubah: " + CiriOrang.alike(a, b), CiriOrang.alike(a, b) > .9); assertTrue("baju lain: " + CiriOrang.alike(a, c), CiriOrang.alike(a, c) < .3);
        assertNull("terlalu kecil", CiriOrang.of(merahBiru, w, h, 10, 10, 13, 20)); assertTrue(Double.isNaN(CiriOrang.alike(a, null)));
    }
    private static int[] gambar(int w, int h, int atas, int bawah) { int[] p = new int[w * h]; for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) p[y * w + x] = x < 15 || x > 45 ? 0xff808080 : y < h * .55 ? atas : bawah; return p; }
    private static PersonBox orang(double x, double jarak, float[] baju) { double h = FollowController.boxHeight(jarak); return new PersonBox((float) (x - h * .13), (float) (.5 - h / 2), (float) (x + h * .13), (float) (.5 + h / 2), .8f, baju); }
}
