package id.zekken.moontopia.ai;

import id.zekken.moontopia.core.PersonBox;
import id.zekken.moontopia.core.PersonFrameGate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class PeopleResult {
    /** faint: people the detector is unsure about; never shown or announced, only used to keep following somebody. */
    public final List<PersonBox> boxes,faint;
    public final long frameAt,copyMs,inferenceMs;
    public PeopleResult(List<PersonBox> boxes,long frameAt,long copyMs,long inferenceMs){this(boxes,new ArrayList<>(),frameAt,copyMs,inferenceMs);}
    /** Splits everything the detector found at {@code threshold}. */
    public static PeopleResult of(List<PersonBox> all,float threshold,long frameAt,long copyMs,long inferenceMs){
        List<PersonBox> sure=new ArrayList<>(),faint=new ArrayList<>();for(PersonBox p:all)(p.score>=threshold?sure:faint).add(p);
        return new PeopleResult(sure,faint,frameAt,copyMs,inferenceMs);
    }
    public PeopleResult(List<PersonBox> boxes,List<PersonBox> faint,long frameAt,long copyMs,long inferenceMs){this.boxes=Collections.unmodifiableList(new ArrayList<>(boxes));this.faint=Collections.unmodifiableList(new ArrayList<>(faint));this.frameAt=frameAt;this.copyMs=copyMs;this.inferenceMs=inferenceMs;}
    public boolean fresh(long now){return PersonFrameGate.fresh(frameAt,now);}
}
