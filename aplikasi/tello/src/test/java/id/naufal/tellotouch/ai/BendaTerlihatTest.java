package id.naufal.tellotouch.ai;

import id.naufal.tellotouch.ai.BendaTerlihat.Benda;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public final class BendaTerlihatTest {
    private static Benda b(int kelas, double kiri, double kanan) { return new Benda(kelas, (float) kiri, (float) kanan, .8f); }
    @Test public void kalimatMenyebutJumlahDanLetak() {
        assertEquals("Aku lihat dua orang di kiri dan satu motor di tengah.", BendaTerlihat.kalimat(List.of(b(0, 0, .3), b(3, .45, .6), b(0, .1, .3))));
        assertEquals("Aku lihat satu mobil di kanan.", BendaTerlihat.kalimat(List.of(b(2, .7, .95))));
        assertEquals("Aku belum mengenali benda apa pun di kamera.", BendaTerlihat.kalimat(List.of(b(11, 0, 1), b(-1, 0, 1), b(500, 0, 1))));
        String ramai = BendaTerlihat.kalimat(List.of(b(0, 0, .3), b(2, 0, .2), b(3, .4, .6), b(16, .8, .9), b(17, .8, .85), b(61, .8, .82))); assertEquals(3, ramai.chars().filter(c -> c == ',').count()); assertTrue(ramai, ramai.endsWith(", dan satu kucing di kanan."));
        List<Benda> banyak = new ArrayList<>(); for (int i = 0; i < 14; i++) banyak.add(b(0, .4, .6)); assertEquals("Aku lihat banyak orang di tengah.", BendaTerlihat.kalimat(banyak));
    }
    /** Urutan nama harus sama dengan labelmap.txt di dalam model; bergeser satu saja, kucing disebut anjing. */
    @Test public void urutanNamaCocokDenganModel() throws Exception {
        java.io.File model = new java.io.File("../app/src/main/assets/person_efficientdet_lite0_int8.tflite"); assertTrue(model.getAbsolutePath(), model.exists());
        Map<String, String> periksa = Map.ofEntries(Map.entry("person", "orang"), Map.entry("motorcycle", "motor"), Map.entry("cat", "kucing"), Map.entry("dog", "anjing"), Map.entry("backpack", "tas ransel"), Map.entry("bottle", "botol"), Map.entry("chair", "kursi"), Map.entry("dining table", "meja makan"), Map.entry("tv", "televisi"), Map.entry("laptop", "laptop"), Map.entry("cell phone", "HP"), Map.entry("book", "buku"), Map.entry("toothbrush", "sikat gigi"));
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(model)) {
            String[] label = new String(z.getInputStream(z.getEntry("labelmap.txt")).readAllBytes(), "UTF-8").split("\r?\n"); assertEquals(label.length, BendaTerlihat.jumlahLabel()); int cocok = 0;
            for (int i = 0; i < label.length; i++) { assertEquals(i + " " + label[i], label[i].equals("???"), BendaTerlihat.nama(i).isEmpty()); if (periksa.containsKey(label[i])) { assertEquals(periksa.get(label[i]), BendaTerlihat.nama(i)); cocok++; } }
            assertEquals(periksa.size(), cocok);
        }
    }
}
