package id.zekken.moontopia.suara;

import id.naufal.tellotouch.ai.PersonBox;
import id.naufal.tellotouch.core.ControlSession;
import id.naufal.tellotouch.core.FollowController;
import id.naufal.tellotouch.core.Rc;
import id.naufal.tellotouch.core.SdkPosition;
import id.naufal.tellotouch.core.VgpsPilot;
import id.naufal.tellotouch.core.VgpsSession;
import id.naufal.tellotouch.core.Vps;
import id.zekken.moontopia.core.FlightInput;
import id.zekken.moontopia.core.NeoTelemetry;
import java.util.List;

/**
 * Posisi, RTH, ikuti orang, dan gerak terukur untuk Neo 1 mode Wi-Fi. Posisinya dijumlahkan dari kecepatan di paket status, sama
 * seperti Tello mode SDK, dan dirapikan GPS bila GPS terbukti cocok. Geraknya lewat {@link FlightInput}: kontrol harus aktif,
 * layar harus hidup, dan stik pilot selalu menang.
 * RTH bawaan Neo tidak dipakai: menurut manual DJI tidak tersedia saat Neo dikendalikan HP, dan ia naik ke 30 m dulu.
 * Tanpa Android, jadi bisa diuji dengan Neo tiruan. Semua dipanggil dari satu thread, waktu dari NeoClient.now().
 */
public final class NeoGerak implements Vps.Source {
    /** Neo lebih kencang dari Tello pada stik yang sama. */
    public static final int STIK = 20;
    private final FlightInput input; private final SdkPosition posisi = new SdkPosition(0); private final GpsNeo gps = new GpsNeo(); private final VgpsSession rumah = new VgpsSession(); private ControlSession.Autopilot auto; private boolean mengudara; private long statusPada; private String catatan = "";
    private final FollowController ikut = new FollowController(FollowController.Drone.NEO); private int naikCm; private VgpsPilot.Reason akhirRth; private boolean rthBaruSelesai;
    private final ControlSession.Autopilot pengikut = new ControlSession.Autopilot() {
        @Override public Rc command(long now) { Vps v = vps(); if (VgpsSession.fresh(v, now) && problem() == null) ikut.speed(v.atMs(), v.forward()); else ikut.speed(now, Double.NaN); ikut.home(jarakH()); return ikut.command(now); }
        @Override public void cancelled(String sebab) { ikut.stop(sebab); }
    };
    public NeoGerak(FlightInput input) { this.input = input; }

    /** Status terbaru dari Neo; boleh dipanggil berulang dengan paket yang sama. */
    public void amati(NeoTelemetry t, long now) {
        if (t != null && t.at != statusPada) {
            statusPada = t.at; ikut.yaw(t.at, t.yaw);
            if (t.speedPlausible()) { amati(t.motors || t.inAir, t.northDm, t.eastDm, t.yaw, (int) Math.round(t.height * 100), Math.hypot(t.pitch, t.roll), t.at); Vps v = posisi.vps(); if (mengudara && v != null) gps.amati(v.north(), v.east(), posisi.errorM(), t.latitude, t.longitude, t.gpsUsed && t.satellites >= GpsNeo.SATELIT && t.gpsLevel >= GpsNeo.MUTU, t.at); }
            else terbang(t.motors || t.inAir);
        }
        rumah.tick(vps(), mengudara, now);
    }
    /** Untuk simulator. */
    public void amati(boolean diUdara, int utaraDm, int timurDm, double arah, int tinggiCm, double miring, long pada) { terbang(diUdara); ikut.yaw(pada, arah); posisi.speeds(utaraDm, timurDm, arah, tinggiCm, miring, pada); rumah.tick(vps(), mengudara, pada); }
    private void terbang(boolean ya) { if (ya && !mengudara) { posisi.start(); gps.mulai(); } else if (!ya && mengudara) { posisi.stop(); hentikan(null); } mengudara = ya; }
    /** Hasil deteksi orang. @param pada saat gambarnya tampil. */
    public void lihat(List<PersonBox> yakin, List<PersonBox> samar, long pada, long now) { ikut.observe(yakin, samar, pada, now); }

    /** Panggil sekitar 20 kali per detik. @param siap sambungan dan data Neo layak untuk mengirim stik. */
    public void tick(boolean siap, long now) {
        double[] s = input.sent(); posisi.stick(new Rc(persen(s[0]), persen(s[1]), persen(s[2]), persen(s[3])), now);
        if (auto == null) return;
        if (input.pilotMoving(now)) { hentikan("Kontrol manual mengambil alih; gerakan dihentikan."); return; }
        if (!siap || !mengudara) { hentikan("Gerakan dihentikan: sambungan atau data Neo tidak siap."); return; }
        Rc rc = auto.command(now);
        if (auto instanceof VgpsPilot p && p.finished()) { String o = p.takeOutcome(); if (o != null) catatan = o; catatRth(p); auto = null; rumah.clearPilot(); }
        else if (auto == pengikut && !ikut.active()) { String o = ikut.takeEnded(); if (o != null) catatan = o; auto = null; }
        if (!input.autopilot(new double[]{rc.roll() / 100.0, rc.pitch() / 100.0, rc.throttle() / 100.0, rc.yaw() / 100.0}, now) && auto != null) hentikan("Gerakan dihentikan: kontrol terkunci atau layar tidak aktif.");
    }
    private static int persen(double v) { return (int) Math.round(v * 100); }

    /** Pulang ke sekitar titik lepas landas lalu diam di sana; pilot yang mendaratkan. @return alasan penolakan atau null. */
    public String pulang(long now) { try { jalankan(rumah.startRth(this, naikCm, false, STIK, now)); return null; } catch (IllegalStateException e) { return !rumah.hasHome() ? "Titik lepas landas belum terbaca, jadi belum bisa pulang sendiri." : e.getMessage(); } }
    /** @return alasan penolakan atau null. */
    public String ikuti(long now) { if (!mengudara) return "Terbangkan drone dulu."; if (!ikut.hasYaw(now)) return "Arah drone belum terbaca. Tunggu sebentar, lalu coba lagi."; jalankan(pengikut); ikut.start(now); return null; }
    public boolean sedangPulang() { return auto instanceof VgpsPilot p && p.isRth(); }
    public boolean mengikuti() { return auto == pengikut; }
    public FollowController ikut() { return ikut; }
    /** RTH naik dulu setinggi ini (cm), atau 0 untuk tetap di ketinggian sekarang. */
    public void naikDulu(int cm) { naikCm = Math.max(0, Math.min(1000, cm)); }
    public int naikDulu() { return naikCm; }
    /** Yang sedang dikerjakan drone sendiri, untuk layar; kosong bila tidak ada. */
    public String kegiatan() { return auto instanceof VgpsPilot p ? p.status() : auto == pengikut ? ikut.status() : ""; }
    private void catatRth(VgpsPilot p) { if (p.isRth()) { akhirRth = p.reason(); rthBaruSelesai = true; } }
    /** Sebab RTH terakhir selesai, dibaca sekali; null bila belum ada yang baru. */
    public VgpsPilot.Reason ambilAkhirRth() { if (!rthBaruSelesai) return null; rthBaruSelesai = false; return akhirRth; }

    public void jalankan(ControlSession.Autopilot langkah) { VgpsPilot baru = langkah instanceof VgpsPilot p ? p : null; ControlSession.Autopilot lama = auto; auto = null; if (lama != null) { lama.cancelled(null); if (lama instanceof VgpsPilot p) { catatRth(p); if (baru == null) rumah.clearPilot(); } } auto = langkah; catatan = ""; }
    /** @param sebab untuk pilot; null bila gerakannya diganti atau disuruh berhenti. */
    public void hentikan(String sebab) { ControlSession.Autopilot a = auto; auto = null; if (sebab != null) catatan = sebab; if (a != null) { a.cancelled(sebab); if (a instanceof VgpsPilot p) { catatRth(p); rumah.clearPilot(); } } }
    public ControlSession.Autopilot auto() { return auto; }
    public String catatan() { return catatan; }
    public boolean mengudara() { return mengudara; }
    public VgpsSession rumah() { return rumah; }
    public double jarakH() { Vps v = vps(); return v == null || !rumah.hasHome() ? Double.NaN : v.distanceTo(rumah.homeN(), rumah.homeE()); }

    @Override public Vps vps() { Vps p = posisi.vps(); return p == null ? null : new Vps(p.north() + gps.geserN(), p.east() + gps.geserE(), p.vNorth(), p.vEast(), p.yawDeg(), p.heightCm(), p.valid(), p.atMs()); }
    @Override public boolean estimated() { return true; }
    @Override public double errorM() { return gps.galat(posisi.errorM(), statusPada); }
    @Override public String problem() { return posisi.problem(); }
    @Override public double tiltDeg() { return posisi.tiltDeg(); }
    @Override public void hold(boolean value) { posisi.hold(value); }
    public String diagnostics() { return posisi.diagnostics() + " gps=" + gps.keadaan(); }
}
