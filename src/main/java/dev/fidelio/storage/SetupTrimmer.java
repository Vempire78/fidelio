package dev.fidelio.storage;

import dev.fidelio.capture.Recorder;
import dev.fidelio.replay.PacketDecompressor;
import dev.fidelio.view.ViewFrames;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Rewrites a saved recording so that it starts where Record was pressed. From the time
 * before, only what is needed to rebuild the world is kept, all at time zero: old effects,
 * titles and messages go, as do chunks and entities that were already gone.
 * Packet numbers are those of Minecraft 1.21.5; other versions are left untouched.
 */
public final class SetupTrimmer {
    private static final int PROTOCOL = 770;

    // Effects and messages that mean nothing afterwards. Player chat is kept: it is numbered.
    public static final Set<Integer> PAST = Set.of(2, 5, 7, 14, 25, 32, 36, 40, 41, 80,
            105, 107, 109, 110, 112, 114, 117);
    // Belong to one world, so a later join makes them useless.
    public static final Set<Integer> WORLD = Set.of(1, 2, 6, 8, 13, 31, 39, 42, 46, 47, 48, 49,
            71, 76, 77, 92, 93, 94, 95, 100, 118, 124, 125);
    // Start with the number of one entity.
    public static final Set<Integer> ENTITY = Set.of(1, 2, 31, 46, 47, 48, 49, 71, 76, 92, 94,
            95, 118, 124, 125);

    public static final int BLOCK = 8, UNLOAD = 33, CHUNK = 39, LIGHT = 42, JOIN = 43,
            REMOVE = 70, SECTION = 77, RECONFIGURE = 111;

    /** What was learned about the time before Record. */
    private static final class Plan {
        int start = -1;      // index of the last START marker
        int startTime;
        int join = -1;
        final Map<Long, Integer> chunkReplaced = new HashMap<>();
        final Map<Integer, Integer> entityRemoved = new HashMap<>();
        final Map<Integer, Integer> lastView = new HashMap<>();
        final BitSet play = new BitSet();
    }

    /** Returns false if there was nothing to trim. The file is only replaced on success. */
    public static boolean trim(Path file) throws IOException {
        Plan plan = read(file);
        if (plan == null) return false;
        Path temporary = file.resolveSibling(file.getFileName() + ".trim");
        Path result = file.resolveSibling(file.getFileName() + ".trimmed");
        Files.deleteIfExists(temporary);
        try {
            write(file, plan, temporary, result);
            Files.move(result, file, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } finally {
            Files.deleteIfExists(temporary);
            Files.deleteIfExists(result);
        }
    }

    private static Plan read(Path file) throws IOException {
        Plan plan = new Plan();
        try (RecordingReader reader = new RecordingReader(file)) {
            if (reader.protocol != PROTOCOL) return null;
            int index = 0;
            for (RecordingReader.Frame f = reader.next(); f != null; f = reader.next(), index++) {
                if (f.type() == RecordingReader.START) {
                    plan.start = index;
                    plan.startTime = f.timeMs();
                }
            }
        }
        if (plan.start < 0) return null; // recorded from the moment of joining
        try (RecordingReader reader = new RecordingReader(file);
             PacketDecompressor decompressor = new PacketDecompressor()) {
            int state = 0; // 0 login, 1 configuration, 2 play
            int index = 0;
            for (RecordingReader.Frame f = reader.next(); f != null && index < plan.start;
                 f = reader.next(), index++) {
                if (f.type() != Recorder.PACKET) {
                    plan.lastView.put(f.type(), index);
                    continue;
                }
                byte[] packet = decompressor.decode(f.payload());
                if (packet == null) continue;
                ByteBuffer in = ByteBuffer.wrap(packet);
                int id = number(in);
                if (state == 0) {
                    if (id == 2) state = 1;
                } else if (state == 1) {
                    if (id == 3) state = 2;
                } else {
                    plan.play.set(index);
                    if (id == RECONFIGURE) state = 1;
                    else if (id == JOIN) plan.join = index;
                    else if (id == CHUNK || id == UNLOAD) {
                        long chunk = id == CHUNK ? chunk(in.getInt(), in.getInt()) : unloaded(in);
                        plan.chunkReplaced.put(chunk, index);
                    } else if (id == REMOVE) {
                        for (int count = number(in); count > 0; count--) {
                            plan.entityRemoved.put(number(in), index);
                        }
                    }
                }
            }
        }
        return plan.join < 0 ? null : plan;
    }

    private static void write(Path file, Plan plan, Path temporary, Path result) throws IOException {
        try (RecordingReader reader = new RecordingReader(file);
             PacketDecompressor decompressor = new PacketDecompressor();
             RecordingWriter writer = new RecordingWriter(temporary, result,
                     reader.minecraftVersion, reader.protocol)) {
            int index = 0;
            int duration = footerDuration(file);
            for (RecordingReader.Frame f = reader.next(); f != null; f = reader.next(), index++) {
                // Decoded in order, even when unused, to follow the compression state.
                byte[] packet = f.type() == Recorder.PACKET && index < plan.start
                        ? decompressor.decode(f.payload()) : null;
                if (index > plan.start) {
                    writer.write(f.timeMs() - plan.startTime, f.type(), f.payload());
                } else if (index == plan.start) {
                    writer.write(0, RecordingReader.START, f.payload());
                } else if (keep(plan, index, f.type(), packet)) {
                    writer.write(0, f.type(), f.payload());
                }
            }
            writer.finishAs(result, duration, reader.startedAt);
        }
    }

    private static boolean keep(Plan plan, int index, int type, byte[] packet) {
        if (type != Recorder.PACKET) {
            if (type == ViewFrames.ITEMS) return true; // each holds only the changed slots
            boolean view = type == Recorder.SELF_POSITION
                    || type == ViewFrames.STATE || type == ViewFrames.ANIM
                    || type == ViewFrames.GUI || type == ViewFrames.CURSOR;
            return view && plan.lastView.get(type) == index;
        }
        if (!plan.play.get(index)) return true; // login and configuration
        ByteBuffer in = ByteBuffer.wrap(packet);
        int id = number(in);
        if (PAST.contains(id)) return false;
        if (index < plan.join && WORLD.contains(id)) return false;
        if (ENTITY.contains(id)) {
            return index >= plan.entityRemoved.getOrDefault(number(in), -1);
        }
        Long chunk = chunkOf(id, in);
        return chunk == null || index >= plan.chunkReplaced.getOrDefault(chunk, -1);
    }

    /** Which chunk a chunk, light or block packet belongs to, or null for other packets. */
    public static Long chunkOf(int id, ByteBuffer in) {
        Long chunk = null;
        if (id == CHUNK) chunk = chunk(in.getInt(), in.getInt());
        else if (id == LIGHT) chunk = chunk(number(in), number(in));
        else if (id == BLOCK) {
            long at = in.getLong();
            chunk = chunk((int) (at >> 38) >> 4, (int) (at << 26 >> 38) >> 4);
        } else if (id == SECTION) {
            long at = in.getLong();
            chunk = chunk((int) (at >> 42), (int) (at << 22 >> 42));
        }
        return chunk;
    }

    private static int footerDuration(Path file) throws IOException {
        try (java.io.RandomAccessFile raw = new java.io.RandomAccessFile(file.toFile(), "r")) {
            raw.seek(raw.length() - RecordingFormat.FOOTER_BYTES + 4);
            return raw.readInt();
        }
    }

    public static long chunk(int x, int z) {
        return (long) x << 32 | z & 0xFFFFFFFFL;
    }

    public static long unloaded(ByteBuffer in) {
        int z = in.getInt();
        return chunk(in.getInt(), z);
    }

    public static int number(ByteBuffer in) {
        int result = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            byte next = in.get();
            result |= (next & 127) << shift;
            if (next >= 0) break;
        }
        return result;
    }

    private SetupTrimmer() {}
}
