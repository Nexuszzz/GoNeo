package id.zekken.moontopia.suara;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.widget.Toast;
import id.naufal.tellotouch.core.FlightPolicy.Phase;
import id.naufal.tellotouch.core.VgpsPilot;
import id.naufal.tellotouch.core.VgpsSession;
import id.naufal.tellotouch.kopilot.Asisten;
import id.naufal.tellotouch.kopilot.Kopilot;
import id.naufal.tellotouch.kopilot.SuaraKopilot;
import id.naufal.tellotouch.kopilot.TanyaKopilot;
import id.naufal.tellotouch.suruh.Pelaksana;
import id.naufal.tellotouch.suruh.SuruhDrone;
import id.naufal.tellotouch.voice.VoiceCommand;
import id.naufal.tellotouch.voice.VoiceControl;
import id.zekken.moontopia.ControlService;
import id.zekken.moontopia.core.NeoBattery;
import id.zekken.moontopia.core.NeoClient;
import id.zekken.moontopia.core.NeoTelemetry;
import id.zekken.moontopia.core.RcN3Sticks;
import java.io.InputStream;
import org.json.JSONException;
import org.json.JSONObject;

/** Kopilot, Tanya, dan Suruh di layar Neo 1. Otaknya sama dengan Tello; yang beda hanya sumber data dan jalan ke stik. Thread utama. */
public final class SuaraNeo implements AutoCloseable {
    public interface Layar { /** Permukaan video, atau null bila gambarnya tidak segar. */ Surface gambar(); int lebar(); int tinggi(); boolean tampil(); void kabar(String isi); void foto(); }
    public static final int IZIN_SURUH = 61, IZIN_TANYA = 62;
    private final Activity activity; private final ControlService s; private final Layar layar; private final Handler utama = new Handler(Looper.getMainLooper());
    private final Asisten asisten; private final TanyaKopilot tanya; private final SuruhDrone suruh; private final VoiceControl telinga; private final KendaliNeo kendali; private int sinyal;

    public SuaraNeo(Activity activity, ControlService s, Layar layar) {
        this.activity = activity; this.s = s; this.layar = layar; kendali = new KendaliNeo(new Neo(), s.gerak); asisten = new Asisten(activity, "id", false);
        telinga = new VoiceControl(activity, new VoiceControl.Listener() { public void command(VoiceCommand.Action a, String kata) { if (a == VoiceCommand.Action.STOP) suruh().stop(); } public void status(String isi) { Log.i("SURUH", isi); } });
        tanya = new TanyaKopilot(activity, asisten, new TanyaKopilot.Layar() { public Surface gambar() { return layar.gambar(); } public int lebar() { return layar.lebar(); } public int tinggi() { return layar.tinggi(); } public JSONObject data() throws JSONException { return dataTanya(); } public void mikrofon(boolean dipakai) { } public void berubah(TanyaKopilot.Tahap t) { } });
        suruh = new SuruhDrone(activity, new SuruhDrone.Layar() {
            public Pelaksana.Kendali kendali() { return kendali; }
            public Surface gambar() { return layar.gambar(); } public int lebar() { return layar.lebar(); } public int tinggi() { return layar.tinggi(); }
            public void dengarStop(InputStream mikrofon) { if (mikrofon != null) telinga.listenForStop(mikrofon); else telinga.stop(); }
            public boolean stopSiap() { return telinga.listening(); }
            public void pesan(String isi) { layar.kabar(isi); s.log("SUARA", isi); }
            public void berubah(SuruhDrone.Tahap t) { asisten.hanyaDarurat(t != SuruhDrone.Tahap.MATI); }
        });
        asisten.mikrofon(suruh::hpBicara); utama.post(denyut);
    }
    private SuruhDrone suruh() { return suruh; }

    // ---------------------------------------------------------------- tombol
    public void suruhDitekan() {
        if (suruh.tahap() != SuruhDrone.Tahap.MATI) { suruh.tekan(); return; }
        if (s.o4Mode) { layar.kabar("Di mode RC-N3 drone dikendalikan remote. Suruh hanya bisa di mode Wi-Fi atau Simulator."); return; }
        if (!suruh.diatur()) { layar.kabar("Atur server dulu di Menu, bagian Siaran online"); return; }
        if (!izin(IZIN_SURUH)) return; if (tanya.tahap() != TanyaKopilot.Tahap.DIAM) tanya.batal(); suruh.tekan();
    }
    public void tanyaDitekan() { if (suruh.tahap() != SuruhDrone.Tahap.MATI) { layar.kabar("Lagi tersambung. Langsung tanya saja."); return; } if (!asisten.aktif()) asisten.aktif(true); if (tanya.online() && !s.inFlight() && !izin(IZIN_TANYA)) return; tanya.tekan(); }
    public void kopilotDitekan() { asisten.aktif(!asisten.aktif()); if (asisten.aktif()) asisten.lapor(); }
    public void laporanDitekan() { if (!asisten.aktif()) asisten.aktif(true); asisten.lapor(); }
    /** Halaman unduh suara Indonesia milik Google; hanya di darat karena layar ini kehilangan fokus. */
    public void pasangSuara() {
        if (s.inFlight() || s.neo.input.enabled()) { layar.kabar("Mendarat dan kunci kontrol dulu"); return; }
        for (Intent buka : new Intent[]{new Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).setPackage("com.google.android.tts"), new Intent("com.android.settings.TTS_SETTINGS")})
            try { activity.startActivity(buka); Toast.makeText(activity, "Pilih Indonesia, lalu unduh", Toast.LENGTH_LONG).show(); return; } catch (RuntimeException e) { Log.w("KOPILOT", "Halaman suara tidak bisa dibuka", e); }
        layar.kabar("Buka Pengaturan HP, cari Text-to-speech, lalu unduh suara Indonesia");
    }
    private boolean izin(int kode) {
        if (activity.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true;
        if (s.inFlight() || s.neo.input.enabled()) layar.kabar("Mendarat dan kunci kontrol dulu untuk memberi izin mikrofon"); else activity.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, kode); return false;
    }
    public void hasilIzin(int kode, boolean diberi) { if (kode == IZIN_SURUH && diberi) suruhDitekan(); if (kode == IZIN_TANYA) tanya.tekan(); }

    // ---------------------------------------------------------------- layar
    /** Layar ditinggal: percakapan ditutup dan HP berhenti bicara. */
    public void diam() { suruh.matikan(null); tanya.batal(); asisten.diam(); }
    public void tampilLagi() { if (asisten.keadaan() == SuaraKopilot.Keadaan.BELUM_ADA_SUARA) asisten.cariSuara(); }
    public JSONObject status() throws JSONException {
        String teks = asisten.teks(); if (teks.isEmpty()) teks = suruh.teks(); if (teks.isEmpty()) teks = switch (tanya.tahap()) { case DIAM -> ""; case MENDENGAR -> "Mendengarkan… tekan Kirim kalau sudah."; case BERPIKIR -> "Sebentar, aku lihat dulu…"; };
        return new JSONObject().put("suruh", suruh.tahap().name()).put("tanya", tanya.tahap().name()).put("teks", teks).put("kopilot", asisten.aktif()).put("mesin", asisten.keadaan().name()).put("online", tanya.online());
    }
    private final Runnable denyut = new Runnable() { public void run() { utama.postDelayed(this, 100); suruh.denyut(); if (!layar.tampil() || (kali++ & 1) != 0) return; try { kabarRth(); asisten.denyut(kondisi()); } catch (RuntimeException e) { Log.w("KOPILOT", "Dilewati: " + e.getClass().getSimpleName()); } } private int kali; };
    private boolean rthTadi;
    /** RTH dari tombol maupun suara diumumkan sekali saat mulai dan sekali saat selesai. */
    private void kabarRth() {
        VgpsPilot.Reason akhir = s.gerak.ambilAkhirRth(); boolean kini = s.gerak.sedangPulang(); if (akhir != null && rthTadi) { asisten.rthSelesai(akhir, false, fase()); rthTadi = false; }
        if (kini && !rthTadi) asisten.rthMulai(s.gerak.jarakH()); rthTadi = kini;
    }
    /** Tombol RTH. */
    public void rthDitekan() { if (s.gerak.sedangPulang()) { s.hentikanSendiri("RTH dibatalkan. Drone diam."); return; } String tolak = s.pulang(); if (tolak != null) { layar.kabar(tolak); asisten.rthDitolak(tolak); } }
    /** Tombol Ikuti. */
    public void ikutiDitekan() { String tolak = s.ikuti(!s.gerak.mengikuti()); if (tolak != null) layar.kabar(tolak); }
    @Override public void close() { diam(); utama.removeCallbacks(denyut); suruh.close(); tanya.close(); telinga.close(); asisten.close(); }

    // ---------------------------------------------------------------- data
    private NeoTelemetry telemetri() { return s.demo ? null : s.o4Mode ? s.rcn3 == null ? null : s.rcn3.lastTelemetry() : s.neo.telemetry(); }
    private boolean segar() { if (s.demo) return true; NeoTelemetry t = telemetri(); long n = NeoClient.now(); return t != null && (s.o4Mode ? t.fresh(n) : t.freshForControl(n)); }
    /** Persen, atau -1 bila Neo belum mengirimnya. */
    private int baterai() { if (s.demo) return 90; NeoBattery b = s.o4Mode ? s.rcn3 == null ? null : s.rcn3.lastBattery() : s.neo.battery(); return b != null && b.fresh(NeoClient.now()) ? b.percent : -1; }
    private double tinggi() { NeoTelemetry t = telemetri(); return s.demo ? s.tinggiSimulator() : t == null ? 0 : t.height; }
    private Phase fase() { if (!s.o4Mode) return kendali.fase(); NeoTelemetry t = telemetri(); return t != null && (t.inAir || t.motors) ? Phase.FLYING : Phase.GROUNDED; }
    private JSONObject dataTanya() throws JSONException {
        JSONObject o = new JSONObject().put("keadaan", !segar() ? "belum tersambung" : switch (fase()) { case FLYING, TAKING_OFF -> "terbang"; case LANDING -> "mendarat"; default -> "di darat"; }); if (s.demo) o.put("simulator", true);
        if (segar()) { int b = baterai(); if (b >= 0) o.put("baterai", b); o.put("tinggi", tinggi()); double j = s.gerak.jarakH(), sisa = asisten.sisaMenit(); if (!s.o4Mode && !Double.isNaN(j)) o.put("jarakPulang", j); if (!Double.isNaN(sisa)) o.put("sisaMenit", sisa); } if (sinyal < 0) o.put("sinyalDbm", sinyal); return o;
    }
    private Kopilot.Kondisi kondisi() {
        long now = SystemClock.elapsedRealtime(); NeoTelemetry t = telemetri(); sinyal = s.demo || s.o4Mode ? 0 : asisten.sinyal(s.jaringanNeo()); double[] stik = new double[4]; if (s.o4Mode) { RcN3Sticks.Sample r = s.rcn3 == null ? null : s.rcn3.lastSticks(); if (r != null) stik = new double[]{r.roll, r.pitch, r.throttle, r.yaw}; } else stik = s.neo.input.sent();
        boolean diam = true; for (double v : stik) diam &= Math.abs(v) < .03; boolean laju = t != null && t.speedPlausible();
        boolean sendiri = !s.o4Mode, adaH = sendiri && s.gerak.rumah().hasHome();
        return new Kopilot.Kondisi(now, fase(), segar(), baterai(), tinggi(), 0, sendiri, adaH, sendiri && VgpsSession.fresh(s.gerak.vps(), NeoClient.now()), adaH ? s.gerak.jarakH() : Double.NaN, VgpsSession.ESTIMATED_RANGE_M, sinyal, t == null ? Double.NaN : Math.hypot(t.pitch, t.roll), laju ? Math.hypot(t.northDm, t.eastDm) / 10 : Double.NaN, false, diam, s.gerak.auto() != null, -1);
    }
    private final class Neo implements KendaliNeo.Neo {
        public boolean kontrolAktif() { return !s.o4Mode && s.neo.input.enabled() && (s.demo || s.neo.controlReady()); }
        public boolean dataSegar() { return segar(); } public int baterai() { return SuaraNeo.this.baterai(); } public double tinggi() { return SuaraNeo.this.tinggi(); } public boolean mendaratSedang() { return s.mendaratSedang(); } public boolean adaKamera() { return layar.gambar() != null; } public long now() { return NeoClient.now(); }
        public void netral() { s.neutral(); } public void mendarat() { s.flight(2); }
        public String lepasLandas() { s.flight(1); String c = s.commandStatus; return c != null && (c.startsWith("Takeoff diblokir") || c.startsWith("Aktifkan kontrol")) ? c : null; }
        public String foto() { layar.foto(); return null; }
        public String ikuti(boolean nyala) { return s.ikuti(nyala); } public String pulang() { return s.pulang(); }
    }
}
