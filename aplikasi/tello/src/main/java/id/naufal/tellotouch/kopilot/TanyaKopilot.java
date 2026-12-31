package id.naufal.tellotouch.kopilot;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.view.Surface;
import id.naufal.tellotouch.ai.BendaTerlihat;
import id.naufal.tellotouch.ai.PersonDetector;
import id.naufal.tellotouch.video.SurfaceFrames;
import id.skom.siaran.Penanya;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Tanya jawab dengan kopilot. Ada internet: gambar, suara pertanyaan, dan data terbang ke Gemini lewat server siaran.
 * Tidak ada: model kamera di HP menyebut benda yang terlihat. Jawabannya hanya diucapkan; tidak pernah menjadi perintah.
 * Semua panggilan dari thread utama.
 */
public final class TanyaKopilot implements AutoCloseable {
    public enum Tahap { DIAM, MENDENGAR, BERPIKIR }
    static final String BAWAAN = "Kamu lihat apa?";
    public interface Layar {
        /** Permukaan video yang sedang tampil, atau null bila tidak ada gambar baru. */ Surface gambar();
        int lebar(); int tinggi();
        /** Data terbang untuk Gemini; hanya angka dan keadaan. */ JSONObject data() throws JSONException;
        /** Mikrofon perintah suara dilepas selama pertanyaan direkam. */ void mikrofon(boolean dipakaiTanya);
        void berubah(Tahap tahap);
    }
    private final Context context; private final Asisten asisten; private final Penanya penanya; private final Layar layar; private final Handler utama = new Handler(Looper.getMainLooper());
    private final SurfaceFrames salinan = new SurfaceFrames(); private final ExecutorService kerja = Executors.newSingleThreadExecutor(r -> new Thread(r, "tanya-kopilot"));
    private Tahap tahap = Tahap.DIAM; private int giliran; private volatile boolean kirimSekarang; private boolean ditutup;

    public TanyaKopilot(Context c, Asisten asisten, Layar layar) { context = c.getApplicationContext(); this.asisten = asisten; this.layar = layar; penanya = new Penanya(context); }
    public Tahap tahap() { return tahap; }
    public boolean online() { return penanya.diatur(); }

    /** Tekan sekali untuk bertanya, sekali lagi untuk langsung mengirim. Saat sedang berpikir: batal. */
    public void tekan() {
        if (ditutup) return;
        switch (tahap) {
            case DIAM -> { if (penanya.diatur() && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) dengar(); else pikir(null); }
            case MENDENGAR -> kirimSekarang = true;
            case BERPIKIR -> batal();
        }
    }
    public void batal() { giliran++; kirimSekarang = true; penanya.batal(); if (tahap == Tahap.MENDENGAR) lepasMikrofon(); ubah(Tahap.DIAM); }
    private void ubah(Tahap t) { if (tahap != t) { tahap = t; layar.berubah(t); } }
    private void lepasMikrofon() { asisten.mendengar(false); layar.mikrofon(false); }

    @SuppressLint("MissingPermission") // diperiksa di tekan()
    private void dengar() {
        int ini = ++giliran; kirimSekarang = false; penanya.bersiap(); asisten.mendengar(true); layar.mikrofon(true); ubah(Tahap.MENDENGAR);
        kerja.execute(() -> {
            PotongSuara suara = new PotongSuara(); AudioRecord mic = null; boolean terbuka = false;
            try {
                int buffer = Math.max(AudioRecord.getMinBufferSize(PotongSuara.LAJU, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), PotongSuara.LAJU / 2);
                mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, PotongSuara.LAJU, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buffer); mic.startRecording(); terbuka = mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING;
                short[] potong = new short[PotongSuara.LAJU / 20]; long sampai = SystemClock.elapsedRealtime() + PotongSuara.MAKS_MS + 1000;
                while (terbuka && !kirimSekarang && SystemClock.elapsedRealtime() < sampai) { int n = mic.read(potong, 0, potong.length); if (n < 0) break; if (n > 0 && suara.terima(potong, n)) break; }
            } catch (RuntimeException e) { Log.w("KOPILOT", "Mikrofon tanya gagal: " + e.getMessage()); }
            finally { if (mic != null) { try { if (terbuka) mic.stop(); } catch (RuntimeException sudahBerhenti) { } mic.release(); } }
            byte[] wav = suara.adaSuara() ? suara.wav() : null; // tidak ada suara: anggap bertanya "kamu lihat apa?"
            utama.post(() -> { if (ditutup || ini != giliran) return; lepasMikrofon(); pikir(wav); });
        });
    }

    private void pikir(byte[] wav) {
        int ini = ++giliran; ubah(Tahap.BERPIKIR); Surface s = layar.gambar();
        if (s == null || !salinan.request(s, 640, Math.max(2, Math.round(640f * layar.tinggi() / Math.max(1, layar.lebar()))), (gambar, galat) -> { if (ditutup || ini != giliran) { salinan.release(gambar); return; } olah(ini, wav, gambar); })) olah(ini, wav, null);
    }
    private void olah(int ini, byte[] wav, Bitmap gambar) {
        // Jawaban offline disiapkan bersamaan, jadi langsung ada bila internet gagal.
        String[] lokal = {null}; Runnable[] menunggu = {null}; boolean online = penanya.diatur();
        kerja.execute(() -> {
            String lihat;
            if (online) { // dikirim dulu; mengenali benda di HP menyusul sambil menunggu jawaban
                String foto = null; if (gambar != null) { ByteArrayOutputStream o = new ByteArrayOutputStream(); gambar.compress(Bitmap.CompressFormat.JPEG, 80, o); foto = Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP); }
                String siap = foto; utama.post(() -> kirim(ini, wav, siap, lokal, menunggu));
            }
            if (gambar == null) lihat = "Belum ada gambar dari kamera.";
            else {
                try (PersonDetector d = new PersonDetector(context)) { lihat = BendaTerlihat.kalimat(d.objects(gambar)); } catch (java.io.IOException | RuntimeException | UnsatisfiedLinkError e) { Log.w("KOPILOT", "Penglihatan offline gagal", e); lihat = "Model kamera di HP tidak bisa dibuka."; }
            }
            String hasil = lihat;
            utama.post(() -> { if (gambar != null) salinan.release(gambar); if (ditutup || ini != giliran) return; lokal[0] = hasil; if (menunggu[0] != null) menunggu[0].run(); });
        });
        if (!online) menunggu[0] = () -> selesai(ini, lokal[0]);
    }
    private void kirim(int ini, byte[] wav, String foto, String[] lokal, Runnable[] menunggu) {
        if (ditutup || ini != giliran) return;
        String isi;
        try { JSONObject o = new JSONObject().put("data", layar.data()); if (foto != null) o.put("gambar", foto); if (wav != null) o.put("suara", Base64.encodeToString(wav, Base64.NO_WRAP)); else o.put("pertanyaan", BAWAAN); isi = o.toString(); }
        catch (JSONException e) { selesai(ini, lokal[0]); return; }
        penanya.tanya(isi, (jawaban, galat) -> {
            if (ditutup || ini != giliran) return;
            if (jawaban != null) { selesai(ini, jawaban); return; }
            Log.i("KOPILOT", "Tanya online gagal: " + galat);
            Runnable cadangan = () -> selesai(ini, galat + (wav != null ? " Tanpa AI online aku cuma bisa menyebut benda. " : " ") + lokal[0]);
            if (lokal[0] != null) cadangan.run(); else menunggu[0] = cadangan;
        });
    }
    private void selesai(int ini, String teks) { if (ini != giliran) return; asisten.jawab(teks); ubah(Tahap.DIAM); }
    @Override public void close() { batal(); ditutup = true; penanya.tutup(); salinan.close(); kerja.shutdown(); }
}
