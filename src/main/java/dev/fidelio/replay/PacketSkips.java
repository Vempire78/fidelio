package dev.fidelio.replay;

import dev.fidelio.storage.SetupTrimmer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Notes, for each packet, the capture time from which it makes no difference any more:
 * a chunk that was replaced or unloaded, an entity that was removed, an old world, or a
 * sound long past. A seek past that time does not need to load the packet.
 */
final class PacketSkips implements AutoCloseable {
    static final int PROTOCOL = 770;
    private static final int EFFECT_MILLIS = 3_000;
    private static final int UNLOAD = 33, CHUNK = 39, JOIN = 43, REMOVE = 70;

    private final PacketDecompressor decompressor = new PacketDecompressor();
    private final Map<Long, List<Integer>> chunks = new HashMap<>();
    private final Map<Integer, List<Integer>> entities = new HashMap<>();
    private final List<Integer> world = new ArrayList<>();
    private int[] gone = new int[1024];
    private int state; // 0 login, 1 configuration, 2 play
    private boolean broken;

    PacketSkips() {
        Arrays.fill(gone, Integer.MAX_VALUE);
    }

    /** Call with every packet frame, in order. */
    void look(int frame, int time, byte[] payload) {
        if (broken) return;
        try {
            byte[] packet = decompressor.decode(payload);
            if (packet != null) note(frame, time, ByteBuffer.wrap(packet));
        } catch (IOException | RuntimeException e) {
            broken = true; // playback still works, it just loads everything
        }
    }

    private void note(int frame, int time, ByteBuffer in) {
        int id = SetupTrimmer.number(in);
        if (state == 0) {
            if (id == 2) state = 1;
        } else if (state == 1) {
            if (id == 3) state = 2;
        } else if (id == 111) { // back to configuration: a new world follows
            state = 1;
        } else if (id == JOIN) {
            end(world, time);
            chunks.clear();
            entities.clear();
        } else if (id == UNLOAD) {
            end(chunks.remove(SetupTrimmer.unloaded(in)), time);
        } else if (id == REMOVE) {
            for (int count = SetupTrimmer.number(in); count > 0; count--) {
                end(entities.remove(SetupTrimmer.number(in)), time);
            }
        } else if (SetupTrimmer.PAST.contains(id)) {
            set(frame, time + EFFECT_MILLIS);
        } else {
            if (SetupTrimmer.WORLD.contains(id)) world.add(frame);
            if (SetupTrimmer.ENTITY.contains(id)) {
                entities.computeIfAbsent(SetupTrimmer.number(in), k -> new ArrayList<>()).add(frame);
            } else {
                Long chunk = SetupTrimmer.chunkOf(id, in);
                if (chunk == null) return;
                if (id == CHUNK) end(chunks.remove(chunk), time); // new data replaces the old
                chunks.computeIfAbsent(chunk, k -> new ArrayList<>()).add(frame);
            }
        }
    }

    private void end(List<Integer> frames, int time) {
        if (frames == null) return;
        for (int frame : frames) set(frame, time);
        frames.clear();
    }

    private void set(int frame, int time) {
        if (frame >= gone.length) {
            int old = gone.length;
            gone = Arrays.copyOf(gone, Math.max(frame + 1, old * 2));
            Arrays.fill(gone, old, gone.length, Integer.MAX_VALUE);
        }
        gone[frame] = Math.min(gone[frame], time);
    }

    boolean obsolete(int frame, int goal) {
        return frame < gone.length && gone[frame] <= goal;
    }

    /** Frees the working data; the results stay. */
    @Override
    public void close() {
        decompressor.close();
        chunks.clear();
        entities.clear();
        world.clear();
    }
}
