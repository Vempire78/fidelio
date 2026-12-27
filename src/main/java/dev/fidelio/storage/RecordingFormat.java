package dev.fidelio.storage;

/**
 * Header: magic, format version, start time, Minecraft version, protocol.
 * Frame:  length, time (ms), type, payload, CRC32 of payload.
 * Footer: END, duration (ms), frame count, DONE. Only finished files have it.
 */
final class RecordingFormat {
    static final int MAGIC = 0x46444C4F;
    static final int DONE = 0x444F4E45;
    static final int VERSION = 1;
    static final int END = -1;
    static final int FOOTER_BYTES = 4 + 4 + 8 + 4;
    static final int MAX_PAYLOAD = 16 * 1024 * 1024;
    static final String EXTENSION = ".fdl";
    static final String PARTIAL = ".fdl.part";

    private RecordingFormat() {}
}
