package dev.fidelio.storage;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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

    /** Background capture of the current connection; kept outside the recordings list. */
    public synchronized RecordingWriter createSession(String minecraftVersion, int protocol) throws IOException {
        Path session = Files.createDirectories(directory.resolve(".session"));
        Path target = freeTarget();
        return new RecordingWriter(session.resolve(target.getFileName() + ".part"), target,
                minecraftVersion, protocol);
    }

    /** An unused file name for a finished recording. */
    public synchronized Path freeTarget() {
        String base = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
        String name = base;
        for (int i = 2; exists(name); i++) name = base + "_" + i;
        return directory.resolve(name + RecordingFormat.EXTENSION);
    }

    /**
     * Handles captures left by a crash: if recording was on, the file is listed as
     * incomplete; otherwise it was only background data and is removed.
     */
    public synchronized void recoverSessions() throws IOException {
        Path session = directory.resolve(".session");
        if (!Files.isDirectory(session)) return;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(session, "*.part")) {
            for (Path file : files) {
                boolean active = false; // an unreadable header means nothing to keep
                try (RecordingReader reader = new RecordingReader(file)) {
                    active = true;
                    for (RecordingReader.Frame f = reader.next(); f != null; f = reader.next()) {
                        if (f.type() == RecordingReader.START) active = true;
                        if (f.type() == RecordingReader.STOP) active = false;
                    }
                } catch (IOException expected) {
                    // a crashed capture ends without a footer
                }
                if (active) {
                    Files.move(file, directory.resolve(file.getFileName().toString()));
                } else {
                    Files.delete(file);
                }
            }
        }
    }

    private boolean exists(String name) {
        return Files.exists(directory.resolve(name + RecordingFormat.EXTENSION))
                || Files.exists(directory.resolve(name + RecordingFormat.PARTIAL))
                || Files.exists(directory.resolve(".session").resolve(name + RecordingFormat.PARTIAL));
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

    /** Renames a recording inside the library. Never overwrites another one. */
    public synchronized Path rename(RecordingInfo info, String newName) throws IOException {
        Path file = owned(info);
        String name = newName.strip();
        if (!name.matches("[\\p{L}\\p{N} _.-]{1,64}") || name.startsWith(".")) {
            throw new IOException("Use letters, numbers, spaces, - _ or .");
        }
        if (exists(name)) throw new IOException("That name is already used");
        String extension = file.getFileName().toString().endsWith(RecordingFormat.PARTIAL)
                ? RecordingFormat.PARTIAL : RecordingFormat.EXTENSION;
        return Files.move(file, directory.resolve(name + extension));
    }

    /** Copies the recording file (not a video) to another folder without overwriting. */
    public Path export(RecordingInfo info, Path folder) throws IOException {
        Path file = owned(info);
        Files.createDirectories(folder);
        String full = file.getFileName().toString();
        int dot = full.lastIndexOf(RecordingFormat.EXTENSION);
        String base = full.substring(0, dot);
        String extension = full.substring(dot);
        Path target = folder.resolve(full);
        for (int i = 2; Files.exists(target); i++) target = folder.resolve(base + "_" + i + extension);
        Path temporary = Files.createTempFile(folder, "export", ".tmp");
        try {
            Files.copy(file, temporary, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temporary, target);
        } finally {
            Files.deleteIfExists(temporary);
        }
        return target;
    }

    private Path owned(RecordingInfo info) throws IOException {
        Path file = info.file().toAbsolutePath().normalize();
        if (!directory.equals(file.getParent())) throw new IOException("Not inside the recordings folder");
        return file;
    }

    /** The UI must ask for confirmation before calling this. */
    public void delete(RecordingInfo info) throws IOException {
        Path file = info.file().toAbsolutePath().normalize();
        if (!directory.equals(file.getParent())) throw new IOException("Not inside the recordings folder");
        Files.delete(file);
    }
}
