package dev.fidelio.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

public final class StorageTest {
    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("fidelio");
        RecordingLibrary library = new RecordingLibrary(dir);

        Path saved;
        try (RecordingWriter writer = library.create("1.21.5", 770)) {
            writer.write(0, 1, new byte[]{1, 2, 3});
            writer.write(50, 1, new byte[]{4});
            saved = writer.finish(100);
        }
        RecordingInfo info = new RecordingLibrary(dir).list().get(0);
        check(info.status() == RecordingInfo.Status.COMPLETE && info.durationMs() == 100, "saved and reopened");

        try (RecordingReader reader = new RecordingReader(saved)) {
            check(Arrays.equals(reader.next().payload(), new byte[]{1, 2, 3}), "first frame");
            check(reader.next().timeMs() == 50, "second frame");
            check(reader.next() == null, "end");
        }

        try (RecordingWriter writer = library.create("1.21.5", 770)) {
            writer.write(0, 1, new byte[]{9});
        }
        check(count(library, RecordingInfo.Status.INCOMPLETE) == 1, "interrupted is incomplete");

        byte[] bytes = Files.readAllBytes(saved);
        Files.write(dir.resolve("cut.fdl"), Arrays.copyOf(bytes, bytes.length - 5));
        Files.write(dir.resolve("junk.fdl"), new byte[]{0, 1});
        check(count(library, RecordingInfo.Status.CORRUPTED) == 2, "cut and junk are corrupted");

        byte[] newer = bytes.clone();
        newer[7] = 99;
        Files.write(dir.resolve("newer.fdl"), newer);
        check(count(library, RecordingInfo.Status.UNSUPPORTED) == 1, "newer version");

        byte[] flipped = bytes.clone();
        flipped[flipped.length - RecordingFormat.FOOTER_BYTES - 5] ^= 1;
        Path bad = Files.write(dir.resolve("flipped.fdl"), flipped);
        try (RecordingReader reader = new RecordingReader(bad)) {
            reader.next();
            reader.next();
            throw new AssertionError("checksum not detected");
        } catch (IOException expected) {
            System.out.println("PASS checksum");
        }

        AtomicLong now = new AtomicLong();
        RecordingClock clock = new RecordingClock(now::get);
        now.set(1_000_000_000L);
        clock.pause();
        now.set(5_000_000_000L);
        clock.resume();
        now.set(6_000_000_000L);
        check(clock.elapsedMillis() == 2000, "pause excluded");

        RecordingInfo good = library.list().stream()
                .filter(r -> r.file().equals(saved.toAbsolutePath())).findFirst().orElseThrow();
        Path copy = library.export(good, dir.resolve("exports"));
        Path second = library.export(good, dir.resolve("exports"));
        check(!copy.equals(second) && Files.size(copy) == Files.size(saved), "export never overwrites");
        for (String badName : new String[]{"../x", ".hidden", "", "cut"}) {
            try {
                library.rename(good, badName);
                throw new AssertionError("accepted " + badName);
            } catch (IOException expected) {
                System.out.println("PASS rejected name");
            }
        }
        Path renamed = library.rename(good, "My fight 1");
        check(Files.exists(renamed) && !Files.exists(saved), "rename");

        int before = library.list().size();
        library.delete(library.list().get(0));
        check(library.list().size() == before - 1, "delete");
    }

    private static long count(RecordingLibrary library, RecordingInfo.Status status) throws IOException {
        return library.list().stream().filter(r -> r.status() == status).count();
    }

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
