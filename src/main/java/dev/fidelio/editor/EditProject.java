package dev.fidelio.editor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

/**
 * Non-destructive edits of one recording. Clips follow each other without gaps.
 * Keyframes are placed in timeline time and do not move when clips are edited.
 */
public final class EditProject {
    public enum Camera { FIRST_PERSON, SECOND_PERSON, THIRD_PERSON, FREE }

    /** Percentages where 100 is unchanged; brilliance is 0 (off) to 100. */
    public record Look(int brightness, int contrast, int saturation, int brilliance) {
        public static final Look DEFAULT = new Look(100, 100, 100, 0);

        public Look {
            brightness = limit(brightness, 0, 200);
            contrast = limit(contrast, 0, 200);
            saturation = limit(saturation, 0, 200);
            brilliance = limit(brilliance, 0, 100);
        }
    }

    public record State(List<Clip> clips, List<Keyframe> keyframes, Look look,
                        Camera camera, int volume, boolean muted) {
        public State {
            if (clips.isEmpty()) throw new IllegalArgumentException("A project needs at least one clip");
            clips = List.copyOf(clips);
            keyframes = List.copyOf(keyframes);
            volume = limit(volume, 0, 100);
        }
    }

    private static final int HISTORY = 100;

    private final int sourceDuration;
    private final Deque<State> undo = new ArrayDeque<>();
    private final Deque<State> redo = new ArrayDeque<>();
    private State state;

    public EditProject(int sourceDuration) {
        this(sourceDuration, new State(List.of(new Clip(0, sourceDuration, 1)), List.of(),
                Look.DEFAULT, Camera.FIRST_PERSON, 100, false));
    }

    EditProject(int sourceDuration, State state) {
        for (Clip clip : state.clips()) {
            if (clip.end() > sourceDuration) throw new IllegalArgumentException("Clip is past the recording");
        }
        this.sourceDuration = sourceDuration;
        this.state = state;
    }

    public State state() {
        return state;
    }

    public int sourceDuration() {
        return sourceDuration;
    }

    public int duration() {
        int total = 0;
        for (Clip clip : state.clips()) total += clip.duration();
        return total;
    }

    /** Index of the clip under a timeline time. */
    public int clipAt(int time) {
        int start = 0;
        List<Clip> clips = state.clips();
        for (int i = 0; i < clips.size() - 1; i++) {
            start += clips.get(i).duration();
            if (time < start) return i;
        }
        return clips.size() - 1;
    }

    public int clipStart(int index) {
        int start = 0;
        for (int i = 0; i < index; i++) start += state.clips().get(i).duration();
        return start;
    }

    /** Which moment of the recording is shown at a timeline time. */
    public int sourceTime(int time) {
        int index = clipAt(time);
        Clip clip = state.clips().get(index);
        int offset = Math.round(Math.max(0, time - clipStart(index)) * clip.speed());
        return Math.min(clip.end(), clip.start() + offset);
    }

    public boolean split(int time) {
        int index = clipAt(time);
        Clip clip = state.clips().get(index);
        int cut = sourceTime(time);
        if (cut - clip.start() < Clip.MIN_MILLIS || clip.end() - cut < Clip.MIN_MILLIS) return false;
        List<Clip> clips = clips();
        clips.set(index, new Clip(clip.start(), cut, clip.speed()));
        clips.add(index + 1, new Clip(cut, clip.end(), clip.speed()));
        return applyClips(clips);
    }

    /** New start and end in recording time, limited to the recording. */
    public boolean trim(int index, int start, int end) {
        start = limit(start, 0, sourceDuration - Clip.MIN_MILLIS);
        end = limit(end, start + Clip.MIN_MILLIS, sourceDuration);
        List<Clip> clips = clips();
        clips.set(index, new Clip(start, end, clips.get(index).speed()));
        return applyClips(clips);
    }

    public boolean delete(int index) {
        if (state.clips().size() == 1) return false;
        List<Clip> clips = clips();
        clips.remove(index);
        return applyClips(clips);
    }

    public boolean move(int from, int to) {
        List<Clip> clips = clips();
        clips.add(to, clips.remove(from));
        return applyClips(clips);
    }

    public boolean setSpeed(int index, float speed) {
        Clip clip = state.clips().get(index);
        List<Clip> clips = clips();
        clips.set(index, new Clip(clip.start(), clip.end(), speed));
        return applyClips(clips);
    }

    /** Adds a keyframe, replacing any at the same time. */
    public boolean putKeyframe(Keyframe key) {
        List<Keyframe> keys = new ArrayList<>(state.keyframes());
        keys.removeIf(k -> k.time() == key.time());
        keys.add(key);
        keys.sort(Comparator.comparingInt(Keyframe::time));
        return apply(new State(state.clips(), keys, state.look(), state.camera(), state.volume(), state.muted()));
    }

    public boolean removeKeyframe(int time) {
        List<Keyframe> keys = new ArrayList<>(state.keyframes());
        if (!keys.removeIf(k -> k.time() == time)) return false;
        return apply(new State(state.clips(), keys, state.look(), state.camera(), state.volume(), state.muted()));
    }

    /** Refuses to drop one keyframe onto another. */
    public boolean moveKeyframe(int from, int to) {
        List<Keyframe> keys = new ArrayList<>(state.keyframes());
        if (keys.stream().anyMatch(k -> k.time() == to)) return false;
        for (int i = 0; i < keys.size(); i++) {
            if (keys.get(i).time() != from) continue;
            keys.set(i, keys.get(i).at(to));
            keys.sort(Comparator.comparingInt(Keyframe::time));
            return apply(new State(state.clips(), keys, state.look(), state.camera(),
                    state.volume(), state.muted()));
        }
        return false;
    }

    public boolean setLook(Look look) {
        return apply(new State(state.clips(), state.keyframes(), look, state.camera(),
                state.volume(), state.muted()));
    }

    public boolean setCamera(Camera camera) {
        return apply(new State(state.clips(), state.keyframes(), state.look(), camera,
                state.volume(), state.muted()));
    }

    public boolean setAudio(int volume, boolean muted) {
        return apply(new State(state.clips(), state.keyframes(), state.look(), state.camera(), volume, muted));
    }

    public boolean undo() {
        if (undo.isEmpty()) return false;
        redo.push(state);
        state = undo.pop();
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) return false;
        undo.push(state);
        state = redo.pop();
        return true;
    }

    private List<Clip> clips() {
        return new ArrayList<>(state.clips());
    }

    private boolean applyClips(List<Clip> clips) {
        return apply(new State(clips, state.keyframes(), state.look(), state.camera(),
                state.volume(), state.muted()));
    }

    private boolean apply(State next) {
        if (next.equals(state)) return false;
        undo.push(state);
        if (undo.size() > HISTORY) undo.removeLast();
        redo.clear();
        state = next;
        return true;
    }

    private static int limit(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
