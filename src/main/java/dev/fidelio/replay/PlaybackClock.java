package dev.fidelio.replay;

/** Position, speed and pause state of a replay. */
public final class PlaybackClock {
    private static final float[] SPEEDS = {0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 4f};

    private final int duration;
    private double position;
    private int speed = 3;
    private boolean paused;

    public PlaybackClock(int duration) {
        this.duration = duration;
    }

    public void advance(double realMillis) {
        if (paused) return;
        position = Math.min(duration, position + realMillis * SPEEDS[speed]);
        if (position >= duration) paused = true;
    }

    /** Moves by replay time, regardless of speed. */
    public void step(int millis) {
        if (paused) return;
        position = Math.min(duration, position + millis);
        if (position >= duration) paused = true;
    }

    public void seek(int millis) {
        position = Math.max(0, Math.min(duration, millis));
    }

    public void togglePause() {
        if (paused && position >= duration) position = 0; // play again from the start
        paused = !paused;
    }

    public void nextSpeed(int step) {
        speed = Math.floorMod(speed + step, SPEEDS.length);
    }

    public int position() {
        return (int) position;
    }

    public int duration() {
        return duration;
    }

    public float speed() {
        return SPEEDS[speed];
    }

    public boolean paused() {
        return paused;
    }
}
