package dev.fidelio.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ConfigTest {
    public static void main(String[] args) throws IOException {
        Path file = Files.createTempDirectory("fidelio").resolve("sub/fidelio.properties");
        FidelioConfig config = new FidelioConfig(file);
        config.load();
        check(config.autoRecord && config.opacity == 82, "defaults");

        config.autoRecord = false;
        config.opacity = 60;
        config.save();
        config.save();
        FidelioConfig again = new FidelioConfig(file);
        again.load();
        check(!again.autoRecord && again.opacity == 60, "persists");

        Files.writeString(file, "accent=99\nopacity=abc\nautoRecord=maybe\nmine=1\n");
        FidelioConfig bad = new FidelioConfig(file);
        bad.load();
        check(bad.accent == 3 && bad.opacity == 82 && bad.autoRecord, "bad values are safe");
        bad.save();
        check(Files.readString(file).contains("mine=1"), "unknown keys kept");
    }

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
