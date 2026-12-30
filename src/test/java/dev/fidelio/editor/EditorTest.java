package dev.fidelio.editor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class EditorTest {
    public static void main(String[] args) throws IOException {
        EditProject p = new EditProject(10_000);
        check(p.split(4_000) && p.state().clips().size() == 2, "split");
        check(!p.split(4_000), "no empty clip");
        check(p.setSpeed(0, 2) && p.duration() == 8_000 && p.sourceTime(1_000) == 2_000, "speed");
        check(p.move(1, 0) && p.sourceTime(0) == 4_000, "reorder");
        check(p.trim(0, 5_000, 99_999) && p.state().clips().get(0).equals(new Clip(5_000, 10_000, 1)), "trim");
        check(p.delete(0) && p.duration() == 2_000 && !p.delete(0), "delete, keeping one clip");
        check(p.undo() && p.duration() == 7_000 && p.redo() && p.duration() == 2_000, "undo and redo");

        Keyframe a = new Keyframe(0, 0, 0, 0, 170, 0, 70, Keyframe.Easing.LINEAR);
        Keyframe b = new Keyframe(1_000, 10, 0, 0, -170, 0, 90, Keyframe.Easing.LINEAR);
        p.putKeyframe(b);
        p.putKeyframe(a);
        Keyframe mid = CameraPath.sample(p.state().keyframes(), 500);
        check(mid.x() == 5 && mid.fov() == 80 && mid.yaw() == 180, "interpolation turns the short way");
        for (Keyframe.Easing easing : Keyframe.Easing.values()) {
            List<Keyframe> keys = List.of(new Keyframe(0, 0, 0, 0, 0, 0, 70, easing), b);
            check(CameraPath.sample(keys, 0).x() == 0 && CameraPath.sample(keys, 1_000).x() == 10,
                    "endpoints " + easing);
        }
        check(!p.moveKeyframe(0, 1_000) && p.moveKeyframe(1_000, 1_500), "move keyframe");
        check(p.removeKeyframe(1_500) && p.state().keyframes().size() == 1, "remove keyframe");

        p.setLook(new EditProject.Look(120, 90, 500, 30));
        p.setCamera(EditProject.Camera.FREE);
        p.setAudio(40, true);
        Path file = Files.createTempDirectory("fidelio").resolve("projects/a.fdlp");
        ProjectStore.save(file, "My fight 1.fdl", p);
        ProjectStore.Loaded loaded = ProjectStore.load(file);
        check(loaded.recording().equals("My fight 1.fdl")
                && loaded.project().state().equals(p.state()), "project reopens unchanged");
        Files.writeString(file, "fidelio-project 1\nclip 5 1 1\n");
        try {
            ProjectStore.load(file);
            throw new AssertionError("damaged project accepted");
        } catch (IOException expected) {
            System.out.println("PASS damaged project rejected");
        }
    }

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
