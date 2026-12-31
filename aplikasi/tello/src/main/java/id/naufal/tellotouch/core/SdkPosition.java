package id.naufal.tellotouch.core;

/**
 * Estimated position in SDK mode. The SDK has no position, but its 10 Hz state packet does carry the drone's own ground
 * speed (vgx, vgy) and heading. Adding those up from take off gives a position that drifts slowly: good enough to come
 * back near H, not good enough to land on it. That is why RTH in this mode ends in a hover.
 *
 * What is known about the numbers: steps of 0.1 m/s (SDK 3.0 guide: dm/s), axes fixed at power-on, signs reversed
 * (measured by others on a Tello EDU). The axes are not documented, so four readings are kept side by side (fixed or
 * turning with the drone, normal or mirrored) and the one that follows the pilot's sticks wins.
 * Because 0.1 m/s steps are coarse, the speed inside one step is filled in from the sticks. Everything is added up in
 * steps and turned into metres at the end: some sources call the steps cm/s. A Tello does at most 8 m/s, so numbers
 * that would mean over 11 m/s at full stick are read that way. Independent of Android.
 */
public final class SdkPosition implements Vps.Source {
    static final double STEP = .1, SMALL_STEP = .01, TOO_FAST = 11 / STEP, MIN_STICK = .08, MIN_STEPS = 2, LEARN_S = 1.0, MIN_COHERENCE = .6;
    private static final int MODELS = 4; // bit 0: second axis mirrored, bit 1: axes turn with the drone
    private final FrameFit[] fit = new FrameFit[MODELS]; private final StickLag stick = new StickLag();
    private final double[] n = new double[MODELS], e = new double[MODELS], vn = new double[MODELS], ve = new double[MODELS];
    private double yaw, path, gaps; private int heightCm, model; private long at = -1; private boolean active, held;
    private final double prior;
    /** Tello SDK: speeds with reversed axes, see above. */
    public SdkPosition() { this(180); }
    /** @param priorDeg how the speed axes lie relative to the heading, until the flight has shown it (0 = same axes). */
    public SdkPosition(double priorDeg) { prior = priorDeg; for (int k = 0; k < MODELS; k++) fit[k] = new FrameFit(); }

    /** Take off: this spot is (0, 0). What was learned about the axes stays, the drone was not restarted. */
    public synchronized void start() {
        java.util.Arrays.fill(n, 0); java.util.Arrays.fill(e, 0); java.util.Arrays.fill(vn, 0); java.util.Arrays.fill(ve, 0);
        path = gaps = 0; at = -1; stick.reset(); active = true; held = false;
    }
    public synchronized void stop() { active = false; }
    private volatile double tilt = Double.NaN;
    @Override public double tiltDeg() { return tilt; }
    public synchronized void stick(Rc rc, long now) { stick.set(rc, now); }

    /** One SDK state packet, e.g. "...;yaw:12;vgx:-3;vgy:0;vgz:0;...;h:80;...". Packets without speed are ignored. */
    public void packet(String text, long now) {
        Integer pitch = field(text, "pitch"), roll = field(text, "roll");
        tilt = pitch == null || roll == null || Math.abs(pitch) > 180 || Math.abs(roll) > 180 ? Double.NaN : Math.hypot(pitch, roll);
        Integer x = field(text, "vgx"), y = field(text, "vgy"), heading = field(text, "yaw"), h = field(text, "h");
        if (x == null || y == null || heading == null || h == null || Math.abs(x) > 1200 || Math.abs(y) > 1200 || Math.abs(heading) > 360) return;
        state(x, y, heading, h, now);
    }
    static Integer field(String text, String name) {
        for (String item : text.split(";")) {
            int colon = item.indexOf(':');
            if (colon > 0 && item.substring(0, colon).trim().equals(name)) try { return Integer.parseInt(item.substring(colon + 1).trim()); } catch (NumberFormatException bad) { return null; }
        }
        return null;
    }
    /** The same for a drone whose speeds arrive as numbers: steps of 0.1 m/s along two fixed axes, heading and height. */
    public void speeds(int first, int second, double headingDeg, int heightCm, double tiltDeg, long now) { tilt = tiltDeg; state(first, second, (int) Math.round(headingDeg), heightCm, now); }
    synchronized void state(int vgx, int vgy, int yawDeg, int h, long now) {
        if (!active || now < at) return;
        yaw = yawDeg; heightCm = h; stick.advance(now);
        long gap = at < 0 ? 0 : now - at; double dt = Math.min(gap, 500) / 1000.0; at = now;
        double uN = stick.north(yaw), uE = stick.east(yaw), a = Math.toRadians(yaw), cos = Math.cos(a), sin = Math.sin(a);
        boolean moving = stick.size() > MIN_STICK && Math.hypot(vgx, vgy) >= MIN_STEPS;
        for (int k = 0; k < MODELS; k++) {
            boolean turning = (k & 2) != 0; double x = vgx, y = vgy * ((k & 1) == 0 ? 1 : -1);
            if (moving) fit[k].add(uN, uE, turning ? x * cos - y * sin : x, turning ? x * sin + y * cos : y, dt);
            if (fit[k].seconds() >= LEARN_S && fit[k].coherence() >= MIN_COHERENCE) {
                double f = Math.toRadians(fit[k].angleDeg()), g = fit[k].gain();
                double pN = g * (uN * Math.cos(f) - uE * Math.sin(f)), pE = g * (uN * Math.sin(f) + uE * Math.cos(f));
                double pX = turning ? pN * cos + pE * sin : pN, pY = turning ? pE * cos - pN * sin : pE;
                x = Math.max(x - 1, Math.min(x + 1, pX)); y = Math.max(y - 1, Math.min(y + 1, pY));
            }
            vn[k] = turning ? x * cos - y * sin : x; ve[k] = turning ? x * sin + y * cos : y;
            n[k] += vn[k] * dt; e[k] += ve[k] * dt;
        }
        double speed = Math.hypot(vn[model], ve[model]); path += speed * dt;
        if (gap > 500) gaps += (speed * unit() + .2) * (gap - 500) / 1000.0; // blind time: the drone may have been anywhere in reach
        if (!held) choose();
    }
    private void choose() {
        double best = -1; int pick = model;
        for (int k = 0; k < MODELS; k++) {
            if (fit[k].seconds() < LEARN_S) continue;
            double score = fit[k].coherence() + (k == 0 ? .05 : 0); // the documented reading, unless the flight says otherwise
            if (score > best) { best = score; pick = k; }
        }
        model = pick;
    }
    private double unit() { return learned() && fit[model].gain() > TOO_FAST ? SMALL_STEP : STEP; }
    private boolean learned() { return fit[model].seconds() >= LEARN_S; }
    /** Heading in the frame of the position. Reversed axes until the flight has shown it. */
    private double frameYaw() { return Vps.wrap(yaw + (learned() ? fit[model].angleDeg() : prior)); }

    @Override public synchronized Vps vps() {
        double u = unit(); return !active || at < 0 ? null : new Vps(n[model] * u, e[model] * u, vn[model] * u, ve[model] * u, frameYaw(), heightCm, true, at);
    }
    @Override public boolean estimated() { return true; }
    @Override public synchronized double errorM() { return .3 + .08 * path * unit() + gaps; }
    @Override public synchronized void hold(boolean value) { held = value; }
    @Override public synchronized String problem() {
        if (!active || at < 0) return "Posisi belum dihitung. Take off lewat tombol di aplikasi dahulu.";
        if (!learned()) return "Arah gerak drone belum terbaca. Terbangkan maju sekitar 2 detik, lalu tekan RTH lagi.";
        if (fit[model].coherence() < MIN_COHERENCE) return "Gerak drone tidak cocok dengan stik (angin atau lantai tidak terbaca). RTH tidak aman; kendalikan manual.";
        return null;
    }
    public synchronized String diagnostics() {
        return String.format(java.util.Locale.US, "posisi=%.1f,%.1f±%.1f m model=%d putar=%.0f cocok=%.2f belajar=%.1fs langkah=%.2f", n[model] * unit(), e[model] * unit(), errorM(), model, fit[model].angleDeg(), fit[model].coherence(), fit[model].seconds(), unit());
    }
}
