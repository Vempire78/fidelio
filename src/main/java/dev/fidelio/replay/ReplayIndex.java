package dev.fidelio.replay;

import dev.fidelio.capture.Recorder;
import dev.fidelio.storage.RecordingReader;
import dev.fidelio.view.ViewFrames;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Maps the time the viewer sees to capture time, hiding setup data and pauses. */
public final class ReplayIndex {
    record Gap(int from, int to) {}

    public final int protocol;
    private static final int STEP = 64;
    private int[] stepTimes = new int[0]; // capture time of every 64th frame
    private int frames;
    private PacketSkips skips = new PacketSkips();
    /** False for recordings made before the player's view was captured. */
    public final boolean hasView;
    private final int start;
    private final List<Gap> gaps;
    private final int duration;

    private ReplayIndex(int protocol, boolean hasView, int start, int end, List<Gap> gaps) {
        this.hasView = hasView;
        this.protocol = protocol;
        this.start = start;
        this.gaps = gaps;
        this.duration = toVisible(end);
    }

    /** Reads the file once, one frame at a time, which also checks every checksum. */
    public static ReplayIndex scan(Path file) throws IOException {
        try (RecordingReader reader = new RecordingReader(file)) {
            List<Gap> gaps = new ArrayList<>();
            int marked = 0;
            int firstPosition = -1;
            int pausedAt = -1;
            int end = 0;
            boolean view = false;
            int[] times = new int[64];
            int frames = 0;
            PacketSkips skips = new PacketSkips();
            for (RecordingReader.Frame frame = reader.next(); frame != null; frame = reader.next()) {
                end = frame.timeMs();
                if (frame.type() == Recorder.PACKET && reader.protocol == PacketSkips.PROTOCOL) {
                    skips.look(frames, end, frame.payload()); // frames is this frame's index
                }
                if (++frames % STEP == 0) {
                    int slot = frames / STEP - 1;
                    if (slot == times.length) times = java.util.Arrays.copyOf(times, slot * 2);
                    times[slot] = end;
                }
                switch (frame.type()) {
                    case RecordingReader.START -> {
                        marked = end;
                        gaps.clear();
                        pausedAt = -1;
                    }
                    case RecordingReader.PAUSE -> {
                        if (pausedAt < 0) pausedAt = end;
                    }
                    case RecordingReader.RESUME -> {
                        if (pausedAt >= 0) gaps.add(new Gap(pausedAt, end));
                        pausedAt = -1;
                    }
                    case Recorder.SELF_POSITION -> {
                        if (firstPosition < 0) firstPosition = end;
                    }
                    case ViewFrames.STATE -> view = true;
                    default -> { }
                }
            }
            if (pausedAt >= 0) gaps.add(new Gap(pausedAt, end));
            // Nothing can be seen before the player first exists.
            ReplayIndex index = new ReplayIndex(reader.protocol, view, Math.max(marked, firstPosition), end, gaps);
            index.frames = frames;
            index.skips = skips;
            skips.close();
            index.stepTimes = java.util.Arrays.copyOf(times, frames / STEP);
            return index;
        }
    }

    /** Roughly how many frames lie up to a capture time; used for the progress bar. */
    public int framesUntil(int raw) {
        int count = 0;
        while (count < stepTimes.length && stepTimes[count] <= raw) count++;
        return Math.max(1, Math.min(frames, (count + 1) * STEP));
    }

    /** True if this frame no longer matters once playback has reached the goal. */
    boolean obsolete(int frame, int goal) {
        return skips.obsolete(frame, goal);
    }

    public int duration() {
        return duration;
    }

    public int toRaw(int visible) {
        int raw = start + Math.max(0, visible);
        for (Gap gap : gaps) {
            int from = Math.max(gap.from(), start);
            if (gap.to() > from && from <= raw) raw += gap.to() - from;
        }
        return raw;
    }

    public int toVisible(int raw) {
        int visible = Math.max(0, raw - start);
        for (Gap gap : gaps) {
            int from = Math.max(gap.from(), start);
            visible -= Math.max(0, Math.min(raw, gap.to()) - from);
        }
        return Math.max(0, visible);
    }
}
