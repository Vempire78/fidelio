package dev.fidelio.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Turns captured data into a finished recording file. */
public final class RecordingFiles {
    private static final int STARTED_AT_OFFSET = 8;

    /** Copies a snapshot into a new finished file; the capture itself is left alone. */
    public static void save(RecordingWriter.Snapshot snapshot, Path target, int durationMs, long startedAt)
            throws IOException {
        Path temporary = target.resolveSibling(target.getFileName() + ".saving");
        try {
            try (InputStream in = snapshot.data(); OutputStream out = Files.newOutputStream(temporary)) {
                byte[] buffer = new byte[64 * 1024];
                long left = snapshot.length();
                while (left > 0) {
                    int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                    if (read < 0) throw new IOException("Capture ended early");
                    out.write(buffer, 0, read);
                    left -= read;
                }
            }
            complete(temporary, target, durationMs, snapshot.frames(), startedAt);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Writes the footer and only then gives the file its finished name. */
    static void complete(Path file, Path target, int durationMs, long frames, long startedAt) throws IOException {
        try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
            raw.seek(STARTED_AT_OFFSET);
            raw.writeLong(startedAt);
            raw.seek(raw.length());
            raw.writeInt(RecordingFormat.END);
            raw.writeInt(durationMs);
            raw.writeLong(frames);
            raw.writeInt(RecordingFormat.DONE);
        }
        try {
            Files.move(file, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(file, target);
        }
    }

    private RecordingFiles() {}
}
