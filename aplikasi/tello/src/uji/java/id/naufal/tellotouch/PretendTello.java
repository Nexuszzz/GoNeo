package id.naufal.tellotouch;

import id.naufal.tellotouch.core.Vps;
import id.naufal.tellotouch.fpv.FpvPacket;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.LongSupplier;

/** A Tello made of two threads and a UDP socket, for tests on the laptop and on Android. It moves only by what it receives. */
public final class PretendTello implements AutoCloseable {
    final DatagramSocket socket; final boolean fpv; volatile SocketAddress client; /** Yang dilaporkan drone; boleh diubah tes. Miring dalam derajat; silent = berhenti melapor. */ public volatile int battery = 77, lean; public volatile boolean silent; public volatile int statePort; volatile SocketAddress videoTo; volatile boolean running = true;
    public volatile double n, e, yaw, h, roll, pitch, throttle, turn; volatile boolean flying, landing; public volatile int landings; public volatile double away, path; double vn, ve; long stickAt; double tickAt; int count; final Thread rx, world; final LongSupplier clock;
    public PretendTello(boolean fpv, LongSupplier clock) throws Exception {
        this.fpv = fpv; this.clock = clock; tickAt = clock.getAsLong(); socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1")); socket.setSoTimeout(100);
        rx = new Thread(this::receive); world = new Thread(this::live); rx.start(); world.start();
    }
    public int port() { return socket.getLocalPort(); }
    private void receive() {
        byte[] b = new byte[2048];
        while (running) try {
            DatagramPacket p = new DatagramPacket(b, b.length); socket.receive(p); client = p.getSocketAddress(); byte[] got = Arrays.copyOf(b, p.getLength());
            if (fpv) { if (new String(got, StandardCharsets.ISO_8859_1).startsWith("conn_req:")) { send("conn_ack:\u0096\u0017".getBytes(StandardCharsets.ISO_8859_1), client); continue; } binary(FpvPacket.parse(got, got.length)); }
            else text(new String(got, StandardCharsets.US_ASCII));
        } catch (SocketTimeoutException idle) { } catch (Exception stop) { if (running) stop.printStackTrace(); }
    }
    private void text(String c) throws Exception {
        if (c.startsWith("rc ")) { String[] v = c.split(" "); stick(Integer.parseInt(v[1]) / 100.0, Integer.parseInt(v[2]) / 100.0, Integer.parseInt(v[3]) / 100.0, Integer.parseInt(v[4]) / 100.0); return; }
        if (c.equals("takeoff")) flying = true; if (c.equals("land")) land(); send("ok".getBytes(StandardCharsets.US_ASCII), client);
    }
    private void binary(FpvPacket.Frame f) {
        if (f == null) return;
        if (f.command() == FpvPacket.STICK) { long q = 0; for (int i = 0; i < 6; i++) q |= (f.payload()[i] & 0xffL) << (8 * i); stick(axis(q), axis(q >> 11), axis(q >> 22), axis(q >> 33)); }
        else if (f.command() == FpvPacket.TAKEOFF) flying = true; else if (f.command() == FpvPacket.LAND) land();
    }
    private static double axis(long q) { return ((q & 0x7ff) - 1024) / 660.0; }
    private void stick(double r, double p, double t, double y) { roll = r; pitch = p; throttle = t; turn = y; stickAt = clock.getAsLong(); }
    private void land() { if (flying && !landing) { landing = true; landings++; } }
    private void send(byte[] d, SocketAddress to) throws Exception { if (to != null) socket.send(new DatagramPacket(d, d.length, to)); }
    private void live() {
        while (running) try {
            Thread.sleep(10); double now = clock.getAsLong(), dt = Math.min(.1, (now - tickAt) / 1000); tickAt = now; step(dt);
            if (++count % 9 == 0) report();
        } catch (InterruptedException stop) { return; } catch (Exception x) { if (running) x.printStackTrace(); }
    }
    private synchronized void step(double dt) {
        boolean held = clock.getAsLong() - stickAt < 500; double gain = 3, f = held ? pitch * gain : 0, r = held ? roll * gain : 0, a = Math.toRadians(yaw);
        if (!flying) { vn = ve = 0; return; }
        if (landing) { h = Math.max(0, h - .6 * dt); if (h == 0) { flying = landing = false; } f = r = 0; }
        else if (h < .7) h += .8 * dt; else h = Math.max(.3, h + (held ? throttle : 0) * dt);
        yaw = Vps.wrap(yaw + (held && !landing ? turn : 0) * 100 * dt);
        vn += (f * Math.cos(a) - r * Math.sin(a) - vn) * dt / .4; ve += (f * Math.sin(a) + r * Math.cos(a) - ve) * dt / .4; n += vn * dt; e += ve * dt; path += Math.hypot(vn, ve) * dt; away = Math.max(away, Math.hypot(n, e));
    }
    private synchronized void report() throws Exception {
        if (silent) return;
        if (!fpv) {
            if (client == null || statePort == 0) return;
            String s = "pitch:" + lean + ";roll:0;yaw:" + Math.round(yaw) + ";vgx:" + (int) (-vn * 10) + ";vgy:" + (int) (-ve * 10) + ";vgz:0;templ:60;temph:63;tof:10;h:" + Math.round(h * 10) * 10 + ";bat:" + battery + ";baro:10.1;time:5;agx:0.0;agy:0.0;agz:-999.0;\r\n";
            send(s.getBytes(StandardCharsets.US_ASCII), new InetSocketAddress("127.0.0.1", statePort)); return;
        }
        byte[] d = new byte[24]; d[0] = (byte) Math.round(h * 10); d[10] = (byte) (flying && h > .2 ? 4 : 0); d[12] = (byte) battery; d[17] = (byte) (flying ? 1 : 2); send(FpvPacket.build(FpvPacket.FLIGHT_MSG, 0x48, 1, d), client);
        byte[] mvo = new byte[80]; ByteBuffer m = ByteBuffer.wrap(mvo).order(ByteOrder.LITTLE_ENDIAN); m.putShort(2, (short) (vn * 100)); m.putShort(4, (short) (ve * 100)); m.putFloat(8, (float) n); m.putFloat(12, (float) e); mvo[76] = (byte) (flying && h > .3 ? 0x7f : 8);
        byte[] imu = new byte[96]; ByteBuffer q = ByteBuffer.wrap(imu).order(ByteOrder.LITTLE_ENDIAN); double cy = Math.cos(Math.toRadians(yaw / 2)), sy = Math.sin(Math.toRadians(yaw / 2)), ct = Math.cos(Math.toRadians(lean / 2.0)), st = Math.sin(Math.toRadians(lean / 2.0));
            q.putFloat(48, (float) (cy * ct)); q.putFloat(52, (float) (-sy * st)); q.putFloat(56, (float) (cy * st)); q.putFloat(60, (float) (sy * ct));
        byte[] log = join(new byte[]{0}, record(29, mvo, 0x5a), record(2048, imu, 0x13)); send(FpvPacket.build(FpvPacket.LOG_DATA, 0x50, 2, log), client);
    }
    private static byte[] record(int id, byte[] payload, int key) { byte[] o = new byte[payload.length + 12]; o[0] = 0x55; o[1] = (byte) o.length; o[4] = (byte) id; o[5] = (byte) (id >> 8); o[6] = (byte) key; for (int i = 0; i < payload.length; i++) o[10 + i] = (byte) (payload[i] ^ key); return o; }
    private static byte[] join(byte[]... parts) { int n = 0; for (byte[] p : parts) n += p.length; byte[] o = new byte[n + 2]; int at = 0; for (byte[] p : parts) { System.arraycopy(p, 0, o, at, p.length); at += p.length; } return o; }
    @Override public void close() throws Exception { running = false; socket.close(); world.interrupt(); rx.join(500); world.join(500); }
}
