package dev.fidelio.replay;

import dev.fidelio.capture.Recorder;
import dev.fidelio.storage.RecordingReader;
import dev.fidelio.view.ViewFrames;

import java.io.IOException;
import java.nio.file.Path;

/** Moves forward through a recording, handing out everything up to a capture time. */
final class ReplayCursor implements AutoCloseable {
    interface Target {
        void packet(byte[] packet) throws Exception;
        void position(byte[] data);
        default void view(int type, byte[] data) {}
    }

    private final RecordingReader reader;
    private final PacketDecompressor decompressor = new PacketDecompressor();
    private RecordingReader.Frame next;
    private int last = -1;
    private ReplayIndex skipping;
    private int handed;

    ReplayCursor(Path file) throws IOException {
        reader = new RecordingReader(file);
        next = reader.next();
    }

    /** Capture time of the newest frame handed out. */
    int lastTime() {
        return last;
    }

    /** While seeking: leave out what will be gone again before the seek ends. */
    void skip(ReplayIndex index) {
        skipping = index;
    }

    int framesRead() {
        return handed;
    }

    /** Returns false if the time budget ran out first; call again to continue. */
    boolean advance(int time, long deadlineNanos, Target target) throws Exception {
        int count = 0;
        while (next != null && next.timeMs() <= time) {
            RecordingReader.Frame frame = next;
            next = reader.next();
            last = frame.timeMs();
            handed++;
            if (skipping != null && skipping.obsolete(handed - 1, time)) {
                // not needed
            } else if (frame.type() == Recorder.PACKET) {
                byte[] packet = decompressor.decode(frame.payload());
                if (packet != null) target.packet(packet);
            } else if (frame.type() == Recorder.SELF_POSITION && frame.payload().length == 32) {
                target.position(frame.payload());
            } else if (ViewFrames.is(frame.type()) && frame.payload().length > 0) {
                target.view(frame.type(), frame.payload());
            }
            if ((++count & 15) == 0 && System.nanoTime() > deadlineNanos) return false;
        }
        return true;
    }

    @Override
    public void close() throws IOException {
        decompressor.close();
        reader.close();
    }
}
