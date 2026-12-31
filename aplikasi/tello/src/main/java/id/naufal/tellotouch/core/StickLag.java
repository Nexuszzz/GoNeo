package id.naufal.tellotouch.core;

/** The sticks as the drone follows them: a Tello needs about 0.4 s to reach a commanded speed. Body axes, -1..1. */
final class StickLag {
    static final double TAU_S = .4;
    private double forward, right, f, r; private long at = -1;
    void reset() { forward = right = f = r = 0; at = -1; }
    void set(Rc rc, long now) { advance(now); f = rc.pitch() / 100.0; r = rc.roll() / 100.0; }
    void advance(long now) {
        if (at >= 0 && now > at) { double k = 1 - Math.exp(-(now - at) / 1000.0 / TAU_S); forward += (f - forward) * k; right += (r - right) * k; }
        if (at < 0 || now > at) at = now;
    }
    double size() { return Math.hypot(forward, right); }
    double north(double yawDeg) { double a = Math.toRadians(yawDeg); return forward * Math.cos(a) - right * Math.sin(a); }
    double east(double yawDeg) { double a = Math.toRadians(yawDeg); return forward * Math.sin(a) + right * Math.cos(a); }
}
