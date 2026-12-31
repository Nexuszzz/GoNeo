package id.naufal.tellotouch.kopilot;

import java.nio.*;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PotongSuaraTest {
    private final Random acak = new Random(4);
    /** Bicara tiruan: nada bergelombang seperti suku kata, di atas bising latar. */
    private short[] suara(int ms, double keras, double latar) { short[] s = new short[ms * 16]; for (int i = 0; i < s.length; i++) { double suku = Math.max(0, Math.sin(i / 16000.0 * 2 * Math.PI * 4)); s[i] = (short) (keras * suku * Math.sin(i * .09) + latar * acak.nextGaussian()); } return s; }
    /** @return ms saat rekaman minta berhenti, atau -1. */
    private int isi(PotongSuara p, short[] s, int mulai) { for (int at = 0; at < s.length; at += 800) { short[] x = java.util.Arrays.copyOfRange(s, at, Math.min(s.length, at + 800)); if (p.terima(x, x.length)) return mulai + (at + x.length) / 16; } return -1; }

    @Test public void berhentiSendiriSetelahPertanyaanSelesai() {
        for (double latar : new double[]{30, 250, 700}) { // hening, kipas, baling-baling Tello
            PotongSuara p = new PotongSuara(); assertEquals(-1, isi(p, suara(600, 0, latar), 0)); assertEquals("jeda antar kata bukan akhir, latar " + latar, -1, isi(p, suara(1800, 9000, latar), 600)); assertEquals(-1, isi(p, suara(500, 0, latar), 2400)); assertEquals(-1, isi(p, suara(900, 9000, latar), 2900));
            int henti = isi(p, suara(3000, 0, latar), 3800); assertTrue("latar " + latar + " berhenti di " + henti, henti > 4700 && henti < 5700); assertTrue(p.adaSuara());
        }
    }
    @Test public void tanpaBicaraTidakDianggapPertanyaan() {
        for (double latar : new double[]{0, 30, 400, 1500}) { PotongSuara p = new PotongSuara(); int henti = isi(p, suara(9000, 0, latar), 0); assertFalse("latar " + latar, p.adaSuara()); assertTrue("" + henti, henti >= 4000 && henti <= 4100); }
        PotongSuara klik = new PotongSuara(); short[] s = suara(5000, 0, 30); for (int i = 16000; i < 16800; i++) s[i] = (short) (i % 2 == 0 ? 20000 : -20000); isi(klik, s, 0); assertFalse("bunyi klik sebentar", klik.adaSuara());
    }
    @Test public void bicaraTerusDipotongDanWavBenar() {
        PotongSuara p = new PotongSuara(); int henti = isi(p, suara(12000, 9000, 50), 0); assertTrue("" + henti, henti >= 8000 && henti <= 8100);
        ByteBuffer b = ByteBuffer.wrap(p.wav()).order(ByteOrder.LITTLE_ENDIAN); assertEquals(0x46464952, b.getInt(0)); assertEquals(b.capacity() - 8, b.getInt(4)); assertEquals(16000, b.getInt(24)); assertEquals(b.capacity() - 44, b.getInt(40)); assertTrue("muat di batas server", b.capacity() * 4 / 3 < 700_000);
    }
}
