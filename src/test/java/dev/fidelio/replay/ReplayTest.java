package dev.fidelio.replay;

import dev.fidelio.capture.Recorder;
import dev.fidelio.storage.RecordingLibrary;
import dev.fidelio.storage.RecordingReader;
import dev.fidelio.storage.RecordingWriter;
import dev.fidelio.view.AnimState;
import dev.fidelio.view.ViewFrames;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;

/** Run with a recording path to also read through a real file. */
public final class ReplayTest {
    public static void main(String[] args) throws Exception {
        Path file;
        RecordingLibrary library = new RecordingLibrary(Files.createTempDirectory("fidelio"));
        try (RecordingWriter writer = library.create("1.21.5", 770)) {
            writer.write(0, Recorder.PACKET, new byte[]{3, 64});          // set compression
            writer.write(10, Recorder.PACKET, new byte[]{0, 2, 7});       // plain packet
            writer.write(100, Recorder.SELF_POSITION, new byte[32]);
            writer.write(200, Recorder.PACKET, compressed(new byte[300]));
            writer.write(1_000, RecordingReader.PAUSE, new byte[0]);
            writer.write(1_500, Recorder.PACKET, new byte[]{0, 9});
            writer.write(3_000, RecordingReader.RESUME, new byte[0]);
            writer.write(4_000, Recorder.PACKET, new byte[]{0, 5});
            file = writer.finish(4_000);
        }
        ReplayIndex index = ReplayIndex.scan(file);
        check(index.duration() == 1_900, "setup and pauses hidden: " + index.duration());
        check(index.toRaw(0) == 100 && index.toRaw(899) == 999 && index.toRaw(900) == 3_000, "to capture time");
        check(index.toVisible(2_000) == 900 && index.toVisible(4_000) == 1_900, "to visible time");

        List<Integer> sizes = new ArrayList<>();
        ReplayCursor.Target target = new ReplayCursor.Target() {
            public void packet(byte[] packet) {
                sizes.add(packet.length);
            }

            public void position(byte[] data) {
                sizes.add(-1);
            }
        };
        try (ReplayCursor cursor = new ReplayCursor(file)) {
            check(cursor.advance(index.toRaw(0), Long.MAX_VALUE, target)
                    && sizes.equals(List.of(2, -1)), "setup applied, compression packet skipped");
            cursor.advance(index.toRaw(1_900), Long.MAX_VALUE, target);
            check(sizes.equals(List.of(2, -1, 300, 1, 1)), "all packets decompressed " + sizes);
        }

        check(!index.hasView, "old recording has no view data");
        try (RecordingWriter writer = library.create("1.21.5", 770)) {
            writer.write(0, Recorder.SELF_POSITION, new byte[32]);
            writer.write(10, ViewFrames.STATE, new byte[]{0, 2, 0, 0});
            writer.write(20, ViewFrames.SWING, new byte[]{0});
            writer.write(30, ViewFrames.CURSOR, new byte[4]);
            file = writer.finish(30);
        }
        check(ReplayIndex.scan(file).hasView, "view data detected");
        List<Integer> types = new ArrayList<>();
        try (ReplayCursor cursor = new ReplayCursor(file)) {
            cursor.advance(Integer.MAX_VALUE, Long.MAX_VALUE, new ReplayCursor.Target() {
                public void packet(byte[] packet) { }

                public void position(byte[] data) { }

                @Override
                public void view(int type, byte[] data) {
                    types.add(type);
                }
            });
        }
        check(types.equals(List.of(7, 6, 10)), "view frames in order");

        AnimState state = new AnimState(AnimState.SNEAK | AnimState.FLYING, 5, 3, 31, -170.5f, 181f, -2, 7, -99L);
        check(state.equals(AnimState.decode(state.encode())) && AnimState.decode(new byte[3]) == null,
                "animation state round trip");
        check(ViewFrames.is(ViewFrames.ANIM), "animation frames are read");
        PlaybackClock stepped = new PlaybackClock(100);
        stepped.nextSpeed(1);
        stepped.step(50);
        check(stepped.position() == 50, "a tick is 50 ms at any speed");

        try (RecordingWriter writer = library.create("1.21.5", 770)) {
            for (int i = 0; i < 640; i++) writer.write(i < 320 ? 0 : i, Recorder.PACKET, new byte[]{1});
            file = writer.finish(639);
        }
        ReplayIndex long640 = ReplayIndex.scan(file);
        check(long640.framesUntil(0) == 384 && long640.framesUntil(639) == 640, "progress counts frames");

        PlaybackClock clock = new PlaybackClock(10_000);
        clock.advance(1_000);
        clock.nextSpeed(1);
        clock.advance(1_000);
        check(clock.position() == 2_500, "speed");
        clock.togglePause();
        clock.advance(1_000);
        check(clock.position() == 2_500, "pause");
        clock.togglePause();
        clock.advance(60_000);
        check(clock.position() == 10_000 && clock.paused(), "stops at the end");
        clock.togglePause();
        check(clock.position() == 0 && !clock.paused(), "play again");

        if (args.length > 0) {
            ReplayIndex real = ReplayIndex.scan(Path.of(args[0]));
            int[] count = {0};
            long[] bytes = {0};
            try (ReplayCursor cursor = new ReplayCursor(Path.of(args[0]))) {
                cursor.advance(Integer.MAX_VALUE, Long.MAX_VALUE, new ReplayCursor.Target() {
                    public void packet(byte[] packet) {
                        count[0]++;
                        bytes[0] += packet.length;
                    }

                    public void position(byte[] data) { }
                });
            }
            System.out.println("real file: " + real.duration() + " ms, " + count[0] + " packets, " + bytes[0] + " bytes");
        }
    }

    private static byte[] compressed(byte[] data) throws IOException {
        Deflater deflater = new Deflater();
        deflater.setInput(data);
        deflater.finish();
        byte[] out = new byte[data.length + 32];
        int length = deflater.deflate(out);
        deflater.end();
        byte[] frame = new byte[length + 2];
        frame[0] = (byte) (data.length & 127 | 128);
        frame[1] = (byte) (data.length >> 7);
        System.arraycopy(out, 0, frame, 2, length);
        return frame;
    }

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
