package id.naufal.tellotouch;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.WindowManager;
import android.widget.Button;
import id.naufal.tellotouch.core.*;
import id.naufal.tellotouch.fpv.FpvTransport;
import id.naufal.tellotouch.net.UdpTransport;
import id.naufal.tellotouch.ui.FlightView;
import id.naufal.tellotouch.video.TelloVideo;
import id.skom.siaran.Siaran;
import java.io.*;
import java.lang.reflect.Field;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

/**
 * Layar terbang asli melawan Tello tiruan: video H.264 lewat UDP masuk ke decoder Android, gambarnya disiarkan, lalu
 * drone diterbangkan dan dipulangkan dengan tombol RTH. Tanpa radio dan tanpa drone.
 * Argumen: ikuti=1 (tombol Ikuti dengan deteksi orang asli; perlu files/uji.h264 berisi video orang), suruh=1 (Gemini Live tiruan menyuruh drone; perlu web/server.mjs dengan GEMINI_ALAMAT_UJI), tanya=1 (tombol Tanya; perlu files/uji.h264 berisi video orang dan bus), kopilot=1 (uji kopilot bersuara, tanpa video; gema=1 juga menguji mikrofon, bahasa=en bila belum ada suara Indonesia), fpv=1 (protokol FPV), alamat dan kunci (server siaran), tahan=detik menunggu penonton sebelum terbang.
 */
public final class SiaranVideoInstrumentation extends Instrumentation {
    private final StringBuilder trace = new StringBuilder(); private Bundle args = new Bundle();
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); if (arguments != null) args = arguments; start(); }
    @Override public void onStart() {
        Bundle out = new Bundle(); int code = Activity.RESULT_OK;
        try { run(); out.putString("stream", "PASS\n" + trace); }
        catch (Throwable e) { StringWriter w = new StringWriter(); e.printStackTrace(new PrintWriter(w)); out.putString("stream", "FAIL " + w + "\n" + trace); code = Activity.RESULT_CANCELED; }
        finish(code, out);
    }
    private void catat(String s) { trace.append(s).append('\n'); Log.i("UJI", s); }
    private static Object baca(Object o, String nama) throws Exception { Field f = o.getClass().getDeclaredField(nama); f.setAccessible(true); return f.get(o); }
    private static void isi(Object o, String nama, Object nilai) throws Exception { Field f = o.getClass().getDeclaredField(nama); f.setAccessible(true); f.set(o, nilai); }
    private static void tunggu(String apa, long ms, BooleanSupplier ya) throws Exception { long akhir = SystemClock.uptimeMillis() + ms; while (!ya.getAsBoolean()) { if (SystemClock.uptimeMillis() > akhir) throw new AssertionError("terlalu lama: " + apa); Thread.sleep(50); } }
    private interface Kerja { void jalan() throws Exception; }
    private void utama(Kerja k) throws Exception { Throwable[] salah = {null}; runOnMainSync(() -> { try { k.jalan(); } catch (Throwable t) { salah[0] = t; } }); if (salah[0] != null) throw new Exception(salah[0]); }

    private void run() throws Exception {
        boolean fpv = "1".equals(args.getString("fpv")); String alamat = args.getString("alamat", ""), kunci = args.getString("kunci", ""); int tahan = Integer.parseInt(args.getString("tahan", "0"));
        getTargetContext().getSharedPreferences("siaran", 0).edit().putString("alamat", alamat).putString("kunci", kunci).commit();
        if (args.getString("bahasa") != null) utama(() -> isi(getTargetContext().getApplicationContext(), "asisten", new id.naufal.tellotouch.kopilot.Asisten(getTargetContext(), args.getString("bahasa"))));
        MainActivity layar = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        utama(() -> layar.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON));
        ControlSession session = (ControlSession) baca(layar, "session"); Siaran siaran = (Siaran) baca(layar, "siaran");
        tunggu("surface", 30000, () -> { try { Surface s = (Surface) baca(layar, "surface"); return s != null && s.isValid() && layar.hasWindowFocus() && !session.connecting(); } catch (Exception e) { return false; } });
        AtomicBoolean kirim = new AtomicBoolean(true);
        try (PretendTello drone = new PretendTello(fpv, SystemClock::elapsedRealtime)) {
            Transport link = fpv ? new FpvTransport(null, "127.0.0.1", drone.port(), FpvTransport.VIDEO_PORT) : new UdpTransport(null, "127.0.0.1", drone.port(), 0, 0);
            utama(() -> { isi(layar, "selectedReal", true); isi(layar, "fpvProtocol", fpv); if (fpv) isi(layar, "fpvTransport", link); if (!session.connect(link)) throw new AssertionError("tidak tersambung"); });
            tunggu("sambungan", 8000, () -> !session.connecting()); if (!session.policy.sdkReady()) throw new AssertionError(session.policy.note());
            if (link instanceof UdpTransport sdk) drone.statePort = sdk.boundStatePort();
            if ("1".equals(args.getString("kopilot"))) { kopilot(layar, session, drone); return; }
            TelloVideo[] video = {null}; int port = fpv ? FpvTransport.VIDEO_PORT : 11111;
            utama(() -> { video[0] = fpv ? new TelloVideo("127.0.0.1", port, (FpvTransport) link) : new TelloVideo("127.0.0.1", port); video[0].smooth(true); isi(layar, "video", video[0]); ((FlightView) baca(layar, "flightView")).video(video[0]); video[0].start(null, (Surface) baca(layar, "surface")); });
            Thread pengirim = new Thread(() -> kirimVideo(kirim, fpv, port), "video-tiruan"); pengirim.start();
            tunggu("video tampil", 20000, () -> video[0].lastFrame() > 0); Thread.sleep(1500); catat("video " + video[0].width() + "x" + video[0].height() + " " + video[0].fps() + " fps");

            if ("1".equals(args.getString("suruh"))) { suruh(layar, session, drone); return; }
            if ("1".equals(args.getString("ikuti"))) { ikuti(layar, session, drone); return; }
            if ("1".equals(args.getString("tanya"))) { tanya(layar, alamat, kunci); return; }
            if (!alamat.isEmpty()) {
                utama(siaran::mulai); JSONObject[] status = {null};
                tunggu("siaran tayang", 30000, () -> { runOnMainSync(() -> status[0] = siaran.status(true)); return status[0].optString("fase").equals("TAYANG") && !status[0].optString("pin").isEmpty(); });
                catat("SIARAN " + status[0].optString("tautan") + " PIN " + status[0].optString("pin")); Thread.sleep(tahan * 1000L);
            }
            utama(() -> ((Button) baca(layar, "arm")).performClick()); tunggu("kontrol aktif", 3000, session.policy::armed);
            utama(() -> { session.speed(40); ((Button) baca(layar, "takeoff")).performClick(); }); tunggu("terbang", 10000, () -> session.policy.phase() == FlightPolicy.Phase.FLYING);
            VgpsSession vgps = ((TelloApplication) layar.getApplication()).vgps; tunggu("H tersimpan", 6000, vgps::hasHome); catat(session.policy.note()); Thread.sleep(1000);
            tahanTombol(session, InputState.Key.W, 2500); tahanTombol(session, InputState.Key.E, 1500); tahanTombol(session, InputState.Key.W, 2000); tahanTombol(session, InputState.Key.A, 900);
            double mulai = Math.hypot(drone.n, drone.e); if (mulai < 3) throw new AssertionError("belum menjauh: " + mulai);
            utama(() -> ((Button) baca(layar, "rthButton")).performClick()); if (!vgps.active()) throw new AssertionError("RTH ditolak: " + session.policy.note());
            StringBuilder catatan = new StringBuilder(); tunggu("RTH selesai", 60000, () -> { String n = session.policy.note(); if (n.contains("H") && catatan.indexOf(n) < 0) catatan.append(n).append(" | "); return !vgps.active(); });
            Thread.sleep(800); double akhir = Math.hypot(drone.n, drone.e); catat(String.format(Locale.US, "RTH %s: dari %.1f m ke %.2f m. %s", fpv ? "FPV" : "SDK", mulai, akhir, catatan + session.policy.note()));
            if (akhir > 1.2) throw new AssertionError("RTH meleset " + akhir);
            if (fpv) tunggu("mendarat", 8000, () -> session.policy.phase() == FlightPolicy.Phase.GROUNDED);
            else { if (session.policy.phase() != FlightPolicy.Phase.FLYING || drone.landings != 0) throw new AssertionError("mode SDK harus hover"); utama(() -> ((Button) baca(layar, "land")).performClick()); tunggu("mendarat", 8000, () -> session.policy.phase() == FlightPolicy.Phase.GROUNDED); }
            if (!alamat.isEmpty()) { JSONObject[] s = {null}; runOnMainSync(() -> s[0] = siaran.status(false)); catat("siaran akhir: " + s[0]); if (!s[0].optString("fase").equals("TAYANG")) throw new AssertionError("siaran putus"); }
            catat("video akhir " + video[0].fps() + " fps"); if (SystemClock.elapsedRealtime() - video[0].lastFrame() > 1500) throw new AssertionError("video membeku");
        } finally { kirim.set(false); utama(() -> { siaran.berhenti("uji selesai"); layar.finish(); }); }
    }
    /** Tombol Ikuti di layar asli: orang di video dikenali model AI, dikunci bersama warna bajunya, dan stiknya sampai ke drone. */
    private void ikuti(MainActivity layar, ControlSession session, PretendTello drone) throws Exception {
        FollowController ikut = (FollowController) baca(layar, "follow"); Button tombol = (Button) baca(layar, "followButton"); VgpsSession vgps = ((TelloApplication) layar.getApplication()).vgps;
        utama(() -> ((Button) baca(layar, "arm")).performClick()); tunggu("kontrol aktif", 3000, session.policy::armed); utama(() -> { session.speed(40); ((Button) baca(layar, "takeoff")).performClick(); }); tunggu("terbang", 10000, () -> session.policy.phase() == FlightPolicy.Phase.FLYING && vgps.hasHome()); Thread.sleep(1200);
        utama(() -> ((id.naufal.tellotouch.ai.PeoplePipeline) baca(layar, "people")).active(true)); // di aplikasi dilakukan startVideo(); di sini videonya disuntikkan
        tahanTombol(session, InputState.Key.W, 1600); double arah = drone.yaw, n = drone.n, e = drone.e; long mulai = SystemClock.uptimeMillis(); utama(tombol::performClick); if (!ikut.active()) throw new AssertionError("Ikuti ditolak: " + session.policy.note());
        tunggu("orang terkunci", 25000, () -> ikut.state() == FollowController.State.TRACKING || !ikut.active()); if (!ikut.active()) throw new AssertionError(session.policy.note()); catat("terkunci setelah " + (SystemClock.uptimeMillis() - mulai) + " ms · " + ikut.status());
        int stik = 0, dilihat = 0; double jauh = 0; id.naufal.tellotouch.ai.PersonBox kotak = null; for (int i = 0; i < 60; i++) { Thread.sleep(100); Rc rc = session.output(); stik = Math.max(stik, Math.max(Math.abs(rc.pitch()), Math.abs(rc.yaw()))); if (rc.roll() != 0 || rc.throttle() != 0) throw new AssertionError("ikuti hanya boleh maju/mundur dan putar: " + rc); id.naufal.tellotouch.ai.PersonBox k = ikut.target(SystemClock.elapsedRealtime()); if (k != null) { kotak = k; dilihat++; } jauh = Math.max(jauh, Math.hypot(drone.n - n, drone.e - e)); }
        if (kotak == null || kotak.look() == null) throw new AssertionError("warna baju tidak terbaca"); catat(String.format(Locale.US, "kotak %.2f..%.2f x %.2f..%.2f, terlihat %d/60, stik terbesar %d, putar %.0f derajat, geser %.1f m · %s", kotak.left(), kotak.right(), kotak.top(), kotak.bottom(), dilihat, stik, Vps.wrap(drone.yaw - arah), jauh, ikut.status()));
        if (dilihat < 40) throw new AssertionError("sasaran sering hilang"); if (stik < 5 || Math.abs(Vps.wrap(drone.yaw - arah)) < 3 && jauh < .3) throw new AssertionError("drone tidak menanggapi");
        android.graphics.Bitmap g = getUiAutomation().takeScreenshot(); if (g != null) try (OutputStream o = new FileOutputStream(new File(getTargetContext().getFilesDir(), "ikuti.png"))) { g.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, o); }
        utama(tombol::performClick); if (ikut.active()) throw new AssertionError("tidak berhenti"); Thread.sleep(400); if (session.output().moving()) throw new AssertionError("stik belum nol: " + session.output()); catat("berhenti · " + session.policy.note());
        utama(() -> ((Button) baca(layar, "land")).performClick()); tunggu("mendarat", 8000, () -> session.policy.phase() == FlightPolicy.Phase.GROUNDED);
    }
    /** Tombol Suruh di layar asli. Naskahnya ada di server tiruan: maju 1, putar 90, tandai meja, maju 50 lalu berhenti, kiri 1, ke meja, status, pulang. */
    private void suruh(MainActivity layar, ControlSession session, PretendTello drone) throws Exception {
        id.naufal.tellotouch.suruh.SuruhDrone suruh = (id.naufal.tellotouch.suruh.SuruhDrone) baca(layar, "suruh"); Button tombol = (Button) baca(layar, "tombolSuruh"); VgpsSession vgps = ((TelloApplication) layar.getApplication()).vgps;
        utama(() -> ((Button) baca(layar, "arm")).performClick()); tunggu("kontrol aktif", 3000, session.policy::armed); utama(() -> ((Button) baca(layar, "takeoff")).performClick()); tunggu("terbang", 10000, () -> session.policy.phase() == FlightPolicy.Phase.FLYING && vgps.hasHome()); Thread.sleep(1200);
        utama(tombol::performClick); tunggu("Live tersambung", 25000, () -> suruh.tahap() == id.naufal.tellotouch.suruh.SuruhDrone.Tahap.MENDENGAR); catat("Live tersambung; tombol: " + tombol.getText());
        String lama = ""; double terjauh = 0; long akhir = SystemClock.uptimeMillis() + 75000; boolean pulang = false;
        while (SystemClock.uptimeMillis() < akhir) { String[] t = {""}; runOnMainSync(() -> t[0] = suruh.teks()); terjauh = Math.max(terjauh, Math.hypot(drone.n, drone.e)); if (!t[0].equals(lama)) { lama = t[0]; catat(String.format(Locale.US, "%s   [di %.2f, %.2f arah %.0f]", lama, drone.n, drone.e, drone.yaw)); } pulang |= lama.contains("pulang") && lama.startsWith("▶"); if (pulang && !vgps.active() && lama.contains("Sudah pulang")) break; Thread.sleep(80); }
        double jarak = Math.hypot(drone.n, drone.e); catat(String.format(Locale.US, "akhir %.2f m dari H, terjauh %.2f m", jarak, terjauh)); if (!pulang || jarak > 1.2 || terjauh > 4.5) throw new AssertionError("naskah tidak selesai dengan benar");
        // STOP di HP: di tengah gerakan, tanpa AI.
        java.lang.reflect.Method perintah = null; Object pelaksana = baca(suruh, "pelaksana"); utama(() -> ((id.naufal.tellotouch.suruh.Pelaksana) pelaksana).minta("x", "gerak", new JSONObject().put("arah", "maju").put("meter", 2), SystemClock.elapsedRealtime())); Thread.sleep(1200); boolean bergerak = session.output().moving(); utama(() -> { java.lang.reflect.Method m = MainActivity.class.getDeclaredMethod("onVoice", id.naufal.tellotouch.voice.VoiceCommand.Action.class, String.class); m.setAccessible(true); m.invoke(layar, id.naufal.tellotouch.voice.VoiceCommand.Action.STOP, "stop"); }); long t0 = SystemClock.uptimeMillis(); tunggu("stik nol", 1000, () -> !session.output().moving()); catat("STOP: bergerak " + bergerak + ", stik nol setelah " + (SystemClock.uptimeMillis() - t0) + " ms, " + session.policy.note()); if (!bergerak || session.autopilot() != null) throw new AssertionError("STOP tidak bekerja");
        utama(tombol::performClick); if (suruh.tahap() != id.naufal.tellotouch.suruh.SuruhDrone.Tahap.MATI) throw new AssertionError("tidak tertutup"); if (session.policy.phase() != FlightPolicy.Phase.FLYING) throw new AssertionError("menutup percakapan tidak boleh mendaratkan drone");
        kataStop();
    }
    /** Kata "stop" lewat pengenal suara asli di HP, dari suara tiruan; kalimat lain tidak boleh dianggap STOP. */
    private void kataStop() throws Exception {
        android.speech.tts.TextToSpeech[] t = {null}; int[] siap = {99}; utama(() -> t[0] = new android.speech.tts.TextToSpeech(getTargetContext(), s -> siap[0] = s)); tunggu("tts", 15000, () -> siap[0] != 99); utama(() -> t[0].setLanguage(Locale.US)); File f = new File(getTargetContext().getCacheDir(), "stop.wav");
        for (String k : new String[]{"stop", "Maju satu meter, lalu putar ke kanan.", "Siap, aku maju satu meter."}) {
            java.util.concurrent.CountDownLatch jadi = new java.util.concurrent.CountDownLatch(1); t[0].setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() { public void onStart(String i) { } public void onDone(String i) { jadi.countDown(); } public void onError(String i) { jadi.countDown(); } }); t[0].synthesizeToFile(k, new Bundle(), f, "x"); if (!jadi.await(20, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("sintesis lama");
            byte[] w = java.nio.file.Files.readAllBytes(f.toPath()); java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(w).order(java.nio.ByteOrder.LITTLE_ENDIAN); int laju = b.getInt(24), m = (int) ((w.length - 44) / 2 * 16000L / laju); ByteArrayOutputStream o = new ByteArrayOutputStream(); o.write(new byte[16000]); for (int i = 0; i < m; i++) { short x = b.getShort(44 + (int) ((long) i * laju / 16000) * 2); o.write(x); o.write(x >> 8); } o.write(new byte[32000]);
            List<String> dengar = Collections.synchronizedList(new ArrayList<>()); id.naufal.tellotouch.voice.VoiceControl[] v = {null}; utama(() -> { v[0] = new id.naufal.tellotouch.voice.VoiceControl(getTargetContext(), new id.naufal.tellotouch.voice.VoiceControl.Listener() { public void command(id.naufal.tellotouch.voice.VoiceCommand.Action a, String h) { dengar.add(a + ""); } public void status(String s) { } }); v[0].listenForStop(new ByteArrayInputStream(o.toByteArray())); });
            tunggu("pengenal", 30000, () -> v[0].listening()); tunggu("didengar", 30000, () -> !v[0].listening()); utama(v[0]::close); catat("\"" + k + "\" -> " + dengar); if (k.equals("stop") != dengar.contains("STOP")) throw new AssertionError(k + " -> " + dengar);
        } t[0].shutdown();
    }

    /** Tombol Tanya di layar asli: dengan server, dengan server mati, dan tanpa server sama sekali. */
    private void tanya(MainActivity layar, String alamat, String kunci) throws Exception {
        id.naufal.tellotouch.kopilot.Asisten asisten = ((TelloApplication) layar.getApplication()).asisten(); id.naufal.tellotouch.kopilot.TanyaKopilot tanya = (id.naufal.tellotouch.kopilot.TanyaKopilot) baca(layar, "tanya"); Button tombol = (Button) baca(layar, "tombolTanya");
        tunggu("mesin suara", 20000, () -> asisten.keadaan() != id.naufal.tellotouch.kopilot.SuaraKopilot.Keadaan.MENYIAPKAN); Thread.sleep(1500);
        if (!alamat.isEmpty()) {
            utama(tombol::performClick); if (tanya.tahap() != id.naufal.tellotouch.kopilot.TanyaKopilot.Tahap.MENDENGAR) throw new AssertionError("tidak mendengar: " + tanya.tahap()); Thread.sleep(1200); catat("tombol saat mendengar: " + tombol.getText() + " · " + layarTeks(layar));
            utama(tombol::performClick); catat("online: " + jawaban(asisten, tanya));
            id.naufal.tellotouch.kopilot.PotongSuara p = new id.naufal.tellotouch.kopilot.PotongSuara(); short[] nada = new short[32000]; for (int i = 0; i < nada.length; i++) nada[i] = (short) (8000 * Math.sin(i * .09)); p.terima(nada, nada.length);
            java.lang.reflect.Method pikir = tanya.getClass().getDeclaredMethod("pikir", byte[].class); pikir.setAccessible(true); utama(() -> pikir.invoke(tanya, (Object) p.wav())); catat("online dengan suara: " + jawaban(asisten, tanya));
            android.content.SharedPreferences s = getTargetContext().getSharedPreferences("siaran", 0); s.edit().putString("alamat", "http://127.0.0.1:9").commit(); utama(() -> pikir.invoke(tanya, (Object) null)); String mati = jawaban(asisten, tanya); catat("server mati: " + mati); if (!mati.contains("Server tidak terjangkau.") || !mati.contains("orang")) throw new AssertionError(mati);
            s.edit().putString("alamat", "").commit();
        }
        long mulai = SystemClock.uptimeMillis(); utama(tombol::performClick); String offline = jawaban(asisten, tanya); catat("tanpa server, " + (SystemClock.uptimeMillis() - mulai) + " ms: " + offline); if (!offline.contains("orang") || !offline.contains("bus")) throw new AssertionError(offline);
    }
    private String layarTeks(MainActivity layar) throws Exception { return String.valueOf(((android.widget.TextView) baca(layar, "teksKopilot")).getText()); }
    private String jawaban(id.naufal.tellotouch.kopilot.Asisten asisten, id.naufal.tellotouch.kopilot.TanyaKopilot tanya) throws Exception {
        tunggu("jawaban", 20000, () -> tanya.tahap() == id.naufal.tellotouch.kopilot.TanyaKopilot.Tahap.DIAM); String[] t = {""}; tunggu("diucapkan", 6000, () -> { runOnMainSync(() -> t[0] = asisten.teks()); return !t[0].isEmpty(); });
        String isi = t[0]; tunggu("selesai bicara", 40000, () -> { runOnMainSync(() -> t[0] = asisten.teks()); return t[0].isEmpty(); }); return isi;
    }

    /** Terbang, lalu buat keadaan yang harus diucapkan. Yang dinilai: kalimatnya muncul, dan suaranya benar-benar diputar sampai selesai. */
    private void kopilot(MainActivity layar, ControlSession session, PretendTello drone) throws Exception {
        id.naufal.tellotouch.kopilot.Asisten asisten = ((TelloApplication) layar.getApplication()).asisten(); utama(() -> asisten.aktif(true));
        tunggu("mesin suara", 20000, () -> asisten.keadaan() != id.naufal.tellotouch.kopilot.SuaraKopilot.Keadaan.MENYIAPKAN); catat("suara: " + asisten.rincian()); boolean bersuara = asisten.keadaan() == id.naufal.tellotouch.kopilot.SuaraKopilot.Keadaan.SIAP;
        List<String> ucapan = Collections.synchronizedList(new ArrayList<>()); AtomicBoolean pantau = new AtomicBoolean(true);
        Thread pemantau = new Thread(() -> { String lama = ""; long mulai = 0; boolean tadi = false; while (pantau.get()) { String[] t = {""}; boolean[] b = {false}; runOnMainSync(() -> { t[0] = asisten.teks(); b[0] = asisten.bicara(); }); long now = SystemClock.uptimeMillis();
            if (!t[0].isEmpty() && !t[0].equals(lama)) { ucapan.add(t[0]); mulai = now; catat("ucap: " + t[0]); } if (tadi && !b[0]) catat("   selesai setelah " + (now - mulai) + " ms"); lama = t[0]; tadi = b[0]; SystemClock.sleep(40); } }, "pemantau"); pemantau.start();
        java.util.function.BiFunction<String, Long, Boolean> dengar = (kata, ms) -> { long akhir = SystemClock.uptimeMillis() + ms; while (SystemClock.uptimeMillis() < akhir) { synchronized (ucapan) { for (String u : ucapan) if (u.contains(kata)) return true; } SystemClock.sleep(50); } return false; };
        try {
            Thread.sleep(500); utama(() -> ((Button) baca(layar, "arm")).performClick()); tunggu("kontrol aktif", 3000, session.policy::armed); utama(() -> { session.speed(40); ((Button) baca(layar, "takeoff")).performClick(); });
            wajib(dengar, "Drone terbang", 12000); wajib(dengar, "itik pulang tersimpan", 6000); Thread.sleep(3000);
            drone.lean = 12; wajib(dengar, "Angin terasa kencang", 9000); drone.lean = 0; Thread.sleep(3500);
            drone.battery = 34; wajib(dengar, "Baterai 34 persen. Mulai arahkan pulang.", 4000); Thread.sleep(3500);
            tahanTombol(session, InputState.Key.W, 3000); utama(() -> ((Button) baca(layar, "rthButton")).performClick()); wajib(dengar, "Pulang ke titik awal, jarak", 3000); Thread.sleep(800);
            utama(() -> { if (!"Batal RTH".contentEquals(((Button) baca(layar, "rthButton")).getText())) throw new AssertionError("label " + ((Button) baca(layar, "rthButton")).getText()); ((Button) baca(layar, "rthButton")).performClick(); }); wajib(dengar, "RTH dibatalkan. Kontrol di tangan kamu.", 7000);
            Thread.sleep(3500); drone.battery = 22; wajib(dengar, "Baterai 22 persen. Sebentar lagi", 5000); Thread.sleep(1500); drone.silent = true; wajib(dengar, "Data drone terputus", 6000); wajib(dengar, "Perintah mendarat sudah dikirim", 9000);
        } finally { pantau.set(false); pemantau.join(500); }
        if (bersuara && "1".equals(args.getString("gema"))) gema(asisten);
    }
    private static void wajib(java.util.function.BiFunction<String, Long, Boolean> dengar, String kata, long ms) { if (!dengar.apply(kata, ms)) throw new AssertionError("tidak diucapkan: " + kata); }

    /** Semua kalimat kopilot dengan suara HP yang sama diputar ke pengenal perintah: tidak satu pun boleh menjadi perintah. */
    private void gema(id.naufal.tellotouch.kopilot.Asisten asisten) throws Exception {
        String[] kalimat = {"Drone terbang, titik pulang tersimpan. Baterai 87 persen.", "Mendarat.", "Sampai di titik pulang. Drone mendarat.", "Baterai 20 persen. Drone mendarat sendiri.", "Sudah di darat. Baterai 54 persen, terbang 4 menit.", "Drone hanyut walau stik dilepas. Tahan, atau daratkan.",
                "Sampai di sekitar titik pulang. Rapikan posisi, lalu daratkan.", "Data drone terputus.", "Perintah mendarat sudah dikirim.", "Pendaratan belum pasti. Lihat dronenya, lalu tekan tombol mendarat lagi.", "Angin kencang. Turunkan ketinggian, atau pulang.", "Angin terasa kencang. Drone miring menahan posisi.",
                "Sinyal melemah. Jangan lebih jauh.", "Sinyal sangat lemah. Dekatkan drone sekarang.", "Sinyal bagus lagi.", "Gambar kamera berhenti. Kontrol masih tersambung.", "Pulang ke titik awal, jarak 18 meter.", "5 meter lagi.", "RTH dibatalkan. Kontrol di tangan kamu.", "RTH berhenti. Drone tidak maju, mungkin karena angin. Kendalikan manual.",
                "Baterai 35 persen. Mulai arahkan pulang. Jarak 18 meter dari titik pulang.", "Baterai 23 persen. Sebentar lagi drone mendarat sendiri di tempatnya.", "Titik pulang belum ada. RTH belum bisa dipakai.", "Posisi tidak terbaca. RTH belum aman.", "Motor dimatikan.", "Belum ada data dari drone."};
        android.speech.tts.TextToSpeech[] t = {null}; int[] siap = {99}; utama(() -> t[0] = new android.speech.tts.TextToSpeech(getTargetContext(), s -> siap[0] = s)); tunggu("tts", 15000, () -> siap[0] != 99);
        for (android.speech.tts.Voice v : t[0].getVoices()) if (asisten.rincian().endsWith(v.getName())) t[0].setVoice(v); t[0].setSpeechRate(1.1f); ByteArrayOutputStream pcm = new ByteArrayOutputStream(); File f = new File(getTargetContext().getCacheDir(), "gema.wav");
        byte[] kontrol = null; // pembanding: kata perintah dari suara yang sama memang harus terbaca
        for (int nomor = 0; nomor <= kalimat.length; nomor++) {
            String k = nomor < kalimat.length ? kalimat[nomor] : "landing"; int awal = pcm.size(); java.util.concurrent.CountDownLatch jadi = new java.util.concurrent.CountDownLatch(1); t[0].setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() { public void onStart(String i) { } public void onDone(String i) { jadi.countDown(); } public void onError(String i) { jadi.countDown(); } });
            t[0].synthesizeToFile(k, new Bundle(), f, "x"); if (!jadi.await(20, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("sintesis lama: " + k); byte[] w = java.nio.file.Files.readAllBytes(f.toPath()); java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(w).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int laju = b.getInt(24), kanal = b.getShort(22), n = (w.length - 44) / 2 / kanal, m = (int) (n * 16000L / laju); if (n < laju / 4) throw new AssertionError("suara kosong: " + k);
            for (int i = 0; i < m; i++) { short x = b.getShort(44 + (int) ((long) i * laju / 16000) * 2 * kanal); pcm.write(x); pcm.write(x >> 8); } pcm.write(new byte[32000]); // satu detik hening di antara kalimat
            if (nomor == kalimat.length) { byte[] b2 = pcm.toByteArray(); kontrol = Arrays.copyOfRange(b2, awal, b2.length); pcm.reset(); pcm.write(b2, 0, awal); }
        }
        List<String> perintah = Collections.synchronizedList(new ArrayList<>()), kabar = Collections.synchronizedList(new ArrayList<>()); id.naufal.tellotouch.voice.VoiceControl[] v = {null}; byte[] semua = pcm.toByteArray();
        utama(() -> { v[0] = new id.naufal.tellotouch.voice.VoiceControl(getTargetContext(), new id.naufal.tellotouch.voice.VoiceControl.Listener() { public void command(id.naufal.tellotouch.voice.VoiceCommand.Action a, String h) { perintah.add(a + " <- " + h); } public void status(String s) { kabar.add(s); } }); v[0].replay(new ByteArrayInputStream(semua)); });
        tunggu("pengenal suara", 60000, () -> v[0].listening() || kabar.stream().anyMatch(s -> s.contains("gagal"))); tunggu("semua kalimat didengar", 120000, () -> !v[0].listening()); List<String> salah = new ArrayList<>(perintah);
        byte[] kata = kontrol; utama(() -> v[0].replay(new ByteArrayInputStream(kata))); Thread.sleep(300); tunggu("pembanding", 20000, () -> !v[0].listening()); boolean terbaca = perintah.size() > salah.size(); utama(v[0]::close); t[0].shutdown();
        catat("gema: " + kalimat.length + " kalimat, " + semua.length / 32000 + " detik suara, perintah salah: " + salah + ", pembanding \"landing\" terbaca: " + terbaca); if (!salah.isEmpty()) throw new AssertionError("suara HP terbaca sebagai perintah: " + salah); if (!terbaca) throw new AssertionError("pembanding tidak terbaca, uji gema tidak berarti");
    }
    private void tahanTombol(ControlSession s, InputState.Key k, long ms) throws Exception { utama(() -> s.key("jari", k, true)); Thread.sleep(ms); utama(() -> s.key("jari", k, false)); Thread.sleep(450); }

    /** SDK: aliran mentah dipotong 1460 byte. FPV: tiap NAL bernomor, tiap potongan bernomor, potongan terakhir ditandai 0x80. */
    private void kirimVideo(AtomicBoolean jalan, boolean fpv, int port) {
        try (DatagramSocket s = new DatagramSocket(0, InetAddress.getByName("127.0.0.1")); InputStream in = new File(getTargetContext().getFilesDir(), "uji.h264").exists() ? new FileInputStream(new File(getTargetContext().getFilesDir(), "uji.h264")) : getContext().getAssets().open("tello-uji.h264")) {
            byte[] semua = in.readAllBytes(); List<byte[]> nal = new ArrayList<>(); int mulai = -1;
            for (int i = 0; i + 3 < semua.length; i++) if (semua[i] == 0 && semua[i + 1] == 0 && semua[i + 2] == 0 && semua[i + 3] == 1) { if (mulai >= 0) nal.add(Arrays.copyOfRange(semua, mulai, i)); mulai = i; i += 3; }
            nal.add(Arrays.copyOfRange(semua, mulai, semua.length)); InetSocketAddress ke = new InetSocketAddress("127.0.0.1", port); ByteArrayOutputStream unit = new ByteArrayOutputStream(); int nomor = 0; long berikut = SystemClock.uptimeMillis();
            while (jalan.get()) for (byte[] n : nal) {
                if (!jalan.get()) return; int jenis = n[4] & 31;
                if (fpv) for (int at = 0, k = 0; at < n.length; at += 1000, k++) { int len = Math.min(1000, n.length - at); byte[] p = new byte[len + 2]; p[0] = (byte) nomor; p[1] = (byte) (k | (at + len == n.length ? 0x80 : 0)); System.arraycopy(n, at, p, 2, len); s.send(new DatagramPacket(p, p.length, ke)); }
                nomor++; unit.write(n); if (jenis != 1 && jenis != 5) continue;
                byte[] u = unit.toByteArray(); unit.reset(); if (!fpv) for (int at = 0; at < u.length; at += 1460) { int len = Math.min(1460, u.length - at); s.send(new DatagramPacket(u, at, len, ke)); }
                berikut += 33; long tidur = berikut - SystemClock.uptimeMillis(); if (tidur > 0) Thread.sleep(tidur); else berikut = SystemClock.uptimeMillis();
            }
        } catch (Exception e) { catat("video tiruan berhenti: " + e); }
    }
}
