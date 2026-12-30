package dev.fidelio.editor;

/** A piece of the recording, in recording milliseconds. The recording itself is never changed. */
public record Clip(int start, int end, float speed) {
    public static final int MIN_MILLIS = 50; // one game tick

    public Clip {
        if (start < 0 || end - start < MIN_MILLIS) throw new IllegalArgumentException("Clip too short");
        if (!(speed >= 0.25f && speed <= 4f)) throw new IllegalArgumentException("Speed must be 0.25 to 4");
    }

    /** Length on the timeline after the speed change. */
    public int duration() {
        return Math.max(1, Math.round((end - start) / speed));
    }
}
