package id.naufal.tellotouch.core;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.junit.Assert.*;

public final class StickShaperTest {
    private static List<Integer> pitch(StickShaper s, int wanted, int speed, int ticks) { List<Integer> r = new ArrayList<>(); for (int i = 0; i < ticks; i++) r.add(s.step(new Rc(0, wanted, 0, 0), speed, .05).pitch()); return r; }

    @Test public void keyBuildsUpAndLetsGoGradually() {
        for (int speed : new int[]{25, 40, 60, 100}) {
            StickShaper s = new StickShaper(); List<Integer> up = pitch(s, speed, speed, 12); int last = 0;
            assertTrue("answers at once", up.get(0) > 0); assertTrue("but not at full: " + up, up.get(0) <= .35 * speed);
            for (int v : up) { assertTrue(up.toString(), v >= last && v - last <= .35 * speed); last = v; }
            assertEquals("full speed is still reached within 0.45 s", speed, (int) up.get(8));
            List<Integer> down = pitch(s, 0, speed, 6); last = speed;
            for (int v : down) { assertTrue(down.toString(), v <= last && last - v <= .3 * speed); last = v; }
            assertEquals("centred within 0.2 s: " + down, 0, (int) down.get(3));
        }
    }
    @Test public void reversingGoesThroughZeroAndNeverOvershoots() {
        StickShaper s = new StickShaper(); pitch(s, 40, 40, 20); List<Integer> back = pitch(s, -40, 40, 20); boolean zero = false; int last = 40;
        for (int v : back) { zero |= v == 0; assertTrue(back.toString(), v <= last && v >= -40); if (v < 0) assertTrue(zero); last = v; }
        assertEquals(-40, last);
    }
    @Test public void yawAndClimbAreGentlerButSmallValuesNeverVanish() {
        StickShaper s = new StickShaper(); Rc rc = Rc.ZERO; for (int i = 0; i < 20; i++) rc = s.step(new Rc(50, 50, 50, 50), 50, .05);
        assertEquals(new Rc(50, 50, 40, 35), rc);
        StickShaper tiny = new StickShaper(); for (int i = 0; i < 20; i++) { rc = tiny.step(new Rc(1, -1, 1, -1), 1, .05); assertEquals(new Rc(1, -1, 1, -1), rc); }
    }
    @Test public void directModeIsExactlyTheOldBehaviour() {
        StickShaper s = new StickShaper(); s.response(StickShaper.Response.LANGSUNG); Rc full = new Rc(60, -60, 60, -60);
        assertEquals(full, s.step(full, 60, .001)); assertEquals(Rc.ZERO, s.step(Rc.ZERO, 60, .001));
        assertEquals(StickShaper.Response.HALUS, StickShaper.Response.read(null)); assertEquals(StickShaper.Response.SEDANG, StickShaper.Response.read("SEDANG"));
    }

    /** What really leaves the control loop. */
    private static final class Wire implements Transport {
        final List<String> sent = new CopyOnWriteArrayList<>(); Listener listener; final long[] clock;
        Wire(long[] clock) { this.clock = clock; }
        public void connect(Listener l) { listener = l; } public void send(String c) { sent.add(c); } public boolean simulator() { return false; } public void close() { }
        /** A copy: the control loop keeps adding while the test reads. */
        List<String> since(int from) { List<String> all = new ArrayList<>(sent); return all.subList(from, all.size()); }
        void state(int h) { listener.telemetry(new Telemetry(90, h, 1, 30, clock[0])); }
    }
    private static void until(java.util.function.BooleanSupplier ok) throws Exception { long end = System.nanoTime() + 3_000_000_000L; while (!ok.getAsBoolean()) { assertTrue("timeout", System.nanoTime() < end); Thread.sleep(3); } }
    private static int pitchOf(String rc) { return Integer.parseInt(rc.split(" ")[2]); }

    @Test public void hoverAndLandCutTheStickAtOnceWhileAReleaseIsSoft() throws Exception {
        long t0 = System.nanoTime(); long[] clock = {0};
        try (ControlSession s = new ControlSession(() -> clock[0] = 1000 + (System.nanoTime() - t0) / 1_000_000)) {
            Wire w = new Wire(clock); s.connect(w); until(() -> !s.connecting()); w.state(0); s.heartbeat(); s.arm(); s.takeoff(); w.state(80); s.speed(60); s.heartbeat();
            Runnable alive = () -> { s.heartbeat(); w.state(80); };
            s.key("t", InputState.Key.W, true); until(() -> { alive.run(); return w.sent.contains("rc 0 60 0 0"); });
            int first = 0; for (String c : w.sent) if (c.startsWith("rc ") && pitchOf(c) != 0) { first = pitchOf(c); break; }
            assertTrue("first packet " + first, first > 0 && first <= 21);
            s.key("t", InputState.Key.W, false); int from = w.sent.size(); until(() -> { alive.run(); return s.output().equals(Rc.ZERO); });
            List<String> released = w.since(from - 1); assertTrue("soft release: " + released, released.stream().filter(c -> c.startsWith("rc ")).anyMatch(c -> pitchOf(c) > 0 && pitchOf(c) < 60));
            // Hover: the very next packets are zero.
            s.key("t", InputState.Key.W, true); until(() -> { alive.run(); return s.output().pitch() == 60; });
            s.clearInput(); until(() -> s.output().equals(Rc.ZERO)); alive.run(); int at = w.sent.lastIndexOf("rc 0 60 0 0"); Thread.sleep(120);
            for (String c : w.since(at + 1)) if (c.startsWith("rc ")) assertEquals("after Hover: " + w.since(at), 0, pitchOf(c));
            // Land: zero, then land, and no movement after it.
            alive.run(); s.key("t", InputState.Key.W, true); until(() -> { alive.run(); return s.output().pitch() == 60; });
            s.land("uji"); until(() -> w.sent.contains("land")); Thread.sleep(120); at = w.sent.lastIndexOf("rc 0 60 0 0");
            for (String c : w.since(at + 1)) if (c.startsWith("rc ")) assertEquals(0, pitchOf(c));
        }
    }
}
