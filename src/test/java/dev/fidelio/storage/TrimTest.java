package dev.fidelio.storage;

import dev.fidelio.capture.Recorder;
import dev.fidelio.replay.ReplayIndex;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Run with recording paths to also trim copies of real files. */
public final class TrimTest {
    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("fidelio");
        RecordingLibrary library = new RecordingLibrary(dir);
        Path file;
        try (RecordingWriter writer = library.create("1.21.5", 770)) {
            int t = 0;
            for (byte[] p : new byte[][]{{2}, {3},          // login success, finish configuration
                    {43},                                   // join
                    {110},                                  // old sound
                    chunk(1), chunk(1), chunk(2), unload(2),
                    {1, 7}, {70, 1, 7}, {1, 7},             // spawn, remove, spawn again
                    {58}}) {                                // player chat
                writer.write(t += 100, Recorder.PACKET, p);
            }
            writer.write(5_000, RecordingReader.START, new byte[0]);
            writer.write(5_200, Recorder.PACKET, new byte[]{110});
            file = writer.finish(200);
        }
        check(SetupTrimmer.trim(file), "trimmed");
        List<Integer> ids = new ArrayList<>();
        int last = 0;
        try (RecordingReader reader = new RecordingReader(file)) {
            for (var f = reader.next(); f != null; f = reader.next()) {
                if (f.type() == Recorder.PACKET) ids.add((int) f.payload()[0]);
                last = f.timeMs();
            }
        }
        check(ids.equals(List.of(2, 3, 43, 39, 33, 70, 1, 58, 110)), "only needed setup kept " + ids);
        check(last == 200, "timeline starts at Record");
        check(ReplayIndex.scan(file).duration() == 200, "playable length");

        for (String path : args) {
            Path copy = Files.copy(Path.of(path), dir.resolve("real.fdl"), StandardCopyOption.REPLACE_EXISTING);
            long before = Files.size(copy);
            int length = ReplayIndex.scan(copy).duration();
            boolean done = SetupTrimmer.trim(copy);
            System.out.println("real: trimmed=" + done + " " + before + " -> " + Files.size(copy)
                    + " bytes, length " + length + " -> " + ReplayIndex.scan(copy).duration());
        }
    }

    private static byte[] chunk(int x) {
        return ByteBuffer.allocate(9).put((byte) 39).putInt(x).putInt(0).array();
    }

    private static byte[] unload(int x) {
        return ByteBuffer.allocate(9).put((byte) 33).putInt(0).putInt(x).array();
    }

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
