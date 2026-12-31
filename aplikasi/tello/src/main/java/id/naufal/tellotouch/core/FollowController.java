package id.naufal.tellotouch.core;

import id.naufal.tellotouch.ai.CiriOrang;
import id.naufal.tellotouch.ai.PersonBox;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;

/**
 * Follow-me: turns person boxes from the camera into RC yaw (face the person) and pitch (keep distance). Used by the
 * Tello and the Neo. No roll, and no throttle: the drone holds its own height.
 *
 * Latency: a box shows the scene ~{@link #CAMERA_DELAY_MS} before {@code frameAt}. While the drone turns or flies, the
 * old picture is wrong by exactly the motion made since. The person is therefore tracked in the world: a direction
 * (drone yaw at that moment + angle in the picture) and a distance whose change is split into the drone's own speed and
 * the person's. So the drone's own motion does not feed back through the delay, and it can walk along at the person's
 * speed instead of falling behind until the distance error is large. Without recent yaw it does not steer at all;
 * without a measured speed the sticks and a first guess of the drone's top speed stand in for it.
 *
 * Which person: the one in the middle at start. Later boxes must be near the prediction and wear similar clothes
 * ({@link CiriOrang}). Hidden legs or a cut box would look like a person far away, so width is used as a second ruler and
 * the nearer answer wins. A short gap holds a reduced command; a longer gap stops flying and only turns, up to one full
 * circle, until the same clothes are seen again; then following ends.
 * It runs only while armed and flying; any manual key cancels it.
 */
public final class FollowController {
    public enum State { OFF, SEARCHING, TRACKING, PREDICTING, LOST }
    /**
     * @param topSpeed first guess of the speed (m/s) at full stick, @param turnRate degrees per second at full stick;
     *                 both are corrected in flight from what the drone reports.
     */
    public record Drone(double hfovDeg, double vfovDeg, double topSpeed, double turnRate, int stickMax, int yawMax) {
        /** 82.6° diagonal, 4:3 picture. */
        public static final Drone TELLO = new Drone(70.1, 55.6, 2.5, 100, 70, 70);
        /** 117.6° lens, 16:9 picture, a little cropped by the stabilisation: the exact live angle is not published.
         *  The speed is a high guess on purpose, so the first seconds are slow rather than wild. */
        public static final Drone NEO = new Drone(95, 63, 6, 100, 50, 50);
        double tanH() { return Math.tan(Math.toRadians(hfovDeg / 2)); }
        double tanV() { return Math.tan(Math.toRadians(vfovDeg / 2)); }
        public double distance(double boxHeight) { return PERSON_HEIGHT_M / (Math.max(.01, boxHeight) * 2 * tanV()); }
        public double boxHeight(double meters) { return PERSON_HEIGHT_M / (meters * 2 * tanV()); }
        /** Picture x (0..1) -> angle from the camera axis, degrees, positive right. */
        public double angle(double x) { return Math.toDegrees(Math.atan((x - .5) * 2 * tanH())); }
    }
    public static final double HFOV_DEG = Drone.TELLO.hfovDeg, VFOV_DEG = Drone.TELLO.vfovDeg, PERSON_HEIGHT_M = 1.7;
    public static final double[] DISTANCES_M = {2.5, 3.5, 5.0};
    public static final long CAMERA_DELAY_MS = 200, PREDICT_MS = 700, LOST_MS = 1500, LOOK_MS = 1500, GIVE_UP_MS = 17000, SEARCH_MS = 6000, LOAD_MS = 15000;
    public static final double FORWARD_MS = 1.6, BACK_MS = .8, BACK_NEAR_MS = 1.2, SEARCH_DEG_S = 30, NEAR_M = 1.3, LEASH_M = 35;
    /** Without a measured speed the real speed is a guess, so the sticks stay smaller. */
    public static final int BLIND_STICK_MAX = 45, SLEW_PER_TICK = 8, BRAKE_PER_TICK = 16;
    static final double K_YAW = 2.0, K_DIST = .9, YAW_DEADBAND_DEG = 2, FACE_FULL_DEG = 12, FACE_NONE_DEG = 30;
    static final double GATE_DEG = 13, GATE_GROW_DEG = 18, REACQUIRE_GATE_DEG = 30, GATE_LOG = .45, ALPHA = .55, BETA = .2, ALPHA_D = .55, BETA_D = .22, VB_MAX = 60, VP_MAX = 2.2;
    /** Wider for its height than this times the usual build = legs hidden (or arms out: then it only keeps more distance). */
    static final double HIDDEN = 1.5;
    /** Clothes: this much below what is usual for this person means somebody else, unless nobody else is around and the place fits exactly. */
    static final double LESS = .09, SURE = .04, SAME_MIN = .80, SAME_MAX = .90, MAYBE = .6;
    /** The start looks at a few pictures before it decides, so one missed detection does not pick the person beside. */
    static final int CHOOSE_LOOKS = 4;
    /** A box this far from the prediction must be seen twice: one missed detection must not hand the lock to a neighbour. */
    static final double ODD_DEG = 6, ODD_LOG = .25;
    static final long LEAD_MS = 350, YAW_MAX_AGE_MS = 1000, SPEED_MAX_AGE_MS = 600;

    private final Drone drone;
    public FollowController() { this(Drone.TELLO); }
    public FollowController(Drone drone) { this.drone = drone; learnTop(); }
    public Drone drone() { return drone; }

    private State state = State.OFF;
    private double targetM = DISTANCES_M[1];
    // b = person direction (deg, unwrapped world), d = distance (m), vp = how fast the person walks away (m/s); all at scene time tAt
    private double b, vb, d, vp; private long tAt, seenAt, startedAt, firstLookAt; private double lastSide;
    private boolean cut, feetCut, leftAtEdge; private double shape = .3; private int shapes; private float[] look; private int looks; private double usual;
    private PersonBox choice; private double choiceCost, choiceB; private long choiceAt; private int chosenLooks, odd;
    private PersonBox target; private long targetAt;
    private double sentYaw, sentPitch, homeDistance = Double.NaN;
    private String status = "Ikuti orang: OFF", ended;
    private final ArrayDeque<double[]> yaws = new ArrayDeque<>(), speeds = new ArrayDeque<>(); private double unwrapped;
    // Own speed: the last measured one, and the sticks as the drone follows them.
    private double measured = Double.NaN, lagPitch, lagYaw, top, turn, uu, uv, yy, yv; private long measuredAt, tickAt;

    public synchronized State state() { return state; }
    public synchronized boolean active() { return state != State.OFF; }
    public synchronized String status() { return status; }
    /** Follow-me needs recent yaw telemetry. */
    public synchronized boolean hasYaw(long now) { return !yaws.isEmpty() && now - (long) yaws.peekLast()[0] <= YAW_MAX_AGE_MS; }
    /** Set when following stopped on its own (target gone); read once by the UI. */
    public synchronized String takeEnded() { String e = ended; ended = null; return e; }
    public synchronized double targetM() { return targetM; }
    public synchronized void targetM(double meters) { targetM = Math.max(DISTANCES_M[0], Math.min(DISTANCES_M[DISTANCES_M.length - 1], meters)); }
    /** Estimated distance to the followed person (NaN if not tracking). */
    public synchronized double distanceM() { return state == State.TRACKING || state == State.PREDICTING ? d : Double.NaN; }
    /** The box that is being followed, while it is fresh; for drawing. */
    public synchronized PersonBox target(long now) { return state != State.OFF && target != null && now - targetAt < 700 ? target : null; }
    public static double distance(double boxHeight) { return Drone.TELLO.distance(boxHeight); }
    public static double boxHeight(double meters) { return Drone.TELLO.boxHeight(meters); }
    public static double angle(double x) { return Drone.TELLO.angle(x); }

    /** Drone yaw from telemetry (clockwise degrees, any wrap). Keeps ~1.5 s of history. */
    public synchronized void yaw(long at, double degrees) {
        double[] last = yaws.peekLast(); if (last != null && at <= last[0]) return;
        if (last == null) unwrapped = degrees; else unwrapped += ((degrees - wrap(last[2])) % 360 + 540) % 360 - 180;
        yaws.addLast(new double[]{at, unwrapped, degrees});
        while (yaws.size() > 2 && at - yaws.peekFirst()[0] > 1500) yaws.removeFirst();
        double[] old = null; for (double[] y : yaws) if (at - y[0] <= 350) { old = y; break; }
        if (state != State.OFF && old != null && at - old[0] >= 180 && Math.abs(lagYaw) > .08) { double rate = (unwrapped - old[1]) / (at - old[0]) * 1000, dt = .1; yy += lagYaw * lagYaw * dt; yv += lagYaw * rate * dt; learnTop(); }
    }
    /** The drone's own speed along its nose (m/s, forward positive) from telemetry; NaN when it cannot be trusted. */
    public synchronized void speed(long at, double forward) {
        if (!Double.isFinite(forward) || Math.abs(forward) > 12) { measured = Double.NaN; return; }
        if (at <= measuredAt && !Double.isNaN(measured)) return;
        double dt = Double.isNaN(measured) ? .1 : Math.min(.2, (at - measuredAt) / 1000.0); measured = forward; measuredAt = at;
        if (state != State.OFF && Math.abs(lagPitch) > .06) { uu += lagPitch * lagPitch * dt; uv += lagPitch * forward * dt; learnTop(); }
    }
    /** First guess, replaced by the flight itself: a few seconds of real motion weigh as much as the guess. */
    private void learnTop() {
        top = clamp((.06 * drone.topSpeed + uv) / (.06 + uu), drone.topSpeed * .4, drone.topSpeed * 2.5);
        turn = clamp((.06 * drone.turnRate + yv) / (.06 + yy), drone.turnRate * .5, drone.turnRate * 2);
    }
    /** Distance from the take-off point (m), or NaN when unknown. Beyond {@link #LEASH_M} it only turns. */
    public synchronized void home(double meters) { homeDistance = meters; }
    private boolean speedKnown(long now) { return !Double.isNaN(measured) && now - measuredAt <= SPEED_MAX_AGE_MS; }

    private static double wrap(double d) { return ((d % 360) + 540) % 360 - 180; }
    /** Unwrapped yaw at {@code at} (interpolated; extrapolated up to 300 ms), or NaN without recent telemetry. */
    private double yawAt(long at) {
        if (yaws.isEmpty() || at - yaws.peekLast()[0] > YAW_MAX_AGE_MS) return Double.NaN;
        double[] prev = null;
        for (double[] y : yaws) {
            if (y[0] >= at) {
                if (prev == null) return y[1];
                double k = (at - prev[0]) / Math.max(1, y[0] - prev[0]); return prev[1] + (y[1] - prev[1]) * k;
            }
            prev = y;
        }
        double[] last = yaws.peekLast(), before = null;
        for (double[] y : yaws) { if (y == last) break; before = y; }
        if (before == null || last[0] - before[0] < 1) return last[1];
        double rate = (last[1] - before[1]) / (last[0] - before[0]);
        return last[1] + rate * Math.min(300, at - last[0]);
    }
    /** How far the drone itself flew forward between two moments (m). */
    private double flown(long from, long to) {
        double sum = 0, before = from, v = 0;
        for (double[] s : speeds) { if (s[0] <= from) { v = s[1]; continue; } if (s[0] >= to) break; sum += v * (s[0] - before) / 1000; before = s[0]; v = s[1]; }
        return to > before ? sum + v * (to - before) / 1000 : sum;
    }

    public synchronized void start(long now) {
        state = State.SEARCHING; startedAt = now; seenAt = now; firstLookAt = -1; ended = null; lastSide = 0; sentYaw = sentPitch = lagPitch = lagYaw = 0; tickAt = 0;
        look = null; looks = 0; usual = .97; choice = null; choiceCost = Double.MAX_VALUE; chosenLooks = odd = 0; shape = .3; shapes = 0; target = null; speeds.clear();
        status = "Ikuti: mencari orang di tengah kamera…";
    }
    public synchronized void stop(String reason) {
        if (state == State.OFF) return;
        state = State.OFF; sentYaw = sentPitch = 0; target = null; status = reason == null ? "Ikuti orang: OFF" : reason;
    }

    public void observe(List<PersonBox> boxes, long frameAt, long now) { observe(boxes, List.of(), frameAt, now); }
    /**
     * New detector result. {@code frameAt} is when the frame was shown on the phone.
     * @param faint boxes the detector is not sure about: they may only keep an existing lock alive, never start one.
     */
    public synchronized void observe(List<PersonBox> boxes, List<PersonBox> faint, long frameAt, long now) {
        if (state == State.OFF || boxes == null || now - frameAt > 1000 || now < frameAt) return;
        if (firstLookAt < 0) firstLookAt = now;
        long scene = frameAt - CAMERA_DELAY_MS;
        if (scene <= tAt && state != State.SEARCHING) return;
        double heading = yawAt(scene);
        if (Double.isNaN(heading)) return; // no recent yaw telemetry: do not steer from a picture we cannot place
        if (state == State.SEARCHING) {
            for (PersonBox p : boxes) { // the person the user is looking at: central and large
                double h = height(p), cost = Math.abs(cx(p) - .5) - h * .5;
                if (h > .08 && (choice == null || cost < choiceCost)) { choiceCost = cost; choice = p; choiceB = heading + drone.angle(cx(p)); choiceAt = scene; }
            }
            if (choice == null || ++chosenLooks < CHOOSE_LOOKS) return;
            b = choiceB; d = drone.distance(height(choice)); vb = vp = 0; tAt = choiceAt; accept(choice, now, true); return;
        }
        double dt = Math.max(0, Math.min(LEAD_MS * 2, scene - tAt)) / 1000.0, unseen = (now - seenAt) / 1000.0; boolean lost = state == State.LOST;
        double pb = b + vb * dt, pd = Math.max(.6, d + (lost ? 0 : vp * dt - flown(tAt, scene)));
        PersonBox best = pick(boxes, heading, pb, pd, unseen, lost, boxes.size() < 2 && faint.isEmpty());
        if (best == null && !lost) best = pick(faint, heading, pb, pd, 0, false, false);
        if (best == null) return;
        double seen = drone.distance(ruler(best, pd)), real = Math.max(.05, (scene - tAt) / 1000.0), rb = heading + drone.angle(cx(best)) - pb, rd = seen - pd;
        double alike = CiriOrang.alike(look, best.look()); boolean sure = !Double.isNaN(alike) && alike > usual - SURE; // a sudden turn in the same clothes is followed at once
        if (!sure && !lost && unseen < 1 && (Math.abs(rb) > ODD_DEG || Math.abs(Math.log(seen / pd)) > ODD_LOG) && odd++ == 0) return;
        odd = 0;
        if (lost || unseen > 1) { b = heading + drone.angle(cx(best)); d = seen; vb = vp = 0; }
        else {
            b = pb + ALPHA * rb; vb = clamp(vb + BETA * rb / real, -VB_MAX, VB_MAX);
            d = Math.max(.5, pd + ALPHA_D * rd); vp = clamp(vp + BETA_D * rd / real, -VP_MAX, VP_MAX);
        }
        tAt = scene; accept(best, now, !cut(best) && boxes.contains(best) && Math.abs(Math.log(height(best) / drone.boxHeight(d))) < .2 && alone(best, boxes));
    }
    private PersonBox pick(List<PersonBox> boxes, double heading, double pb, double pd, double unseen, boolean lost, boolean nobodyElse) {
        PersonBox best = null; double bestCost = Double.MAX_VALUE;
        for (PersonBox p : boxes) {
            double alike = CiriOrang.alike(look, p.look()); boolean known = !Double.isNaN(alike);
            double gate = lost ? known ? 360 : REACQUIRE_GATE_DEG : GATE_DEG + GATE_GROW_DEG * Math.min(1, unseen), gateLog = lost && known ? 1.8 : GATE_LOG + .5 * Math.min(1, unseen);
            double db = Math.abs(wrap(heading + drone.angle(cx(p)) - pb)), ds = Math.abs(Math.log(drone.distance(ruler(p, pd)) / pd));
            if (db > gate || ds > gateLog) continue;
            if (known && alike < Math.max(SAME_MIN, Math.min(SAME_MAX, usual - LESS)) && !(alike >= MAYBE && !lost && nobodyElse && db < GATE_DEG * .4 && ds < .2)) continue;
            double cost = db / Math.min(gate, 60) + ds / gateLog + (known ? 5 * (1 - alike) : 0);
            if (cost < bestCost) { bestCost = cost; best = p; }
        }
        return best;
    }
    /** @param clear nothing hides or cuts this box, so it may teach the clothes and the build of this person. */
    private void accept(PersonBox p, long now, boolean clear) {
        cut = cut(p); feetCut = p.bottom() > .98; lastSide = Math.signum(cx(p) - .5); leftAtEdge = Math.abs(cx(p) - .5) > .28; seenAt = now; state = State.TRACKING; target = p; targetAt = now;
        if (clear && !cut) {
            // A box that is suddenly much wider for its height has lost its legs: it must never teach the build.
            double w = (p.right() - p.left()) / height(p); if (shapes == 0 || w < shape * HIDDEN && w > shape * .5) shape = shapes++ == 0 ? Math.min(w, .6) : shape + (w - shape) * Math.max(.05, 1.0 / shapes);
            if (p.look() != null) { if (looks >= 3) usual += (CiriOrang.alike(look, p.look()) - usual) * .1; look = CiriOrang.blend(look, p.look(), looks == 0 ? 1 : Math.max(.04, 1.0 / (looks + 1))); looks++; }
        }
    }
    /** Box height as if the whole person were visible. Hidden legs shorten the box but not its width. */
    private double ruler(PersonBox p, double expected) {
        double h = height(p), byWidth = (p.right() - p.left()) / shape, want = drone.boxHeight(expected);
        if (cut(p)) return Math.max(h, Math.min(byWidth, want * 1.3));
        if (byWidth > h * HIDDEN) return Math.min(byWidth, want * 1.3);
        return h > want * .78 || byWidth < h * 1.25 ? h : Math.min(byWidth, want * 1.1);
    }
    private static boolean alone(PersonBox p, List<PersonBox> all) {
        for (PersonBox o : all) if (o != p && o.left() < p.right() && o.right() > p.left() && o.top() < p.bottom() && o.bottom() > p.top()) return false;
        return true;
    }

    /** RC to send now (called by the 20 Hz control loop). ZERO unless tracking. */
    public synchronized Rc command(long now) {
        if (state == State.OFF) return Rc.ZERO;
        double tick = tickAt == 0 ? .05 : Math.max(0, Math.min(.2, (now - tickAt) / 1000.0)); tickAt = now;
        lagPitch += (sentPitch / 100 - lagPitch) * (1 - Math.exp(-tick / .4)); lagYaw += (sentYaw / 100 - lagYaw) * (1 - Math.exp(-tick / .15));
        speeds.addLast(new double[]{now, speedKnown(now) ? measured : lagPitch * top}); while (speeds.size() > 2 && now - speeds.peekFirst()[0] > 2500) speeds.removeFirst();
        long gap = now - seenAt;
        if (state == State.SEARCHING) {
            if (firstLookAt >= 0 && now - firstLookAt > SEARCH_MS) end("Ikuti berhenti: tidak ada orang di kamera. Drone hover.");
            else if (firstLookAt < 0 && now - startedAt > LOAD_MS) end("Ikuti berhenti: gambar kamera atau AI belum siap. Drone hover.");
            return slew(0, 0);
        }
        if (gap > GIVE_UP_MS) { end("Ikuti berhenti: orang tidak ketemu lagi. Drone hover."); return slew(0, 0); }
        if (gap > LOST_MS) {
            // Hover in place and turn, first toward the side where the person was last seen (rotation only).
            // Somebody who vanished in the middle of the picture is most likely still there: look a little longer first.
            state = State.LOST; boolean wait = !leftAtEdge && gap < LOST_MS + LOOK_MS; status = wait ? "Ikuti: orang tidak terlihat · drone diam, menunggu" : "Ikuti: orang hilang · drone diam di tempat, berputar mencari";
            if (wait) return slew(0, 0);
            return slew((lastSide == 0 ? 1 : lastSide) * SEARCH_DEG_S * 100 / turn, 0);
        }
        if (gap > PREDICT_MS) state = State.PREDICTING;
        double heading = yawAt(now);
        if (Double.isNaN(heading)) { status = "Ikuti: telemetri arah (yaw) terputus · hover"; return slew(0, 0); }
        double old = Math.exp(-Math.max(0, gap - 350) / 400.0), ahead = Math.max(0, Math.min(LEAD_MS + 200, now - tAt)) / 1000.0;
        double ex = wrap(b + vb * ahead * old - heading), near = Math.max(.5, d + vp * ahead * old - flown(tAt, now));
        lastSide = Math.signum(ex);
        double yaw = (Math.abs(ex) < YAW_DEADBAND_DEG ? 0 : K_YAW * ex) + (Math.abs(vb) < 4 ? 0 : vb * old);
        double error = near - targetM, forward = Math.abs(error) < .15 + .05 * targetM && Math.abs(vp) < .3 ? 0 : vp * old + K_DIST * error;
        if (forward > 0) forward = Math.min(forward, FORWARD_MS) * clamp((FACE_NONE_DEG - Math.abs(ex)) / (FACE_NONE_DEG - FACE_FULL_DEG), 0, 1); // forward only while facing the person
        // A cut box understates closeness. Only the head may leave the picture (the nose dips in forward flight), and only once the width is a known ruler.
        if (near < NEAR_M || cut && (feetCut || shapes < 5)) forward = Math.min(forward, near < NEAR_M ? -BACK_NEAR_MS : 0);
        if (state == State.PREDICTING) { yaw *= .6; forward = Math.min(forward, 0) * .5; }
        boolean leash = homeDistance > LEASH_M; if (leash) forward = 0;
        status = leash ? String.format(Locale.US, "Ikuti: batas %.0f m dari H · drone hanya menoleh", LEASH_M)
                : String.format(Locale.US, "Ikuti: %s · jarak ~%.1f m (target %.1f m)", state == State.PREDICTING ? "memprediksi" : "mengunci orang", near, targetM);
        int most = speedKnown(now) ? drone.stickMax : Math.min(drone.stickMax, BLIND_STICK_MAX);
        double back = BACK_MS + (BACK_NEAR_MS - BACK_MS) * clamp((NEAR_M + .9 - near) / .9, 0, 1); // the closer somebody comes, the faster it makes room
        return slew(clamp(yaw * 100 / turn, -drone.yawMax, drone.yawMax), clamp(clamp(forward, -back, FORWARD_MS) * 100 / top, -most, most));
    }
    private void end(String why) { state = State.OFF; status = why; ended = why; sentYaw = sentPitch = 0; target = null; }
    private Rc slew(double yaw, double pitch) {
        if (state == State.OFF) { sentYaw = sentPitch = 0; return Rc.ZERO; }
        sentYaw = ease(sentYaw, yaw); sentPitch = ease(sentPitch, pitch);
        return new Rc(0, (int) Math.round(sentPitch), 0, (int) Math.round(sentYaw));
    }
    /** Builds up slowly, lets go faster. */
    private static double ease(double from, double to) { double step = Math.abs(to) < Math.abs(from) || to * from < 0 ? BRAKE_PER_TICK : SLEW_PER_TICK; return from + clamp(to - from, -step, step); }
    private static boolean cut(PersonBox p) { return p.top() < .02 || p.bottom() > .98; }
    private static double cx(PersonBox p) { return (p.left() + p.right()) / 2; }
    private static double height(PersonBox p) { return Math.max(.01, p.bottom() - p.top()); }
    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
