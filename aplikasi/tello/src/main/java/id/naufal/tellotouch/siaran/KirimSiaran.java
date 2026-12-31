package id.naufal.tellotouch.siaran;

import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import id.naufal.tellotouch.video.SurfaceFrames;
import id.skom.siaran.Siaran;
import org.json.JSONException;

/** Mengirim yang sedang tampil di satu layar (terbang atau misi) ke siaran: salinan gambar dan telemetri 5 Hz. */
public final class KirimSiaran {
    public interface Data { String buat() throws JSONException; }
    private final Siaran siaran; private final SurfaceFrames salinan = new SurfaceFrames();
    private long dataPada; private boolean ditutup;
    public KirimSiaran(Siaran siaran) { this.siaran = siaran; }

    /** Dipanggil setelah gambar baru tampil. Dilewati bila siaran mati, HP sibuk, atau salinan sebelumnya belum selesai. */
    public void gambar(Surface surface, int lebar, int tinggi, boolean sibuk) {
        if (surface == null || lebar < 2 || tinggi < 2 || !siaran.butuhGambar(sibuk)) return;
        int[] ukuran = siaran.ukuran(lebar, tinggi);
        salinan.request(surface, ukuran[0], ukuran[1], (gambar, galat) -> {
            if (gambar == null) return;
            if (ditutup) salinan.release(gambar); else siaran.gambar(gambar, () -> salinan.release(gambar));
        });
    }
    /** Pengganti video saat simulator; ruang latihan dan lapangan sama-sama diskalakan pas ke layar. */
    public void simulator(double kanan, double maju, double tinggi, double batas) { if (siaran.aktif()) siaran.simulator(kanan / batas * 19, maju / batas * 17, tinggi); }
    /** Boleh dipanggil sesering apa pun. Galat di sini tidak boleh mengganggu layar terbang. */
    public void data(Data data) {
        long now = SystemClock.elapsedRealtime(); if (!siaran.aktif() || now - dataPada < 200) return;
        dataPada = now;
        try { siaran.telemetri(data.buat()); } catch (JSONException | RuntimeException e) { Log.w("SIARAN", "Telemetri dilewati: " + e.getClass().getSimpleName()); }
    }
    public void tutup() { ditutup = true; salinan.close(); }
}
