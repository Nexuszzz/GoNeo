package id.zekken.moontopia.suara;

import id.naufal.tellotouch.core.ControlSession;
import id.naufal.tellotouch.core.FlightPolicy.Phase;
import id.naufal.tellotouch.core.Vps;
import id.naufal.tellotouch.suruh.LangkahPilot;
import id.naufal.tellotouch.suruh.Pelaksana;

/** Perintah suara untuk Neo 1, lewat jalan yang sama dengan tombol di layar. Tanpa Android. */
public final class KendaliNeo implements Pelaksana.Kendali {
    /** Yang disediakan layar dan layanan Neo. */
    public interface Neo {
        boolean kontrolAktif(); boolean dataSegar(); int baterai(); double tinggi(); boolean mendaratSedang(); boolean adaKamera(); long now();
        void netral(); void mendarat(); /** @return alasan penolakan atau null. */ String lepasLandas(); String foto(); String ikuti(boolean nyala); String pulang();
    }
    static final int STIK = NeoGerak.STIK; static final long LEPAS_MS = 10000;
    private final Neo neo; private final NeoGerak gerak; private long lepasPada = -LEPAS_MS;
    public KendaliNeo(Neo neo, NeoGerak gerak) { this.neo = neo; this.gerak = gerak; }

    @Override public Phase fase() { return gerak.mengudara() ? neo.mendaratSedang() ? Phase.LANDING : neo.tinggi() >= .3 ? Phase.FLYING : Phase.TAKING_OFF : neo.now() - lepasPada < LEPAS_MS ? Phase.TAKING_OFF : Phase.GROUNDED; }
    @Override public boolean kontrolAktif() { return neo.kontrolAktif(); }
    @Override public boolean dataSegar() { return neo.dataSegar(); }
    @Override public int baterai() { return neo.baterai(); }
    @Override public double tinggi() { return neo.tinggi(); }
    @Override public Vps.Source posisi() { return gerak; }
    @Override public double jarakH() { return gerak.jarakH(); }
    @Override public boolean adaKamera() { return neo.adaKamera(); }
    @Override public boolean autopilotJalan() { ControlSession.Autopilot a = gerak.auto(); return a != null && !(a instanceof LangkahPilot l && l.selesai()); }
    @Override public void jalankan(ControlSession.Autopilot langkah) { gerak.jalankan(langkah); }
    @Override public void hover() { gerak.hentikan(null); neo.netral(); }
    @Override public void mendarat() { gerak.hentikan(null); neo.mendarat(); }
    @Override public String lepasLandas() { String t = neo.lepasLandas(); if (t == null) lepasPada = neo.now(); return t; }
    @Override public String pulang() { return neo.pulang(); }
    @Override public String pergi(double utara, double timur, String nama) { try { gerak.jalankan(gerak.rumah().startGoTo(gerak, utara, timur, nama, STIK, neo.now())); return null; } catch (IllegalStateException e) { return e.getMessage(); } }
    @Override public String ikuti(boolean nyala) { return neo.ikuti(nyala); }
    @Override public String foto() { return neo.foto(); }
    @Override public String catatan() { return gerak.catatan(); }
    @Override public int stikGeser() { return STIK; }
}
