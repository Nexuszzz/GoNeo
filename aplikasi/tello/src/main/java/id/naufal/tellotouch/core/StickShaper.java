package id.naufal.tellotouch.core;

/**
 * Turns on/off keys into a stick that moves like a hand: it starts small, builds up, and lets go softly.
 * Without it a key jumps from 0 to the full RC value in one packet, so the Tello tips over hard at every press
 * and brakes hard at every release.
 *
 * Only the pilot's keys pass through here. Hover, Land, emergency, lost focus and a stopped link call
 * {@link #reset()}: those are always an immediate zero, never a ramp.
 */
public final class StickShaper {
    /** @param kick part of the target given at once, so a key never feels dead. Scales: yaw and climb react faster than a tilt. */
    public enum Response {
        HALUS("Halus", 450, 200, .20, .70, .80),
        SEDANG("Sedang", 220, 120, .35, .85, .90),
        LANGSUNG("Langsung", 0, 0, 1, 1, 1);
        public final String label; final int riseMs, releaseMs; final double kick, yaw, throttle;
        Response(String label, int riseMs, int releaseMs, double kick, double yaw, double throttle) {
            this.label = label; this.riseMs = riseMs; this.releaseMs = releaseMs; this.kick = kick; this.yaw = yaw; this.throttle = throttle;
        }
        public Response next() { return values()[(ordinal() + 1) % values().length]; }
        public static Response read(String name) { for (Response r : values()) if (r.name().equals(name)) return r; return HALUS; }
    }
    private Response response = Response.HALUS;
    private double roll, pitch, throttle, yaw;

    public synchronized Response response() { return response; }
    public synchronized void response(Response value) { response = value == null ? Response.HALUS : value; }
    /** Sticks centred now. */
    public synchronized void reset() { roll = pitch = throttle = yaw = 0; }
    /** Continue from what is being sent (an autopilot), so taking over by hand has no step. */
    public synchronized void follow(Rc sent) { roll = sent.roll(); pitch = sent.pitch(); throttle = sent.throttle(); yaw = sent.yaw(); }

    /** @param wanted key vector at full speed; @param speed the chosen RC value, which sets the ramp in RC per second. */
    public synchronized Rc step(Rc wanted, int speed, double seconds) {
        Response r = response;
        if (r.riseMs == 0) { follow(wanted); return wanted; }
        roll = move(roll, wanted.roll(), speed, seconds, r); pitch = move(pitch, wanted.pitch(), speed, seconds, r);
        throttle = move(throttle, wanted.throttle() * r.throttle, speed, seconds, r); yaw = move(yaw, wanted.yaw() * r.yaw, speed, seconds, r);
        return new Rc(round(roll), round(pitch), round(throttle), round(yaw));
    }
    private static double move(double at, double target, int speed, double seconds, Response r) {
        // Reversing first lets go of the old direction, then builds up the new one.
        if (at != 0 && target * at <= 0) {
            double step = Math.max(speed, Math.abs(at)) * seconds * 1000 / r.releaseMs, left = Math.abs(at) - step;
            return left > 0 ? Math.copySign(left, at) : 0;
        }
        double size = Math.abs(at), goal = Math.abs(target);
        if (size > goal) size = Math.max(goal, size - Math.max(speed, size) * seconds * 1000 / r.releaseMs);
        else size = Math.min(goal, Math.max(size, goal * r.kick) + speed * seconds * 1000 / r.riseMs);
        return Math.copySign(size, target);
    }
    /** A held key is never rounded down to "no command": RC 1 stays RC 1. */
    private static int round(double v) { return v == 0 ? 0 : (int) Math.copySign(Math.max(1, Math.round(Math.abs(v))), v); }
}
