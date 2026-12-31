package id.naufal.tellotouch.core;

/**
 * Learns how a position or velocity frame lies relative to the drone's heading, from the sticks the pilot already gave:
 * if "forward" moved the numbers sideways, the frame is turned by 90 degrees. The Tello protocols are not documented by
 * the maker on this point, so an autopilot must not simply assume it. Angles: degrees, clockwise (north to east) positive.
 */
final class FrameFit {
    private double dot, cross, uu, vv, seconds;
    void reset() { dot = cross = uu = vv = seconds = 0; }
    /** @param u commanded direction and @param v measured velocity, both as (north, east) in the candidate frame. */
    void add(double uN, double uE, double vN, double vE, double dt) {
        dot += (uN * vN + uE * vE) * dt; cross += (uN * vE - uE * vN) * dt;
        uu += (uN * uN + uE * uE) * dt; vv += (vN * vN + vE * vE) * dt; seconds += dt;
    }
    double seconds() { return seconds; }
    /** 1 = the measured motion follows the sticks perfectly (up to one fixed turn), 0 = unrelated. */
    double coherence() { return uu <= 0 || vv <= 0 ? 0 : Math.hypot(dot, cross) / Math.sqrt(uu * vv); }
    double angleDeg() { return Math.toDegrees(Math.atan2(cross, dot)); }
    /** Speed (m/s) at full stick. */
    double gain() { return uu <= 0 ? 0 : Math.hypot(dot, cross) / uu; }
}
