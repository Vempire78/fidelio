package dev.fidelio.editor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Saves projects as small text files, separate from the recordings. */
public final class ProjectStore {
    private static final String HEADER = "fidelio-project 1";

    public record Loaded(String recording, EditProject project) {}

    public static void save(Path file, String recording, EditProject project) throws IOException {
        if (recording.contains("\n") || recording.contains("\r")) throw new IOException("Bad recording name");
        EditProject.State state = project.state();
        EditProject.Look look = state.look();
        List<String> lines = new ArrayList<>();
        lines.add(HEADER);
        lines.add("recording " + recording);
        lines.add("source " + project.sourceDuration());
        lines.add("camera " + state.camera());
        lines.add("audio " + state.volume() + " " + state.muted());
        lines.add("look " + look.brightness() + " " + look.contrast() + " "
                + look.saturation() + " " + look.brilliance());
        for (Clip c : state.clips()) lines.add("clip " + c.start() + " " + c.end() + " " + c.speed());
        for (Keyframe k : state.keyframes()) {
            lines.add("key " + k.time() + " " + k.x() + " " + k.y() + " " + k.z() + " "
                    + k.yaw() + " " + k.pitch() + " " + k.fov() + " " + k.easing());
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(temporary, lines, StandardCharsets.UTF_8);
        try {
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static Loaded load(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (lines.isEmpty() || !lines.get(0).equals(HEADER)) throw new IOException("Not a supported project");
        try {
            String recording = null;
            int source = 0;
            int volume = 100;
            boolean muted = false;
            EditProject.Camera camera = EditProject.Camera.FIRST_PERSON;
            EditProject.Look look = EditProject.Look.DEFAULT;
            List<Clip> clips = new ArrayList<>();
            List<Keyframe> keys = new ArrayList<>();
            for (String line : lines.subList(1, lines.size())) {
                String[] p = line.split(" ");
                switch (p[0]) {
                    case "recording" -> recording = line.substring("recording ".length());
                    case "source" -> source = Integer.parseInt(p[1]);
                    case "camera" -> camera = EditProject.Camera.valueOf(p[1]);
                    case "audio" -> {
                        volume = Integer.parseInt(p[1]);
                        muted = Boolean.parseBoolean(p[2]);
                    }
                    case "look" -> look = new EditProject.Look(Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                            Integer.parseInt(p[3]), Integer.parseInt(p[4]));
                    case "clip" -> clips.add(new Clip(Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                            Float.parseFloat(p[3])));
                    case "key" -> keys.add(new Keyframe(Integer.parseInt(p[1]), Double.parseDouble(p[2]),
                            Double.parseDouble(p[3]), Double.parseDouble(p[4]), Float.parseFloat(p[5]),
                            Float.parseFloat(p[6]), Float.parseFloat(p[7]), Keyframe.Easing.valueOf(p[8])));
                    default -> throw new IOException("Unknown line: " + p[0]);
                }
            }
            if (recording == null) throw new IOException("Project has no recording");
            keys.sort(java.util.Comparator.comparingInt(Keyframe::time));
            EditProject.State state = new EditProject.State(clips, keys, look, camera, volume, muted);
            return new Loaded(recording, new EditProject(source, state));
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            throw new IOException("Project file is damaged", e);
        }
    }

    private ProjectStore() {}
}
