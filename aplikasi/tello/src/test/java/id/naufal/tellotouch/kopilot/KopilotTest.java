package id.naufal.tellotouch.kopilot;

import id.naufal.tellotouch.core.FlightPolicy.Phase;
import id.naufal.tellotouch.core.VgpsPilot.Reason;
import id.naufal.tellotouch.fpv.FpvLog;
import java.util.*;
import java.util.function.Consumer;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

/** Seluruh penerbangan, 5 kali per detik, dengan mulut tiruan yang butuh waktu untuk selesai bicara. */
public final class KopilotTest {
    private static final Set<String> SEMUA = new TreeSet<>();
    private final Kopilot k = new Kopilot(); private final List<String> suara = new ArrayList<>(); private final List<Long> kapan = new ArrayList<>();
    private Kopilot.Ucapan sekarang; private long now = 1000, selesai, potongan;
    // keadaan drone yang diubah-ubah tes
    private Phase fase = Phase.GROUNDED; private boolean segar = true, adaH = true, sah = true, angin, diam = true, auto; private int baterai = 90, sinyal = -58; private double tinggi = 1, jarak = 2, miring = 1, laju = 0; private long video = 40;

    private void maju(double detik, Consumer<Double> ubah) {
        long mulai = now; while (now - mulai < detik * 1000) {
            now += 200; if (ubah != null) ubah.accept((now - mulai) / 1000.0);
            if (sekarang != null && now >= selesai) { sekarang = null; k.selesaiBicara(now); }
            k.lihat(new Kopilot.Kondisi(now, fase, segar, baterai, tinggi, 10, true, adaH, sah, jarak, 40, sinyal, miring, laju, angin, diam, auto, video));
            Kopilot.Ucapan u = k.ambil(sekarang, now); if (u == null) continue;
            if (sekarang != null) { assertTrue("hanya yang lebih penting yang memotong: " + u, u.sela() && u.penting().compareTo(sekarang.penting()) > 0 && u.penting().compareTo(Kopilot.Penting.PENTING) >= 0); potongan++; }
            sekarang = u; selesai = now + 600 + u.teks().length() * 65L; suara.add(u.teks()); kapan.add(now); SEMUA.add(u.teks());
        }
    }
    private void maju(double detik) { maju(detik, null); }
    private void lepasLandas() { fase = Phase.TAKING_OFF; maju(2); fase = Phase.FLYING; maju(6); }
    private long berapa(String potong) { return suara.stream().filter(s -> s.contains(potong)).count(); }

    @After public void tidakPernahMengucapkanKataPerintah() {
        for (String s : SEMUA) { String kecil = s.toLowerCase(Locale.ROOT); for (String kata : new String[]{"land", "lending", "take off", "takeoff"}) assertFalse("mikrofon bisa mendengar: " + s, kecil.contains(kata)); assertTrue("terlalu panjang: " + s, s.length() <= 95); assertFalse(s, s.contains("NaN")); }
    }

    @Test public void penerbanganTenangTidakCerewet() {
        lepasLandas(); assertEquals(List.of("Drone terbang, titik pulang tersimpan. Baterai 90 persen."), suara);
        Random r = new Random(1); maju(240, t -> { baterai = 90 - (int) (t / 7); sinyal = -60 + r.nextInt(9) - 4; miring = 1 + r.nextDouble() * 4; laju = r.nextInt(3) * .1; jarak = 2 + 6 * Math.abs(Math.sin(t / 20)); diam = (int) (t / 4) % 2 == 0; });
        assertEquals("tidak ada yang berubah, tidak ada yang diucapkan: " + suara, 1, suara.size());
    }
    @Test public void bateraiTurunDiingatkanSekaliPerTingkat() {
        lepasLandas(); jarak = 18; maju(420, t -> { int b = 60 - (int) (t / 10); baterai = Math.min(b + ((int) (t * 5) % 3 == 0 ? 1 : 0), 60); }); // angka baterai asli naik turun sedikit
        assertEquals(suara.toString(), 1, berapa("Baterai 50 persen.")); assertEquals(suara.toString(), 1, berapa("Baterai 35 persen. Mulai arahkan pulang. Jarak 18 meter")); assertEquals(suara.toString(), 1, berapa("Baterai 28 persen. Pulang sekarang.")); assertEquals(suara.toString(), 1, berapa("Baterai 23 persen."));
        fase = Phase.LANDING; baterai = 20; maju(4); assertEquals(1, berapa("Baterai 20 persen. Drone mendarat sendiri.")); assertEquals(0, berapa("Mendarat."));
        fase = Phase.GROUNDED; maju(5); assertTrue(suara.get(suara.size() - 1), suara.get(suara.size() - 1).startsWith("Sudah di darat. Baterai 20 persen, terbang 7 menit"));
    }
    @Test public void diingatkanPulangSebelumBateraiTidakCukupUntukJaraknya() {
        lepasLandas(); jarak = 38; diam = false; maju(100, t -> baterai = 90 - (int) (t / 2)); // boros: 30 persen per menit
        assertTrue(suara.toString(), berapa("baterainya pas-pasan") >= 1); assertTrue("sebelum tingkat 28", baterai > 28);
    }
    @Test public void angin() {
        lepasLandas(); suara.clear();
        diam = false; miring = 14; laju = 1.2; maju(5); assertEquals("miring karena terbang bukan angin", List.of(), suara);
        diam = true; maju(1.4, t -> { miring = 14 - t * 9; laju = 1.2 - t * .8; }); miring = 1.5; laju = 0; maju(4); assertEquals("mengerem bukan angin", List.of(), suara);
        miring = 10; long mulai = now; maju(20); assertEquals(List.of("Angin terasa kencang. Drone miring menahan posisi."), suara); assertTrue(kapan.get(kapan.size() - 1) - mulai < 6000);
        laju = .5; maju(6); assertEquals("Drone hanyut walau stik dilepas. Tahan, atau daratkan.", suara.get(1));
        miring = 1; laju = 0; auto = true; maju(5); miring = 12; maju(20); assertEquals("saat autopilot miring itu wajar", 2, suara.size());
    }
    @Test public void tandaAnginYangSelaluMenyalaDiabaikan() {
        angin = true; lepasLandas(); suara.clear(); maju(30); assertEquals(List.of(), suara);
        angin = false; maju(2); angin = true; maju(5); assertEquals(List.of("Angin kencang. Turunkan ketinggian, atau pulang."), suara);
    }
    @Test public void sinyal() {
        lepasLandas(); suara.clear(); sinyal = -79; maju(1.5); sinyal = -65; maju(5); assertEquals("sekilas lemah belum diucapkan", List.of(), suara);
        sinyal = -79; maju(25); assertEquals(List.of("Sinyal melemah. Jangan lebih jauh."), suara);
        sinyal = -87; maju(6); assertEquals("Sinyal sangat lemah. Dekatkan drone sekarang.", suara.get(1)); sinyal = -60; maju(8); assertEquals("Sinyal bagus lagi.", suara.get(2)); assertEquals(3, suara.size());
        sinyal = 0; maju(30); assertEquals("sinyal tak terbaca bukan sinyal buruk", 3, suara.size());
        video = 3000; maju(4); assertEquals("Gambar kamera berhenti. Kontrol masih tersambung.", suara.get(3)); video = 30;
        segar = false; maju(1); assertEquals("Data drone terputus.", suara.get(4)); fase = Phase.LANDING; maju(5); assertEquals("Perintah mendarat sudah dikirim.", suara.get(5));
        assertTrue(k.laporan().startsWith("Belum ada data"));
    }
    @Test public void rth() {
        lepasLandas(); jarak = 18; suara.clear(); k.rthMulai(18, now); auto = true; diam = false; maju(20, t -> jarak = Math.max(.2, 18 - t)); k.rthSelesai(Reason.ARRIVED, true, Phase.LANDING, now); fase = Phase.LANDING; maju(4);
        assertEquals(List.of("Pulang ke titik awal, jarak 18 meter.", "5 meter lagi.", "Sampai di titik pulang. Drone mendarat."), suara);
        fase = Phase.GROUNDED; auto = false; maju(6); lepasLandas(); suara.clear();
        k.rthMulai(6, now); maju(1); k.rthSelesai(Reason.CANCELLED, false, Phase.FLYING, now); maju(.4); assertEquals("langsung dijawab", "RTH dibatalkan. Kontrol di tangan kamu.", suara.get(1)); maju(4); assertEquals(2, suara.size());
        k.rthMulai(6, now); maju(4); k.rthSelesai(Reason.CANCELLED, false, Phase.LANDING, now); fase = Phase.LANDING; maju(4); assertEquals("dihentikan karena mendarat", "Mendarat.", suara.get(3)); assertEquals(4, suara.size());
        fase = Phase.GROUNDED; maju(5); lepasLandas(); suara.clear();
        for (Reason r : Reason.values()) if (r != Reason.ARRIVED && r != Reason.CANCELLED) { k.rthMulai(6, now); maju(1); k.rthSelesai(r, false, Phase.FLYING, now); maju(8); assertTrue(r + ": " + suara, suara.get(suara.size() - 1).startsWith("RTH berhenti. ") && suara.get(suara.size() - 1).endsWith("Kendalikan manual.")); }
        k.rthDitolak("Arah gerak drone belum terbaca. Terbangkan maju sekitar 2 detik, lalu tekan RTH lagi.", now); maju(5); assertEquals("RTH belum bisa. Terbang maju dulu sekitar 2 detik.", suara.get(suara.size() - 1));
    }
    @Test public void titikPulangDanPosisi() {
        adaH = false; sah = false; lepasLandas(); assertEquals(List.of("Drone terbang. Baterai 90 persen."), suara); maju(16); assertEquals("Titik pulang belum ada. RTH belum bisa dipakai.", suara.get(1));
        adaH = sah = true; maju(5); assertEquals("Titik pulang tersimpan.", suara.get(2)); sah = false; maju(6); assertEquals("Posisi tidak terbaca. RTH belum aman.", suara.get(3)); sah = true; maju(6); assertEquals("Posisi terbaca lagi.", suara.get(4));
        jarak = 33; maju(10); assertEquals("Jarak 33 meter. RTH di mode ini hanya sampai 40 meter.", suara.get(5)); assertEquals(6, suara.size());
    }
    @Test public void yangDaruratMemotongDanYangBasiDibuang() {
        lepasLandas(); suara.clear(); k.rthMulai(18, now); auto = true; maju(.4); assertEquals(1, suara.size()); segar = false; maju(.6); assertEquals("Data drone terputus.", suara.get(1)); assertEquals(1, potongan);
        segar = true; sekarang = new Kopilot.Ucapan(Kopilot.Penting.DARURAT, "x", now, false); selesai = now + 12000; k.lapor(now); maju(14); assertEquals("laporan basi tidak diucapkan belakangan: " + suara, 0, berapa("Tinggi"));
    }
    @Test public void laporanSesuaiPermintaan() {
        lepasLandas(); tinggi = 1.25; jarak = 8; maju(120, t -> baterai = 90 - (int) (t / 10)); suara.clear(); k.lapor(now); maju(3);
        assertEquals(List.of("Baterai 78 persen, sisa sekitar 9 menit. Tinggi 1,3 meter. Jarak 8 meter dari titik pulang. Sinyal bagus."), suara.stream().map(s -> s.replace("1,2 ", "1,3 ")).toList()); SEMUA.removeAll(suara); // laporan diminta pilot, boleh lebih panjang
        fase = Phase.LANDING; maju(3); fase = Phase.GROUNDED; baterai = 25; maju(1); assertEquals("Baterai 25 persen, belum cukup untuk terbang.", k.laporan());
    }
    @Test public void kemiringanDariImuTidakTerpengaruhArah() {
        for (double yaw : new double[]{0, 90, 200}) for (double tilt : new double[]{0, 9, 25}) {
            double y = Math.toRadians(yaw / 2), t = Math.toRadians(tilt / 2); // putar lalu miring ke depan
            FpvLog.Imu i = FpvLog.imu(Math.cos(y) * Math.cos(t), -Math.sin(y) * Math.sin(t), Math.cos(y) * Math.sin(t), Math.sin(y) * Math.cos(t)); assertEquals(tilt, i.tiltDeg(), .01);
        }
    }
}
