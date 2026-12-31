package id.naufal.tellotouch.siaran;

import id.naufal.tellotouch.core.FlightPolicy.Phase;
import id.naufal.tellotouch.core.Rc;
import id.naufal.tellotouch.core.Telemetry;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public final class DataSiaranTest {
    private static JSONObject baca(Telemetry t, Phase phase, String kegiatan) throws Exception { return new JSONObject(DataSiaran.buat("tello", true, true, 29, t, 5000, new Rc(-20, 40, 0, 60), 40, true, phase, kegiatan, 2)); }

    @Test public void isiCocokDenganHalamanPenonton() throws Exception {
        JSONObject o = baca(new Telemetry(78, 135, 20, 60, 4900), Phase.FLYING, "RTH pulang ke H");
        assertEquals(1, o.getInt("v")); assertEquals("tello", o.getString("mode")); assertEquals(78, o.getInt("baterai")); assertEquals(1.35, o.getDouble("tinggi"), 1e-9);
        assertEquals("[-0.5,1,0,1]", o.getJSONArray("sumbu").toString()); assertEquals("terbang", o.getString("fase")); assertEquals("RTH pulang ke H", o.getString("perintah")); assertEquals(2, o.getInt("orang"));
        assertEquals("Terbang manual", baca(new Telemetry(78, 135, 20, 60, 4900), Phase.FLYING, null).getString("perintah"));
        assertEquals("mendarat", baca(new Telemetry(78, 135, 20, 60, 4900), Phase.LANDING, "RTH pulang ke H").getString("fase"));
    }
    @Test public void dataLamaTidakDitampilkanSebagaiAngka() throws Exception {
        for (Telemetry t : new Telemetry[]{null, new Telemetry(78, 135, 20, 60, 1000)}) { JSONObject o = baca(t, Phase.FLYING, null); assertTrue(o.isNull("baterai")); assertTrue(o.isNull("tinggi")); assertEquals("menunggu", o.getString("fase")); }
    }
    @Test public void hanyaIsianYangDikenalYangTerkirim() throws Exception {
        java.util.Set<String> isian = new java.util.TreeSet<>(); baca(null, Phase.GROUNDED, null).keys().forEachRemaining(isian::add);
        assertEquals(new java.util.TreeSet<>(java.util.List.of("v", "mode", "video", "layar", "fps", "baterai", "tinggi", "sumbu", "kontrol", "fase", "perintah", "orang")), isian);
    }
}
