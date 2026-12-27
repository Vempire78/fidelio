package dev.fidelio.capture;

import dev.fidelio.storage.RecordingClock;
import dev.fidelio.storage.RecordingLibrary;
import dev.fidelio.storage.RecordingWriter;

import java.io.IOException;
import java.nio.file.Path;

/** One active recording. Called from both the network thread and the game thread. */
public final class Recorder {
    public static final int PACKET = 0;
    public static final int SELF_POSITION = 1;

    private final RecordingLibrary library;
    private RecordingWriter writer;
    private RecordingClock clock;
    private Object owner;
    private String message;

    public Recorder(RecordingLibrary library) {
        this.library = library;
    }

    public synchronized void start(Object source, String version, int protocol) {
        stop();
        try {
            writer = library.create(version, protocol);
            clock = new RecordingClock();
            owner = source;
            message = "Fidelio: recording started";
        } catch (IOException e) {
            message = "Fidelio: could not start recording (" + e.getMessage() + ")";
        }
    }

    public synchronized void write(Object source, int type, byte[] data) {
        if (writer == null || owner != source) return;
        try {
            writer.write(clock.elapsedMillis(), type, data);
        } catch (IOException e) {
            fail(e);
        }
    }

    /** Ends the recording only if this source started it. */
    public synchronized void stop(Object source) {
        if (owner == source) stop();
    }

    public synchronized Path stop() {
        if (writer == null) return null;
        try {
            Path saved = writer.finish(clock.elapsedMillis());
            message = "Fidelio: saved " + saved.getFileName();
            clear();
            return saved;
        } catch (IOException e) {
            fail(e);
            return null;
        }
    }

    private void fail(IOException e) {
        message = "Fidelio: recording failed (" + e.getMessage() + ")";
        try {
            writer.close(); // stays a .part file, so it is listed as incomplete
        } catch (IOException ignored) {
            // the original error is already reported
        }
        clear();
    }

    private void clear() {
        writer = null;
        clock = null;
        owner = null;
    }

    public synchronized Object owner() {
        return owner;
    }

    public synchronized int elapsedMillis() {
        return clock == null ? -1 : clock.elapsedMillis();
    }

    public synchronized String takeMessage() {
        String result = message;
        message = null;
        return result;
    }
}
