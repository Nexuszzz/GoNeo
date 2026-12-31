package id.naufal.tellotouch.ai;

/**
 * Normalized coordinates in the original video image, before viewport fitting.
 * @param look clothing colours of this person ({@link CiriOrang}), or null when not measured.
 */
public record PersonBox(float left, float top, float right, float bottom, float score, float[] look) {
    public PersonBox(float left, float top, float right, float bottom, float score) { this(left, top, right, bottom, score, null); }
}
