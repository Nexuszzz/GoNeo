package id.zekken.moontopia.core;

/** Normalized box in the original decoded video image. */
public final class PersonBox {
    public final float left,top,right,bottom,score;
    /** Clothing colours for follow-me, or null when not measured. */
    public final float[] look;
    public PersonBox(float left,float top,float right,float bottom,float score){this(left,top,right,bottom,score,null);}
    public PersonBox(float left,float top,float right,float bottom,float score,float[] look){this.left=left;this.top=top;this.right=right;this.bottom=bottom;this.score=score;this.look=look;}
}
