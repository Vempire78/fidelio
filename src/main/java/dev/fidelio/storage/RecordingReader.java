package dev.fidelio.storage;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;

/** Reads one frame at a time, so large recordings are never fully in memory. */
public final class RecordingReader implements Closeable {
    public record Frame(int timeMs, int type, byte[] payload) {}

    /*
     * Marker frame types, all with empty payloads. Data before the last START is only
     * world setup. After it, data between PAUSE and RESUME is applied but not shown.
     */
    public static final int START = 2;
    public static final int PAUSE = 3;
    public static final int RESUME = 4;
    public static final int STOP = 5;

    public final long startedAt;
    public final String minecraftVersion;
    public final int protocol;
    private final DataInputStream in;
    private final CRC32 crc = new CRC32();
    private boolean ended;

    public RecordingReader(Path file) throws IOException {
        in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 64 * 1024));
        try {
            if (in.readInt() != RecordingFormat.MAGIC) throw new IOException("Not a Fidelio recording");
            int version = in.readInt();
            if (version != RecordingFormat.VERSION) throw new UnsupportedVersionException(version);
            startedAt = in.readLong();
            minecraftVersion = in.readUTF();
            protocol = in.readInt();
        } catch (IOException e) {
            in.close();
            throw e;
        }
    }

    /** Returns null at the end of a finished recording; throws if damaged or cut off. */
    public Frame next() throws IOException {
        if (ended) return null;
        int length = in.readInt();
        if (length == RecordingFormat.END) {
            ended = true;
            return null;
        }
        if (length < 0 || length > RecordingFormat.MAX_PAYLOAD) throw new IOException("Damaged frame");
        int time = in.readInt();
        int type = in.readUnsignedByte();
        byte[] payload = new byte[length];
        in.readFully(payload);
        crc.reset();
        crc.update(payload);
        if (in.readInt() != (int) crc.getValue()) throw new IOException("Checksum mismatch");
        return new Frame(time, type, payload);
    }

    @Override
    public void close() throws IOException {
        in.close();
    }

    static final class UnsupportedVersionException extends IOException {
        UnsupportedVersionException(int version) {
            super("Unsupported recording version " + version);
        }
    }
}
