package dev.fidelio.storage;

import java.util.function.LongSupplier;

/** Recording time that does not advance while paused. */
public final class RecordingClock {
    private final LongSupplier nanos;
    private final long start;
    private long pausedTotal;
    private long pausedAt;
    private boolean paused;

    public RecordingClock() {
        this(System::nanoTime);
    }

    RecordingClock(LongSupplier nanos) {
        this.nanos = nanos;
        this.start = nanos.getAsLong();
    }

    public synchronized void pause() {
        if (!paused) {
            pausedAt = nanos.getAsLong();
            paused = true;
        }
    }

    public synchronized void resume() {
        if (paused) {
            pausedTotal += nanos.getAsLong() - pausedAt;
            paused = false;
        }
    }

    public synchronized boolean isPaused() {
        return paused;
    }

    public synchronized int elapsedMillis() {
        long now = paused ? pausedAt : nanos.getAsLong();
        return (int) ((now - start - pausedTotal) / 1_000_000L);
    }
}
