package dev.fidelio.editor;

/** Camera state at a timeline time. The easing describes the move towards the next keyframe. */
public record Keyframe(int time, double x, double y, double z, float yaw, float pitch, float fov, Easing easing) {
    public enum Easing { LINEAR, SMOOTH, EASE_IN, EASE_OUT, EASE_IN_OUT, CUT }

    public Keyframe {
        if (time < 0) throw new IllegalArgumentException("Negative time");
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch) || !Float.isFinite(fov)) {
            throw new IllegalArgumentException("Camera values must be numbers");
        }
        pitch = Math.max(-90, Math.min(90, pitch));
        fov = Math.max(10, Math.min(150, fov));
    }

    Keyframe at(int newTime) {
        return new Keyframe(newTime, x, y, z, yaw, pitch, fov, easing);
    }
}
