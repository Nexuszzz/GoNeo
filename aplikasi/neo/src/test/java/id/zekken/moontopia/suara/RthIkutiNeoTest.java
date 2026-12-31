package id.zekken.moontopia.suara;

import id.naufal.tellotouch.LapanganIkuti;
import id.naufal.tellotouch.ai.PersonBox;
import id.naufal.tellotouch.core.FollowController;
import id.naufal.tellotouch.core.Rc;
import id.naufal.tellotouch.core.VgpsPilot;
import id.zekken.moontopia.core.Duml;
import id.zekken.moontopia.core.FlightInput;
import id.zekken.moontopia.core.NeoTelemetry;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** RTH dan ikuti orang di Neo tiruan, lewat paket status 03/43 dan FlightInput yang asli. Yang dinilai posisi sebenarnya. */
public final class RthIkutiNeoTest {
    enum Gps { TIDAK_ADA, BAGUS, NOL, ACAK, TERTUKAR, LEMAH }
    static final class Neo {
        final FlightInput input = new FlightInput(); final NeoGerak g = new NeoGerak(input); final ArrayDeque<Object[]> udara = new ArrayDeque<>(); final Random acak = new Random(4);
        double n, e, vn, ve, h, yaw, gain = 6, skalaLaju = 1, geserLaju, angin, gpsN, gpsE, puncak; long now = 20_000; boolean motor; Gps gps = Gps.TIDAK_ADA; String tombol = ""; double putar;
        Neo() { input.foreground(true); input.enable(); }
        Neo terbang() { motor = true; detik(4); return this; }
        void detik(double s) { for (int i = 0; i < s * 20; i++) tik(); }
        void tahan(String t, double s) { tombol = t; detik(s); tombol = ""; }
        void belok(double arah, double s) { putar = arah; detik(s); putar = 0; }
        void tik() {
            now += 50; input.update(tombol, now); if (putar != 0) input.updateTouchYaw(putar, now);
            g.tick(input.enabled(), now); double[] a = input.flightSample(now);
            for (int i = 0; i < 5; i++) { double dt = .01, r = Math.toRadians(yaw), f = a[1] * gain, k = a[0] * gain; vn += (f * Math.cos(r) - k * Math.sin(r) + angin - vn) * dt / .5; ve += (f * Math.sin(r) + k * Math.cos(r) - ve) * dt / .5; n += vn * dt; e += ve * dt; yaw += a[3] * 100 * dt; }
            if (motor) h = h < 1 && a[2] == 0 && g.auto() == null ? h + .05 : Math.max(.2, h + a[2] * 2 * .05); puncak = Math.max(puncak, h);
            gpsN += (-gpsN / 30 + acak.nextGaussian() * .25) * .05; gpsE += (-gpsE / 30 + acak.nextGaussian() * .25) * .05;
            if (now % 100 == 0) udara.add(new Object[]{now, paket()}); while (!udara.isEmpty() && now - (long) udara.peek()[0] >= 80) g.amati(NeoTelemetry.parse(new Duml.Packet(3, 2, 1, 0, 3, 0x43, (byte[]) udara.poll()[1]), now), now); g.amati(null, now);
        }
        byte[] paket() {
            byte[] p = new byte[84]; ByteBuffer b = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN); double lat0 = -5.4, lon0 = 105.26, bumi = 6378137, lat = Math.toRadians(lat0) + (n + gpsN * 2) / bumi, lon = Math.toRadians(lon0) + (e + gpsE * 2) / (bumi * Math.cos(Math.toRadians(lat0))); long bendera = motor ? 12 : 2; int sat = 14, mutu = 5;
            switch (gps) { case TIDAK_ADA -> { lat = lon = 0; sat = 0; mutu = 0; } case NOL -> { lat = lon = 0; } case ACAK -> { lat = acak.nextDouble() * 3 - 1.5; lon = acak.nextDouble() * 6 - 3; } case TERTUKAR -> { double t = lat; lat = Math.toRadians(lat0) + (lon - Math.toRadians(lon0)); lon = Math.toRadians(lon0) + (t - Math.toRadians(lat0)); } case LEMAH -> { sat = 5; mutu = 1; } default -> { } }
            b.putDouble(0, lon).putDouble(8, lat).putShort(16, (short) Math.round(h * 10)).putShort(18, (short) Math.round((vn * skalaLaju + geserLaju) * 10)).putShort(20, (short) Math.round(ve * skalaLaju * 10)).putShort(28, (short) Math.round((((yaw % 360) + 540) % 360 - 180) * 10));
            if (gps != Gps.TIDAK_ADA) bendera |= 0x8000; b.putInt(32, (int) (bendera | (long) mutu << 18)); p[36] = (byte) sat; return p;
        }
        double jauh() { return Math.hypot(n, e); }
        /** Keliling dulu dengan stik, lalu pulang. */
        double pulang() { tahan("W", 5); belok(1, 3); tahan("W", 4); tahan("A", 2); detik(1); double dari = jauh(); assertTrue("cukup jauh: " + dari, dari > 6 && dari < 38); assertNull(g.pulang(now)); assertTrue(g.sedangPulang()); for (int i = 0; i < 20 * 90 && g.sedangPulang(); i++) tik(); assertFalse("RTH selesai", g.sedangPulang()); detik(2); return jauh(); }
    }

    @Test public void pulangTanpaGps() {
        for (double gain : new double[]{4, 6, 10}) for (double yaw : new double[]{0, 75, -160}) { Neo x = new Neo(); x.gain = gain; x.yaw = yaw; x.terbang(); double sisa = x.pulang(); assertEquals(VgpsPilot.Reason.ARRIVED, x.g.ambilAkhirRth()); assertNull(x.g.ambilAkhirRth()); assertTrue("gain " + gain + " yaw " + yaw + " meleset " + sisa, sisa < 1.6); assertTrue(x.g.catatan(), x.g.catatan().contains("sekitar H")); assertArrayEquals("diam setelah sampai", new double[4], x.input.sent(), 0); }
    }
    /** Laju yang dilaporkan sedikit salah: tanpa GPS meleset beberapa meter, dengan GPS dekat lagi. */
    @Test public void gpsMemperbaikiPosisiYangMelenceng() {
        double tanpa = 0, dengan = 0;
        for (long b = 1; b <= 4; b++) for (Gps gps : new Gps[]{Gps.TIDAK_ADA, Gps.BAGUS}) {
            Neo x = new Neo(); x.acak.setSeed(b); x.gps = gps; x.geserLaju = .2; x.terbang(); x.tahan("W", 3); x.detik(25); double sisa = x.pulang(); if (gps == Gps.BAGUS) { dengan = Math.max(dengan, sisa); assertTrue(x.g.diagnostics(), x.g.diagnostics().contains("gps=dipakai")); assertTrue("galat " + x.g.errorM(), x.g.errorM() < 3.5); } else tanpa = Math.max(tanpa, sisa);
        }
        System.out.printf(Locale.US, "RTH Neo, laju melenceng: tanpa GPS %.1f m, dengan GPS %.1f m%n", tanpa, dengan); assertTrue("GPS membantu: " + tanpa + " -> " + dengan, dengan < tanpa * .7 && dengan < 3);
    }
    /** Kalau letak GPS di paket ternyata salah, hasilnya harus sama seperti tanpa GPS. */
    @Test public void gpsYangNgawurTidakPernahDipakai() {
        for (Gps gps : new Gps[]{Gps.NOL, Gps.ACAK, Gps.TERTUKAR, Gps.LEMAH}) { Neo x = new Neo(); x.gps = gps; x.terbang(); double sisa = x.pulang(); assertFalse(gps + " " + x.g.diagnostics(), x.g.diagnostics().contains("gps=dipakai")); assertTrue(gps + " meleset " + sisa, sisa < 1.6); }
    }
    @Test public void naikDuluBilaDiminta() { Neo x = new Neo().terbang(); x.g.naikDulu(300); double sisa = x.pulang(); assertTrue("puncak " + x.puncak, x.puncak > 2.7 && x.puncak < 3.5); assertTrue("meleset " + sisa, sisa < 1.6); }
    @Test public void pilotBisaMembatalkanKapanSaja() {
        Neo x = new Neo().terbang(); x.tahan("W", 5); x.detik(1); assertNull(x.g.pulang(x.now)); x.detik(2); assertTrue(x.input.sent()[1] != 0 || x.input.sent()[3] != 0); x.tahan("S", .3); assertNull("stik pilot menang", x.g.auto()); assertEquals(VgpsPilot.Reason.CANCELLED, x.g.ambilAkhirRth());
        assertNull(x.g.pulang(x.now)); x.detik(1); x.g.hentikan("RTH dibatalkan."); x.input.instantNeutral(x.now); double di = x.jauh(); x.detik(3); assertEquals("tetap di tempat", di, x.jauh(), 1.2); assertEquals("RTH dibatalkan.", x.g.catatan());
    }
    @Test public void ditolakBilaBelumSiap() {
        Neo x = new Neo(); assertNotNull(x.g.pulang(x.now)); assertNotNull(x.g.ikuti(x.now)); x.terbang(); String belum = x.g.pulang(x.now); assertTrue(belum, belum.contains("Terbangkan maju")); assertNull(x.g.auto());
        x.tahan("W", 45); String jauh = x.g.pulang(x.now); assertTrue("terlalu jauh: " + jauh, jauh.contains("di luar batas")); assertNull(x.g.auto());
    }
    @Test public void gantiDariPulangKeIkutiDanSebaliknya() {
        Neo x = new Neo().terbang(); x.tahan("W", 5); x.detik(1); assertNull(x.g.pulang(x.now)); x.detik(1); assertNull(x.g.ikuti(x.now)); assertTrue(x.g.mengikuti()); assertFalse(x.g.sedangPulang()); assertNull(x.g.rumah().pilot());
        assertNull(x.g.pulang(x.now)); assertTrue(x.g.sedangPulang()); assertFalse(x.g.mengikuti()); assertFalse(x.g.ikut().active()); for (int i = 0; i < 1200 && x.g.sedangPulang(); i++) x.tik(); assertTrue("meleset " + x.jauh(), x.jauh() < 1.6);
    }
    /** Lapangan ikuti orang yang sama dengan Tello, tetapi stiknya melewati FlightInput Neo. */
    @Test public void mengikutiOrangLewatStikNeo() {
        for (String nama : new String[]{"jalan pelan", "belok tajam", "orang lewat di depan", "kaki ketutup meja", "mendekat"}) for (int b = 1; b <= 3; b++) {
            FlightInput input = new FlightInput(); NeoGerak g = new NeoGerak(input); input.foreground(true); input.enable(); LapanganIkuti.Suasana s = LapanganIkuti.suasana(nama); s.benih = b; double[] keadaan = new double[2];
            LapanganIkuti.Hasil h = LapanganIkuti.terbang(LapanganIkuti.Drone.neo(8), s, new LapanganIkuti.Pengikut() {
                public void arah(long now, double derajat) { keadaan[0] = derajat; }
                public void laju(long now, double maju) { double r = Math.toRadians(keadaan[0]); g.amati(true, (int) Math.round(maju * Math.cos(r) * 10), (int) Math.round(maju * Math.sin(r) * 10), keadaan[0], 100, 0, now); }
                public void lihat(List<PersonBox> yakin, List<PersonBox> samar, long now) { g.lihat(yakin, samar, now, now); }
                public void mulai(long now) { assertNull(g.ikuti(now)); }
                public Rc stik(long now) { input.update("", now); g.tick(true, now); double[] a = input.flightSample(now); for (double v : a) assertTrue(Math.abs(v) <= FlightInput.AUTO_MAX); return new Rc((int) Math.round(a[0] * 100), (int) Math.round(a[1] * 100), (int) Math.round(a[2] * 100), (int) Math.round(a[3] * 100)); }
                public boolean jalan() { return g.mengikuti(); } public PersonBox sasaran() { return null; }
            });
            assertTrue(nama + " " + b + ": " + h, h.benar > .88 && h.salahOrang < .02 && h.terdekat > 1.1 && !h.selesaiSendiri);
        }
    }
    @Test public void orangTidakKetemuMembuatDroneDiam() {
        Neo x = new Neo().terbang(); assertNull(x.g.ikuti(x.now)); for (int i = 0; i < 20 * 8 && x.g.mengikuti(); i++) { if (i % 4 == 0) x.g.lihat(List.of(), List.of(), x.now, x.now); x.tik(); }
        assertFalse(x.g.mengikuti()); assertTrue(x.g.catatan(), x.g.catatan().contains("tidak ada orang")); x.detik(.5); assertArrayEquals(new double[4], x.input.sent(), 0); assertEquals(FollowController.State.OFF, x.g.ikut().state());
    }
}
