package id.naufal.tellotouch.core;

import id.naufal.tellotouch.core.FlightPolicy.Phase;
import id.naufal.tellotouch.suruh.Pelaksana;
import java.util.*;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** Perintah AI di drone tiruan yang sama dengan {@link PositionTest}: yang dinilai gerak sebenarnya, bukan yang dilaporkan. */
public final class SuruhTest {
    static final class Panggung implements Pelaksana.Kendali, Pelaksana.Jawab {
        final PositionTest.Flight f = new PositionTest.Flight(); final PositionTest.Link link; final VgpsSession vgps = new VgpsSession(); final Pelaksana p = new Pelaksana(this, this); final List<String> jawaban = new ArrayList<>();
        Phase fase = Phase.FLYING; boolean aktif = true, segar = true, kamera = true; int baterai = 80, foto; ControlSession.Autopilot auto; String catatan = ""; double terjauh; int maksRc;
        Panggung(PositionTest.Link link, double gain) { this.link = link; f.gain = gain; f.h = 1; detik(1); }
        void detik(double s) { for (int i = 0; i < s * 20; i++) tik(); }
        void tik() {
            Rc rc = Rc.ZERO; if (auto != null && fase == Phase.FLYING) rc = auto.command(f.now);
            if (auto instanceof VgpsPilot v && v.finished()) { catatan = v.takeOutcome(); auto = null; vgps.clearPilot(); }
            maksRc = Math.max(maksRc, Math.max(Math.abs(rc.pitch()), Math.abs(rc.roll()))); f.rc = rc; link.sent(rc, f.now); for (int i = 0; i < 5; i++) { f.step(.01); link.observe(f); }
            vgps.tick(link.vps(), fase != Phase.GROUNDED, f.now); if (f.now % 200 == 0) p.denyut(f.now); terjauh = Math.max(terjauh, f.home());
        }
        String suruh(String nama, Object... kv) { JSONObject o = new JSONObject(); try { for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]); } catch (org.json.JSONException e) { throw new AssertionError(e); } p.minta("id" + jawaban.size(), nama, o, f.now); return jawaban.isEmpty() ? "" : jawaban.get(jawaban.size() - 1); }
        String tunggu(int n, double s) { for (int i = 0; i < s * 20 && jawaban.size() < n; i++) tik(); assertTrue("belum dijawab: " + jawaban, jawaban.size() >= n); detik(.8); return jawaban.get(n - 1); }
        public Phase fase() { return fase; } public boolean kontrolAktif() { return aktif; } public boolean dataSegar() { return segar; } public int baterai() { return baterai; } public double tinggi() { return Math.round(f.h * 10) / 10.0; }
        public Vps.Source posisi() { return link; } public double jarakH() { Vps v = link.vps(); return v == null || !vgps.hasHome() ? Double.NaN : v.distanceTo(vgps.homeN(), vgps.homeE()); } public boolean adaKamera() { return kamera; }
        public boolean autopilotJalan() { return auto != null && !(auto instanceof id.naufal.tellotouch.suruh.LangkahPilot l && l.selesai()); }
        public void jalankan(ControlSession.Autopilot a) { auto = a; } public void hover() { ControlSession.Autopilot a = auto; auto = null; if (a != null) a.cancelled("Hover diminta"); }
        public void mendarat() { hover(); fase = Phase.LANDING; } public String lepasLandas() { fase = Phase.TAKING_OFF; return null; }
        public String pulang() { try { auto = vgps.startRth(link, 0, false, 30, f.now); return null; } catch (IllegalStateException e) { return e.getMessage(); } }
        public String pergi(double n, double e, String nama) { try { auto = vgps.startGoTo(link, n, e, nama, 30, f.now); return null; } catch (IllegalStateException x) { return x.getMessage(); } }
        public String ikuti(boolean nyala) { return null; } public String foto() { foto++; return null; } public String catatan() { return catatan; }
        public void kirim(String id, String nama, boolean ok, String isi) { jawaban.add((ok ? "OK " : "TOLAK ") + nama + ": " + isi); }
    }
    static Panggung sdk(double gain) { return new Panggung(new PositionTest.Sdk(new PositionTest.SdkKind(-1, false, false, false), .05), gain); }
    static Panggung fpv(double gain) { return new Panggung(new PositionTest.Fpv(), gain); }
    interface Buat { Panggung baru(double gain); }

    @Test public void geserTepatKeSemuaArah() {
        double[] terburuk = {0, 0}; for (Buat b : new Buat[]{SuruhTest::sdk, SuruhTest::fpv}) for (double gain : new double[]{1.5, 3, 6}) for (double yaw : new double[]{0, 130}) for (Object[] g : new Object[][]{{"maju", 1.0, 1, 0}, {"mundur", .5, -1, 0}, {"kiri", 2.0, 0, -1}, {"kanan", .3, 0, 1}}) {
            Panggung x = b.baru(gain); x.f.yaw = yaw; x.detik(1); double n = x.f.n, e = x.f.e, a = Math.toRadians(yaw), m = (double) g[1], tn = m * ((int) g[2] * Math.cos(a) - (int) g[3] * Math.sin(a)), te = m * ((int) g[2] * Math.sin(a) + (int) g[3] * Math.cos(a));
            x.suruh("gerak", "arah", g[0], "meter", m); String j = x.tunggu(1, 25), c = g[0] + " " + m + " gain " + gain + " yaw " + yaw + ": " + j; assertTrue(c, j.startsWith("OK gerak")); double salah = Math.hypot(x.f.n - n - tn, x.f.e - e - te); int mode = x.link.estimated() ? 0 : 1; terburuk[mode] = Math.max(terburuk[mode], salah);
            assertTrue(c + " salah " + salah, salah < (mode == 0 ? .25 + .15 * m : .35)); // mode SDK hanya melapor kelipatan 0,1 m/s assertTrue(c, x.maksRc <= 30); assertTrue("diam sesudahnya", Math.hypot(x.f.vn, x.f.ve) < .12);
        }
        System.out.printf(Locale.US, "Geser: salah terburuk SDK %.2f m, FPV %.2f m%n", terburuk[0], terburuk[1]);
    }
    @Test public void putarDanTinggi() {
        for (Buat b : new Buat[]{SuruhTest::sdk, SuruhTest::fpv}) for (double d : new double[]{45, -90, 180, 30}) { Panggung x = b.baru(3); x.f.yaw = 100; x.detik(1); double awal = x.f.yaw; x.suruh("putar", "derajat", d); String j = x.tunggu(1, 15); assertTrue(j, j.startsWith("OK putar")); assertEquals(j, 0, Vps.wrap(x.f.yaw - awal - d), 9); }
        Panggung x = sdk(3); x.suruh("gerak", "arah", "naik", "meter", 1); assertTrue(x.tunggu(1, 10).contains("tinggi sekarang")); assertEquals(2, x.f.h, .25); x.suruh("gerak", "arah", "naik", "meter", 2); x.tunggu(2, 15); assertTrue("tidak lewat batas: " + x.f.h, x.f.h <= 3.25);
        x.suruh("gerak", "arah", "naik", "meter", 1); assertTrue(x.jawaban.get(2), x.jawaban.get(2).startsWith("TOLAK")); x.suruh("gerak", "arah", "turun", "meter", 2); x.tunggu(4, 15); x.suruh("gerak", "arah", "turun", "meter", 2); x.tunggu(5, 15); assertTrue("" + x.f.h, x.f.h >= .3);
    }
    @Test public void permintaanBerlebihanDipotongAtauDitolak() {
        Panggung x = fpv(4); x.suruh("gerak", "arah", "maju", "meter", 500); x.tunggu(1, 30); assertTrue("dipotong ke 2 m: " + x.f.home(), x.f.home() < 2.5);
        for (Object[] a : new Object[][]{{"arah", "maju"}, {"arah", "tembus", "meter", 1}, {"arah", "maju", "meter", -3}, {"arah", "maju", "meter", "banyak"}, {}}) { int n = x.jawaban.size(); x.suruh("gerak", a); assertTrue(Arrays.toString(a) + x.jawaban, x.jawaban.size() == n + 1 && x.jawaban.get(n).startsWith("TOLAK")); }
        assertTrue(x.suruh("emergency").startsWith("TOLAK")); assertTrue(x.suruh("putar", "derajat", 0).startsWith("TOLAK")); x.detik(3); assertTrue("tidak bergerak", x.f.home() < 2.5);
        for (int i = 0; i < 12; i++) x.suruh("gerak", "arah", "maju", "meter", 2); for (int i = 0; i < 1800 && x.p.kegiatan().length() > 0; i++) x.tik(); assertTrue("pagar 12 m: " + x.terjauh, x.terjauh < 14.5); assertTrue(x.jawaban.toString(), x.jawaban.stream().anyMatch(j -> j.contains("terlalu banyak")));
        for (int i = 0; i < 6; i++) { x.suruh("gerak", "arah", "maju", "meter", 2); for (int k = 0; k < 400 && x.p.kegiatan().length() > 0; k++) x.tik(); } assertTrue("pagar 12 m: " + x.terjauh, x.terjauh < 14.5); assertTrue(x.jawaban.get(x.jawaban.size() - 1), x.jawaban.get(x.jawaban.size() - 1).contains("titik awal"));
    }
    @Test public void berhentiLangsungDanMengosongkanAntrean() {
        Panggung x = fpv(4); x.suruh("gerak", "arah", "maju", "meter", 2); x.suruh("putar", "derajat", 90); x.suruh("gerak", "arah", "maju", "meter", 2); x.detik(1.2); assertEquals(0, x.jawaban.size()); double di = x.f.home(); x.suruh("berhenti"); assertNull(x.auto); assertEquals(x.jawaban.toString(), 4, x.jawaban.size()); assertTrue(x.jawaban.get(3).startsWith("OK berhenti"));
        double yaw = x.f.yaw; x.detik(6); assertTrue("meluncur " + (x.f.home() - di), x.f.home() - di < .8); assertEquals(yaw, x.f.yaw, .5); assertEquals("", x.p.kegiatan()); x.suruh("gerak", "arah", "mundur", "meter", .5); assertTrue("bisa disuruh lagi", x.tunggu(5, 15).startsWith("OK"));
    }
    @Test public void urutanPerintahDanStikPilotMenang() {
        Panggung x = sdk(3); x.suruh("gerak", "arah", "maju", "meter", 1); x.suruh("putar", "derajat", 90); x.suruh("gerak", "arah", "maju", "meter", 1); x.tunggu(3, 40); assertTrue(x.jawaban.toString(), x.jawaban.stream().allMatch(j -> j.startsWith("OK"))); assertEquals("siku-siku", Math.sqrt(2), x.f.home(), .4);
        x.suruh("gerak", "arah", "maju", "meter", 2); x.suruh("putar", "derajat", 90); x.detik(1); ControlSession.Autopilot a = x.auto; x.auto = null; a.cancelled("Kontrol manual mengambil alih; autopilot dihentikan."); x.detik(1); assertTrue(x.jawaban.toString(), x.jawaban.get(3).contains("pilot memegang stik")); assertTrue(x.jawaban.get(4).startsWith("TOLAK putar")); assertEquals("", x.p.kegiatan());
    }
    @Test public void tandaiTempatLaluKembaliKeSana() {
        for (Buat b : new Buat[]{SuruhTest::sdk, SuruhTest::fpv}) {
            Panggung x = b.baru(3); x.suruh("gerak", "arah", "maju", "meter", 2); x.tunggu(1, 20); x.suruh("tandai_tempat", "nama", "Rak Buku!"); assertEquals("OK tandai_tempat: tempat \"rak buku\" diingat", x.jawaban.get(1)); double n = x.f.n, e = x.f.e;
            x.suruh("putar", "derajat", -120); x.tunggu(3, 15); x.suruh("gerak", "arah", "maju", "meter", 2); x.tunggu(4, 20); assertTrue(x.suruh("status"), x.jawaban.get(4).contains("rak buku")); x.suruh("pergi_ke", "nama", "dapur"); assertTrue(x.jawaban.get(5), x.jawaban.get(5).contains("belum ditandai; yang ada: rak buku"));
            x.suruh("pergi_ke", "nama", "rak buku"); String j = x.tunggu(7, 40); assertTrue(j, j.startsWith("OK pergi_ke")); assertTrue(j + " meleset " + Math.hypot(x.f.n - n, x.f.e - e), Math.hypot(x.f.n - n, x.f.e - e) < .8); x.suruh("pulang"); assertTrue(x.tunggu(8, 40), x.jawaban.get(7).startsWith("OK pulang")); assertTrue("" + x.f.home(), x.f.home() < .9);
            x.fase = Phase.GROUNDED; x.detik(1); x.fase = Phase.TAKING_OFF; x.detik(1); x.fase = Phase.FLYING; x.detik(1); assertTrue("penerbangan baru: tempat lama dilupakan", x.suruh("pergi_ke", "nama", "rak buku").contains("belum ditandai"));
        }
    }
    @Test public void tempatBolehDitandaiSebelumArahnyaTerbaca() {
        Panggung x = sdk(3); x.suruh("tandai_tempat", "nama", "awal"); assertTrue(x.jawaban.get(0), x.jawaban.get(0).startsWith("OK")); x.suruh("pergi_ke", "nama", "awal"); assertTrue(x.jawaban.get(1), x.jawaban.get(1).contains("Terbangkan maju") && !x.jawaban.get(1).contains("tekan RTH"));
        x.suruh("gerak", "arah", "maju", "meter", 2); x.tunggu(3, 20); x.suruh("gerak", "arah", "kanan", "meter", 1); x.tunggu(4, 20); x.suruh("pergi_ke", "nama", "awal"); assertTrue(x.tunggu(5, 40), x.jawaban.get(4).startsWith("OK pergi_ke")); assertTrue("" + x.f.home(), x.f.home() < .9);
    }
    @Test public void syaratKeselamatan() {
        Panggung x = fpv(3); x.baterai = 24; assertTrue(x.suruh("gerak", "arah", "maju", "meter", 1).contains("baterai tinggal 24")); x.suruh("pulang"); x.detik(3); assertFalse("pulang tetap boleh", x.jawaban.get(x.jawaban.size() - 1).contains("baterai")); x.baterai = 80; x.suruh("berhenti");
        x.segar = false; assertTrue(x.suruh("putar", "derajat", 90).contains("terputus")); x.segar = true; x.fase = Phase.GROUNDED; assertTrue(x.suruh("gerak", "arah", "maju", "meter", 1).contains("belum terbang")); assertTrue(x.suruh("mendarat").startsWith("TOLAK"));
        x.aktif = false; assertTrue(x.suruh("lepas_landas").contains("Aktifkan kontrol")); x.aktif = true; int n = x.jawaban.size(); x.suruh("lepas_landas"); assertEquals(n, x.jawaban.size()); x.fase = Phase.FLYING; assertTrue(x.tunggu(n + 1, 2).startsWith("OK lepas_landas")); assertTrue(x.suruh("mendarat").startsWith("OK")); assertEquals(Phase.LANDING, x.fase);
        PositionTest.Fpv gelap = new PositionTest.Fpv(); Panggung y = new Panggung(gelap, 3); y.suruh("gerak", "arah", "maju", "meter", 2); y.detik(.6); gelap.darkFrom = y.f.now; gelap.darkTo = y.f.now + 60000; String j = y.tunggu(1, 6); assertTrue(j, j.contains("tidak terbaca")); assertTrue("tidak terbang buta: " + y.f.home(), y.f.home() < 1.6);
    }
}
