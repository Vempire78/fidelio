package dev.fidelio.export;

import org.jcodec.api.SequenceEncoder;
import org.jcodec.common.model.ColorSpace;
import org.jcodec.common.model.Picture;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.IntConsumer;

/**
 * Encodes a one second 480p, 50 FPS H.264 test clip with a pure Java encoder, to find out
 * whether video export can run on this device and how fast. It does not show gameplay.
 */
public final class ExportProbe {
    public static final int WIDTH = 854;
    public static final int HEIGHT = 480;
    public static final int FPS = 50;
    public static final int FRAMES = 50;

    public record Result(long millis, long bytes) {
        public double framesPerSecond() {
            return FRAMES * 1000.0 / Math.max(1, millis);
        }
    }

    public static Result run(Path target, IntConsumer progress) throws IOException {
        Files.createDirectories(target.toAbsolutePath().getParent());
        Path temporary = target.resolveSibling(target.getFileName() + ".part");
        long started = System.nanoTime();
        try {
            SequenceEncoder encoder = SequenceEncoder.createSequenceEncoder(temporary.toFile(), FPS);
            Picture picture = Picture.create(WIDTH, HEIGHT, ColorSpace.RGB);
            for (int frame = 0; frame < FRAMES; frame++) {
                draw(picture.getPlaneData(0), frame);
                encoder.encodeNativeFrame(picture);
                progress.accept(frame + 1);
            }
            encoder.finish();
            long millis = (System.nanoTime() - started) / 1_000_000;
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            return new Result(millis, Files.size(target));
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** A scrolling checker floor and a moving block, so that every frame differs. */
    private static void draw(byte[] pixels, int frame) {
        int at = 0;
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int r = 120, g = 170, b = 240; // sky
                if (y > HEIGHT / 2) {
                    boolean dark = (((x + frame * 4) / 32 + y / 32) & 1) == 0;
                    r = dark ? 70 : 110;
                    g = dark ? 130 : 170;
                    b = 60;
                }
                int left = 40 + frame * 12;
                if (x >= left && x < left + 96 && y >= 150 && y < 246) {
                    r = 139;
                    g = 92;
                    b = 246;
                }
                // The encoder expects samples shifted to the signed range.
                pixels[at++] = (byte) (r - 128);
                pixels[at++] = (byte) (g - 128);
                pixels[at++] = (byte) (b - 128);
            }
        }
    }

    private ExportProbe() {}
}
