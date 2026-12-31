package id.zekken.moontopia.suara;

/**
 * Koreksi GPS untuk posisi Neo yang dijumlahkan dari kecepatan. Letak GPS di paket status diambil dari dokumentasi publik dan
 * belum terbukti di Neo asli, jadi GPS harus membuktikan diri di setiap penerbangan: pergeserannya harus cocok dengan
 * pergeseran dari kecepatan. Sebelum itu, atau kalau tidak cocok, GPS sama sekali tidak dipakai.
 * Koordinatnya hanya dipakai di sini: tidak dicatat, tidak dikirim. Tanpa Android.
 */
final class GpsNeo {
    static final int SATELIT = 8, MUTU = 3; static final double BUKTI_M = 6, GALAT_M = 2.5, LAJU_KOREKSI = .3; private static final double BUMI = 6378137;
    private boolean ada, terbukti, ditolak; private double lat0, lon0, n0, e0, geserN, geserE, galatSaatIni; private int cocok, meleset; private long baikSejak = -1, pada = -1;

    void mulai() { ada = terbukti = ditolak = false; geserN = geserE = 0; cocok = meleset = 0; baikSejak = pada = -1; }
    /** @param n posisi dari kecepatan (utara), @param e (timur), @param galat perkiraan salahnya; @param sah satelit dan mutunya cukup menurut drone. */
    void amati(double n, double e, double galat, double lat, double lon, boolean sah, long now) {
        if (ditolak) return;
        if (!sah || !Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 85 || Math.abs(lon) > 180 || Math.abs(lat) + Math.abs(lon) < .001) { baikSejak = -1; return; }
        if (baikSejak < 0) baikSejak = now;
        if (now - baikSejak < 2000) return;
        if (!ada) { ada = true; lat0 = lat; lon0 = lon; n0 = n + geserN; e0 = e + geserE; pada = now; return; }
        double dn = Math.toRadians(lat - lat0) * BUMI, de = Math.toRadians(lon - lon0) * BUMI * Math.cos(Math.toRadians(lat0)), kn = n - n0, ke = e - e0, jauh = Math.hypot(kn, ke), beda = Math.hypot(dn - kn, de - ke);
        if (!terbukti) {
            if (jauh < BUKTI_M) return;
            if (beda <= Math.max(3, .3 * jauh)) { meleset = 0; if (++cocok >= 10) { terbukti = true; pada = now; } } else { cocok = 0; if (++meleset >= 20) ditolak = true; }
            return;
        }
        double dt = Math.max(0, Math.min(.5, (now - pada) / 1000.0)); pada = now;
        if (beda > 15 + .3 * jauh) { if (++meleset >= 20) { terbukti = false; ditolak = true; } return; } meleset = 0;
        double mauN = n0 + dn - n - geserN, mauE = e0 + de - e - geserE, ukuran = Math.hypot(mauN, mauE), langkah = Math.min(ukuran * dt / 4, LAJU_KOREKSI * dt);
        if (ukuran > 1e-6) { geserN += mauN / ukuran * langkah; geserE += mauE / ukuran * langkah; } galatSaatIni = galat;
    }
    boolean terbukti() { return terbukti; }
    double geserN() { return geserN; }
    double geserE() { return geserE; }
    /** Perkiraan salah posisi: GPS bila dipakai, ditambah yang menumpuk sejak GPS terakhir terlihat. */
    double galat(double dariKecepatan, long now) { return terbukti ? Math.min(dariKecepatan, GALAT_M + Math.max(0, dariKecepatan - galatSaatIni)) : dariKecepatan; }
    String keadaan() { return ditolak ? "tidak cocok, tidak dipakai" : terbukti ? "dipakai" : ada ? "menunggu bukti" : "belum ada"; }
}
