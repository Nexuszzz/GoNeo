package id.naufal.tellotouch.suruh;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.SystemClock;
import android.util.Log;
import java.io.InputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Mikrofon dan pengeras suara selama menyuruh drone. Selama HP bersuara, yang dikirim ke AI adalah hening, supaya AI tidak
 * menjawab suaranya sendiri. Pengenal kata STOP di HP tetap mendengar terus, tanpa internet.
 */
final class AudioSuruh {
    static final int MASUK = 16000, KELUAR = 24000, POTONG = MASUK / 10;
    private final Consumer<byte[]> kirim; private final LinkedBlockingQueue<byte[]> putar = new LinkedBlockingQueue<>(400); private final ArrayBlockingQueue<byte[]> stop = new ArrayBlockingQueue<>(50);
    private volatile boolean jalan, buang, hpBicara; private volatile long bersuaraSampai; private Thread mik, pengeras;
    /** @param kirim menerima potongan 100 ms PCM 16 kHz, dipanggil dari thread mikrofon. */
    AudioSuruh(Consumer<byte[]> kirim) { this.kirim = kirim; }

    void mulai() { if (jalan) return; jalan = true; putar.clear(); stop.clear(); mik = new Thread(this::dengar, "suruh-mik"); pengeras = new Thread(this::bunyi, "suruh-suara"); mik.start(); pengeras.start(); }
    void berhenti() { jalan = false; if (pengeras != null) pengeras.interrupt(); mik = pengeras = null; }
    void suara(byte[] pcm) { if (jalan && pcm.length > 1) putar.offer(pcm); }
    /** Pilot menyela atau drone disuruh berhenti: yang belum diputar dibuang. */
    void potong() { putar.clear(); buang = true; }
    /** Kopilot sedang memberi peringatan lewat pengeras suara yang sama. */
    void hpBicara(boolean ya) { hpBicara = ya; }
    boolean bersuara() { return hpBicara || !putar.isEmpty() || SystemClock.elapsedRealtime() < bersuaraSampai; }

    @SuppressLint("MissingPermission") // diperiksa sebelum mulai
    private void dengar() {
        AudioRecord mic = null;
        try {
            mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, MASUK, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(AudioRecord.getMinBufferSize(MASUK, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), MASUK));
            mic.startRecording(); byte[] b = new byte[POTONG * 2]; int isi = 0;
            while (jalan) {
                int n = mic.read(b, isi, b.length - isi); if (n < 0) break; isi += n; if (isi < b.length) continue; isi = 0;
                byte[] potongan = b.clone(); while (!stop.offer(potongan)) stop.poll(); // yang terbaru lebih penting
                kirim.accept(bersuara() ? new byte[b.length] : potongan);
            }
        } catch (RuntimeException e) { Log.w("SURUH", "Mikrofon berhenti: " + e.getMessage()); }
        finally { if (mic != null) { try { mic.stop(); } catch (RuntimeException sudah) { } mic.release(); } }
    }
    private void bunyi() {
        AudioTrack t = null;
        try {
            t = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(KELUAR).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(KELUAR / 2).setTransferMode(AudioTrack.MODE_STREAM).build();
            t.play(); long habis = 0;
            while (jalan) {
                byte[] p = putar.poll(200, TimeUnit.MILLISECONDS); if (buang) { buang = false; t.pause(); t.flush(); t.play(); habis = 0; bersuaraSampai = SystemClock.elapsedRealtime() + 150; if (p == null) continue; }
                if (p == null) continue;
                // Perkiraan kapan potongan ini selesai terdengar, ditambah gema ruangan.
                long now = SystemClock.elapsedRealtime(); habis = Math.max(habis, now) + p.length * 1000L / (KELUAR * 2); bersuaraSampai = habis + 350;
                for (int at = 0; at < p.length && jalan && !buang; ) { int n = t.write(p, at, Math.min(4800, p.length - at)); if (n <= 0) return; at += n; }
            }
        } catch (InterruptedException berhenti) { }
        catch (RuntimeException e) { Log.w("SURUH", "Pengeras suara gagal: " + e.getMessage()); }
        finally { if (t != null) t.release(); }
    }
    /** Aliran mikrofon untuk pengenal kata STOP di HP; habis saat sesi berhenti. */
    InputStream untukStop() {
        return new InputStream() {
            private byte[] kini = new byte[0]; private int at;
            @Override public int read() { byte[] b = new byte[1]; return read(b, 0, 1) < 0 ? -1 : b[0] & 0xff; }
            @Override public int read(byte[] b, int off, int len) {
                while (at >= kini.length) { if (!jalan) return -1; try { byte[] p = stop.poll(250, TimeUnit.MILLISECONDS); if (p != null) { kini = p; at = 0; } } catch (InterruptedException e) { return -1; } }
                int n = Math.min(len, kini.length - at); System.arraycopy(kini, at, b, off, n); at += n; return n;
            }
        };
    }
}
