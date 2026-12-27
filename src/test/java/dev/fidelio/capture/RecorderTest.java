package dev.fidelio.capture;

import dev.fidelio.storage.RecordingLibrary;
import dev.fidelio.storage.RecordingReader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class RecorderTest {
    public static void main(String[] args) throws IOException {
        Recorder recorder = new Recorder(new RecordingLibrary(Files.createTempDirectory("fidelio")));
        Object first = new Object();
        recorder.start(first, "1.21.5", 770);
        recorder.write(first, Recorder.PACKET, new byte[]{1});
        recorder.write(new Object(), Recorder.PACKET, new byte[]{2});
        recorder.stop(new Object());
        check(recorder.owner() == first, "other sources are ignored");
        Path saved = recorder.stop();
        try (RecordingReader reader = new RecordingReader(saved)) {
            check(reader.next().payload()[0] == 1 && reader.next() == null, "only own frames saved");
        }
        check(recorder.stop() == null && recorder.owner() == null, "second stop is harmless");
    }

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
