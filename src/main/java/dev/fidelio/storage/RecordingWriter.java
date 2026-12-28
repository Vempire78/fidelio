package dev.fidelio.storage;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.zip.CRC32;

/** Streams frames to a .part file and renames it only after a successful finish. */
public final class RecordingWriter implements Closeable {
    private final Path partial;
    private final Path target;
    private final DataOutputStream out;
    private final CRC32 crc = new CRC32();
    private long frames;
    private int lastTime;
    private boolean closed;
    private boolean failed;

    RecordingWriter(Path partial, Path target, String minecraftVersion, int protocol) throws IOException {
        this.partial = partial;
        this.target = target;
        this.out = new DataOutputStream(new BufferedOutputStream(
                Files.newOutputStream(partial, StandardOpenOption.CREATE_NEW), 64 * 1024));
        out.writeInt(RecordingFormat.MAGIC);
        out.writeInt(RecordingFormat.VERSION);
        out.writeLong(System.currentTimeMillis());
        out.writeUTF(minecraftVersion);
        out.writeInt(protocol);
    }

    public synchronized void write(int timeMs, int type, byte[] payload) throws IOException {
        if (closed || failed) throw new IOException("Recording is no longer writable");
        if (timeMs < lastTime) timeMs = lastTime;
        if (payload.length > RecordingFormat.MAX_PAYLOAD) throw new IOException("Frame too large");
        crc.reset();
        crc.update(payload);
        try {
            out.writeInt(payload.length);
            out.writeInt(timeMs);
            out.writeByte(type);
            out.write(payload);
            out.writeInt((int) crc.getValue());
        } catch (IOException e) {
            failed = true; // for example, storage is full
            throw e;
        }
        lastTime = timeMs;
        frames++;
    }

    public synchronized Path finish(int durationMs) throws IOException {
        if (closed || failed) throw new IOException("Recording cannot be finished");
        try {
            out.writeInt(RecordingFormat.END);
            out.writeInt(Math.max(durationMs, lastTime));
            out.writeLong(frames);
            out.writeInt(RecordingFormat.DONE);
        } catch (IOException e) {
            failed = true;
            throw e;
        }
        close();
        try {
            Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(partial, target);
        }
        return target;
    }

    public synchronized void flush() throws IOException {
        if (!closed) out.flush();
    }

    /** A readable copy point: everything written so far. */
    public record Snapshot(java.io.InputStream data, long length, long frames) {}

    /** Opened now, so it stays readable even if the file is renamed or deleted afterwards. */
    public synchronized Snapshot snapshot() throws IOException {
        if (closed || failed) throw new IOException("Recording cannot be saved");
        try {
            out.flush();
        } catch (IOException e) {
            failed = true;
            throw e;
        }
        return new Snapshot(Files.newInputStream(partial), Files.size(partial), frames);
    }

    /** Finishes into the given file and sets the shown duration and start date. */
    public synchronized Path finishAs(Path destination, int durationMs, long startedAt) throws IOException {
        if (closed || failed) throw new IOException("Recording cannot be finished");
        close();
        RecordingFiles.complete(partial, destination, durationMs, frames, startedAt);
        return destination;
    }

    /** Stops and removes the unfinished file. */
    public synchronized void delete() throws IOException {
        close();
        Files.deleteIfExists(partial);
    }

    /** Closing without finish leaves the .part file, which is never listed as complete. */
    @Override
    public synchronized void close() throws IOException {
        if (!closed) {
            closed = true;
            out.close();
        }
    }
}
