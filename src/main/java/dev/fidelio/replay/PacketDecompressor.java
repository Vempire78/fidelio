package dev.fidelio.replay;

import java.io.IOException;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Recorded packets keep the server's compression. Frames before the "set compression"
 * login packet are plain; every later frame is: uncompressed size (0 = plain), data.
 */
public final class PacketDecompressor implements AutoCloseable {
    private static final int MAX = 16 * 1024 * 1024;
    private static final int LOGIN_SUCCESS = 2;
    private static final int LOGIN_COMPRESSION = 3;

    private final Inflater inflater = new Inflater();
    private boolean compressed;
    private boolean loggedIn;

    /** Returns the packet, or null for the compression packet itself (playback must skip it). */
    public byte[] decode(byte[] frame) throws IOException {
        if (frame.length == 0) throw new IOException("Empty packet");
        if (!compressed) {
            if (!loggedIn) {
                if (frame[0] == LOGIN_COMPRESSION) {
                    compressed = true;
                    return null;
                }
                if (frame[0] == LOGIN_SUCCESS) loggedIn = true;
            }
            return frame;
        }
        int size = 0;
        int index = 0;
        int next;
        do {
            if (index >= frame.length || index >= 5) throw new IOException("Damaged packet size");
            next = frame[index];
            size |= (next & 127) << (7 * index++);
        } while ((next & 128) != 0);
        if (size == 0) return Arrays.copyOfRange(frame, index, frame.length);
        if (size < 0 || size > MAX) throw new IOException("Packet too large");
        byte[] result = new byte[size];
        inflater.reset();
        inflater.setInput(frame, index, frame.length - index);
        try {
            int done = 0;
            while (done < size) {
                int count = inflater.inflate(result, done, size - done);
                if (count == 0) throw new IOException("Damaged compressed packet");
                done += count;
            }
        } catch (DataFormatException e) {
            throw new IOException("Damaged compressed packet", e);
        }
        return result;
    }

    @Override
    public void close() {
        inflater.end();
    }
}
