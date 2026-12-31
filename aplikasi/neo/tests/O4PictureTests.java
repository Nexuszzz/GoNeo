import id.zekken.moontopia.core.*;
import id.zekken.moontopia.core.O4ConfigTrial.Step;
import java.nio.file.*;
import java.util.*;

/** Regresi gambar RC-N3 rusak (29 Des 2026): cache 1080x1920 dipakai untuk aliran 1920x1080. */
public final class O4PictureTests {
    private static int checks;
    private static void check(boolean ok, String name) { checks++; if (!ok) throw new AssertionError(name); }
    // Konfigurasi nyata dari satu encoder yang sama, mendatar dan tegak.
    private static final byte[] LANDSCAPE = Duml.hex("0000000140010c01ffff016000000300900000030000030078ba024000000001420101016000000300900000030000030078a003c08010e596eae4c2f0168080000003008000000f04000000014401c173c089");
    private static final byte[] PORTRAIT = Duml.hex("0000000140010c01ffff016000000300900000030000030078ba024000000001420101016000000300900000030000030078a0021c801e0596eae4c2f0168080000003008000000f04000000014401c173c089");
    private static String size(byte[] c) { int[] d = HevcStream.dimensions(c); return d == null ? "?" : d[0] + "x" + d[1]; }

    public static void main(String[] args) throws Exception {
        transposing(); blankness(); ordering(); recovery(); patience(); givingUp(); liveWins(); streamGate();
        System.out.println("PASS: " + checks + " O4 picture checks; stale-orientation recovery, blank detection, SPS rotation. No hardware or MediaCodec.");
    }

    private static void transposing() throws Exception {
        check(size(LANDSCAPE).equals("1920x1080") && size(PORTRAIT).equals("1080x1920"), "test vectors");
        check(size(HevcSps.transposed(LANDSCAPE)).equals("1080x1920"), "landscape to portrait");
        check(size(HevcSps.transposed(PORTRAIT)).equals("1920x1080"), "portrait to landscape");
        check(Arrays.equals(HevcSps.transposed(HevcSps.transposed(PORTRAIT)), PORTRAIT), "round trip is exact");
        HevcStream fixture = new HevcStream(f -> {});
        fixture.sniffParameterSets(Files.readAllBytes(Paths.get("src/androidTest/assets/decoder-fixture-1080.hevc")));
        byte[] neo = fixture.exportConfiguration(), turned = HevcSps.transposed(neo);
        check(size(neo).equals("1920x1080") && size(turned).equals("1080x1920"), "Neo fixture rotates");
        check(Arrays.equals(HevcSps.transposed(turned), neo), "Neo fixture round trip");
        check(HevcSps.transposed(null) == null && HevcSps.transposed(new byte[40]) == null, "garbage rejected");
        for (int cut = 13; cut < PORTRAIT.length; cut++) HevcSps.transposed(Arrays.copyOf(PORTRAIT, cut)); // must not throw
        Random r = new Random(7);
        for (int i = 0; i < 4000; i++) {
            byte[] broken = PORTRAIT.clone();
            for (int k = 0; k < 3; k++) broken[r.nextInt(broken.length)] = (byte) r.nextInt();
            HevcSps.transposed(broken);
        }
        checks++;
    }

    private static void blankness() {
        int[] px = new int[64 * 36];
        Arrays.fill(px, 0xff828282);
        check(PictureHealth.blank(px, 64) == 1, "untouched decoder area");
        Random r = new Random(1);
        for (int i = 0; i < px.length; i++) { int v = 100 + r.nextInt(60); px[i] = 0xff000000 | v << 16 | v << 8 | v; }
        check(PictureHealth.blank(px, 64) < .1, "real gray surface with camera noise is not blank");
        for (int i = 0; i < px.length; i++) px[i] = i / 64 < 12 ? 0xff000000 | r.nextInt(0xffffff) : 0xff828282;
        double broken = PictureHealth.blank(px, 64);
        check(broken > .6 && broken < .72, "reported picture shape " + broken);
        Arrays.fill(px, 0xff000000); check(PictureHealth.blank(px, 64) == 0, "black is not blank");
        Arrays.fill(px, 0xffffffff); check(PictureHealth.blank(px, 64) == 0, "white is not blank");
        check(PictureHealth.blank(null, 64) == 0 && PictureHealth.blank(new int[0], 64) == 0, "empty input");
    }

    private static void ordering() {
        List<O4ConfigTrial.Candidate> c = O4ConfigTrial.order(PORTRAIT, 0, LANDSCAPE, 0);
        check(c.size() == 2 && size(c.get(0).config()).equals("1920x1080"), "unknown age prefers landscape (the reported phone)");
        c = O4ConfigTrial.order(PORTRAIT, 200, LANDSCAPE, 100);
        check(size(c.get(0).config()).equals("1080x1920") && size(c.get(1).config()).equals("1920x1080"), "newest proven first");
        c = O4ConfigTrial.order(LANDSCAPE, 0, LANDSCAPE, 0);
        check(c.size() == 2 && c.get(1).source().contains("diputar"), "duplicates merged, other orientation added");
        c = O4ConfigTrial.order(PORTRAIT, 0, null, 0);
        check(c.size() == 2 && size(c.get(1).config()).equals("1920x1080"), "single stale cache still has a way out");
        check(O4ConfigTrial.order(null, 0, null, 0).isEmpty(), "fresh install");
        check(O4ConfigTrial.order(new byte[50], 0, null, 0).isEmpty(), "unreadable cache ignored");
    }

    private static Step watch(O4ConfigTrial t, double blank, long from, long to) {
        for (long at = from; at <= to; at += 500) { Step s = t.observe(blank, at); if (s != Step.KEEP) return s; }
        return Step.KEEP;
    }

    private static void recovery() {
        O4ConfigTrial t = new O4ConfigTrial();
        t.candidates(O4ConfigTrial.order(PORTRAIT, 200, LANDSCAPE, 100));
        check(watch(t, .66, 1000, 4500) == Step.KEEP, "no hasty switch");
        check(t.observe(.66, 5000) == Step.SWITCH && size(t.current().config()).equals("1920x1080"), "broken picture switches size after 4 s");
        check(t.observe(.05, 5500) == Step.KEEP && !t.settled(), "one good sample is not proof");
        t.observe(.02, 6000);
        check(t.settled() && t.summary().endsWith("/ok"), "settles on the filled picture");
        check(watch(t, .9, 6000, 60000) == Step.KEEP, "never flaps after proof, e.g. a gray wall");
        check(t.decoderFailed() == Step.SWITCH && size(t.current().config()).equals("1920x1080") && t.settled(), "a proven size is retried, never abandoned");
        t.restart();
        check(size(t.current().config()).equals("1920x1080") && !t.settled(), "next USB session starts from the proven size");
    }

    private static void patience() {
        O4ConfigTrial t = new O4ConfigTrial();
        t.candidates(O4ConfigTrial.order(LANDSCAPE, 0, null, 0));
        double blank = .9;
        for (long at = 1000; at < 9000; at += 500) { check(t.observe(blank, at) == Step.KEEP, "still filling at " + at); blank = Math.max(.05, blank - .08); }
        check(t.settled(), "gradual refresh accepted");
        t.restart();
        watch(t, .2, 1000, 5000);
        check(t.settled(), "mostly filled picture is kept");
        // Terukur di c2.android.hevc.decoder: ukuran salah turun pelan .99 ke .79 dalam 10 detik.
        t.candidates(O4ConfigTrial.order(PORTRAIT, 0, null, 0));
        Step s = Step.KEEP; long at = 1000;
        for (double b = .99; s == Step.KEEP && at < 20000; at += 500, b -= .01) s = t.observe(b, at);
        check(s == Step.SWITCH && at <= 6000, "slow speckle growth is not mistaken for progress, at " + at);
        t.candidates(O4ConfigTrial.order(LANDSCAPE, 0, null, 0));
        watch(t, .8, 1000, 4500);
        t.decoderRestarted();
        check(watch(t, .8, 5000, 8500) == Step.KEEP, "a decoder restart restarts the judgement");
        for (int i = 0; i < 9; i++) t.decoderRestarted();
        check(watch(t, .8, 9000, 14000) == Step.SWITCH, "restarts cannot postpone it forever");
    }

    private static void givingUp() {
        O4ConfigTrial t = new O4ConfigTrial();
        t.candidates(O4ConfigTrial.order(LANDSCAPE, 0, null, 0));
        check(watch(t, .8, 1000, 9000) == Step.SWITCH && watch(t, .8, 20000, 29000) == Step.GIVE_UP, "every size broken stops showing garbage");
        check(t.settled() && t.decoderFailed() == Step.GIVE_UP, "stays stopped");
        t.restart();
        check(t.decoderFailed() == Step.SWITCH && t.decoderFailed() == Step.SWITCH, "silent decoder gets a second round");
        check(size(t.current().config()).equals("1920x1080"), "second round restarts with the best guess");
        check(t.decoderFailed() == Step.SWITCH && t.decoderFailed() == Step.GIVE_UP, "bounded");
        O4ConfigTrial empty = new O4ConfigTrial();
        check(empty.current() == null && empty.observe(.9, 1) == Step.KEEP && empty.decoderFailed() == Step.GIVE_UP, "no candidates");
    }

    private static void liveWins() {
        O4ConfigTrial t = new O4ConfigTrial();
        t.candidates(O4ConfigTrial.order(PORTRAIT, 0, null, 0));
        t.live(LANDSCAPE);
        check(t.settled() && size(t.current().config()).equals("1920x1080") && t.current().source().equals("O4 langsung"), "live parameters win");
    }

    private static void streamGate() {
        List<HevcStream.Frame> out = new ArrayList<>();
        HevcStream s = new HevcStream(out::add, true);
        s.seedConfiguration(PORTRAIT);
        byte[] p = Duml.hex("000000010201d6c437bf82952db6eeb2"), idr = Duml.hex("000000012801ac25044310e8ac8e88c3");
        s.setBootstrapEnabled(true); s.accept(p, 1);
        check(out.size() == 1 && size(out.get(0).configuration).equals("1080x1920"), "bootstrap uses the seeded size");
        s.setBootstrapEnabled(false);
        check(s.replaceConfiguration(LANDSCAPE) && !s.replaceConfiguration(new byte[30]), "replacement validated");
        s.setBootstrapEnabled(true); s.accept(p, 2);
        check(out.size() == 2 && out.get(1).bootstrap && size(out.get(1).configuration).equals("1920x1080"), "next frame carries the corrected size");
        s.accept(idr, 3);
        check(out.get(2).keyframe && !s.replaceConfiguration(PORTRAIT), "after a real keyframe only live parameters count");
    }
}
