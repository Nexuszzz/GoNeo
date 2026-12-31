package id.naufal.tellotouch.core;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Whole flights without a drone: the pilot flies out by hand, then RTH has to find the way back using only what the
 * real protocols send (SDK: coarse speeds; FPV: MVO positions that restart elsewhere, and a heading that may be turned).
 * The truth is kept apart in {@link Flight} and is never shown to the code under test.
 */
public final class PositionTest {
    /** A Tello-like drone: follows the sticks with a lag, holds its place when they are centred. */
    static final class Flight {
        double n, e, vn, ve, yaw, h = .8, gain = 4, tau = .45, windN, windE; long now = 1000; Rc rc = Rc.ZERO; double path;
        void step(double dt) {
            yaw = Vps.wrap(yaw + rc.yaw() / 100.0 * 100 * dt);
            double a = Math.toRadians(yaw), f = rc.pitch() / 100.0 * gain, r = rc.roll() / 100.0 * gain;
            vn += (f * Math.cos(a) - r * Math.sin(a) + windN - vn) * dt / tau; ve += (f * Math.sin(a) + r * Math.cos(a) + windE - ve) * dt / tau;
            n += vn * dt; e += ve * dt; path += Math.hypot(vn, ve) * dt; h = Math.max(.2, h + rc.throttle() / 100.0 * dt); now += Math.round(dt * 1000);
        }
        double home() { return Math.hypot(n, e); }
    }
    /** What the drone reports and what it is told, for one protocol. */
    interface Link extends Vps.Source { void sent(Rc rc, long now); void observe(Flight f); }

    /** @param sign -1 = as measured on a Tello EDU; body = axes turn with the drone; mirror = second axis reversed; round = nearest step instead of cut off. */
    record SdkKind(int sign, boolean body, boolean mirror, boolean round, int perMetre) { SdkKind(int sign, boolean body, boolean mirror, boolean round) { this(sign, body, mirror, round, 10); } }
    static final class Sdk implements Link {
        final SdkPosition p = new SdkPosition(); final SdkKind kind; final Random rnd = new Random(5); final double loss;
        final ArrayDeque<Object[]> air = new ArrayDeque<>();
        Sdk(SdkKind kind, double loss) { this.kind = kind; this.loss = loss; p.start(); }
        int count(double v) { double c = v * kind.perMetre * kind.sign; return kind.round ? (int) Math.round(c) : (int) c; }
        @Override public void sent(Rc rc, long now) { p.stick(rc, now); }
        @Override public void observe(Flight f) {
            if (f.now % 100 == 0) {
                double a = Math.toRadians(f.yaw), x = kind.body ? f.vn * Math.cos(a) + f.ve * Math.sin(a) : f.vn, y = kind.body ? f.ve * Math.cos(a) - f.vn * Math.sin(a) : f.ve;
                if (rnd.nextDouble() >= loss) air.add(new Object[]{f.now, "pitch:0;roll:0;yaw:" + Math.round(f.yaw) + ";vgx:" + count(x) + ";vgy:" + count(kind.mirror ? -y : y) + ";vgz:0;templ:60;temph:62;tof:80;h:" + Math.round(f.h * 10) * 10 + ";bat:80;baro:1.0;time:9;agx:0.0;"});
            }
            while (!air.isEmpty() && f.now - (long) air.peekFirst()[0] >= 100) p.packet((String) air.pollFirst()[1], f.now);
        }
        @Override public Vps vps() { return p.vps(); }
        @Override public boolean estimated() { return true; }
        @Override public double errorM() { return p.errorM(); }
        @Override public String problem() { return p.problem(); }
        @Override public void hold(boolean v) { p.hold(v); }
    }
    static final class Fpv implements Link {
        final MvoPosition p = new MvoPosition(); final Random rnd = new Random(7); double turn, speedTurn, shiftN, shiftE; long restartAt = -1, darkFrom = -1, darkTo = -1; int every = 100; int heightCm;
        Fpv() { p.start(); }
        @Override public void sent(Rc rc, long now) { p.stick(rc, now); }
        @Override public void observe(Flight f) {
            heightCm = (int) Math.round(f.h * 10) * 10;
            if (restartAt >= 0 && f.now >= restartAt) { shiftN += 47; shiftE -= 31; restartAt = -1; }
            if (f.now % 50 == 0) p.yaw(Vps.wrap(f.yaw), f.now);
            if (f.now % every != 0) return;
            double a = Math.toRadians(turn), n = f.n * Math.cos(a) - f.e * Math.sin(a) + shiftN, e = f.n * Math.sin(a) + f.e * Math.cos(a) + shiftE;
            double s = a + Math.toRadians(speedTurn), vn = f.vn * Math.cos(s) - f.ve * Math.sin(s), ve = f.vn * Math.sin(s) + f.ve * Math.cos(s);
            p.sample(n + rnd.nextGaussian() * .015, e + rnd.nextGaussian() * .015, vn, ve, !(f.now >= darkFrom && f.now < darkTo), f.now);
        }
        @Override public Vps vps() { return p.vps(heightCm, true); }
        @Override public double errorM() { return p.errorM(); }
        @Override public String problem() { return p.problem(); }
        @Override public void hold(boolean v) { p.hold(v); }
    }

    /** One line of hand flying: keys as a full-speed vector, and for how long. */
    record Leg(int roll, int pitch, int yaw, double seconds) { }
    static final Leg[] TOUR = {new Leg(0, 40, 0, 3), new Leg(0, 0, 0, 1), new Leg(0, 0, 40, 2.2), new Leg(0, 40, 0, 2.5), new Leg(-40, 0, 0, 1.5), new Leg(0, 0, 0, .8), new Leg(28, 28, 0, 1.5), new Leg(0, 0, -40, 1), new Leg(0, 40, 0, 1.5), new Leg(0, 0, 0, 1)};
    static final class Result { VgpsPilot pilot; String outcome; boolean landed; double homeError, start, path, farthest; long ms; }

    static Result fly(Flight f, Link link, VgpsSession session, Leg[] tour, int minCm, java.util.function.Consumer<Flight> beforeRth) {
        StickShaper shaper = new StickShaper(); Result r = new Result();
        for (int i = 0; i < 20; i++) tick(f, link, session, Rc.ZERO);
        for (Leg leg : tour) for (int i = 0; i < leg.seconds() * 20; i++) tick(f, link, session, shaper.step(new Rc(leg.roll(), leg.pitch(), 0, leg.yaw()), 40, .05));
        if (beforeRth != null) beforeRth.accept(f);
        r.start = f.home(); r.path = f.path; long began = f.now;
        r.pilot = session.startRth(link, minCm, true, 30, f.now);
        while (!r.pilot.finished() && f.now - began < 180000) { tick(f, link, session, r.pilot.command(f.now)); r.farthest = Math.max(r.farthest, f.home()); }
        r.outcome = r.pilot.takeOutcome(); r.landed = r.pilot.takeLand(); session.clearPilot();
        for (int i = 0; i < 40; i++) tick(f, link, session, Rc.ZERO); // comes to rest
        r.homeError = f.home(); r.ms = f.now - began; return r;
    }
    private static void tick(Flight f, Link link, VgpsSession session, Rc rc) {
        f.rc = rc; link.sent(rc, f.now); for (int i = 0; i < 5; i++) { f.step(.01); link.observe(f); }
        session.tick(link.vps(), true, f.now);
    }

    @Test public void sdkRthComesBackNearHomeWhateverTheAxesMean() {
        double worst = 0; int runs = 0;
        for (SdkKind kind : new SdkKind[]{new SdkKind(-1, false, false, false), new SdkKind(-1, false, false, true), new SdkKind(1, false, false, false), new SdkKind(1, true, false, true), new SdkKind(-1, true, false, false), new SdkKind(1, false, true, true), new SdkKind(-1, false, true, false), new SdkKind(-1, false, false, false, 100)})
            for (double gain : new double[]{1.5, 2.5, 4, 8}) for (double loss : new double[]{0, .15}) {
                Flight f = new Flight(); f.gain = gain; VgpsSession s = new VgpsSession(); Result r = fly(f, new Sdk(kind, loss), s, TOUR, 0, null);
                String c = kind + " gain " + gain + " loss " + loss + " start " + r.start + " path " + r.path + " -> " + r.homeError + " m, " + r.outcome;
                assertEquals(c, VgpsPilot.Phase.DONE, r.pilot.phase()); assertFalse(c + ": must hover, not land", r.landed); assertTrue(c, r.outcome.contains("sekitar H"));
                assertTrue(c, r.homeError < Math.max(1.2, .1 * r.path)); assertTrue(c + " farthest " + r.farthest, r.farthest < r.start + 2.5);
                worst = Math.max(worst, r.homeError / r.path); runs++;
            }
        System.out.printf(Locale.US, "RTH SDK: %d penerbangan, galat terburuk %.1f%% dari jarak tempuh%n", runs, worst * 100);
    }
    /** The default speed (RC 25) of a slow drone reads as only 2 or 3 steps: the coarsest case. */
    @Test public void sdkRthAlsoWorksAtTheLowestPreset() {
        Leg[] slow = new Leg[TOUR.length]; for (int i = 0; i < slow.length; i++) slow[i] = new Leg(TOUR[i].roll() * 25 / 40, TOUR[i].pitch() * 25 / 40, TOUR[i].yaw() * 25 / 40, TOUR[i].seconds() * 1.8);
        for (double gain : new double[]{1.2, 1.5, 2.5, 4}) for (boolean round : new boolean[]{false, true}) {
            Flight f = new Flight(); f.gain = gain; Result r = fly(f, new Sdk(new SdkKind(-1, false, false, round), .05), new VgpsSession(), slow, 0, null);
            String c = "gain " + gain + " round " + round + " start " + r.start + " path " + r.path + " -> " + r.homeError + ": " + r.outcome;
            System.out.println("RC 25: " + c.substring(0, Math.min(110, c.length()))); assertEquals(c, VgpsPilot.Phase.DONE, r.pilot.phase()); assertTrue(c, r.homeError < Math.max(1.2, .1 * r.path));
        }
    }
    @Test public void sdkRthIsRefusedWithoutEvidenceAndOutOfRange() {
        Flight f = new Flight(); VgpsSession s = new VgpsSession();
        try { fly(f, new Sdk(new SdkKind(-1, false, false, false), 0), s, new Leg[]{new Leg(0, 0, 0, 2)}, 0, null); fail(); } catch (IllegalStateException e) { assertTrue(e.getMessage(), e.getMessage().contains("maju")); }
        f = new Flight(); f.gain = 8;
        try { fly(f, new Sdk(new SdkKind(-1, false, false, false), 0), new VgpsSession(), new Leg[]{new Leg(0, 40, 0, 15)}, 0, null); fail(); } catch (IllegalStateException e) { assertTrue(e.getMessage(), e.getMessage().contains("batas 40 m")); }
        SdkPosition p = new SdkPosition(); p.packet("yaw:0;vgx:-3;vgy:0;h:80;bat:90;", 100); assertNull("nothing before take off", p.vps());
        p.start(); p.packet("h:80;bat:90;", 200); assertNull("a packet without speed is not a position", p.vps());
        p.packet("yaw:0;vgx:-3;vgy:0;h:80;bat:90;", 300); assertNotNull(p.vps()); p.stop(); assertNull(p.vps());
    }
    @Test public void sdkLostTelemetryStopsTheRth() {
        Flight f = new Flight(); f.gain = 2.5; Sdk link = new Sdk(new SdkKind(-1, false, false, false), 0); VgpsSession s = new VgpsSession();
        for (int i = 0; i < 100; i++) tick(f, link, s, new Rc(0, 30, 0, 0));
        VgpsPilot pilot = s.startRth(link, 0, true, 30, f.now); for (int i = 0; i < 80; i++) tick(f, link, s, pilot.command(f.now));
        assertFalse(pilot.finished()); Rc rc = null;
        for (int i = 0; i < 80 && !pilot.finished(); i++) { rc = pilot.command(f.now); f.rc = rc; for (int k = 0; k < 5; k++) f.step(.01); if (i > 18) assertEquals("no blind flying, tick " + i, Rc.ZERO, rc); }
        assertEquals(VgpsPilot.Phase.ABORTED, pilot.phase()); assertFalse(pilot.takeLand());
    }
    @Test public void fpvRthLandsAtHomeAlsoWithTurnedAxes() {
        for (double turn : new double[]{0, 8, 40, -90, 180}) for (double speedTurn : new double[]{0, 180, 90}) for (double gain : new double[]{1.5, 4, 8}) for (int every : new int[]{100, 200}) {
            Flight f = new Flight(); f.gain = gain; Fpv link = new Fpv(); link.turn = turn; link.speedTurn = speedTurn; link.every = every;
            Result r = fly(f, link, new VgpsSession(), TOUR, 200, null);
            String c = "turn " + turn + " speed " + speedTurn + " gain " + gain + " every " + every + " start " + r.start + " -> " + r.homeError + ": " + r.outcome;
            assertEquals(c, VgpsPilot.Phase.DONE, r.pilot.phase()); assertTrue(c, r.landed); assertTrue(c, r.homeError < .6); assertTrue(c + " farthest " + r.farthest, r.farthest < r.start + 1.5);
        }
    }
    @Test public void fpvRthSurvivesAVisionRestartBeforeAndDuringTheWayBack() {
        for (double gain : new double[]{1.5, 4}) for (int after : new int[]{-6000, 1500, 4000}) for (int dark : new int[]{0, 900}) {
            Flight f = new Flight(); f.gain = gain; Fpv link = new Fpv(); VgpsSession s = new VgpsSession();
            if (after < 0) link.restartAt = 9000;
            Result r = fly(f, link, s, TOUR, 0, now -> { if (after > 0) { link.restartAt = now.now + after; if (dark > 0) { link.darkFrom = now.now + after - 100; link.darkTo = link.darkFrom + dark; } } });
            String c = "gain " + gain + " after " + after + " dark " + dark + " -> " + r.homeError + ": " + r.outcome;
            assertEquals(c, 1, link.p.restarts()); assertEquals(c, VgpsPilot.Phase.DONE, r.pilot.phase()); assertTrue(c, r.homeError < 2.2);
        }
    }
    @Test public void longVisionLossMeansHoverInsteadOfABlindLanding() {
        Flight f = new Flight(); f.gain = 4; Fpv link = new Fpv(); VgpsSession s = new VgpsSession(); link.darkFrom = 3500; link.darkTo = 6500; link.restartAt = 5000;
        Result r = fly(f, link, s, TOUR, 0, null);
        assertEquals(r.outcome, VgpsPilot.Phase.DONE, r.pilot.phase()); assertFalse(r.landed); assertTrue(r.outcome, r.outcome.contains("rapikan posisi")); assertTrue(link.errorM() > VgpsSession.LAND_ERROR_M);
    }
    @Test public void frozenPositionStopsTheDroneQuickly() {
        Flight f = new Flight(); f.gain = 4; Fpv link = new Fpv(); VgpsSession s = new VgpsSession();
        for (int i = 0; i < 80; i++) tick(f, link, s, new Rc(0, 40, 0, 0)); for (int i = 0; i < 40; i++) tick(f, link, s, Rc.ZERO);
        VgpsPilot pilot = s.startRth(link, 0, true, 30, f.now); double n = f.n, e = f.e; Vps stuck = link.vps(); double from = -1;
        for (int i = 0; i < 1200 && !pilot.finished(); i++) { // fresh, "valid", but always the same place
            Rc rc = pilot.command(f.now); f.rc = rc; for (int k = 0; k < 5; k++) { f.step(.01); link.p.yaw(f.yaw, f.now); if (f.now % 100 == 0) link.p.sample(stuck.north(), stuck.east(), 0, 0, true, f.now); }
            if (from < 0 && rc.pitch() >= 10) from = f.now;
        }
        assertEquals(VgpsPilot.Phase.ABORTED, pilot.phase()); assertTrue(pilot.takeOutcome().contains("diam")); assertTrue("" + (f.now - from), f.now - from < 4500);
        assertTrue("flew " + Math.hypot(f.n - n, f.e - e), Math.hypot(f.n - n, f.e - e) < 5);
    }
    @Test public void rthStartsAndTurnsWithoutAJerk() {
        Flight f = new Flight(); Fpv link = new Fpv(); VgpsSession s = new VgpsSession();
        for (int i = 0; i < 100; i++) tick(f, link, s, new Rc(0, 40, 0, 0)); for (int i = 0; i < 40; i++) tick(f, link, s, Rc.ZERO);
        VgpsPilot pilot = s.startRth(link, 0, true, 40, f.now); int before = 0;
        while (!pilot.finished()) { Rc rc = pilot.command(f.now); if (rc.pitch() > before && before >= 0) assertTrue("step " + before + " -> " + rc.pitch(), rc.pitch() - before <= 5); before = rc.pitch(); tick(f, link, s, rc); }
        assertTrue(f.home() < .6);
    }
}
