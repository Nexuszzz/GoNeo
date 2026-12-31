package id.naufal.tellotouch.kopilot;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Mengumpulkan suara pertanyaan (16 kHz mono 16-bit) dan mengenali kapan pilot mulai dan selesai bicara. Tanpa Android. */
public final class PotongSuara {
    public static final int LAJU = 16000; static final int POTONG = LAJU / 50; // 20 ms
    static final int MAKS_MS = 8000, TUNGGU_MS = 4000, HENING_MS = 1300, MULAI_MS = 160; static final double KERAS = 3.0, LANTAI_MIN = 60, MUTLAK = 350;
    private final ByteArrayOutputStream pcm = new ByteArrayOutputStream(); private final short[] sisa = new short[POTONG]; private int isi, ms, kerasMs, heningMs; private double lantai = -1; private boolean bicara;

    /** @return true bila rekaman boleh dihentikan: pertanyaan selesai, tidak ada suara, atau sudah terlalu lama. */
    public boolean terima(short[] data, int n) {
        for (int i = 0; i < n; i++) { pcm.write(data[i]); pcm.write(data[i] >> 8); sisa[isi++] = data[i]; if (isi == POTONG) { nilai(); isi = 0; } }
        return ms >= MAKS_MS || (bicara && heningMs >= HENING_MS) || (!bicara && ms >= TUNGGU_MS);
    }
    private void nilai() {
        double jumlah = 0; for (short s : sisa) jumlah += (double) s * s; double rms = Math.sqrt(jumlah / POTONG); ms += 20;
        // Lantai bising mengikuti yang pelan dengan cepat dan yang keras dengan lambat, jadi suara baling-baling dianggap latar.
        if (lantai < 0) lantai = Math.max(LANTAI_MIN, rms); else lantai = Math.max(LANTAI_MIN, lantai + (rms - lantai) * (rms < lantai ? .2 : .004));
        boolean keras = rms > Math.max(MUTLAK, lantai * KERAS);
        kerasMs = keras ? kerasMs + 20 : Math.max(0, kerasMs - 10); heningMs = keras ? 0 : heningMs + 20; if (kerasMs >= MULAI_MS) bicara = true;
    }
    /** Pernah terdengar suara bicara. */
    public boolean adaSuara() { return bicara; }
    public byte[] wav() {
        byte[] d = pcm.toByteArray(); ByteBuffer b = ByteBuffer.allocate(44 + d.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + d.length).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1).putInt(LAJU).putInt(LAJU * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(d.length).put(d);
        return b.array();
    }
}
