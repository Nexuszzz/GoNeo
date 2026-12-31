package id.naufal.tellotouch;

import id.naufal.tellotouch.ai.CiriOrang;
import id.naufal.tellotouch.ai.PersonBox;
import id.naufal.tellotouch.core.Rc;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Lapangan tiruan untuk menguji ikuti orang: drone yang bergerak dengan jeda, kamera yang ikut miring, orang yang berjalan
 * normal, orang lain yang lewat, benda yang menutupi kaki, dan detektor yang kadang gagal. Dipakai di laptop dan di Android.
 * Sumbu: x kanan, z depan saat mulai, arah searah jarum jam.
 */
public final class LapanganIkuti {
    /** Yang diuji. Waktu dalam milidetik. */
    public interface Pengikut {
        void arah(long now, double derajat);
        /** @param maju laju drone sendiri ke depan (m/s) menurut telemetri. */ void laju(long now, double maju);
        void lihat(List<PersonBox> yakin, List<PersonBox> samar, long now);
        void mulai(long now); Rc stik(long now); boolean jalan(); /** Kotak terakhir yang dianggap sasaran, atau null. */ PersonBox sasaran();
    }
    /** @param laju100 m/s pada stik penuh. @param putar100 derajat/detik pada stik penuh. @param kameraIkutMiring Tello tidak punya gimbal. */
    public record Drone(double laju100, double putar100, double jeda, double hfov, double vfov, double kameraTurun, boolean kameraIkutMiring) {
        public static Drone tello(double laju100) { return new Drone(laju100, 100, .4, 70.1, 55.6, 10, true); }
        public static Drone neo(double laju100) { return new Drone(laju100, 100, .35, 95, 63, 0, false); }
    }
    public interface Jalan { /** {x, z} */ double[] di(double detik); }
    public record Orang(Jalan jalan, float[] warna) { }
    public record Meja(double dari, double sampai) { }
    public static final class Suasana {
        public double target = 3.5, tinggi = 1.0, detik = 60, gagal = .08, getar = .012, warnaGetar = .12; public long jeda = 250, selang = 220, benih = 7; public boolean adaLaju = true, adaWarna = true, macet = true;
        public final List<Orang> orang = new ArrayList<>(); public final List<Meja> meja = new ArrayList<>();
    }
    public static final class Hasil {
        public double galatRms, terdekat = 99, terjauh, arahRms, benar, salahOrang, balikPerDetik; public boolean selesaiSendiri; public double selesaiPada = -1;
        @Override public String toString() { return String.format(Locale.US, "benar %3.0f%%  salah orang %2.0f%%  jarak rms %.2f m [%.1f..%.1f]  arah rms %4.1f°  goyang %.2f/s%s", benar * 100, salahOrang * 100, galatRms, terdekat, terjauh, arahRms, balikPerDetik, selesaiSendiri ? String.format(Locale.US, "  BERHENTI di %.0f s", selesaiPada) : ""); }
    }
    private record Saat(long at, double x, double z, double arah, double miring) { }

    /** Jalur dari titik ke titik dengan laju tetap; berhenti di titik terakhir. */
    public static Jalan jalur(double mulai, double laju, double[]... titik) {
        return t -> {
            t = Math.max(0, t - mulai);
            for (int i = 0; i + 1 < titik.length; i++) { double p = Math.hypot(titik[i + 1][0] - titik[i][0], titik[i + 1][1] - titik[i][1]), lama = p / laju; if (t < lama) { double k = t / lama; return new double[]{titik[i][0] + (titik[i + 1][0] - titik[i][0]) * k, titik[i][1] + (titik[i + 1][1] - titik[i][1]) * k}; } t -= lama; }
            return titik[titik.length - 1].clone();
        };
    }
    /** Baju tiap orang: sebagian warna umum, sebagian khas. Kemiripannya disetel seperti orang di video asli (orang lain sekitar 0,8; orang yang sama sekitar 0,97). */
    public static float[] warna(long benih) { Random umum = new Random(99), r = new Random(benih); float[] w = new float[CiriOrang.SIZE]; for (int i = 0; i < w.length; i++) w[i] = .45f * (float) Math.pow(umum.nextFloat(), 3) + (float) Math.pow(r.nextFloat(), 5); return rapikan(w); }
    private static float[] rapikan(float[] w) { int n = CiriOrang.BINS; for (int b = 0; b * n < w.length; b++) { float s = 0; for (int i = 0; i < n; i++) s += w[b * n + i] = Math.max(0, w[b * n + i]); if (s > 0) for (int i = 0; i < n; i++) w[b * n + i] /= s; } return w; }

    public static Hasil terbang(Drone drone, Suasana s, Pengikut p) {
        Random acak = new Random(s.benih); double x = 0, z = 0, arah = 0, vMaju = 0, vPutar = 0; long now = 10_000, awal = now, lihatPada = 0, macetSampai = 0, macetBerikut = awal + 9000 + acak.nextInt(6000);
        ArrayDeque<Saat> riwayat = new ArrayDeque<>(); boolean mulai = false; Hasil h = new Hasil(); double jd = 0, ja = 0; int n = 0, benar = 0, salah = 0, tanda = 0, balik = 0; Rc rc = Rc.ZERO;
        while (now - awal < s.detik * 1000) {
            now += 50; double t = (now - awal) / 1000.0, k = 1 - Math.exp(-.05 / drone.jeda), lama = vMaju;
            vMaju += (rc.pitch() / 100.0 * drone.laju100 - vMaju) * k; vPutar += (rc.yaw() / 100.0 * drone.putar100 - vPutar) * (1 - Math.exp(-.05 / .15));
            arah += vPutar * .05; double r = Math.toRadians(arah); x += vMaju * Math.sin(r) * .05; z += vMaju * Math.cos(r) * .05;
            double miring = drone.kameraIkutMiring ? Math.toDegrees(Math.atan((vMaju - lama) / .05 / 9.81)) + 2.5 * vMaju : 0;
            riwayat.addLast(new Saat(now, x, z, arah, miring)); while (riwayat.size() > 40) riwayat.removeFirst();
            if (now % 100 == 0) { Saat dulu = pada(riwayat, now - 80); p.arah(now, Math.round(((dulu.arah % 360) + 540) % 360 - 180)); if (s.adaLaju) p.laju(now, Math.round(vMaju * 10) / 10.0); }
            if (!mulai && t >= .5) { p.mulai(now); mulai = true; }
            if (now - lihatPada >= s.selang) {
                lihatPada = now; Saat adegan = pada(riwayat, now - s.jeda); if (s.macet && now >= macetBerikut) { macetSampai = now + 500 + acak.nextInt(600); macetBerikut = now + 10_000 + acak.nextInt(8000); }
                List<PersonBox> yakin = new ArrayList<>(), samar = new ArrayList<>(); double ta = (now - s.jeda - awal) / 1000.0; boolean meja = false; for (Meja m : s.meja) meja |= ta >= m.dari && ta < m.sampai;
                List<double[]> kotak = new ArrayList<>(); for (Orang o : s.orang) { double[] q = o.jalan.di(ta); kotak.add(kotak(drone, adegan, s.tinggi, q[0], q[1])); }
                for (int i = 0; i < kotak.size(); i++) {
                    double[] b = kotak.get(i); if (b == null) continue; double l = b[0], rr = b[2], bawah = b[3], tutup = 0;
                    for (double[] c : kotak) if (c != null && c != b && c[4] < b[4] - .3) tutup = Math.max(tutup, (Math.min(rr, c[2]) - Math.max(l, c[0])) / (rr - l));
                    if (tutup > .55) continue; if (i == 0 && meja) bawah = b[1] + (bawah - b[1]) * .5;
                    if (rr - l < .012 || bawah - b[1] < .05) continue;
                    double nilai = .8 - .03 * b[4] - (meja && i == 0 ? .12 : 0) - tutup * .4 + acak.nextGaussian() * .1; if (acak.nextDouble() < s.gagal) nilai = 0; if (now < macetSampai) nilai -= .32;
                    if (nilai < .25) continue; float[] w = null;
                    if (s.adaWarna) { w = s.orang.get(i).warna.clone(); for (int j = 0; j < w.length; j++) w[j] += (float) (acak.nextGaussian() * s.warnaGetar * .06 + acak.nextGaussian() * s.warnaGetar * w[j] * 2.5); rapikan(w); }
                    double g = s.getar * Math.max(.5, (bawah - b[1]) / .45); PersonBox kk = new PersonBox(j(l + acak.nextGaussian() * g * .6), j(b[1] + acak.nextGaussian() * g), j(rr + acak.nextGaussian() * g * .6), j(bawah + acak.nextGaussian() * g), (float) Math.min(.99, nilai), w);
                    if (kk.right() > kk.left() && kk.bottom() > kk.top()) (nilai >= .45 ? yakin : samar).add(kk);
                }
                p.lihat(yakin, samar, now);
            }
            rc = p.stik(now); if (JEJAK && now % 500 == 0) { double[] q = s.orang.get(0).jalan.di(t); System.out.printf(Locale.US, "  t=%4.1f drone %.1f,%.1f %4.0f° orang %.1f,%.1f jarak %.2f rc maju %d putar %d %s%n", t, x, z, arah, q[0], q[1], Math.hypot(q[0] - x, q[1] - z), rc.pitch(), rc.yaw(), p); }
            if (rc.roll() != 0 || rc.throttle() != 0) throw new AssertionError("hanya boleh maju/mundur dan putar: " + rc);
            if (mulai && !p.jalan()) { h.selesaiSendiri = true; h.selesaiPada = t; }
            if (t < 4) continue;
            double[] q = s.orang.get(0).jalan.di(t); double d = Math.hypot(q[0] - x, q[1] - z), sudut = Math.abs(putar(Math.toDegrees(Math.atan2(q[0] - x, q[1] - z)) - arah)); boolean lain = false;
            for (int i = 1; i < s.orang.size(); i++) { double[] o = s.orang.get(i).jalan.di(t); double a = Math.abs(putar(Math.toDegrees(Math.atan2(o[0] - x, o[1] - z)) - arah)); lain |= a < sudut - 8 && a < 15 && sudut > 20; }
            n++; if (p.jalan() && sudut < 25 && d < s.target * 2) benar++; if (p.jalan() && lain) salah++;
            jd += (d - s.target) * (d - s.target); ja += sudut * sudut; h.terdekat = Math.min(h.terdekat, d); h.terjauh = Math.max(h.terjauh, d);
            int v = Integer.signum(rc.pitch() / 4); if (v != 0) { if (tanda != 0 && v != tanda) balik++; tanda = v; }
            if (h.selesaiSendiri) { n += (int) ((s.detik * 1000 - (now - awal)) / 50); break; }
        }
        h.galatRms = Math.sqrt(jd / Math.max(1, n)); h.arahRms = Math.sqrt(ja / Math.max(1, n)); h.benar = benar / (double) Math.max(1, n); h.salahOrang = salah / (double) Math.max(1, n); h.balikPerDetik = balik / Math.max(1, s.detik - 4); return h;
    }
    public static boolean JEJAK;
    private static float j(double v) { return (float) Math.max(0, Math.min(1, v)); }
    private static double putar(double d) { return ((d % 360) + 540) % 360 - 180; }
    private static Saat pada(ArrayDeque<Saat> r, long at) { Saat b = r.peekLast(); for (Saat s : r) if (Math.abs(s.at - at) < Math.abs(b.at - at)) b = s; return b; }
    /** {kiri, atas, kanan, bawah, jarak} atau null bila di luar gambar. */
    private static double[] kotak(Drone d, Saat s, double tinggi, double px, double pz) {
        double a = Math.toRadians(s.arah), dx = px - s.x, dz = pz - s.z, dalam = dx * Math.sin(a) + dz * Math.cos(a), samping = dx * Math.cos(a) - dz * Math.sin(a); if (dalam < .4) return null;
        double kx = 2 * dalam * Math.tan(Math.toRadians(d.hfov / 2)), u = .5 + samping / kx, w = .5 / 2 / kx, turun = d.kameraTurun + s.miring, ty = 2 * Math.tan(Math.toRadians(d.vfov / 2));
        double atas = .5 - Math.tan(Math.atan((1.7 - tinggi) / dalam) + Math.toRadians(turun)) / ty, bawah = .5 - Math.tan(Math.atan(-tinggi / dalam) + Math.toRadians(turun)) / ty;
        double l = Math.max(0, u - w), r = Math.min(1, u + w), t = Math.max(0, atas), b = Math.min(1, bawah); return r - l > .01 && b - t > .03 ? new double[]{l, t, r, b, dalam} : null;
    }

    /** Kejadian yang harus bisa dihadapi. */
    public static Suasana suasana(String nama) {
        Suasana s = new Suasana(); float[] aku = warna(1);
        switch (nama) {
            case "jalan normal" -> s.orang.add(new Orang(jalur(6, 1.3, new double[]{0, 3.5}, new double[]{0, 14}, new double[]{7, 20}, new double[]{7, 32}, new double[]{0, 40}), aku));
            case "jalan pelan" -> s.orang.add(new Orang(jalur(6, .7, new double[]{0, 3.5}, new double[]{3, 9}, new double[]{-2, 14}, new double[]{0, 26}), aku));
            case "belok tajam" -> s.orang.add(new Orang(jalur(6, 1.3, new double[]{0, 3.5}, new double[]{0, 10}, new double[]{8, 10}, new double[]{8, 18}, new double[]{-3, 18}, new double[]{-3, 28}), aku));
            case "mendekat" -> s.orang.add(new Orang(jalur(8, .9, new double[]{0, 5}, new double[]{0, -3}, new double[]{0, 6}), aku));
            case "orang lewat di depan" -> { s.orang.add(new Orang(jalur(6, .8, new double[]{0, 3.5}, new double[]{0, 20}), aku)); for (int i = 0; i < 4; i++) { double t0 = 10 + i * 8, z = 3.5 + (t0 + 2 - 6) * .8 - 1.2; int arah = i % 2 == 0 ? 1 : -1; s.orang.add(new Orang(jalur(t0, 1.2, new double[]{-4 * arah, z}, new double[]{4 * arah, z}, new double[]{12 * arah, z + 5}), warna(20 + i))); } }
            case "berpapasan" -> { s.orang.add(new Orang(jalur(6, 1.0, new double[]{0, 3.5}, new double[]{0, 24}), aku)); for (int i = 0; i < 3; i++) s.orang.add(new Orang(jalur(6 + i * 6, 1.0, new double[]{.35, 16 + i * 10}, new double[]{.35, -10}), warna(30 + i))); }
            case "orang berdiri di samping" -> { s.orang.add(new Orang(jalur(6, .8, new double[]{0, 3.5}, new double[]{0, 10}, new double[]{4, 16}), aku)); s.orang.add(new Orang(t -> new double[]{1.6, 6}, warna(40))); s.orang.add(new Orang(t -> new double[]{-1.4, 11}, warna(41))); }
            case "kaki ketutup meja" -> { s.orang.add(new Orang(jalur(6, .6, new double[]{0, 3.5}, new double[]{0, 8}), aku)); s.meja.add(new Meja(8, 26)); }
            case "hilang lalu balik" -> s.orang.add(new Orang(t -> t < 12 ? new double[]{0, 3.5} : t < 13.2 ? new double[]{(t - 12) * 5, 3.5 - (t - 12) * 3} : new double[]{6, -.1}, aku));
            case "deteksi jelek" -> { s.orang.add(new Orang(jalur(6, 1.0, new double[]{0, 3.5}, new double[]{0, 14}, new double[]{6, 20}, new double[]{6, 34}), aku)); s.gagal = .3; s.selang = 350; s.jeda = 350; }
            default -> throw new IllegalArgumentException(nama);
        }
        return s;
    }
    public static final String[] SEMUA = {"jalan pelan", "jalan normal", "belok tajam", "mendekat", "orang lewat di depan", "berpapasan", "orang berdiri di samping", "kaki ketutup meja", "hilang lalu balik", "deteksi jelek"};
}
