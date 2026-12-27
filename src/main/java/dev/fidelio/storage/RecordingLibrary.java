package dev.fidelio.storage;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class RecordingLibrary {
    private final Path directory;

    public RecordingLibrary(Path directory) throws IOException {
        this.directory = Files.createDirectories(directory).toAbsolutePath().normalize();
    }

    public synchronized RecordingWriter create(String minecraftVersion, int protocol) throws IOException {
        String base = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
        String name = base;
        for (int i = 2; exists(name); i++) name = base + "_" + i;
        return new RecordingWriter(directory.resolve(name + RecordingFormat.PARTIAL),
                directory.resolve(name + RecordingFormat.EXTENSION), minecraftVersion, protocol);
    }

    private boolean exists(String name) {
        return Files.exists(directory.resolve(name + RecordingFormat.EXTENSION))
                || Files.exists(directory.resolve(name + RecordingFormat.PARTIAL));
    }

    /** Newest first. Checks header and footer only; frame checksums are checked on playback. */
    public List<RecordingInfo> list() throws IOException {
        List<RecordingInfo> result = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.{fdl,part}")) {
            for (Path file : files) result.add(inspect(file));
        }
        result.sort(Comparator.comparing((RecordingInfo r) -> r.file().getFileName().toString()).reversed());
        return result;
    }

    private RecordingInfo inspect(Path file) throws IOException {
        long size = Files.size(file);
        boolean partial = file.toString().endsWith(RecordingFormat.PARTIAL);
        try (RecordingReader reader = new RecordingReader(file)) {
            int duration = 0;
            RecordingInfo.Status status = RecordingInfo.Status.INCOMPLETE;
            if (!partial) {
                status = RecordingInfo.Status.CORRUPTED;
                try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "r")) {
                    if (size >= RecordingFormat.FOOTER_BYTES) {
                        raw.seek(size - RecordingFormat.FOOTER_BYTES);
                        int end = raw.readInt();
                        int millis = raw.readInt();
                        raw.readLong();
                        if (end == RecordingFormat.END && raw.readInt() == RecordingFormat.DONE) {
                            status = RecordingInfo.Status.COMPLETE;
                            duration = millis;
                        }
                    }
                }
            }
            return new RecordingInfo(file, status, reader.startedAt, duration, size, reader.minecraftVersion);
        } catch (RecordingReader.UnsupportedVersionException e) {
            return new RecordingInfo(file, RecordingInfo.Status.UNSUPPORTED, 0, 0, size, "");
        } catch (IOException e) {
            return new RecordingInfo(file, RecordingInfo.Status.CORRUPTED, 0, 0, size, "");
        }
    }

    /** The UI must ask for confirmation before calling this. */
    public void delete(RecordingInfo info) throws IOException {
        Path file = info.file().toAbsolutePath().normalize();
        if (!directory.equals(file.getParent())) throw new IOException("Not inside the recordings folder");
        Files.delete(file);
    }
}
