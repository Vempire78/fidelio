package dev.fidelio.export;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ExportProbeTest {
    public static void main(String[] args) throws IOException {
        Path target = args.length > 0 ? Path.of(args[0])
                : Files.createTempDirectory("fidelio").resolve("test.mp4");
        int[] last = {0};
        ExportProbe.Result result = ExportProbe.run(target, frame -> last[0] = frame);
        if (last[0] != ExportProbe.FRAMES || result.bytes() < 1000) throw new AssertionError("no video");
        System.out.println("PASS encoded " + result.bytes() + " bytes in " + result.millis() + " ms");
    }
}
