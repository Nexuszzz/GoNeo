package id.naufal.tellotouch.core;

/**
 * One position sample from the drone's own vision positioning (VPS), in its start frame:
 * north = forward at power-on, east = right, yaw clockwise from north. Not GPS.
 * @param valid the drone marks the position as valid and its vision system sees the ground.
 */
public record Vps(double north, double east, double vNorth, double vEast, double yawDeg, int heightCm, boolean valid, long atMs) {
    public interface Source {
        Vps vps();
        /** True when the position is added up from speeds (SDK mode) instead of measured: RTH then ends in a hover near H. */
        default boolean estimated() { return false; }
        /** Rough size of the position error (m) that has built up since take off. */
        default double errorM() { return .3; }
        /** Why an autopilot should not start on this position now, or null. */
        default String problem() { return null; }
        /** How far the drone leans from level (degrees), or NaN. In a hover it leans into the wind. */
        default double tiltDeg() { return Double.NaN; }
        /** An autopilot is flying: keep the learned axes as they are. */
        default void hold(boolean value) { }
    }
    /** Speed along the nose, m/s. */
    public double forward() { double a = Math.toRadians(yawDeg); return vNorth * Math.cos(a) + vEast * Math.sin(a); }
    public double distanceTo(double n, double e) { return Math.hypot(n - north, e - east); }
    /** Clockwise bearing (deg, 0 = north) from this sample to (n, e). */
    public double bearingTo(double n, double e) { return Math.toDegrees(Math.atan2(e - east, n - north)); }
    public static double wrap(double deg) { return ((deg % 360) + 540) % 360 - 180; }
}
