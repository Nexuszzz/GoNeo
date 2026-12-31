package id.naufal.tellotouch.ai;

/**
 * What a person wears, as 78 numbers: the colours of the chest, the belly and the legs. Follow-me uses it to stay with the
 * same person when someone else walks past. It only separates people inside one flight: nothing about a face is measured,
 * nothing is stored or sent. Independent of Android.
 *
 * Checked on 57 real people in a 1:50 event video: the followed person looks more alike than somebody else in the same
 * picture in 98% of the comparisons. People in the same uniform can still not be told apart this way.
 */
public final class CiriOrang {
    private static final int HUES = 16, GREYS = 10;
    public static final int BINS = HUES + GREYS, SIZE = 3 * BINS;
    private static final double[] WEIGHT = {.35, .35, .30};
    private CiriOrang() { }

    /** @param pixels ARGB image of {@code width} x {@code height}; the box is in pixels of that image. Null when it is too small to judge. */
    public static float[] of(int[] pixels, int width, int height, double left, double top, double right, double bottom) {
        double w = right - left, h = bottom - top;
        if (w < 5 || h < 14) return null;
        float[] look = new float[SIZE];
        // The middle of the box: the edges mostly show what is behind the person.
        band(pixels, width, height, left + w * .25, right - w * .25, top + h * .17, top + h * .34, look, 0);
        band(pixels, width, height, left + w * .25, right - w * .25, top + h * .34, top + h * .52, look, BINS);
        band(pixels, width, height, left + w * .25, right - w * .25, top + h * .56, top + h * .88, look, 2 * BINS);
        return look;
    }
    private static void band(int[] px, int width, int height, double l, double r, double t, double b, float[] out, int at) {
        int x0 = Math.max(0, (int) l), x1 = Math.min(width, (int) Math.ceil(r)), y0 = Math.max(0, (int) t), y1 = Math.min(height, (int) Math.ceil(b)); double sum = 0;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            int p = px[y * width + x], red = p >> 16 & 255, green = p >> 8 & 255, blue = p & 255, max = Math.max(red, Math.max(green, blue)), min = Math.min(red, Math.min(green, blue));
            double value = max / 255.0, spread = max - min, colour = max == 0 ? 0 : Math.max(0, Math.min(1, (spread / max - .15) / .25)) * Math.min(1, value / .25);
            if (colour > 0) {
                double hue = max == red ? (green - blue) / spread : max == green ? 2 + (blue - red) / spread : 4 + (red - green) / spread;
                hue = (hue + 6) % 6 / 6 * HUES; int low = (int) hue; double part = hue - low; // shared between neighbours: light changes shift a colour a little
                out[at + low % HUES] += (float) (colour * (1 - part)); out[at + (low + 1) % HUES] += (float) (colour * part);
            }
            double grey = value * (GREYS - 1); int low = Math.min(GREYS - 2, (int) grey); double part = grey - low;
            out[at + HUES + low] += (float) ((1 - colour) * (1 - part)); out[at + HUES + low + 1] += (float) ((1 - colour) * part);
            sum++;
        }
        if (sum > 0) for (int i = 0; i < BINS; i++) out[at + i] /= (float) sum;
    }
    /** 1 = the same clothes, 0 = nothing in common, NaN when one of them is unknown. Hidden legs count less. */
    public static double alike(float[] a, float[] b) {
        if (a == null || b == null || a.length != SIZE || b.length != SIZE) return Double.NaN;
        double[] part = new double[3];
        for (int i = 0; i < SIZE; i++) part[i / BINS] += Math.sqrt(a[i] * b[i]);
        double upper = WEIGHT[0] * part[0] + WEIGHT[1] * part[1];
        return Math.max(upper + WEIGHT[2] * part[2], .95 * upper / (WEIGHT[0] + WEIGHT[1]));
    }
    /** {@code old} moved a little toward {@code seen}. */
    public static float[] blend(float[] old, float[] seen, double part) {
        if (old == null) return seen == null ? null : seen.clone(); if (seen == null) return old;
        float[] out = new float[SIZE]; for (int i = 0; i < SIZE; i++) out[i] = (float) (old[i] + (seen[i] - old[i]) * part); return out;
    }
}
