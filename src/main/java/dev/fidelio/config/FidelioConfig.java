package dev.fidelio.config;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/** Saved settings. Unknown keys in the file are kept; bad values fall back to safe ones. */
public final class FidelioConfig {
    public volatile boolean autoRecord = true;
    public volatile boolean chatMessages = true;
    public volatile boolean recordingTimer = true;
    public volatile int positionInterval = 1; // ticks between camera samples: 1, 2 or 4
    public volatile int sort = 0;             // 0 date, 1 size, 2 length
    public volatile int accent = 0;           // 0..3
    public volatile int opacity = 82;         // percent, 40..100

    private final Path file;
    private final Properties stored = new Properties();

    public FidelioConfig(Path file) {
        this.file = file;
    }

    public synchronized void load() throws IOException {
        if (!Files.exists(file)) return;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            stored.load(reader);
        } catch (IllegalArgumentException e) {
            throw new IOException("Settings file is damaged", e);
        }
        autoRecord = bool("autoRecord", true);
        chatMessages = bool("chatMessages", true);
        recordingTimer = bool("recordingTimer", true);
        positionInterval = number("positionInterval", 1, 1, 4);
        if (positionInterval == 3) positionInterval = 2;
        sort = number("sort", 0, 0, 2);
        accent = number("accent", 0, 0, 3);
        opacity = number("opacity", 82, 40, 100);
    }

    public synchronized void save() throws IOException {
        stored.setProperty("autoRecord", Boolean.toString(autoRecord));
        stored.setProperty("chatMessages", Boolean.toString(chatMessages));
        stored.setProperty("recordingTimer", Boolean.toString(recordingTimer));
        stored.setProperty("positionInterval", Integer.toString(positionInterval));
        stored.setProperty("sort", Integer.toString(sort));
        stored.setProperty("accent", Integer.toString(accent));
        stored.setProperty("opacity", Integer.toString(opacity));
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            stored.store(writer, "Fidelio settings");
        }
        try {
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public synchronized void reset() {
        autoRecord = true;
        chatMessages = true;
        recordingTimer = true;
        positionInterval = 1;
        sort = 0;
        accent = 0;
        opacity = 82;
    }

    private boolean bool(String key, boolean fallback) {
        String value = stored.getProperty(key, "").trim();
        if (value.equalsIgnoreCase("true")) return true;
        if (value.equalsIgnoreCase("false")) return false;
        return fallback;
    }

    private int number(String key, int fallback, int min, int max) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(stored.getProperty(key, "").trim())));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
