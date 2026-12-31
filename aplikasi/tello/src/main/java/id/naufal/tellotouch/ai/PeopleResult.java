package id.naufal.tellotouch.ai;

import java.util.List;
import java.util.ArrayList;
import java.util.Collections;

/** @param faint people the detector is unsure about: never shown or announced, only used to keep following somebody. */
public record PeopleResult(List<PersonBox> boxes, List<PersonBox> faint, long frameAt, long elapsedMs) {
    public PeopleResult { boxes = Collections.unmodifiableList(new ArrayList<>(boxes)); faint = Collections.unmodifiableList(new ArrayList<>(faint)); }
    public PeopleResult(List<PersonBox> boxes, long frameAt, long elapsedMs) { this(boxes, List.of(), frameAt, elapsedMs); }
    /** Splits everything the detector found at {@code threshold}. */
    public static PeopleResult of(List<PersonBox> all, float threshold, long frameAt, long elapsedMs) {
        List<PersonBox> sure = new ArrayList<>(), faint = new ArrayList<>();
        for (PersonBox p : all) (p.score() >= threshold ? sure : faint).add(p);
        return new PeopleResult(sure, faint, frameAt, elapsedMs);
    }
    public boolean fresh(long now) { return now >= frameAt && now - frameAt <= FrameGate.MAX_AGE_MS; }
}
