package id.zekken.moontopia.core;

/** Observed General OSD 03/43 fields. Unknown/flyaway codes are never synthesized. */
public final class NeoTelemetry {
    public static final long FRESH_MS = 1000;
    /** Tolerates brief Wi-Fi OSD jitter while airborne before locking controls. */
    public static final long AIRBORNE_FRESH_MS = 2000;

    public final long at;
    public final double height, pitch, roll, yaw;
    /**
     * Ground speed in steps of 0.1 m/s along fixed north and east axes, bytes 18 and 20. The public DJI packet description
     * lists them between height and attitude, where these bytes are; the flight itself still has to confirm the axes.
     */
    public final int northDm, eastDm;
    /**
     * Satellite position in degrees (bytes 0-15, radians) and how good the drone itself calls it. From the same public
     * description; not confirmed on a Neo, so it is only used after it has agreed with the measured motion. Never logged or sent.
     */
    public final double longitude, latitude;
    public final int satellites, gpsLevel;
    public final boolean gpsUsed;
    public final int startReason, mode, osdVersion, motorFailureRaw, noStartActionRaw;
    public final boolean motors, onGround, inAir;

    private NeoTelemetry(byte[] b, long now) {
        at = now;
        height = (short) Duml.le16(b, 16) / 10.0;
        northDm = (short) Duml.le16(b, 18);
        eastDm = (short) Duml.le16(b, 20);
        pitch = (short) Duml.le16(b, 24) / 10.0;
        roll = (short) Duml.le16(b, 26) / 10.0;
        yaw = (short) Duml.le16(b, 28) / 10.0;
        mode = Duml.u(b[30]) & 127;
        startReason = Duml.u(b[38]);
        osdVersion = b.length > 47 ? Duml.u(b[47]) : -1;
        motorFailureRaw = b.length > 50 ? Duml.u(b[50]) : -1;
        noStartActionRaw = b.length > 51 ? Duml.u(b[51]) : -1;
        long flags = Duml.le32(b, 32);
        java.nio.ByteBuffer place = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        longitude = Math.toDegrees(place.getDouble(0));
        latitude = Math.toDegrees(place.getDouble(8));
        satellites = Duml.u(b[36]);
        gpsUsed = (flags & 0x8000) != 0;
        gpsLevel = (int) (flags >> 18) & 15;
        motors = (flags & 8) != 0;
        onGround = (flags & 2) != 0;
        inAir = (flags & 4) != 0;
    }

    public static NeoTelemetry parse(Duml.Packet p, long now) {
        return p.set == 3 && p.id == 0x43 && p.sender == 3 && p.payload.length >= 39 ? new NeoTelemetry(p.payload, now) : null;
    }

    /** Parses General OSD 03/43 on DJI O4 RC-N3 USB-C LogicLink, where the air-link forwards FC OSD from sender 0x0E. */
    public static NeoTelemetry parseO4(Duml.Packet p, long now) {
        return p.set == 3 && p.id == 0x43 && (p.sender == 3 || p.sender == 0x0e) && p.payload.length >= 39
                ? new NeoTelemetry(p.payload, now) : null;
    }

    /** Speeds no small drone can reach mean the bytes hold something else. */
    public boolean speedPlausible() { return Math.abs(northDm) <= 250 && Math.abs(eastDm) <= 250; }

    public boolean fresh(long now) {
        return now >= at && now - at <= FRESH_MS;
    }

    /** Slightly wider freshness window once motors are spinning so a 1.1 s Wi-Fi hiccup doesn't drop pilot control mid-air. */
    public boolean freshForControl(long now) {
        long limit = (motors || inAir) ? AIRBORNE_FRESH_MS : FRESH_MS;
        return now >= at && now - at <= limit;
    }
}
