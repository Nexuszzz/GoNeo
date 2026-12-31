package id.naufal.tellotouch.suruh;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.Surface;
import id.naufal.tellotouch.video.SurfaceFrames;
import id.skom.siaran.SambunganLive;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Menyuruh drone dengan bicara: menyambungkan suara dan gambar ke Gemini Live, dan perintahnya ke {@link Pelaksana}. Thread utama. */
public final class SuruhDrone implements AutoCloseable {
    public enum Tahap { MATI, MENYAMBUNG, MENDENGAR }
    public interface Layar {
        Pelaksana.Kendali kendali(); /** Permukaan video yang segar, atau null. */ Surface gambar(); int lebar(); int tinggi();
        /** Sesi mulai: beri aliran mikrofon ke pengenal kata STOP. Sesi selesai: null. */ void dengarStop(InputStream mikrofon);
        /** Kata STOP sudah bisa dikenali di HP; model suaranya butuh beberapa detik untuk dibuka. */ boolean stopSiap();
        void pesan(String isi); void berubah(Tahap tahap);
    }
    private final Layar layar; private final Pelaksana pelaksana; private final SambunganLive live; private final AudioSuruh audio; private final SurfaceFrames salinan = new SurfaceFrames(); private final ExecutorService kerja = Executors.newSingleThreadExecutor(r -> new Thread(r, "suruh-gambar"));
    private Tahap tahap = Tahap.MATI; private String teks = ""; private long teksPada, gambarPada; private boolean ditutup;

    public SuruhDrone(Context c, Layar layar) {
        this.layar = layar; pelaksana = new Pelaksana(layar.kendali(), this::jawab); live = new SambunganLive(c, new Pendengar()); audio = new AudioSuruh(live::kirimSuara);
    }
    public Tahap tahap() { return tahap; }
    public boolean diatur() { return live.diatur(); }
    /** Yang terakhir didengar, dikatakan, atau dikerjakan; untuk teks di layar. */
    public String teks() { return tahap == Tahap.MATI ? "" : tahap == Tahap.MENYAMBUNG ? "Menyambung ke Gemini Live…" : !pelaksana.kegiatan().isEmpty() ? "▶ " + pelaksana.kegiatan() : SystemClock.elapsedRealtime() - teksPada < 6000 ? teks : layar.stopSiap() ? "Silakan suruh. Bilang STOP untuk berhenti." : "Silakan suruh. Kata STOP belum siap, pakai tombol Hover."; }

    public void tekan() { if (ditutup) return; if (tahap == Tahap.MATI) { ubah(Tahap.MENYAMBUNG); live.mulai(); } else matikan(null); }
    /** @param pesan alasan untuk pilot, atau null bila ia sendiri yang mematikan. */
    public void matikan(String pesan) { if (tahap == Tahap.MATI) return; pelaksana.berhenti("percakapan ditutup"); live.berhenti(); audio.berhenti(); layar.dengarStop(null); ubah(Tahap.MATI); if (pesan != null) layar.pesan(pesan); }
    /** Kata STOP dikenali di HP: tidak menunggu internet atau AI. */
    public void stop() { audio.potong(); pelaksana.berhenti("pilot bilang STOP"); catat("STOP · drone diam"); layar.pesan("STOP terdengar. Drone hover."); }
    /** Kopilot sedang bicara lewat pengeras suara. */
    public void hpBicara(boolean ya) { audio.hpBicara(ya); }
    private void ubah(Tahap t) { if (tahap != t) { tahap = t; layar.berubah(t); } }
    private void catat(String isi) { teks = isi.length() > 110 ? "…" + isi.substring(isi.length() - 109) : isi; teksPada = SystemClock.elapsedRealtime(); }
    private void jawab(String id, String nama, boolean ok, String isi) { android.util.Log.i("SURUH", nama + " -> " + (ok ? "" : "ditolak: ") + isi); live.jawab(id, nama, ok, isi); if (!ok) catat(isi); }

    /** Panggil beberapa kali per detik. */
    public void denyut() {
        long now = SystemClock.elapsedRealtime(); pelaksana.denyut(now); if (tahap != Tahap.MENDENGAR || now - gambarPada < 1500) return; Surface s = layar.gambar(); if (s == null) return; gambarPada = now;
        salinan.request(s, 512, Math.max(2, Math.round(512f * layar.tinggi() / Math.max(1, layar.lebar()))), (gambar, galat) -> {
            if (gambar == null) return; if (ditutup || tahap != Tahap.MENDENGAR) { salinan.release(gambar); return; }
            kerja.execute(() -> { ByteArrayOutputStream o = new ByteArrayOutputStream(); gambar.compress(Bitmap.CompressFormat.JPEG, 70, o); salinan.release(gambar); live.kirimGambar(o.toByteArray()); });
        });
    }
    @Override public void close() { matikan(null); ditutup = true; live.tutup(); salinan.close(); kerja.shutdown(); }

    private final class Pendengar implements SambunganLive.Pendengar {
        @Override public void siap() { audio.mulai(); layar.dengarStop(audio.untukStop()); catat("Siap. Silakan suruh."); ubah(Tahap.MENDENGAR); }
        @Override public void suara(byte[] pcm) { audio.suara(pcm); }
        @Override public void potong() { audio.potong(); }
        @Override public void teks(boolean dariPilot, String isi, boolean baru) { catat((baru ? (dariPilot ? "Kamu: " : "") : teks) + isi); }
        @Override public void perintah(String id, String nama, JSONObject isi) { android.util.Log.i("SURUH", "AI: " + nama + " " + isi); pelaksana.minta(id, nama, isi, SystemClock.elapsedRealtime()); }
        @Override public void putus(String alasan, boolean lagi) {
            android.util.Log.i("SURUH", "Putus: " + alasan + (lagi ? " Mencoba lagi." : ""));
            // Tanpa AI tidak ada yang mengawasi hasil gerakannya, jadi drone diam dulu.
            pelaksana.berhenti("sambungan putus"); audio.berhenti(); layar.dengarStop(null); if (lagi) { ubah(Tahap.MENYAMBUNG); return; } ubah(Tahap.MATI); layar.pesan(alasan);
        }
    }
}
