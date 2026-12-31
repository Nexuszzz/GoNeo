package id.naufal.tellotouch.suruh;

import id.naufal.tellotouch.core.ControlSession;
import id.naufal.tellotouch.core.Rc;
import id.naufal.tellotouch.core.Vps;
import java.util.Locale;

/**
 * Satu gerakan pendek yang diukur: geser sekian meter, naik/turun, atau putar sekian derajat, lalu diam.
 * Jaraknya diukur dari perpindahan yang dilaporkan drone, bukan dari lamanya stik. Arahnya selalu menurut badan drone, jadi
 * tetap benar walau arah kerangka posisinya belum dikenali. Stik pilot, Hover, dan Land menghentikannya (ControlSession).
 */
public final class LangkahPilot implements ControlSession.Autopilot {
    enum Jenis { GESER, TINGGI, PUTAR }
    static final double KP = 28, KD = 26, DEKAT_M = .12, NAIK_PER_S = 70; static final int RC_MIN = 12, RC_PUTAR = 45, RC_TINGGI = 35; static final long BASI_MS = 800, HILANG_MS = 1500, TENANG_MS = 250, DIAM_MS = 2000; static final double DIAM_M = .08;
    private final Vps.Source sumber; private final Jenis jenis; private final double maju, kanan, target; private final int rc;
    private boolean mulai, selesai, berhasil; private double n0, e0, tinggi0, arahLalu, terputar, stik; private long mulaiPada, lalu, hilangSejak = -1, pasSejak = -1, dorongSejak = -1; private double jarakDorong; private String hasil = "";

    private LangkahPilot(Vps.Source sumber, Jenis jenis, double maju, double kanan, double target, int rc) { this.sumber = sumber; this.jenis = jenis; this.maju = maju; this.kanan = kanan; this.target = target; this.rc = rc; }
    /** @param maju dan @param kanan arah menurut badan drone, salah satunya 1 atau -1. */
    static LangkahPilot geser(Vps.Source s, double maju, double kanan, double meter, int rc) { return new LangkahPilot(s, Jenis.GESER, maju, kanan, meter, rc); }
    static LangkahPilot tinggi(Vps.Source s, double meter) { return new LangkahPilot(s, Jenis.TINGGI, 0, 0, meter * 100, RC_TINGGI); }
    static LangkahPilot putar(Vps.Source s, double derajat) { return new LangkahPilot(s, Jenis.PUTAR, 0, 0, derajat, RC_PUTAR); }

    public synchronized boolean selesai() { return selesai; }
    public synchronized boolean berhasil() { return berhasil; }
    public synchronized String hasil() { return hasil; }
    @Override public synchronized void cancelled(String reason) { if (!selesai) akhir(false, "dihentikan" + (reason != null && reason.contains("manual") ? " karena pilot memegang stik" : "")); }

    @Override public synchronized Rc command(long now) {
        if (selesai) return Rc.ZERO;
        Vps v = sumber.vps(); double dt = lalu == 0 ? .05 : Math.max(0, Math.min(.2, (now - lalu) / 1000.0)); lalu = now;
        if (v == null || !v.valid() || now - v.atMs() > BASI_MS) { if (hilangSejak < 0) hilangSejak = now; stik = 0; if (now - hilangSejak > HILANG_MS) akhir(false, "berhenti karena posisi drone tidak terbaca"); return Rc.ZERO; }
        hilangSejak = -1;
        if (!mulai) { mulai = true; mulaiPada = now; n0 = v.north(); e0 = v.east(); tinggi0 = v.heightCm(); arahLalu = v.yawDeg(); }
        double laju = Math.hypot(v.vNorth(), v.vEast());
        switch (jenis) {
            case GESER -> {
                double jarak = Math.hypot(v.north() - n0, v.east() - e0), sisa = target - jarak;
                if (sisa <= DEKAT_M) { stik = 0; if (laju < .2 && tahan(now)) akhir(true, String.format(Locale.US, "selesai, bergeser %.1f meter", jarak)); return Rc.ZERO; }
                pasSejak = -1; if (now - mulaiPada > 6000 + target * 6000) { akhir(false, String.format(Locale.US, "tidak sampai, baru bergeser %.1f meter; mungkin tertahan angin", jarak)); return Rc.ZERO; }
                // Sudah didorong tapi angkanya diam: posisinya beku atau drone tertahan. Berhenti sebelum terlanjur jauh.
                if (dorongSejak < 0 || jarak > jarakDorong + DIAM_M) { dorongSejak = now; jarakDorong = jarak; } else if (stik >= RC_MIN && now - dorongSejak > DIAM_MS) { akhir(false, String.format(Locale.US, "dihentikan: drone tidak terbaca bergerak, baru %.1f meter", jarak)); return Rc.ZERO; }
                double mau = Math.max(-RC_MIN, Math.min(rc, KP * sisa - KD * laju)); if (mau >= 0 && mau < RC_MIN && laju < .15) mau = RC_MIN; // stik terlalu kecil diabaikan drone
                stik = mau > stik ? Math.min(mau, stik + NAIK_PER_S * dt) : mau;
                return new Rc((int) Math.round(kanan * stik), (int) Math.round(maju * stik), 0, 0);
            }
            case TINGGI -> {
                double sisa = tinggi0 + target - v.heightCm();
                if (Math.abs(sisa) <= 10) { if (tahan(now)) akhir(true, String.format(Locale.US, "selesai, tinggi sekarang %.1f meter", v.heightCm() / 100.0)); return Rc.ZERO; }
                pasSejak = -1; if (now - mulaiPada > 5000 + Math.abs(target) * 60) { akhir(false, String.format(Locale.US, "tidak sampai, tinggi sekarang %.1f meter", v.heightCm() / 100.0)); return Rc.ZERO; }
                double mau = Math.max(-rc, Math.min(rc, sisa * .6)); if (Math.abs(mau) < 15) mau = Math.copySign(15, mau); stik += Math.max(-NAIK_PER_S * dt, Math.min(NAIK_PER_S * dt, mau - stik));
                return new Rc(0, 0, (int) Math.round(stik), 0);
            }
            default -> {
                terputar += Vps.wrap(v.yawDeg() - arahLalu); arahLalu = v.yawDeg(); double sisa = target - terputar;
                if (Math.abs(sisa) < 5) { stik = 0; if (tahan(now)) akhir(true, String.format(Locale.US, "selesai, berputar %.0f derajat ke %s", Math.abs(terputar), terputar >= 0 ? "kanan" : "kiri")); return Rc.ZERO; }
                pasSejak = -1; if (now - mulaiPada > 5000 + Math.abs(target) * 60) { akhir(false, String.format(Locale.US, "tidak sampai, baru berputar %.0f derajat", Math.abs(terputar))); return Rc.ZERO; }
                double mau = Math.max(-rc, Math.min(rc, sisa * 1.1)); if (Math.abs(mau) < 12) mau = Math.copySign(12, mau); stik += Math.max(-NAIK_PER_S * 2 * dt, Math.min(NAIK_PER_S * 2 * dt, mau - stik));
                return new Rc(0, 0, 0, (int) Math.round(stik));
            }
        }
    }
    private boolean tahan(long now) { if (pasSejak < 0) pasSejak = now; return now - pasSejak >= TENANG_MS; }
    private void akhir(boolean ok, String isi) { selesai = true; berhasil = ok; hasil = isi; }
}
