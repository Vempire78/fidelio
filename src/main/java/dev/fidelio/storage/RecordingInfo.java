package dev.fidelio.storage;

import java.nio.file.Path;

public record RecordingInfo(Path file, Status status, long startedAt, int durationMs,
                            long sizeBytes, String minecraftVersion) {
    public enum Status { COMPLETE, INCOMPLETE, CORRUPTED, UNSUPPORTED }
}
