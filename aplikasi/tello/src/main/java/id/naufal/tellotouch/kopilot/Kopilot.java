package id.naufal.tellotouch.kopilot;

import id.naufal.tellotouch.core.FlightPolicy.Phase;
import id.naufal.tellotouch.core.VgpsPilot;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * Menentukan apa yang perlu diucapkan saat terbang, dan kapan. Hanya membaca keadaan; tidak bisa mengirim perintah terbang.
 * Aturannya: bicara hanya bila ada yang berubah atau berbahaya, kalimat pendek, yang lebih penting memotong yang biasa, dan
 * kalimat yang sudah basi dibuang. Tanpa internet dan tanpa Android, jadi seluruh penerbangan bisa dites di laptop.
 *
 * Kata "land", "landing", dan "take off" tidak boleh diucapkan: itu perintah suara, dan mikrofon bisa mendengar HP sendiri.
 */
public final class Kopilot {
    private final boolean mendaratSendiri;
    /** Tello di aplikasi ini mendarat sendiri pada 20 persen. */
    public Kopilot() { this(true); }
    /** @param mendaratSendiri aplikasi mendaratkan drone saat baterai habis; kalau tidak, pilot yang harus mendaratkan. */
    public Kopilot(boolean mendaratSendiri) { this.mendaratSendiri = mendaratSendiri; }
    public enum Penting { INFO, BIASA, PENTING, DARURAT }
    /** @param sela true = hentikan kalimat yang sedang diucapkan. */
    public record Ucapan(Penting penting, String teks, long pada, boolean sela) { }

    /**
     * Keadaan drone saat ini. Yang tidak diketahui: NaN, atau 0 untuk sinyal.
     * @param jarak meter dari titik pulang H; @param batasRth jarak RTH terjauh di mode ini; @param pantauPosisi mode ini punya posisi dan H.
     * @param miring derajat dari datar; @param laju m/s di atas tanah; @param angin tanda "angin" dari drone; @param videoMs umur gambar terakhir, -1 bila tidak ada kamera.
     */
    public record Kondisi(long now, Phase fase, boolean segar, int baterai, double tinggi, int detikTerbang, boolean pantauPosisi, boolean adaH, boolean posisiSah,
                          double jarak, double batasRth, int sinyalDbm, double miring, double laju, boolean angin, boolean stikDiam, boolean autopilot, long videoMs) { }

    static final int[] TINGKAT_BATERAI = {50, 35, 28, 23}; static final int BATERAI_MENDARAT = 20;
    static final int SINYAL_BAGUS = -70, SINYAL_LEMAH = -76, SINYAL_KRITIS = -84;
    static final double MIRING_ANGIN = 8, LAJU_HANYUT = .35, LAJU_PULANG = .5;
    static final long JEDA_MS = 1200, BASI_MS = 4000;

    private final ArrayDeque<Ucapan> antre = new ArrayDeque<>(); private final Map<String, Long> terakhir = new HashMap<>(), sejak = new HashMap<>();
    private Phase fase; private Kondisi kini; private int bateraiTerendah = 101, bateraiMulai; private long terbangSejak, bateraiSejak, selesaiBicara = -JEDA_MS;
    private boolean hTerucap, hBelumTerucap, dataPutus, sinyalBuruk, posisiHilang, anginDiam, lihatTenang, rthJalan; private double jarakRth; private long diamSejak = -1;

    /** Panggil beberapa kali per detik. */
    public synchronized void lihat(Kondisi k) {
        Phase lama = fase; fase = k.fase(); kini = k;
        if (lama != null && lama != fase) gantiFase(lama, k);
        if (fase != Phase.FLYING) { sejak.clear(); diamSejak = -1; return; }
        baterai(k); titikPulang(k); sambungan(k); angin(k);
        if (rthJalan && jarakRth >= 10 && k.jarak() <= 5) { jarakRth = 0; ucap(Penting.INFO, k.now(), "5 meter lagi."); }
    }

    private void gantiFase(Phase lama, Kondisi k) {
        long now = k.now();
        if (fase == Phase.FLYING && lama != Phase.LANDING && lama != Phase.UNCERTAIN) {
            terbangSejak = now; bateraiTerendah = k.baterai(); bateraiSejak = -1; hTerucap = k.adaH(); hBelumTerucap = dataPutus = sinyalBuruk = posisiHilang = lihatTenang = rthJalan = false; terakhir.clear();
            ucap(Penting.BIASA, now, "Drone terbang" + (k.pantauPosisi() && k.adaH() ? ", titik pulang tersimpan" : "") + "." + (k.baterai() < 0 ? "" : " Baterai " + k.baterai() + " persen."));
        } else if (fase == Phase.LANDING) {
            if (!k.segar()) ucap(Penting.DARURAT, now, (dataPutus ? "" : "Data drone terputus. ") + "Perintah mendarat sudah dikirim.");
            else if (mendaratSendiri && k.baterai() >= 0 && k.baterai() <= BATERAI_MENDARAT) ucap(Penting.DARURAT, now, "Baterai " + k.baterai() + " persen. Drone mendarat sendiri.");
            else if (!baru("sampai", now, 3000)) ucap(Penting.BIASA, now, "Mendarat.");
        } else if (fase == Phase.UNCERTAIN) ucap(Penting.DARURAT, now, "Pendaratan belum pasti. Lihat dronenya, lalu tekan tombol mendarat lagi.");
        else if (fase == Phase.EMERGENCY) ucap(Penting.DARURAT, now, "Motor dimatikan.");
        else if (fase == Phase.GROUNDED && (lama == Phase.LANDING || lama == Phase.UNCERTAIN || lama == Phase.FLYING)) {
            long menit = Math.round((now - terbangSejak) / 60000.0);
            ucap(Penting.BIASA, now, "Sudah di darat" + (k.baterai() < 0 ? "" : ". Baterai " + k.baterai() + " persen") + (menit >= 1 && terbangSejak > 0 ? ", terbang " + menit + " menit." : "."));
        }
    }

    private void baterai(Kondisi k) {
        if (!k.segar() || k.baterai() < 0) return;
        if (bateraiTerendah < 0) bateraiTerendah = k.baterai(); // baru terbaca di tengah terbang
        // Tegangan turun mendadak saat lepas landas, jadi pemakaian dihitung sesudah 20 detik terbang.
        if (bateraiSejak < 0 && k.now() - terbangSejak >= 20000) { bateraiSejak = k.now(); bateraiMulai = k.baterai(); }
        int sebelum = bateraiTerendah; if (k.baterai() < bateraiTerendah) bateraiTerendah = k.baterai();
        int tingkat = 0; for (int t : TINGKAT_BATERAI) if (sebelum > t && k.baterai() <= t) tingkat = t;
        String jauh = !rthJalan && k.adaH() && k.jarak() > 3 ? " Jarak " + bulat(k.jarak()) + " meter dari titik pulang." : "", isi = "Baterai " + k.baterai() + " persen.";
        if (tingkat == 50) ucap(Penting.INFO, k.now(), isi);
        else if (tingkat == 35) ucap(Penting.BIASA, k.now(), isi + (rthJalan ? "" : " Mulai arahkan pulang.") + jauh);
        else if (tingkat == 28) ucap(Penting.PENTING, k.now(), isi + (rthJalan ? "" : " Pulang sekarang.") + jauh);
        else if (tingkat == 23) ucap(Penting.DARURAT, k.now(), isi + (mendaratSendiri ? " Sebentar lagi drone mendarat sendiri di tempatnya." : " Daratkan drone sekarang."));
        if (tingkat != 0 && tingkat < 50) terakhir.put("pulang", k.now()); // cukup satu ajakan pulang
        // Waktu pulang dihitung pelan (0,5 m/s) ditambah putar dan rem; lebih baik mengingatkan terlalu cepat.
        double sisa = sisaDetik(k);
        if (!rthJalan && k.adaH() && k.jarak() > 5 && !Double.isNaN(sisa) && (k.jarak() / LAJU_PULANG + 20) > sisa * .8 && boleh("pulang", k.now(), 60000))
            ucap(Penting.PENTING, k.now(), "Pulang sekarang. Jarak " + bulat(k.jarak()) + " meter, baterainya pas-pasan.");
    }
    /** Sisa terbang dalam menit, NaN bila belum bisa dihitung. */
    public synchronized double sisaMenit() { return fase == Phase.FLYING && kini != null && kini.segar() ? sisaDetik(kini) / 60 : Double.NaN; }
    /** Detik sampai 20 persen menurut pemakaian penerbangan ini; NaN sebelum cukup data. */
    private double sisaDetik(Kondisi k) {
        double lama = (k.now() - bateraiSejak) / 1000.0, turun = bateraiMulai - k.baterai();
        return bateraiSejak < 0 || lama < 60 || turun < 4 ? Double.NaN : Math.max(0, k.baterai() - BATERAI_MENDARAT) * lama / turun;
    }

    private void titikPulang(Kondisi k) {
        if (!k.pantauPosisi()) return;
        if (k.adaH() && !hTerucap) { hTerucap = true; ucap(Penting.BIASA, k.now(), "Titik pulang tersimpan."); }
        if (!k.adaH() && !hBelumTerucap && k.now() - terbangSejak > 20000) { hBelumTerucap = true; ucap(Penting.PENTING, k.now(), "Titik pulang belum ada. RTH belum bisa dipakai."); }
        if (k.adaH() && k.posisiSah() && !rthJalan && k.jarak() >= k.batasRth() * .8 && boleh("jauh", k.now(), 40000))
            ucap(Penting.PENTING, k.now(), "Jarak " + bulat(k.jarak()) + " meter. RTH di mode ini hanya sampai " + bulat(k.batasRth()) + " meter.");
        if (!posisiHilang && k.adaH() && k.segar() && !rthJalan && lama("posisi", !k.posisiSah(), k.now(), 2500)) { posisiHilang = true; if (boleh("posisi", k.now(), 30000)) ucap(Penting.PENTING, k.now(), "Posisi tidak terbaca. RTH belum aman."); }
        if (posisiHilang && lama("posisiPulih", k.posisiSah(), k.now(), 2000)) { posisiHilang = false; ucap(Penting.INFO, k.now(), "Posisi terbaca lagi."); }
    }

    private void sambungan(Kondisi k) {
        long now = k.now();
        if (!k.segar()) { if (!dataPutus) { dataPutus = true; ucap(Penting.DARURAT, now, "Data drone terputus."); } return; }
        if (dataPutus) { dataPutus = false; ucap(Penting.BIASA, now, "Data drone tersambung lagi."); }
        if (k.sinyalDbm() < 0) {
            int s = k.sinyalDbm();
            if (lama("kritis", s <= SINYAL_KRITIS, now, 2000) && boleh("sinyalKritis", now, 20000)) { sinyalBuruk = true; terakhir.put("sinyal", now); ucap(Penting.DARURAT, now, "Sinyal sangat lemah. Dekatkan drone sekarang."); }
            else if (lama("lemah", s <= SINYAL_LEMAH, now, 2500) && boleh("sinyal", now, 30000)) { sinyalBuruk = true; ucap(Penting.PENTING, now, rthJalan ? "Sinyal melemah." : "Sinyal melemah. Jangan lebih jauh."); }
            if (sinyalBuruk && lama("pulih", s >= SINYAL_BAGUS, now, 4000)) { sinyalBuruk = false; ucap(Penting.INFO, now, "Sinyal bagus lagi."); }
        }
        if (k.videoMs() > 2500 && boleh("video", now, 30000)) ucap(Penting.PENTING, now, "Gambar kamera berhenti. Kontrol masih tersambung.");
    }

    private void angin(Kondisi k) {
        long now = k.now(); boolean diam = k.stikDiam() && !k.autopilot() && k.segar() && k.tinggi() > .3;
        if (!diam) diamSejak = -1; else if (diamSejak < 0) diamSejak = now;
        // Setelah stik dilepas, Tello masih mengerem dan miring sebentar. Itu bukan angin.
        anginDiam = diam && now - diamSejak >= 2000;
        // Arti tanda ini tidak didokumentasikan. Baru dipercaya bila di penerbangan ini pernah mati lalu menyala.
        if (!k.angin()) lihatTenang = true;
        boolean tanda = lama("tandaAngin", k.angin() && lihatTenang, now, 1000), miring = lama("miring", anginDiam && k.miring() >= MIRING_ANGIN, now, 3000), hanyut = lama("hanyut", anginDiam && k.laju() >= LAJU_HANYUT, now, 2000);
        if (hanyut && boleh("hanyut", now, 45000)) { terakhir.put("angin", now); ucap(Penting.DARURAT, now, "Drone hanyut walau stik dilepas. Tahan, atau daratkan."); }
        else if ((tanda || miring) && boleh("angin", now, 45000)) ucap(Penting.PENTING, now, tanda ? "Angin kencang. Turunkan ketinggian, atau pulang." : "Angin terasa kencang. Drone miring menahan posisi.");
    }

    // ---------------------------------------------------------------- RTH
    public synchronized void rthMulai(double jarak, long now) { rthJalan = true; jarakRth = jarak; ucap(Penting.BIASA, now, "Pulang ke titik awal, jarak " + bulat(jarak) + " meter."); }
    /** @param mendarat RTH langsung dilanjutkan dengan mendarat. */
    public synchronized void rthSelesai(VgpsPilot.Reason sebab, boolean mendarat, Phase faseSekarang, long now) {
        if (!rthJalan) return; rthJalan = false;
        if (sebab == VgpsPilot.Reason.ARRIVED) { terakhir.put("sampai", now); ucap(Penting.BIASA, now, mendarat ? "Sampai di titik pulang. Drone mendarat." : "Sampai di sekitar titik pulang. Rapikan posisi, lalu daratkan."); return; }
        if (sebab == VgpsPilot.Reason.CANCELLED) { if (faseSekarang == Phase.FLYING) ucap(Penting.PENTING, now, "RTH dibatalkan. Kontrol di tangan kamu."); return; } // jawaban atas tombol: jangan menunggu
        String kenapa = switch (sebab) { case POSITION -> "Posisi hilang"; case AWAY -> "Drone menjauh dari tujuan"; case STUCK -> "Drone tidak maju, mungkin karena angin"; case CLIMB -> "Drone tidak bisa naik"; case RANGE -> "Terlalu jauh dari titik pulang"; default -> "Drone tidak berputar"; };
        ucap(Penting.DARURAT, now, "RTH berhenti. " + kenapa + ". Kendalikan manual.");
    }
    public synchronized void rthDitolak(String pesan, long now) {
        if (!boleh("tolak", now, 5000)) return;
        String kenapa = pesan == null ? "" : pesan.startsWith("H belum") ? "Titik pulang belum tersimpan." : pesan.contains("maju") ? "Terbang maju dulu sekitar 2 detik." : pesan.contains("batas") ? "Drone terlalu jauh." : pesan.startsWith("Take off") ? "" : "Posisi belum bisa dipercaya.";
        ucap(Penting.PENTING, now, ("RTH belum bisa. " + kenapa).trim());
    }

    /** Laporan saat diminta pilot. */
    public synchronized String laporan() {
        Kondisi k = kini; if (k == null || !k.segar()) return "Belum ada data dari drone.";
        StringBuilder s = new StringBuilder(k.baterai() < 0 ? "Baterai belum terbaca" : "Baterai " + k.baterai() + " persen");
        if (fase != Phase.FLYING) return s.append(k.baterai() >= 0 && k.baterai() < 30 ? ", belum cukup untuk terbang." : ". Drone di darat.").toString();
        double sisa = sisaDetik(k); if (!Double.isNaN(sisa)) s.append(sisa < 60 ? ", sisa kurang dari 1 menit" : ", sisa sekitar " + bulat(sisa / 60) + " menit");
        s.append(". Tinggi ").append(koma(k.tinggi())).append(" meter.");
        if (k.adaH()) s.append(k.posisiSah() ? " Jarak " + bulat(k.jarak()) + " meter dari titik pulang." : " Posisi tidak terbaca.");
        if (k.sinyalDbm() < 0) s.append(k.sinyalDbm() <= SINYAL_KRITIS ? " Sinyal sangat lemah." : k.sinyalDbm() <= SINYAL_LEMAH ? " Sinyal lemah." : " Sinyal bagus.");
        return s.toString();
    }
    /** Jawaban atas pertanyaan pilot. Peringatan penting tetap boleh memotongnya. */
    public synchronized void jawab(String teks, long now) { ucap(Penting.BIASA, now, teks); }
    private boolean mendengar;
    /** Pilot sedang bicara ke mikrofon: hanya keadaan darurat yang boleh menyela. */
    public synchronized void mendengar(boolean ya) { mendengar = ya; }
    /** Jawaban atas permintaan pilot: didahulukan, kecuali ada yang darurat. */
    public synchronized void lapor(long now) { ucap(Penting.PENTING, now, laporan()); }

    // ---------------------------------------------------------------- giliran bicara
    private void ucap(Penting p, long now, String teks) { antre.addLast(new Ucapan(p, teks, now, false)); }
    public synchronized void selesaiBicara(long now) { selesaiBicara = now; }
    public synchronized void kosongkan() { antre.clear(); }
    /** @param sekarang kalimat yang masih diucapkan, atau null. @return yang harus diucapkan sekarang, atau null. */
    public synchronized Ucapan ambil(Ucapan sekarang, long now) {
        for (Iterator<Ucapan> i = antre.iterator(); i.hasNext(); ) { Ucapan u = i.next(); if (now - u.pada() > (u.penting() == Penting.DARURAT ? 2 * BASI_MS : BASI_MS)) i.remove(); }
        Ucapan pilih = null; for (Ucapan u : antre) if (pilih == null || u.penting().compareTo(pilih.penting()) > 0) pilih = u;
        if (pilih == null) return null;
        boolean darurat = pilih.penting() == Penting.DARURAT;
        if (mendengar && !darurat) return null;
        if (sekarang != null) {
            if (pilih.penting() == Penting.INFO) { antre.remove(pilih); return null; } // sekadar info: tidak pernah menumpuk
            if (pilih.penting().compareTo(Penting.PENTING) < 0 || pilih.penting().compareTo(sekarang.penting()) <= 0) return null;
        } else if (!darurat && now - selesaiBicara < JEDA_MS) return null;
        antre.remove(pilih); if (darurat) antre.removeIf(u -> u.penting() != Penting.DARURAT);
        return new Ucapan(pilih.penting(), pilih.teks(), pilih.pada(), sekarang != null);
    }

    /** True bila [ya] sudah bertahan selama [ms]. */
    private boolean lama(String nama, boolean ya, long now, long ms) {
        if (!ya) { sejak.remove(nama); return false; }
        Long s = sejak.putIfAbsent(nama, now); return s != null && now - s >= ms;
    }
    private boolean baru(String nama, long now, long ms) { Long t = terakhir.get(nama); return t != null && now - t < ms; }
    private boolean boleh(String nama, long now, long jeda) { if (baru(nama, now, jeda)) return false; terakhir.put(nama, now); return true; }
    private static long bulat(double v) { return Math.max(0, Math.round(v)); }
    private static String koma(double v) { return String.format(Locale.US, "%.1f", Math.max(0, v)).replace(".0", "").replace('.', ','); }
}
