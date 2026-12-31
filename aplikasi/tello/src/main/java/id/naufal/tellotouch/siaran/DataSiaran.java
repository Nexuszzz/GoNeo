package id.naufal.tellotouch.siaran;

import id.naufal.tellotouch.core.FlightPolicy;
import id.naufal.tellotouch.core.Rc;
import id.naufal.tellotouch.core.Telemetry;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Data yang dilihat penonton siaran Tello. Sengaja hanya angka terbang dan nama kegiatan: catatan layar pilot tidak ikut,
 * karena bisa berisi lokasi, ucapan mikrofon, atau alamat jaringan.
 */
public final class DataSiaran {
    private DataSiaran() { }
    /** @param mode "tello", "tello-fpv", atau "demo". @param kegiatan RTH, misi, atau ikuti orang yang sedang berjalan; null bila terbang manual. */
    public static String buat(String mode, boolean video, boolean layar, int fps, Telemetry t, long now, Rc stik, int kecepatan, boolean kontrol,
                              FlightPolicy.Phase phase, String kegiatan, int orang) throws JSONException {
        boolean segar = t != null && t.fresh(now);
        JSONArray sumbu = new JSONArray();
        for (int nilai : new int[]{stik.roll(), stik.pitch(), stik.throttle(), stik.yaw()}) sumbu.put(Math.round(Math.max(-1, Math.min(1, nilai / (double) Math.max(1, kecepatan))) * 100) / 100.0);
        String fase = !segar ? "menunggu" : switch (phase) { case GROUNDED, EMERGENCY -> "darat"; case LANDING -> "mendarat"; default -> "terbang"; };
        String perintah = switch (phase) {
            case GROUNDED -> "Di darat"; case TAKING_OFF -> "Take off"; case LANDING -> "Landing"; case UNCERTAIN -> "Landing belum terkonfirmasi"; case EMERGENCY -> "Motor dimatikan darurat";
            case FLYING -> kegiatan == null ? "Terbang manual" : kegiatan;
        };
        return new JSONObject().put("v", 1).put("mode", mode).put("video", video).put("layar", layar).put("fps", fps)
                .put("baterai", segar ? t.battery() : JSONObject.NULL).put("tinggi", segar ? t.heightCm() / 100.0 : JSONObject.NULL)
                .put("sumbu", sumbu).put("kontrol", kontrol).put("fase", fase).put("perintah", perintah).put("orang", orang).toString();
    }
}
