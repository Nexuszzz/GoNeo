package id.zekken.moontopia.core;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;

/**
 * Membuat konfigurasi HEVC dengan orientasi sebaliknya (1080x1920 menjadi 1920x1080 dan sebaliknya).
 * Dipakai saat RC-N3 tidak mengirim VPS/SPS/PPS dan cache yang tersimpan ternyata dari orientasi lain:
 * encoder Neo sama, jadi yang berbeda hanya lebar, tinggi, dan potongan tepinya.
 */
public final class HevcSps {
    private static final int SPS = 33;

    private HevcSps() {}

    /** @return konfigurasi yang diputar, atau null bila SPS tidak bisa dibaca dengan aman. */
    public static byte[] transposed(byte[] configuration) {
        if (configuration == null || HevcStream.dimensions(configuration) == null) return null;
        List<byte[]> nals = HevcStream.nals(configuration);
        byte[][] out = new byte[nals.size()][];
        boolean found = false;
        for (int i = 0; i < out.length; i++) {
            byte[] nal = nals.get(i);
            if (HevcStream.nalType(nal) == SPS) {
                try { nal = rewrite(nal); } catch (IllegalArgumentException unreadable) { return null; }
                found = true;
            }
            out[i] = nal;
        }
        if (!found) return null;
        byte[] result = Duml.concat(out);
        int[] before = HevcStream.dimensions(configuration), after = HevcStream.dimensions(result);
        return after != null && after[0] == before[1] && after[1] == before[0] ? result : null;
    }

    private static byte[] rewrite(byte[] nal) {
        int start = (nal[2] == 1 ? 3 : 4) + 2;
        Bits in = new Bits(unescape(nal, start));
        Out out = new Out();
        out.copy(in, 4);
        int layers = in.read(3);
        out.write(layers, 3);
        out.copy(in, 1 + 96);
        boolean[] profile = new boolean[layers], level = new boolean[layers];
        for (int i = 0; i < layers; i++) {
            profile[i] = out.copyBit(in);
            level[i] = out.copyBit(in);
        }
        if (layers > 0) out.copy(in, (8 - layers) * 2);
        for (int i = 0; i < layers; i++) {
            if (profile[i]) out.copy(in, 88);
            if (level[i]) out.copy(in, 8);
        }
        out.ue(in.ue());
        int chroma = in.ue();
        // Neo memakai 4:2:0; hanya di format itu satuan potongan mendatar dan tegak sama.
        if (chroma != 1) throw new IllegalArgumentException("Unsupported chroma");
        out.ue(chroma);
        int width = in.ue(), height = in.ue();
        out.ue(height);
        out.ue(width);
        if (out.copyBit(in)) {
            int left = in.ue(), right = in.ue(), top = in.ue(), bottom = in.ue();
            out.ue(top);
            out.ue(bottom);
            out.ue(left);
            out.ue(right);
        }
        // Sisa SPS disalin apa adanya sampai bit penutup, lalu diratakan ulang.
        int end = in.lastOne();
        while (in.at < end) out.copyBit(in);
        out.write(1, 1);
        while (out.count % 8 != 0) out.write(0, 1);
        return Duml.concat(Arrays.copyOf(nal, start), escape(out.bytes()));
    }

    private static byte[] unescape(byte[] nal, int from) {
        ByteArrayOutputStream rbsp = new ByteArrayOutputStream();
        int zeros = 0;
        for (int i = from; i < nal.length; i++) {
            int b = Duml.u(nal[i]);
            if (zeros >= 2 && b == 3) { zeros = 0; continue; }
            rbsp.write(b);
            zeros = b == 0 ? zeros + 1 : 0;
        }
        return rbsp.toByteArray();
    }

    private static byte[] escape(byte[] rbsp) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int zeros = 0;
        for (byte value : rbsp) {
            int b = Duml.u(value);
            if (zeros >= 2 && b <= 3) { out.write(3); zeros = 0; }
            out.write(b);
            zeros = b == 0 ? zeros + 1 : 0;
        }
        return out.toByteArray();
    }

    private static final class Bits {
        final byte[] b;
        int at;
        Bits(byte[] b) { this.b = b; }
        int bit(int i) { return (b[i / 8] >> (7 - i % 8)) & 1; }
        int read(int n) {
            if (n < 0 || n > 31 || at + n > b.length * 8) throw new IllegalArgumentException("Truncated SPS");
            int v = 0;
            while (n-- > 0) v = v << 1 | bit(at++);
            return v;
        }
        int ue() {
            int zeros = 0;
            while (read(1) == 0) if (++zeros > 20) throw new IllegalArgumentException("SPS value too large");
            return (1 << zeros) - 1 + (zeros > 0 ? read(zeros) : 0);
        }
        /** Posisi bit penutup RBSP (angka 1 terakhir). */
        int lastOne() {
            for (int i = b.length * 8 - 1; i >= at; i--) if (bit(i) == 1) return i;
            throw new IllegalArgumentException("Missing stop bit");
        }
    }

    private static final class Out {
        private final ByteArrayOutputStream done = new ByteArrayOutputStream();
        private int current;
        int count;
        void write(int value, int bits) {
            for (int i = bits - 1; i >= 0; i--) {
                current = current << 1 | (value >> i & 1);
                if (++count % 8 == 0) { done.write(current); current = 0; }
            }
        }
        void ue(int value) {
            int code = value + 1, bits = 32 - Integer.numberOfLeadingZeros(code);
            write(0, bits - 1);
            write(code, bits);
        }
        boolean copyBit(Bits in) { int bit = in.read(1); write(bit, 1); return bit == 1; }
        void copy(Bits in, int bits) { while (bits-- > 0) copyBit(in); }
        byte[] bytes() { return done.toByteArray(); }
    }
}
