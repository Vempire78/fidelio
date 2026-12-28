package dev.fidelio.capture;

import dev.fidelio.storage.RecordingLibrary;
import dev.fidelio.storage.RecordingReader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class RecorderTest {
    public static void main(String[] args) throws IOException {
        Recorder recorder = new Recorder(new RecordingLibrary(Files.createTempDirectory("fidelio")));
        Object first = new Object();
        recorder.start(first, "1.21.5", 770);
        recorder.write(first, Recorder.PACKET, new byte[]{1});
        recorder.write(new Object(), Recorder.PACKET, new byte[]{2});
        recorder.stop(new Object());
        check(recorder.owner() == first, "other sources are ignored");
        Path saved = recorder.stop();
        try (RecordingReader reader = new RecordingReader(saved)) {
            check(reader.next().payload()[0] == 1 && reader.next() == null, "only own frames saved");
        }
        check(recorder.stop() == null && recorder.state() == Recorder.State.IDLE, "second stop is harmless");
        recorder.stop(first);
        check(recorder.owner() == null, "disconnect releases the capture");
        controls();
    }

    private static void controls() throws IOException {
        Path dir = Files.createTempDirectory("fidelio");
        RecordingLibrary library = new RecordingLibrary(dir);
        Recorder recorder = new Recorder(library);
        Object source = new Object();
        recorder.open(source, "1.21.5", 770, false);
        recorder.write(source, Recorder.PACKET, new byte[]{1});
        check(recorder.state() == Recorder.State.IDLE && recorder.elapsedMillis() == -1, "idle");
        check(!recorder.pause() && !recorder.discard() && !recorder.saveAsync(), "invalid actions ignored");

        check(recorder.record() && !recorder.record(), "one recording at a time");
        check(recorder.pause() && !recorder.pause(), "pause once");
        int frozen = recorder.elapsedMillis();
        sleep(60);
        check(recorder.elapsedMillis() == frozen, "paused time not counted");
        check(recorder.resume() && recorder.pause(), "pause again");
        check(recorder.saveAsync() && !recorder.saveAsync(), "no duplicate save");
        recorder.awaitSave();
        var saved = library.list();
        check(saved.size() == 1 && saved.get(0).status() == dev.fidelio.storage.RecordingInfo.Status.COMPLETE
                && saved.get(0).durationMs() < 60, "paused recording saves");
        StringBuilder types = new StringBuilder();
        try (RecordingReader reader = new RecordingReader(saved.get(0).file())) {
            for (var f = reader.next(); f != null; f = reader.next()) types.append(f.type());
        }
        check(types.toString().equals("5023" + "43"), "setup data and markers: " + types);

        check(recorder.record() && recorder.pause() && recorder.discard(), "discard while paused");
        check(recorder.state() == Recorder.State.IDLE && library.list().size() == 1, "saved file untouched");
        recorder.stop(source);
        try (var left = Files.list(dir.resolve(".session"))) {
            check(left.findAny().isEmpty(), "temporary capture removed");
        }

        recorder.open(source, "1.21.5", 770, true);
        recorder.stop(source);
        check(library.list().size() == 2, "leaving saves an active recording");

        recorder.open(source, "1.21.5", 770, false);
        new Recorder(library); // simulate a restart with a leftover capture
        library.recoverSessions();
        check(library.list().size() == 2, "background data is not recovered");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
