package id.naufal.tellotouch.kopilot;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
import id.naufal.tellotouch.core.FlightPolicy;
import id.naufal.tellotouch.core.VgpsPilot;
import java.util.function.Consumer;

/** Kopilot bersuara untuk satu sesi Tello: aturan bicara ({@link Kopilot}) disambungkan ke suara HP. Dipakai layar terbang dan layar misi. */
public final class Asisten implements AutoCloseable {
    private final Context context; private final Kopilot kopilot; private final SuaraKopilot suara;
    private Consumer<Boolean> mikrofon = x -> { }; private boolean aktif; private String tampil = ""; private long tampilSampai, sinyalPada; private int sinyal;

    public Asisten(Context c) { this(c, "id"); }
    public Asisten(Context c, String bahasa) { this(c, bahasa, true); }
    /** Bahasa lain hanya untuk tes di perangkat yang belum punya suara Indonesia. */
    public Asisten(Context c, String bahasa, boolean mendaratSendiri) {
        kopilot = new Kopilot(mendaratSendiri); context = c.getApplicationContext(); aktif = simpanan().getBoolean("aktif", true);
        suara = new SuaraKopilot(context, bahasa, bicara -> { if (!bicara) { kopilot.selesaiBicara(SystemClock.elapsedRealtime()); tampilSampai = SystemClock.elapsedRealtime() + 1500; } mikrofon.accept(bicara); });
    }
    private android.content.SharedPreferences simpanan() { return context.getSharedPreferences("kopilot", Context.MODE_PRIVATE); }
    public boolean aktif() { return aktif; }
    public void aktif(boolean nilai) { aktif = nilai; simpanan().edit().putBoolean("aktif", nilai).apply(); if (!nilai) diam(); }
    public SuaraKopilot.Keadaan keadaan() { return suara.keadaan(); }
    public String rincian() { return suara.rincian(); }
    public boolean bicara() { return suara.sekarang() != null; }
    public void cariSuara() { suara.siapkan(); }
    /** Diberi tahu saat HP mulai dan selesai bicara. */
    public void mikrofon(Consumer<Boolean> pendengar) { mikrofon = pendengar == null ? x -> { } : pendengar; if (bicara()) mikrofon.accept(true); }

    /** Panggil sekitar 5 kali per detik dari thread utama. */
    public void denyut(Kopilot.Kondisi k) {
        kopilot.lihat(k); if (!aktif) { kopilot.kosongkan(); return; }
        Kopilot.Ucapan u = kopilot.ambil(suara.sekarang(), k.now()); if (u == null) return;
        tampil = u.teks(); tampilSampai = suara.ucapkan(u) ? Long.MAX_VALUE : k.now() + 3500; // tanpa suara pun tulisannya tetap muncul
    }
    /** Kalimat yang sedang atau baru saja diucapkan, untuk teks di layar; kosong bila tidak ada. */
    public String teks() { return SystemClock.elapsedRealtime() < tampilSampai ? tampil : ""; }
    public double sisaMenit() { return kopilot.sisaMenit(); }
    public void jawab(String teks) { kopilot.jawab(teks, SystemClock.elapsedRealtime()); }
    /** Pilot mulai atau selesai bertanya. Kalimat yang sedang diucapkan dihentikan supaya tidak ikut terekam. */
    public void mendengar(boolean ya) { kopilot.mendengar(ya); if (ya) suara.diam(); }
    /** Percakapan suara langsung sedang jalan: kopilot diam, kecuali ada keadaan darurat. */
    public void hanyaDarurat(boolean ya) { kopilot.mendengar(ya); }
    public void lapor() { kopilot.lapor(SystemClock.elapsedRealtime()); }
    public void rthMulai(double jarak) { kopilot.rthMulai(jarak, SystemClock.elapsedRealtime()); }
    public void rthSelesai(VgpsPilot.Reason sebab, boolean mendarat, FlightPolicy.Phase fase) { kopilot.rthSelesai(sebab, mendarat, fase, SystemClock.elapsedRealtime()); }
    public void rthDitolak(String pesan) { kopilot.rthDitolak(pesan, SystemClock.elapsedRealtime()); }
    /** Layar ditinggal: berhenti bicara dan buang yang antre. */
    public void diam() { kopilot.kosongkan(); suara.diam(); tampilSampai = 0; }

    /** Kekuatan Wi-Fi drone di HP dalam dBm, atau 0 bila tidak diketahui. Dibaca paling sering sekali per detik. */
    public int sinyal(Network drone) {
        long now = SystemClock.elapsedRealtime(); if (drone == null) return sinyal = 0; if (now - sinyalPada < 1000) return sinyal; sinyalPada = now;
        int dbm = 0;
        try {
            if (Build.VERSION.SDK_INT >= 29) { NetworkCapabilities c = ((ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE)).getNetworkCapabilities(drone); if (c != null) dbm = c.getSignalStrength(); }
            else { WifiManager w = (WifiManager) context.getSystemService(Context.WIFI_SERVICE); if (w != null) dbm = w.getConnectionInfo().getRssi(); }
        } catch (RuntimeException tidakTerbaca) { dbm = 0; }
        return sinyal = dbm < -120 || dbm >= 0 ? 0 : dbm;
    }
    @Override public void close() { mikrofon = x -> { }; suara.close(); }
}
