package id.naufal.tellotouch.suruh;

import id.naufal.tellotouch.core.ControlSession;
import id.naufal.tellotouch.core.FlightPolicy.Phase;
import id.naufal.tellotouch.core.Vps;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

/**
 * Menjalankan perintah yang dipilih AI, satu per satu, di dalam batas yang ditentukan di sini. AI tidak pernah mengirim stik:
 * ia hanya bisa menyebut nama perintah, dan yang di luar batas dipotong atau ditolak beserta alasannya.
 * "Berhenti" selalu didahulukan dan mengosongkan antrean. Tanpa Android; semua dipanggil dari satu thread.
 */
public final class Pelaksana {
    /** Yang bisa dilakukan aplikasi. Setiap String yang kembali adalah alasan penolakan, atau null bila diterima. */
    public interface Kendali {
        /** Persen, atau -1 bila drone belum mengirimnya. */ int baterai(); Phase fase(); boolean kontrolAktif(); boolean dataSegar(); double tinggi(); Vps.Source posisi(); double jarakH(); boolean adaKamera();
        /** Autopilot apa pun yang sedang berjalan: langkah, RTH, misi, atau ikuti orang. */ boolean autopilotJalan();
        void jalankan(ControlSession.Autopilot langkah); void hover(); void mendarat(); String lepasLandas(); String pulang(); String pergi(double utara, double timur, String nama); String ikuti(boolean nyala); String foto();
        /** Pesan terakhir di layar, untuk menjelaskan hasil RTH. */ String catatan();
        /** Stik terbesar untuk bergeser, dalam persen. Drone yang lebih kencang memakai angka lebih kecil. */ default int stikGeser() { return 30; }
    }
    public interface Jawab { void kirim(String id, String nama, boolean berhasil, String isi); }

    public static final double MAKS_GESER = 2, MIN_GESER = .2, TERJAUH_M = 12, TERTINGGI_M = 3, TERENDAH_M = .5; static final int BATERAI_MIN = 25, ANTREAN = 6, TEMPAT = 12; static final long LEPAS_MS = 12000;
    private record Tugas(String id, String nama, JSONObject isi) { }
    private record Tempat(double utara, double timur) { }
    private final Kendali kendali; private final Jawab jawab; private final ArrayDeque<Tugas> antre = new ArrayDeque<>(); private final Map<String, Tempat> tempat = new LinkedHashMap<>();
    private Tugas jalan; private LangkahPilot langkah; private Vps.Source ditahan; private long jalanSejak; private boolean pernahTerbang; private String kegiatan = "";

    public Pelaksana(Kendali kendali, Jawab jawab) { this.kendali = kendali; this.jawab = jawab; }
    /** Untuk ditampilkan di layar, misalnya "maju 1 m"; kosong bila diam. */
    public String kegiatan() { return jalan == null ? "" : kegiatan; }

    public void minta(String id, String nama, JSONObject isi, long now) {
        if (nama == null) return; JSONObject a = isi == null ? new JSONObject() : isi;
        switch (nama) {
            case "berhenti" -> { berhenti("dihentikan"); jawab.kirim(id, nama, true, "drone diam di tempat"); }
            case "mendarat" -> { if (kendali.fase() != Phase.FLYING && kendali.fase() != Phase.UNCERTAIN) { jawab.kirim(id, nama, false, "drone tidak sedang terbang"); return; } berhenti("dibatalkan karena mendarat"); kendali.mendarat(); jawab.kirim(id, nama, true, "perintah mendarat dikirim"); }
            case "status" -> jawab.kirim(id, nama, true, status());
            case "gerak", "putar", "pulang", "lepas_landas", "ikuti_orang", "foto", "tandai_tempat", "pergi_ke" -> { if (antre.size() >= ANTREAN) jawab.kirim(id, nama, false, "terlalu banyak perintah sekaligus"); else { antre.addLast(new Tugas(id, nama, a)); denyut(now); } }
            default -> jawab.kirim(id, nama, false, "perintah tidak dikenal");
        }
    }
    /** Menghentikan gerakan dan membuang semua yang antre. Dipakai juga oleh kata STOP dan saat sambungan putus. */
    public void berhenti(String sebab) {
        Tugas ini = jalan; LangkahPilot l = langkah; jalan = null; langkah = null; lepas(); while (!antre.isEmpty()) { Tugas t = antre.pollFirst(); jawab.kirim(t.id(), t.nama(), false, sebab); }
        if (kendali.fase() == Phase.FLYING) kendali.hover();
        if (ini != null) jawab.kirim(ini.id(), ini.nama(), false, sebab); if (l != null) l.cancelled(null);
    }
    private void lepas() { if (ditahan != null) { ditahan.hold(false); ditahan = null; } }

    /** Panggil beberapa kali per detik. */
    public void denyut(long now) {
        Phase f = kendali.fase(); if (f == Phase.TAKING_OFF && !pernahTerbang) { pernahTerbang = true; tempat.clear(); } if (f == Phase.GROUNDED) pernahTerbang = false; // posisi hanya berlaku dalam satu penerbangan
        if (jalan != null) periksa(now);
        while (jalan == null && !antre.isEmpty()) mulai(antre.pollFirst(), now);
    }
    private void periksa(long now) {
        if (langkah != null) {
            if (!langkah.selesai()) return;
            boolean ok = langkah.berhasil(); String isi = langkah.hasil(); langkah = null; lepas(); tutup(ok, isi);
            if (!ok) buang("dibatalkan karena gerakan sebelumnya " + isi); return;
        }
        if (jalan.nama().equals("lepas_landas")) {
            if (kendali.fase() == Phase.FLYING) tutup(true, "sudah terbang"); else if (now - jalanSejak > LEPAS_MS || kendali.fase() == Phase.GROUNDED && now - jalanSejak > 1500) { tutup(false, "gagal lepas landas"); buang("dibatalkan karena drone belum terbang"); }
        } else if (!kendali.autopilotJalan()) { String c = kendali.catatan(); boolean ok = c == null || !(c.contains("berhenti") || c.contains("dihentikan") || c.contains("mengambil alih")); tutup(ok, c == null || c.isEmpty() ? "selesai" : c); if (!ok) buang("dibatalkan"); }
    }
    private void tutup(boolean ok, String isi) { Tugas t = jalan; jalan = null; jawab.kirim(t.id(), t.nama(), ok, isi); }
    private void buang(String sebab) { while (!antre.isEmpty()) { Tugas t = antre.pollFirst(); jawab.kirim(t.id(), t.nama(), false, sebab); } }

    private void mulai(Tugas t, long now) {
        String tolak = null; kegiatan = t.nama().replace('_', ' '); boolean menunggu = false;
        switch (t.nama()) {
            case "foto" -> tolak = !kendali.adaKamera() ? "belum ada gambar kamera" : kendali.foto();
            case "lepas_landas" -> { tolak = kendali.fase() != Phase.GROUNDED ? "drone sudah terbang" : !kendali.kontrolAktif() ? "pilot harus menekan tombol Aktifkan kontrol dulu" : kendali.lepasLandas(); menunggu = true; }
            default -> {
                tolak = syaratGerak(!t.nama().equals("pulang") && !t.nama().equals("tandai_tempat"));
                if (tolak == null) switch (t.nama()) {
                    case "gerak" -> { tolak = gerak(t); menunggu = true; }
                    case "putar" -> { double d = t.isi().optDouble("derajat", Double.NaN); if (Double.isNaN(d) || Math.abs(d) < 5) tolak = "sudut putarnya tidak jelas"; else { d = Math.max(-180, Math.min(180, d)); kegiatan = String.format(Locale.US, "putar %s %.0f°", d > 0 ? "kanan" : "kiri", Math.abs(d)); jalankan(LangkahPilot.putar(kendali.posisi(), d)); menunggu = true; } }
                    case "pulang" -> { tolak = kendali.pulang(); menunggu = true; }
                    case "ikuti_orang" -> tolak = kendali.ikuti(t.isi().optBoolean("nyala", true));
                    case "tandai_tempat" -> { tolak = tandai(t.isi().optString("nama")); if (tolak == null) { jawab.kirim(t.id(), t.nama(), true, "tempat \"" + rapikan(t.isi().optString("nama")) + "\" diingat"); return; } }
                    default -> { String nama = rapikan(t.isi().optString("nama")); Tempat p = tempat.get(nama); tolak = p == null ? "tempat \"" + nama + "\" belum ditandai" + (tempat.isEmpty() ? "" : "; yang ada: " + String.join(", ", tempat.keySet())) : kendali.pergi(p.utara(), p.timur(), nama); kegiatan = "ke " + nama; menunggu = true; }
                }
            }
        }
        if (tolak != null) { jawab.kirim(t.id(), t.nama(), false, tolak.replace(", lalu tekan RTH lagi", "")); if (!t.nama().equals("foto")) buang("dibatalkan karena perintah sebelumnya ditolak"); return; }
        if (menunggu) { jalan = t; jalanSejak = now; } else jawab.kirim(t.id(), t.nama(), true, "selesai");
    }
    private String syaratGerak(boolean menjauh) {
        if (kendali.fase() != Phase.FLYING || !kendali.kontrolAktif()) return "drone belum terbang";
        if (!kendali.dataSegar()) return "data dari drone terputus";
        if (kendali.autopilotJalan()) return "drone sedang menjalankan tugas lain; suruh berhenti dulu";
        if (menjauh && kendali.baterai() >= 0 && kendali.baterai() < BATERAI_MIN) return "baterai tinggal " + kendali.baterai() + " persen; sebaiknya pulang atau mendarat";
        Vps v = kendali.posisi() == null ? null : kendali.posisi().vps(); return v == null || !v.valid() ? "posisi drone tidak terbaca" : null;
    }
    private String gerak(Tugas t) {
        double m = t.isi().optDouble("meter", Double.NaN); String arah = t.isi().optString("arah"); if (Double.isNaN(m) || m <= 0) return "jaraknya tidak jelas"; m = Math.max(MIN_GESER, Math.min(MAKS_GESER, m));
        double maju = arah.equals("maju") ? 1 : arah.equals("mundur") ? -1 : 0, kanan = arah.equals("kanan") ? 1 : arah.equals("kiri") ? -1 : 0;
        if (maju != 0 || kanan != 0) { double h = kendali.jarakH(); if (h > TERJAUH_M) return String.format(Locale.US, "sudah %.0f meter dari titik awal, batasnya %.0f; suruh pulang dulu", h, TERJAUH_M); kegiatan = String.format(Locale.US, "%s %.1f m", arah, m); jalankan(LangkahPilot.geser(kendali.posisi(), maju, kanan, m, kendali.stikGeser())); return null; }
        if (!arah.equals("naik") && !arah.equals("turun")) return "arahnya tidak dikenal";
        double kini = kendali.tinggi(), tujuan = Math.max(TERENDAH_M, Math.min(TERTINGGI_M, kini + (arah.equals("naik") ? m : -m))), beda = tujuan - kini;
        if (Math.abs(beda) < .15 || (beda > 0) != arah.equals("naik")) return String.format(Locale.US, "sudah di batas tinggi %.1f sampai %.0f meter", TERENDAH_M, TERTINGGI_M);
        kegiatan = String.format(Locale.US, "%s %.1f m", arah, Math.abs(beda)); jalankan(LangkahPilot.tinggi(kendali.posisi(), beda)); return null;
    }
    private void jalankan(LangkahPilot l) { langkah = l; ditahan = kendali.posisi(); ditahan.hold(true); kendali.jalankan(l); }
    private String tandai(String mentah) {
        String nama = rapikan(mentah); if (nama.isEmpty()) return "namanya kosong"; // arah geraknya baru perlu diketahui saat kembali ke sana; startGoTo yang memeriksanya
        if (tempat.size() >= TEMPAT && !tempat.containsKey(nama)) return "sudah " + TEMPAT + " tempat, itu batasnya"; Vps v = kendali.posisi().vps(); tempat.put(nama, new Tempat(v.north(), v.east())); return null;
    }
    private static String rapikan(String s) { String r = s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ").replaceAll("\\s+", " ").trim(); return r.length() > 30 ? r.substring(0, 30).trim() : r; }
    private String status() {
        if (!kendali.dataSegar()) return "belum ada data dari drone"; double h = kendali.jarakH(); boolean terbang = kendali.fase() == Phase.FLYING;
        return String.format(Locale.US, "%s, baterai %s, tinggi %.1f meter%s%s%s", terbang ? "terbang" : "di darat", kendali.baterai() < 0 ? "belum terbaca" : kendali.baterai() + " persen", kendali.tinggi(), terbang && !Double.isNaN(h) ? String.format(Locale.US, ", %.1f meter dari titik awal", h) : "",
                jalan == null ? "" : ", sedang " + kegiatan, tempat.isEmpty() ? ", belum ada tempat yang ditandai" : ", tempat: " + String.join(", ", tempat.keySet()));
    }
}
