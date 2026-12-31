package id.zekken.moontopia.suara;

import id.naufal.tellotouch.core.FlightPolicy.Phase;
import id.naufal.tellotouch.suruh.Pelaksana;
import id.zekken.moontopia.core.FlightInput;
import java.util.*;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** Perintah suara di Neo tiruan, lewat FlightInput yang asli. Yang dinilai gerak sebenarnya, bukan yang dilaporkan. */
public final class NeoGerakTest {
    static final class Neo implements KendaliNeo.Neo, Pelaksana.Jawab {
        final FlightInput input = new FlightInput(); final NeoGerak g = new NeoGerak(input); final Pelaksana p = new Pelaksana(new KendaliNeo(this, g), this); final List<String> jawaban = new ArrayList<>(); final ArrayDeque<long[]> udara = new ArrayDeque<>();
        double n, e, vn, ve, h, yaw, gain, tau = .5, terjauh, maks; long now = 10000; boolean motor, mendarat, layarHidup = true, siap = true, bekukan; int baterai = 80, arahTerbalik = 1; String tombol = "";
        Neo(double gain) { this.gain = gain; input.foreground(true); input.enable(); }
        Neo terbang() { motor = true; detik(3); return this; }
        void detik(double s) { for (int i = 0; i < s * 20; i++) tik(); }
        void tik() {
            now += 50; if (layarHidup) input.update(tombol, now); // detak layar, juga saat tidak ada tombol
            g.tick(siap && input.enabled(), now); double[] a = input.flightSample(now); maks = Math.max(maks, Math.max(Math.abs(a[0]), Math.abs(a[1])));
            for (int i = 0; i < 5; i++) { double dt = .01, r = Math.toRadians(yaw), f = a[1] * gain, k = a[0] * gain; vn += (f * Math.cos(r) - k * Math.sin(r) - vn) * dt / tau; ve += (f * Math.sin(r) + k * Math.cos(r) - ve) * dt / tau; n += vn * dt; e += ve * dt; yaw = ((yaw + a[3] * 100 * dt) % 360 + 540) % 360 - 180; }
            if (motor) h = mendarat ? Math.max(0, h - .03) : h < 1 && a[2] == 0 ? h + .05 : Math.max(.2, h + a[2] * 2 * .05); if (mendarat && h == 0) motor = mendarat = false; terjauh = Math.max(terjauh, Math.hypot(n, e));
            if (now % 100 == 0) udara.add(new long[]{now, bekukan ? 0 : arahTerbalik * (int) Math.round(vn * 10), bekukan ? 0 : arahTerbalik * (int) Math.round(ve * 10), Math.round(yaw * 10), Math.round(h * 10) * 10}); while (!udara.isEmpty() && now - udara.peekFirst()[0] >= 100) { long[] u = udara.pollFirst(); g.amati(motor, (int) u[1], (int) u[2], u[3] / 10.0, (int) u[4], 0, now); }
            if (now % 200 == 0) p.denyut(now);
        }
        void suruh(String nama, Object... kv) { JSONObject o = new JSONObject(); try { for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]); } catch (org.json.JSONException x) { throw new AssertionError(x); } p.minta("i" + jawaban.size(), nama, o, now); }
        String tunggu(int ke, double s) { for (int i = 0; i < s * 20 && jawaban.size() < ke; i++) tik(); assertTrue("belum dijawab: " + jawaban, jawaban.size() >= ke); detik(1); return jawaban.get(ke - 1); }
        double jauh() { return Math.hypot(n, e); }
        public boolean kontrolAktif() { return input.enabled() && siap; } public boolean dataSegar() { return siap; } public int baterai() { return baterai; } public double tinggi() { return Math.round(h * 10) / 10.0; } public boolean mendaratSedang() { return mendarat; } public boolean adaKamera() { return true; } public long now() { return now; }
        public void netral() { input.instantNeutral(now); } public void mendarat() { mendarat = true; } public String lepasLandas() { motor = true; return null; } public String foto() { return null; } public String pulang() { return g.pulang(now); } public String ikuti(boolean nyala) { if (nyala) return g.ikuti(now); g.hentikan("Ikuti orang dimatikan."); return null; }
        public void kirim(String id, String nama, boolean ok, String isi) { jawaban.add((ok ? "OK " : "TOLAK ") + nama + ": " + isi); }
    }

    @Test public void gerakTerukurUntukNeoPelanSampaiKencang() {
        double terburuk = 0;
        for (double gain : new double[]{3, 6, 10}) for (double yaw : new double[]{0, 130}) for (Object[] g : new Object[][]{{"maju", 1.0, 1, 0}, {"mundur", .5, -1, 0}, {"kiri", 2.0, 0, -1}, {"kanan", .5, 0, 1}}) {
            Neo x = new Neo(gain); x.yaw = yaw; x.terbang(); double n = x.n, e = x.e, a = Math.toRadians(yaw), m = (double) g[1], tn = m * ((int) g[2] * Math.cos(a) - (int) g[3] * Math.sin(a)), te = m * ((int) g[2] * Math.sin(a) + (int) g[3] * Math.cos(a)); x.suruh("gerak", "arah", g[0], "meter", m); String j = x.tunggu(1, 20);
            double salah = Math.hypot(x.n - n - tn, x.e - e - te); terburuk = Math.max(terburuk, salah); String c = g[0] + " " + m + " gain " + gain + " yaw " + yaw + ": " + j + " salah " + salah; assertTrue(c, j.startsWith("OK")); assertTrue(c, salah < .45); assertTrue(c, x.maks <= .2 + 1e-9);
        }
        System.out.printf(Locale.US, "Neo geser: salah terburuk %.2f m%n", terburuk);
    }
    @Test public void perjalananUtuhDenganSuara() {
        Neo x = new Neo(6); x.suruh("gerak", "arah", "maju", "meter", 1); assertTrue(x.jawaban.get(0).contains("belum terbang")); x.suruh("lepas_landas"); assertTrue(x.tunggu(2, 8), x.jawaban.get(1).startsWith("OK lepas_landas")); x.detik(1);
        x.suruh("gerak", "arah", "maju", "meter", 2); x.suruh("putar", "derajat", 90); x.suruh("tandai_tempat", "nama", "Jendela"); x.tunggu(5, 30); assertTrue(x.jawaban.toString(), x.jawaban.get(4).contains("jendela")); double n = x.n, e = x.e; assertEquals(90, x.yaw, 9);
        x.suruh("gerak", "arah", "maju", "meter", 2); x.suruh("pergi_ke", "nama", "jendela"); x.tunggu(7, 60); assertTrue(x.jawaban.toString(), x.jawaban.get(6).startsWith("OK pergi_ke")); assertTrue("meleset " + Math.hypot(x.n - n, x.e - e), Math.hypot(x.n - n, x.e - e) < .8);
        x.suruh("pulang"); assertTrue(x.tunggu(8, 60), x.jawaban.get(7).startsWith("OK pulang")); assertTrue("pulang meleset " + x.jauh(), x.jauh() < .9); x.suruh("ikuti_orang", "nyala", true); assertTrue(x.jawaban.get(8), x.jawaban.get(8).startsWith("OK ikuti_orang")); assertTrue(x.g.mengikuti()); x.suruh("berhenti"); assertFalse(x.g.mengikuti()); x.suruh("mendarat"); x.detik(4); assertFalse(x.motor);
    }
    @Test public void pilotLayarDanTombolNetralSelaluMenang() {
        Neo x = new Neo(6).terbang(); x.suruh("gerak", "arah", "maju", "meter", 2); x.detik(1); assertTrue(x.input.sent()[1] > .05); x.tombol = "S"; x.detik(.3); assertNull("stik pilot", x.g.auto()); assertTrue("mundur menurut pilot", x.input.sent()[1] < 0); x.tombol = ""; x.detik(2); assertTrue(x.jawaban.toString(), x.jawaban.get(0).contains("pilot memegang stik"));
        x = new Neo(6).terbang(); x.suruh("gerak", "arah", "maju", "meter", 2); x.detik(1); x.layarHidup = false; x.detik(.6); assertArrayEquals("layar mati: stik nol", new double[4], x.input.flightSample(x.now), 0); assertNull(x.g.auto());
        x = new Neo(6).terbang(); x.suruh("gerak", "arah", "maju", "meter", 2); x.detik(1); x.input.lock(); x.detik(.2); assertNull("kunci", x.g.auto()); assertArrayEquals(new double[4], x.input.flightSample(x.now), 0);
        x = new Neo(6).terbang(); x.suruh("gerak", "arah", "maju", "meter", 2); x.suruh("putar", "derajat", 90); x.detik(1); double di = x.jauh(); x.suruh("berhenti"); assertArrayEquals("berhenti: stik nol seketika", new double[4], x.input.sent(), 0); assertEquals(3, x.jawaban.size()); x.detik(4); assertTrue("meluncur " + (x.jauh() - di), x.jauh() - di < 1.2); assertEquals(0, x.yaw, 1);
        x = new Neo(6).terbang(); x.suruh("gerak", "arah", "maju", "meter", 2); x.detik(1); x.siap = false; x.detik(.2); assertNull("sambungan", x.g.auto());
        x = new Neo(6).terbang(); x.suruh("gerak", "arah", "maju", "meter", 2); x.detik(.6); x.suruh("mendarat"); assertTrue(x.mendarat); assertNull(x.g.auto()); assertEquals(Phase.LANDING, new KendaliNeo(x, x.g).fase());
    }
    /** Letak kecepatan di paket status belum terbukti di Neo. Kalau ternyata bukan kecepatan, drone tidak boleh kabur. */
    @Test public void angkaKecepatanYangSalahTidakMembuatDroneKabur() {
        Neo x = new Neo(8).terbang(); x.bekukan = true; x.suruh("gerak", "arah", "maju", "meter", 1); String j = x.tunggu(1, 12); assertTrue(j, j.contains("tidak terbaca bergerak")); assertTrue("bergeser " + x.jauh(), x.jauh() < 3.5);
        x.suruh("pulang"); assertTrue(x.jawaban.get(1), x.jawaban.get(1).startsWith("TOLAK pulang"));
        Neo y = new Neo(5); y.arahTerbalik = -1; y.terbang(); y.suruh("gerak", "arah", "maju", "meter", 2); y.suruh("putar", "derajat", 90); y.suruh("gerak", "arah", "maju", "meter", 2); y.tunggu(3, 40); y.suruh("pulang"); y.tunggu(4, 60); assertTrue("sumbu terbalik tetap dikenali dari gerak: " + y.jawaban + " " + y.jauh(), y.jauh() < 1);
    }
}
