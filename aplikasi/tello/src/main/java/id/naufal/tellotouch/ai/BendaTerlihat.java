package id.naufal.tellotouch.ai;

import java.util.ArrayList;
import java.util.List;

/** Menyusun kalimat dari benda yang dikenali model kamera. Tanpa Android, jadi bisa dites di laptop. */
public final class BendaTerlihat {
    /** @param kelas urutan label model; @param kiri dan @param kanan tepi kotak, 0..1 dari lebar gambar. */
    public record Benda(int kelas, float kiri, float kanan, float yakin) { }
    /** Urutannya mengikuti labelmap.txt di dalam model (COCO, 90 baris); kosong = nomor yang tidak dipakai. */
    private static final String[] NAMA = {"orang", "sepeda", "mobil", "motor", "pesawat", "bus", "kereta", "truk", "perahu", "lampu lalu lintas", "hidran", "", "rambu stop", "meteran parkir", "bangku", "burung", "kucing", "anjing", "kuda", "domba", "sapi", "gajah", "beruang", "zebra", "jerapah", "",
            "tas ransel", "payung", "", "", "tas tangan", "dasi", "koper", "frisbee", "papan ski", "papan salju", "bola", "layang-layang", "tongkat bisbol", "sarung tangan bisbol", "skateboard", "papan selancar", "raket", "botol", "", "gelas anggur", "cangkir", "garpu", "pisau", "sendok", "mangkuk", "pisang", "apel", "roti lapis", "jeruk", "brokoli", "wortel", "hot dog", "pizza", "donat", "kue",
            "kursi", "sofa", "tanaman pot", "tempat tidur", "", "meja makan", "", "", "toilet", "", "televisi", "laptop", "mouse", "remote", "keyboard", "HP", "microwave", "oven", "pemanggang roti", "wastafel", "kulkas", "", "buku", "jam", "vas", "gunting", "boneka beruang", "pengering rambut", "sikat gigi"};
    private static final String[] ANGKA = {"", "satu", "dua", "tiga", "empat", "lima", "enam", "tujuh", "delapan", "sembilan", "sepuluh"};
    private static final int MAKS_KELOMPOK = 4;
    private BendaTerlihat() { }

    static String nama(int kelas) { return kelas < 0 || kelas >= NAMA.length ? "" : NAMA[kelas]; }
    static int jumlahLabel() { return NAMA.length; }

    /** Misalnya "Aku lihat dua orang di kiri dan satu motor di tengah." */
    public static String kalimat(List<Benda> benda) {
        record Kelompok(String nama, String letak, int[] jumlah) { }
        List<Benda> urut = new ArrayList<>(benda); urut.sort((a, b) -> Float.compare((b.kanan() - b.kiri()) * b.yakin(), (a.kanan() - a.kiri()) * a.yakin())); // yang besar dan yakin dulu
        List<Kelompok> kelompok = new ArrayList<>();
        for (Benda b : urut) {
            String nama = nama(b.kelas()); if (nama.isEmpty()) continue;
            float tengah = (b.kiri() + b.kanan()) / 2; String letak = tengah < .36f ? "di kiri" : tengah > .64f ? "di kanan" : "di tengah"; Kelompok ada = null;
            for (Kelompok k : kelompok) if (k.nama().equals(nama) && k.letak().equals(letak)) ada = k;
            if (ada != null) ada.jumlah()[0]++; else kelompok.add(new Kelompok(nama, letak, new int[]{1}));
        }
        if (kelompok.isEmpty()) return "Aku belum mengenali benda apa pun di kamera.";
        StringBuilder s = new StringBuilder("Aku lihat "); int n = Math.min(MAKS_KELOMPOK, kelompok.size());
        for (int i = 0; i < n; i++) {
            Kelompok k = kelompok.get(i); int j = k.jumlah()[0];
            s.append(i == 0 ? "" : i == n - 1 ? (n > 2 ? ", dan " : " dan ") : ", ").append(j < ANGKA.length ? ANGKA[j] : "banyak").append(' ').append(k.nama()).append(' ').append(k.letak());
        }
        return s.append('.').toString();
    }
}
