package id.naufal.tellotouch.fpv;

import android.net.Network;
import id.naufal.tellotouch.core.MvoPosition;
import id.naufal.tellotouch.core.Rc;
import id.naufal.tellotouch.core.Telemetry;
import id.naufal.tellotouch.core.Transport;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.Calendar;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/**
 * Experimental low-level ("FPV") protocol transport. Same {@link Transport} contract as the SDK transport,
 * so ControlSession and FlightPolicy (arming, heartbeat, telemetry freshness, battery, landing) are unchanged.
 *
 * SDK text from ControlSession is translated: "rc a b c d" -> stick packet, takeoff/land -> binary commands,
 * "streamon" -> keyframe request, "emergency" -> raw emergency, "command"/"streamoff" -> ignored.
 * A dedicated 20 Hz sender always transmits the latest stick; if ControlSession stops sending for 300 ms the
 * stick returns to neutral (hover). The drone must be power-cycled after any SDK session ("command").
 */
public final class FpvTransport implements Transport, id.naufal.tellotouch.video.TelloVideo.FpvTransportLink, id.naufal.tellotouch.core.Vps.Source {
    public static final String HOST = "192.168.10.1";
    public static final int COMMAND_PORT = 8889, VIDEO_PORT = 6038;
    private static final long STICK_HOLD_MS = 300;
    private final Network network;
    private final String host;
    private final int commandPort, videoPort;
    private final AtomicInteger sequence = new AtomicInteger(0x01e4);
    private volatile boolean running, connected;
    private volatile Listener listener;
    private DatagramSocket socket;
    private InetAddress drone;
    private volatile double roll, pitch, throttle, yaw;
    private volatile long stickAt;
    private volatile int bitrate;
    private volatile FlightData flight;
    private volatile FpvLog.Mvo mvo;
    private final LongSupplier clock; private final MvoPosition position = new MvoPosition();
    /** How often a valid position came with the "vision" bit set and not set; see {@link #visionLost()}. */
    private volatile int visionWith, visionWithout;
    private volatile int wifiStrength = -1;
    private volatile long lastPacketAt, lastKeyRequest;
    private final AtomicInteger keyRequests = new AtomicInteger(), crcErrors = new AtomicInteger();

    public FpvTransport(Network network) { this(network, HOST, COMMAND_PORT, VIDEO_PORT); }
    /** Explicit endpoints for local tests; the flight UI uses the fixed Tello constructor. */
    public FpvTransport(Network network, String host, int commandPort, int videoPort) {
        this(network, host, commandPort, videoPort, android.os.SystemClock::elapsedRealtime);
    }
    public FpvTransport(Network network, String host, int commandPort, int videoPort, LongSupplier clock) {
        this.network = network; this.host = host; this.commandPort = commandPort; this.videoPort = videoPort; this.clock = clock;
    }
    public int videoPort() { return videoPort; }
    public FlightData flight() { return flight; }
    public FpvLog.Mvo position() { return mvo; }
    /** VPS sample for VGPS/RTH: MVO position (x north, y east) + IMU yaw + height. Null until both arrived. */
    @Override public id.naufal.tellotouch.core.Vps vps() {
        FlightData d = flight; return position.vps(d == null ? 0 : d.heightCm(), !visionLost());
    }
    @Override public double errorM() { return position.errorM(); }
    @Override public String problem() { return position.problem(); }
    private volatile double[] heading = {0, 0};
    /** Last heading from the drone's IMU: {time, degrees clockwise}; time 0 = none yet. */
    public double[] heading() { return heading; }
    private volatile double tilt = Double.NaN;
    @Override public double tiltDeg() { return tilt; }
    @Override public void hold(boolean value) { position.hold(value); }
    /**
     * The meaning of the "vision" bit in the flight message is not documented. It may only overrule the position's own
     * validity flags after about 2 s in which valid positions nearly always came with the bit set; a wrong guess would
     * otherwise block RTH forever.
     */
    public boolean visionLost() { FlightData d = flight; return d != null && !d.visionOk() && visionProven(); }
    private boolean visionProven() { return visionWith >= 20 && visionWith > 4 * visionWithout; }
    public int wifiStrength() { return wifiStrength; }
    public boolean connected() { return connected; }
    public String diagnostics() {
        FlightData f = flight; FpvLog.Mvo m = mvo;
        return "protokol=FPV bitrate=" + bitrateLabel(bitrate) + " wifi=" + wifiStrength + " keyRequests=" + keyRequests + " crcErrors=" + crcErrors
                + (f == null ? " flight=-" : " vps=" + (visionLost() ? "hilang" : "ok") + (visionProven() ? "" : "?") + " angin=" + f.windWarning() + " imu=" + f.imuWarning() + " panas=" + f.temperatureHigh())
                + (m == null ? " posisi=-" : String.format(java.util.Locale.US, " posisi=%.2f,%.2f,%.2f m sah=%s ", m.x(), m.y(), m.z(), m.valid()) + position.diagnostics());
    }
    public static String bitrateLabel(int rate) { return switch (rate) { case 1 -> "1 Mbps"; case 2 -> "1,5 Mbps"; case 3 -> "2 Mbps"; case 4 -> "3 Mbps"; case 5 -> "4 Mbps"; default -> "Auto"; }; }

    @Override public void connect(Listener value) throws Exception {
        listener = value;
        try {
            drone = InetAddress.getByName(host);
            DatagramSocket s = new DatagramSocket(null); socket = s;
            if (network != null) network.bindSocket(s);
            s.bind(new InetSocketAddress(0)); s.setSoTimeout(200);
            running = true;
            long deadline = System.currentTimeMillis() + 6000; byte[] buffer = new byte[2048];
            while (!connected && System.currentTimeMillis() < deadline) {
                raw(FpvPacket.connRequest(videoPort));
                long until = System.currentTimeMillis() + 500;
                while (System.currentTimeMillis() < until) {
                    DatagramPacket p = new DatagramPacket(buffer, buffer.length);
                    try { s.receive(p); } catch (SocketTimeoutException wait) { continue; }
                    if (p.getAddress().equals(drone) && FpvPacket.isConnAck(p.getData(), p.getLength())) { connected = true; break; }
                }
            }
            if (!connected) throw new IllegalStateException("Drone tidak menjawab protokol FPV. Matikan-nyalakan Tello (setelah mode SDK drone menolak protokol ini), lalu sambungkan lagi.");
            lastPacketAt = System.currentTimeMillis();
            raw(FpvPacket.time(next(), Calendar.getInstance()));
            raw(FpvPacket.bitrate(next(), bitrate));
            requestKeyframe();
            Thread receiver = new Thread(this::receive, "tello-fpv-rx"); receiver.setDaemon(true); receiver.start();
            Thread sticks = new Thread(this::sticks, "tello-fpv-stick"); sticks.setDaemon(true); sticks.start();
        } catch (Exception e) { close(); throw e; }
    }
    private int next() { int n = sequence.incrementAndGet() & 0xffff; if (n == 0) n = sequence.incrementAndGet() & 0xffff; return n; }
    private synchronized void raw(byte[] data) throws Exception {
        DatagramSocket s = socket; if (s == null || s.isClosed()) throw new IllegalStateException("UDP belum tersambung");
        s.send(new DatagramPacket(data, data.length, drone, commandPort));
    }
    /** Ask for SPS/PPS + IDR now. Rate-limited to one per 80 ms. */
    @Override public void requestKeyframe() {
        long now = System.currentTimeMillis(); if (now - lastKeyRequest < 80 || !running) return;
        lastKeyRequest = now; keyRequests.incrementAndGet();
        try { raw(FpvPacket.requestKeyframe(next())); } catch (Exception ignored) { }
    }
    /** 0 auto, 1..5 = 1, 1.5, 2, 3, 4 Mbps. Lower is more robust on a noisy link. */
    public void bitrate(int rate) {
        bitrate = Math.max(0, Math.min(5, rate));
        if (connected) try { raw(FpvPacket.bitrate(next(), bitrate)); } catch (Exception ignored) { }
    }
    private void receive() {
        byte[] buffer = new byte[4096];
        while (running) {
            DatagramPacket p = new DatagramPacket(buffer, buffer.length);
            try { socket.receive(p); }
            catch (SocketTimeoutException wait) {
                if (System.currentTimeMillis() - lastPacketAt > 2000) try { raw(FpvPacket.connRequest(videoPort)); } catch (Exception ignored) { }
                continue;
            } catch (Exception e) { if (running) message("UDP FPV terputus: " + e.getMessage()); break; }
            if (!p.getAddress().equals(drone)) continue;
            lastPacketAt = System.currentTimeMillis();
            if (FpvPacket.isConnAck(p.getData(), p.getLength())) continue;
            FpvPacket.Frame f = FpvPacket.parse(p.getData(), p.getLength());
            if (f == null) { if ((buffer[0] & 0xff) == FpvPacket.START) crcErrors.incrementAndGet(); continue; }
            switch (f.command()) {
                case FpvPacket.FLIGHT_MSG -> {
                    FlightData d = FlightData.parse(f.payload());
                    if (d != null) { flight = d; Listener l = listener; if (l != null) l.telemetry(new Telemetry(d.battery(), d.heightCm(), d.flightSeconds(), -1, clock.getAsLong())); }
                }
                case FpvPacket.WIFI_MSG -> { if (f.payload().length > 0) wifiStrength = f.payload()[0] & 0xff; }
                case FpvPacket.LOG_HEADER -> {
                    if (f.payload().length >= 2) try { raw(FpvPacket.logAck(next(), (f.payload()[0] & 0xff) | (f.payload()[1] & 0xff) << 8)); } catch (Exception ignored) { }
                }
                case FpvPacket.LOG_DATA -> {
                    FpvLog.Records r = FpvLog.parseAll(f.payload());
                    long now = clock.getAsLong();
                    if (r.imu() != null) { position.yaw(r.imu().yawDeg(), now); heading = new double[]{now, r.imu().yawDeg()}; tilt = r.imu().tiltDeg(); }
                    if (r.mvo() != null) {
                        FpvLog.Mvo m = mvo = r.mvo(); FlightData d = flight;
                        if (m.valid() && d != null) { if (d.visionOk()) visionWith++; else visionWithout++; }
                        position.sample(m.x(), m.y(), m.vx(), m.vy(), m.valid(), now);
                    }
                }
                default -> { }
            }
        }
    }
    private void sticks() {
        while (running) {
            try {
                boolean fresh = System.currentTimeMillis() - stickAt <= STICK_HOLD_MS;
                raw(FpvPacket.stick(next(), fresh ? roll : 0, fresh ? pitch : 0, fresh ? throttle : 0, fresh ? yaw : 0, Calendar.getInstance()));
            } catch (Exception e) { if (running) message("Stik FPV gagal dikirim: " + e.getMessage()); }
            try { Thread.sleep(50); } catch (InterruptedException stop) { return; }
        }
    }
    private void message(String text) { Listener l = listener; if (l != null) l.message(text); }

    /** Translates ControlSession's SDK vocabulary to the low-level protocol. Unknown commands are refused. */
    @Override public void send(String command) throws Exception {
        if (!connected) throw new IllegalStateException("Protokol FPV belum tersambung");
        if (command.startsWith("rc ")) {
            String[] v = command.split(" ");
            if (v.length != 5) throw new IllegalArgumentException("rc tidak valid");
            double r = clamp(Integer.parseInt(v[1])), p = clamp(Integer.parseInt(v[2])), t = clamp(Integer.parseInt(v[3])), y = clamp(Integer.parseInt(v[4]));
            boolean changed = r != roll || p != pitch || t != throttle || y != yaw || System.currentTimeMillis() - stickAt > STICK_HOLD_MS;
            roll = r; pitch = p; throttle = t; yaw = y; stickAt = System.currentTimeMillis();
            position.stick(new Rc(Integer.parseInt(v[1]), Integer.parseInt(v[2]), Integer.parseInt(v[3]), Integer.parseInt(v[4])), clock.getAsLong());
            // 1.15.2: a new stick goes out now; the 20 Hz sender only repeats it (saves up to 50 ms per change).
            if (changed) raw(FpvPacket.stick(next(), r, p, t, y, Calendar.getInstance()));
            return;
        }
        switch (command) {
            case "takeoff" -> { neutral(); position.start(); raw(FpvPacket.takeoff(next())); }
            case "land" -> { neutral(); raw(FpvPacket.land(next())); }
            case "emergency" -> { neutral(); raw(FpvPacket.emergency()); }
            case "streamon" -> requestKeyframe();
            case "streamoff", "command" -> { }
            default -> throw new IllegalArgumentException("Perintah tidak didukung di protokol FPV: " + command);
        }
    }
    private static double clamp(int rc) { return Math.max(-100, Math.min(100, rc)) / 100.0; }
    private void neutral() { roll = pitch = throttle = yaw = 0; stickAt = 0; }
    @Override public boolean simulator() { return false; }
    @Override public synchronized void close() {
        running = false; connected = false; neutral();
        DatagramSocket s = socket; socket = null; if (s != null) s.close();
    }
}
