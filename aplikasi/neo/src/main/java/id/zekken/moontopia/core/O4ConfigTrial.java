package id.zekken.moontopia.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Memilih VPS/SPS/PPS untuk video RC-N3 selama keyframe asli belum datang.
 *
 * RC-N3 sering tidak mengirim konfigurasi sama sekali, sehingga aplikasi harus memakai cache. Cache dari orientasi lain
 * (1080x1920 untuk aliran 1920x1080) menghasilkan bercak rusak dan sisa layar kosong selamanya. Kelas ini mencoba
 * kandidat satu per satu, menilai hasilnya dari {@link PictureHealth}, lalu menetap pada yang terbukti terisi.
 */
public final class O4ConfigTrial {
    public record Candidate(byte[] config, String source) {}
    public enum Step { KEEP, SWITCH, GIVE_UP }

    static final double GOOD = .10, BAD = .30, PROGRESS = .10;
    static final long WINDOW_MS = 2000, JUDGE_MS = 3500, MAX_MS = 12_000;
    private static final int MAX_EXTENSIONS = 3;
    /** Decoder software kadang telat mengeluarkan gambar walau konfigurasinya benar, jadi diberi satu kesempatan lagi. */
    private static final double NO_OUTPUT = 2;
    private static final int ROUNDS = 2;

    private List<Candidate> candidates = List.of();
    private double[] score = new double[0];
    private int index, goodStreak, round, extensions;
    private boolean settled, proven;
    private long startedAt, windowAt;
    private double windowBlank;

    /**
     * Urutan percobaan: cache yang paling baru terbukti dari video langsung lebih dulu; bila sama, yang mendatar
     * lebih dulu. Orientasi yang belum terwakili ditambahkan dengan memutar cache yang ada.
     */
    public static List<Candidate> order(byte[] o4, long o4At, byte[] wifi, long wifiAt) {
        List<Candidate> out = new ArrayList<>();
        Candidate a = o4 == null ? null : new Candidate(o4, "cache O4"), b = wifi == null ? null : new Candidate(wifi, "cache Wi-Fi");
        boolean wifiFirst = wifiAt != o4At ? wifiAt > o4At : !landscape(o4) && landscape(wifi);
        for (Candidate c : wifiFirst ? new Candidate[]{b, a} : new Candidate[]{a, b}) {
            if (c != null && HevcStream.dimensions(c.config) != null && out.stream().noneMatch(x -> Arrays.equals(x.config, c.config))) out.add(c);
        }
        for (Candidate c : List.copyOf(out)) {
            byte[] turned = HevcSps.transposed(c.config);
            if (turned == null) continue;
            int[] size = HevcStream.dimensions(turned);
            if (out.stream().noneMatch(x -> Arrays.equals(HevcStream.dimensions(x.config), size))) {
                out.add(new Candidate(turned, c.source + " diputar"));
            }
        }
        return out;
    }

    private static boolean landscape(byte[] config) {
        int[] size = config == null ? null : HevcStream.dimensions(config);
        return size != null && size[0] >= size[1];
    }

    public synchronized void candidates(List<Candidate> list) {
        candidates = List.copyOf(list);
        index = 0;
        clear();
    }

    /** Konfigurasi yang datang langsung dari RC-N3 selalu mengalahkan tebakan. */
    public synchronized void live(byte[] config) {
        List<Candidate> next = new ArrayList<>();
        next.add(new Candidate(config, "O4 langsung"));
        for (Candidate c : candidates) if (!Arrays.equals(c.config, config)) next.add(c);
        candidates(next);
        settled = proven = true;
    }

    /** Sesi USB baru: mulai dari kandidat yang terakhir terbukti, tetapi tetap dinilai ulang. */
    public synchronized void restart() {
        if (proven && index > 0) {
            List<Candidate> next = new ArrayList<>(candidates);
            next.add(0, next.remove(index));
            candidates = List.copyOf(next);
        }
        index = 0;
        clear();
    }

    private void clear() {
        score = new double[candidates.size()];
        Arrays.fill(score, -1);
        settled = candidates.isEmpty();
        proven = false;
        round = 1;
        extensions = 0;
        restartClock();
    }

    private void restartClock() {
        startedAt = windowAt = 0;
        windowBlank = 0;
        goodStreak = 0;
    }

    public synchronized Candidate current() { return candidates.isEmpty() ? null : candidates.get(index); }
    public synchronized boolean settled() { return settled; }

    /** @param blank hasil {@link PictureHealth#blank} dari gambar yang benar-benar tampil dengan kandidat sekarang. */
    public synchronized Step observe(double blank, long now) {
        if (settled) return Step.KEEP;
        if (startedAt == 0) {
            startedAt = windowAt = now;
            windowBlank = blank;
        }
        if (blank <= GOOD) {
            if (++goodStreak >= 2) settled = proven = true;
            return Step.KEEP;
        }
        goodStreak = 0;
        if (now - windowAt < WINDOW_MS) return Step.KEEP;
        // Ukuran yang benar mengisi layar dengan cepat; ukuran yang salah hanya menambah sedikit bercak.
        boolean filling = windowBlank - blank >= PROGRESS;
        windowAt = now;
        windowBlank = blank;
        long elapsed = now - startedAt;
        if (elapsed < JUDGE_MS || (filling && elapsed < MAX_MS)) return Step.KEEP;
        if (blank < BAD) {
            settled = proven = true;
            return Step.KEEP;
        }
        return next(blank);
    }

    public synchronized void decoderRestarted() {
        if (!settled && extensions++ < MAX_EXTENSIONS) restartClock();
    }

    /** Decoder menolak kandidat ini berkali-kali. Yang sudah terbukti benar tetap dicoba lagi, tidak pernah dibuang. */
    public synchronized Step decoderFailed() {
        if (settled) return proven ? Step.SWITCH : Step.GIVE_UP;
        return next(NO_OUTPUT);
    }

    private Step next(double blank) {
        if (candidates.isEmpty()) return Step.GIVE_UP;
        score[index] = blank;
        extensions = 0;
        restartClock();
        if (untested() < 0 && round < ROUNDS) {
            round++;
            for (int i = 0; i < score.length; i++) if (score[i] == NO_OUTPUT) score[i] = -1;
        }
        int following = untested();
        if (following >= 0) {
            index = following;
            return Step.SWITCH;
        }
        // Semua sudah dicoba dan tidak ada yang bagus: lebih baik menunggu keyframe daripada menampilkan gambar rusak.
        settled = true;
        proven = false;
        index = 0;
        return Step.GIVE_UP;
    }

    private int untested() {
        for (int i = 0; i < score.length; i++) if (score[i] < 0) return i;
        return -1;
    }

    public synchronized String summary() {
        StringBuilder b = new StringBuilder("cfgTrial=");
        for (int i = 0; i < candidates.size(); i++) {
            int[] size = HevcStream.dimensions(candidates.get(i).config);
            b.append(i == 0 ? "" : ",").append(i == index ? "*" : "").append(size[0]).append('x').append(size[1]);
            if (score[i] == NO_OUTPUT) b.append(":-");
            else if (score[i] >= 0) b.append(':').append(Math.round(score[i] * 100)).append('%');
        }
        return b.append(settled ? proven ? "/ok" : "/none" : "/checking").toString();
    }
}
