package id.zekken.moontopia.core;

/**
 * Mengukur bagian gambar yang belum pernah terisi. Decoder software mengisi area tanpa data dengan abu-abu
 * tengah yang rata (RGB 130). Terukur dari sesi nyata: gambar rusak 0,66, gambar bagus 0,00.
 */
public final class PictureHealth {
    private static final int LOW = 118, HIGH = 142, NEUTRAL = 6, FLAT = 2;

    private PictureHealth() {}

    /** @return 0 (terisi penuh) sampai 1 (kosong total). */
    public static double blank(int[] argb, int width) {
        if (argb == null || width < 2 || argb.length < width) return 0;
        int empty = 0, counted = 0;
        for (int i = 0; i < argb.length; i++) {
            if (i % width == 0) continue;
            counted++;
            int a = argb[i], b = argb[i - 1];
            int r = a >> 16 & 255, g = a >> 8 & 255, bl = a & 255;
            int max = Math.max(r, Math.max(g, bl)), min = Math.min(r, Math.min(g, bl));
            int mean = (r + g + bl) / 3;
            if (max - min > NEUTRAL || mean < LOW || mean > HIGH) continue;
            // Permukaan abu-abu sungguhan selalu punya noise kamera; area kosong tidak.
            if (Math.abs(r - (b >> 16 & 255)) <= FLAT && Math.abs(g - (b >> 8 & 255)) <= FLAT && Math.abs(bl - (b & 255)) <= FLAT) empty++;
        }
        return counted == 0 ? 0 : (double) empty / counted;
    }
}
