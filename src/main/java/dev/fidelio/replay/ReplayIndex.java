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
            for (RecordingReader.Frame frame = reader.next(); frame != null; frame = reader.next()) {
                end = frame.timeMs();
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
            return new ReplayIndex(reader.protocol, view, Math.max(marked, firstPosition), end, gaps);
        }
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
