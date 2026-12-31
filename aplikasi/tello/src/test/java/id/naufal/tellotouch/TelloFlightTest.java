package id.naufal.tellotouch;

import id.naufal.tellotouch.core.*;
import id.naufal.tellotouch.fpv.FpvTransport;
import id.naufal.tellotouch.net.UdpTransport;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * A complete flight over real UDP sockets in real time: connect, arm, take off, fly by holding keys, RTH. The other end
 * is a pretend Tello that speaks the SDK or the low-level protocol, and moves only by what it receives.
 */
public final class TelloFlightTest {
    private static final long T0 = System.nanoTime();
    private static final LongSupplier CLOCK = () -> 100_000 + (System.nanoTime() - T0) / 1_000_000;

    /** Does what the flight screen does 30 times a second (MainActivity.render and tickVgps). */
    private static final class Screen implements AutoCloseable {
        final ControlSession session = new ControlSession(CLOCK); final VgpsSession vgps = new VgpsSession(); final List<String> notes = new CopyOnWriteArrayList<>(); final Thread ui; volatile boolean running = true;
        final BlockingQueue<Runnable> work = new LinkedBlockingQueue<>();
        Screen() { ui = new Thread(() -> { while (running) try { Runnable r = work.poll(33, TimeUnit.MILLISECONDS); if (r != null) r.run(); tick(); } catch (InterruptedException stop) { return; } }); ui.start(); }
        void tick() {
            session.heartbeat(); Vps.Source s = session.transport() instanceof Vps.Source v ? v : null; String told = vgps.tick(s == null ? null : s.vps(), session.policy.flightIntent(), CLOCK.getAsLong()); if (told != null) notes.add(told);
            VgpsPilot p = vgps.pilot(); if (p == null) return;
            boolean land = p.takeLand(); String outcome = p.takeOutcome(); if (outcome != null) notes.add(outcome); if (land) session.land(outcome);
            if (p.finished()) { if (session.autopilot() == p) session.autopilot(null); vgps.clearPilot(); }
        }
        void run(Runnable r) { work.add(r); }
        void hold(InputState.Key key, long ms) throws Exception { run(() -> session.key("jari", key, true)); Thread.sleep(ms); run(() -> session.key("jari", key, false)); Thread.sleep(450); }
        @Override public void close() throws Exception { running = false; ui.join(500); session.close(); }
    }
    private static void until(String what, long ms, java.util.function.BooleanSupplier ok) throws Exception { long end = CLOCK.getAsLong() + ms; while (!ok.getAsBoolean()) { assertTrue("timeout: " + what, CLOCK.getAsLong() < end); Thread.sleep(10); } }

    private void fly(boolean fpv, boolean land) throws Exception {
        try (PretendTello drone = new PretendTello(fpv, CLOCK); Screen screen = new Screen()) {
            Transport link = fpv ? new FpvTransport(null, "127.0.0.1", drone.port(), 6038, CLOCK) : new UdpTransport(null, "127.0.0.1", drone.port(), 0, 0, CLOCK);
            assertTrue(screen.session.connect(link)); until("connected", 5000, () -> !screen.session.connecting()); assertTrue(screen.session.policy.note(), screen.session.policy.sdkReady());
            if (link instanceof UdpTransport sdk) drone.statePort = sdk.boundStatePort();
            until("telemetry", 3000, () -> screen.session.policy.telemetry() != null); screen.session.speed(40); screen.run(screen.session::arm); until("armed", 1000, screen.session.policy::armed);
            screen.run(screen.session::takeoff); until("flying", 6000, () -> screen.session.policy.phase() == FlightPolicy.Phase.FLYING); until("H saved", 4000, screen.vgps::hasHome); Thread.sleep(600);
            screen.hold(InputState.Key.W, 2500); screen.hold(InputState.Key.E, 1500); screen.hold(InputState.Key.W, 2000); screen.hold(InputState.Key.A, 900);
            double start = Math.hypot(drone.n, drone.e), path = drone.path; assertTrue("flew away: " + start, start > 3);
            Vps.Source source = (Vps.Source) link; CompletableFuture<String> refused = new CompletableFuture<>();
            screen.run(() -> { try { screen.session.autopilot(screen.vgps.startRth(source, 0, true, 30, CLOCK.getAsLong())); refused.complete(null); } catch (IllegalStateException x) { refused.complete(x.getMessage()); } });
            assertNull("RTH refused: ", refused.get(2, TimeUnit.SECONDS)); drone.away = 0;
            until("RTH finished " + screen.notes, 45000, () -> !screen.vgps.active()); Thread.sleep(700); double end = Math.hypot(drone.n, drone.e);
            System.out.printf(Locale.US, "%s: mulai %.1f m dari H (tempuh %.1f m), berakhir %.2f m dari H. %s%n", fpv ? "FPV" : "SDK", start, path, end, screen.notes.get(screen.notes.size() - 1));
            assertTrue("never flew further out: " + drone.away, drone.away < start + 1.5); assertTrue("end " + end + " " + screen.notes, end < (fpv ? .6 : Math.max(1.2, .1 * path)));
            if (land) { until("landed", 6000, () -> screen.session.policy.phase() == FlightPolicy.Phase.GROUNDED); assertEquals(1, drone.landings); }
            else {
                assertEquals("hovers and waits for the pilot", FlightPolicy.Phase.FLYING, screen.session.policy.phase()); assertEquals(0, drone.landings);
                screen.run(() -> screen.session.land("Land")); until("landed", 6000, () -> screen.session.policy.phase() == FlightPolicy.Phase.GROUNDED);
            }
        }
    }
    /** Both protocols at the same time: independent sockets, sessions and drones. */
    @Test public void wholeFlightWithRthInBothProtocols() throws Exception {
        ExecutorService two = Executors.newFixedThreadPool(2);
        try { Future<?> fpv = two.submit(() -> { fly(true, true); return null; }), sdk = two.submit(() -> { fly(false, false); return null; }); fpv.get(90, TimeUnit.SECONDS); sdk.get(90, TimeUnit.SECONDS); }
        finally { two.shutdownNow(); }
    }
}
