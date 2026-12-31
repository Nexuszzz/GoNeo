package id.naufal.tellotouch.core;

import java.util.ArrayDeque;

/**
 * Position in FPV mode, from the drone's own vision odometry (MVO) and its heading (IMU). Two things the raw numbers do
 * wrong are repaired here, so RTH does not have to give up:
 * - In poor light MVO restarts somewhere else, tens of metres away. The drone did not move that far, so the new numbers
 *   are shifted onto the place where it really was, and H stays where it was.
 * - Heading and position may not share the same "north". The sticks show the difference while the pilot flies.
 * Independent of Android.
 */
public final class MvoPosition {
    static final long YAW_STALE_MS = 800; static final double MIN_STICK = .08, MIN_SPEED = .15, LEARN_S = 1.0, MIN_COHERENCE = .6, TURN_DEG = 15;
    private record Point(double n, double e, long at) { }
    private final FrameFit frame = new FrameFit(), speedFit = new FrameFit(); private final StickLag stick = new StickLag();
    private final ArrayDeque<Point> trail = new ArrayDeque<>();
    private double yaw = Double.NaN, n, e, vn, ve, rawN, rawE, shiftN, shiftE, path, lost, heldTurn; private long yawAt, at = -1; private boolean valid, held; private int restarts;

    /** Take off: a new flight, but the drone was not restarted, so the learned direction stays. */
    public synchronized void start() { path = lost = 0; restarts = 0; at = -1; valid = false; held = false; trail.clear(); stick.reset(); }
    public synchronized void stick(Rc rc, long now) { stick.set(rc, now); }
    public synchronized void yaw(double deg, long now) { yaw = deg; yawAt = now; }

    /** @param ok the drone marks this position as valid. */
    public synchronized void sample(double north, double east, double speedN, double speedE, boolean ok, long now) {
        if (!ok) { valid = false; return; }
        if (at >= 0 && now <= at) return;
        stick.advance(now);
        if (at >= 0) {
            double dt = (now - at) / 1000.0, fast = Math.max(Math.hypot(vn, ve), Math.hypot(speedN, speedE)), move = Math.hypot(north - rawN, east - rawE);
            if (move > (fast + (dt > 1 ? .5 : 0)) * dt * 2 + .8) { // further than it can have flown: MVO restarted
                double goN = vn * Math.min(dt, 1), goE = ve * Math.min(dt, 1);
                shiftN += rawN + goN - north; shiftE += rawE + goE - east;
                lost += .2 + (fast * .5 + .2) * dt; restarts++; trail.clear();
            } else { path += move; if (dt > 1) lost += .1 * dt; }
        }
        rawN = north; rawE = east; at = now; valid = true; n = north + shiftN; e = east + shiftE;
        trail.addLast(new Point(n, e, now)); while (trail.size() > 2 && now - trail.peekFirst().at() > 450) trail.pollFirst();
        Point old = trail.peekFirst(); double dt = (now - old.at()) / 1000.0;
        if (dt < .15) return;
        double seenN = (n - old.n()) / dt, seenE = (e - old.e()) / dt, step = Math.min(.25, dt);
        if (Math.hypot(seenN, seenE) > MIN_SPEED) {
            speedFit.add(seenN, seenE, speedN, speedE, step);
            if (!Double.isNaN(yaw) && stick.size() > MIN_STICK) frame.add(stick.north(yaw), stick.east(yaw), seenN, seenE, step);
        }
        // The reported speed is quicker than the one from positions, but only useful if it speaks about the same axes.
        boolean agrees = speedFit.seconds() >= .5 && speedFit.coherence() > .8 && Math.abs(speedFit.angleDeg()) < 35 && speedFit.gain() > .5 && speedFit.gain() < 2;
        vn = agrees ? speedN : seenN; ve = agrees ? speedE : seenE;
    }
    private boolean learned() { return frame.seconds() >= LEARN_S && frame.coherence() >= MIN_COHERENCE; }
    private double turn() { return held ? heldTurn : learned() && Math.abs(frame.angleDeg()) > TURN_DEG ? frame.angleDeg() : 0; }

    /** Null until position and heading have both arrived. */
    public synchronized Vps vps(int heightCm, boolean seesGround) {
        if (at < 0 || Double.isNaN(yaw)) return null;
        return new Vps(n, e, vn, ve, Vps.wrap(yaw + turn()), heightCm, valid && seesGround && Math.abs(at - yawAt) <= YAW_STALE_MS, at);
    }
    public synchronized double errorM() { return .3 + .02 * path + lost; }
    public synchronized int restarts() { return restarts; }
    /** While an autopilot flies, the direction stays as learned from the pilot. */
    public synchronized void hold(boolean value) { if (value && !held) heldTurn = turn(); held = value; }
    public synchronized String problem() {
        if (frame.seconds() >= LEARN_S && frame.coherence() < MIN_COHERENCE) return "Posisi VPS tidak mengikuti gerak stik (cahaya kurang, lantai polos, atau angin). RTH tidak aman; kendalikan manual.";
        if (lost > 5) return String.format(java.util.Locale.US, "VPS terlalu lama hilang: posisi H bisa meleset %.0f m. Kendalikan manual.", errorM());
        return null;
    }
    public synchronized String diagnostics() {
        return String.format(java.util.Locale.US, "putar=%.0f cocok=%.2f mvoUlang=%d galat=%.1fm", frame.angleDeg(), frame.coherence(), restarts, errorM());
    }
}
