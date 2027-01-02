package dev.fidelio.capture;

import dev.fidelio.storage.RecordingClock;
import dev.fidelio.storage.RecordingFiles;
import dev.fidelio.storage.RecordingLibrary;
import dev.fidelio.storage.RecordingReader;
import dev.fidelio.storage.RecordingWriter;
import dev.fidelio.storage.SetupTrimmer;

import java.io.IOException;
import java.nio.file.Path;

/**
 * One capture per connection, plus the recording state on top of it. The capture runs
 * from login so that a recording started later still has the world data.
 * Called from the network thread and the game thread.
 */
public final class Recorder {
    public static final int PACKET = 0;
    public static final int SELF_POSITION = 1;
    private static final byte[] EMPTY = new byte[0];

    public enum State { IDLE, RECORDING, PAUSED, SAVING }

    private final RecordingLibrary library;
    private RecordingWriter writer;
    private RecordingClock clock;        // time of every captured frame
    private RecordingClock recorded;     // length of the recording; null while not recording
    private long recordedSince;
    private Object owner;
    private Thread saving;
    private String message;

    public Recorder(RecordingLibrary library) {
        this.library = library;
    }

    /** Begins capturing and recording at once. */
    public synchronized void start(Object source, String version, int protocol) {
        open(source, version, protocol, true);
    }

    public synchronized void open(Object source, String version, int protocol, boolean recordNow) {
        close();
        try {
            writer = library.createSession(version, protocol);
            clock = new RecordingClock();
            owner = source;
        } catch (IOException e) {
            message = "Fidelio: could not start recording (" + e.getMessage() + ")";
            return;
        }
        if (recordNow) {
            begin();
        } else {
            mark(RecordingReader.STOP);
        }
    }

    private void begin() {
        recorded = new RecordingClock();
        recordedSince = System.currentTimeMillis();
        message = "Fidelio: recording started";
    }

    public synchronized boolean record() {
        if (writer == null || state() != State.IDLE) return false;
        mark(RecordingReader.START);
        if (writer == null) return false;
        begin();
        return true;
    }

    public synchronized boolean pause() {
        if (state() != State.RECORDING) return false;
        recorded.pause();
        mark(RecordingReader.PAUSE);
        return writer != null;
    }

    public synchronized boolean resume() {
        if (state() != State.PAUSED) return false;
        mark(RecordingReader.RESUME);
        if (writer == null) return false;
        recorded.resume();
        return true;
    }

    /** Forgets the unsaved recording. Saved files are never touched. */
    public synchronized boolean discard() {
        State state = state();
        if (state != State.RECORDING && state != State.PAUSED) return false;
        recorded = null;
        mark(RecordingReader.STOP);
        if (writer != null) message = "Fidelio: recording discarded";
        return true;
    }

    /** Saves on a background thread. Returns false if there is nothing to save. */
    public synchronized boolean saveAsync() {
        State state = state();
        if (state != State.RECORDING && state != State.PAUSED) return false;
        RecordingWriter.Snapshot snapshot;
        try {
            snapshot = writer.snapshot();
        } catch (IOException e) {
            fail(e);
            return true;
        }
        Path target = library.freeTarget();
        int duration = recorded.elapsedMillis();
        long since = recordedSince;
        RecordingClock kept = recorded;
        recorded = null;
        saving = new Thread(() -> {
            try {
                RecordingFiles.save(snapshot, target, duration, since);
                trim(target);
                saved(target, null, null);
            } catch (IOException e) {
                saved(target, e, kept);
            }
        }, "Fidelio save");
        saving.start();
        return true;
    }

    private synchronized void saved(Path target, IOException error, RecordingClock kept) {
        saving = null;
        if (error == null) {
            mark(RecordingReader.STOP);
            message = "Fidelio: saved " + target.getFileName();
            return;
        }
        message = "Fidelio: save failed (" + error.getMessage() + ")";
        if (writer != null && recorded == null) { // keep the recording so it can be retried
            recorded = kept;
        }
    }

    /** Cuts the history before Record. The untrimmed file stays if anything goes wrong. */
    private static void trim(Path file) {
        try {
            SetupTrimmer.trim(file);
        } catch (IOException | RuntimeException e) {
            System.err.println("Fidelio: could not trim " + file.getFileName() + ": " + e);
        }
    }

    public void awaitSave() {
        Thread thread;
        synchronized (this) {
            thread = saving;
        }
        if (thread == null) return;
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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

    private void mark(int type) {
        write(owner, type, EMPTY);
        if (writer == null) return;
        try {
            writer.flush(); // so crash recovery sees the marker
        } catch (IOException e) {
            fail(e);
        }
    }

    /** Saves now and waits for it. Capture continues. Returns the file, or null. */
    public Path stop() {
        Path target;
        synchronized (this) {
            State state = state();
            if (state != State.RECORDING && state != State.PAUSED) return null;
            target = library.freeTarget();
            try {
                RecordingFiles.save(writer.snapshot(), target, recorded.elapsedMillis(), recordedSince);
                trim(target);
            } catch (IOException e) {
                message = "Fidelio: save failed (" + e.getMessage() + ")";
                return null;
            }
            recorded = null;
            mark(RecordingReader.STOP);
            message = "Fidelio: saved " + target.getFileName();
        }
        return target;
    }

    /** The connection closed: ignored unless this source owns the capture. */
    public synchronized void stop(Object source) {
        if (owner == source) close();
    }

    public void shutdown() {
        synchronized (this) {
            close();
        }
        awaitSave();
    }

    /** Ends the capture, saving an active recording and deleting background-only data. */
    private void close() {
        if (writer == null) return;
        try {
            if (recorded != null) {
                Path target = library.freeTarget();
                writer.finishAs(target, recorded.elapsedMillis(), recordedSince);
                trim(target);
                message = "Fidelio: saved " + target.getFileName();
            } else {
                writer.delete();
            }
            clear();
        } catch (IOException e) {
            fail(e);
        }
    }

    private void fail(IOException e) {
        message = "Fidelio: recording failed (" + e.getMessage() + ")";
        try {
            writer.close(); // the partial file is recovered at the next start
        } catch (IOException ignored) {
            // the original error is already reported
        }
        clear();
    }

    private void clear() {
        writer = null;
        clock = null;
        recorded = null;
        owner = null;
    }

    public synchronized State state() {
        if (saving != null) return State.SAVING;
        if (writer == null || recorded == null) return State.IDLE;
        return recorded.isPaused() ? State.PAUSED : State.RECORDING;
    }

    /** True while connected to a server that is being captured. */
    public synchronized boolean available() {
        return writer != null;
    }

    public synchronized Object owner() {
        return owner;
    }

    public synchronized int elapsedMillis() {
        return writer == null || recorded == null ? -1 : recorded.elapsedMillis();
    }

    public synchronized String takeMessage() {
        String result = message;
        message = null;
        return result;
    }
}
