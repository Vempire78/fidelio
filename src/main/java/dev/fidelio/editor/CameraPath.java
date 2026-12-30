package dev.fidelio.editor;

import java.util.List;

/** Camera position between keyframes. */
public final class CameraPath {
    /** Returns null if there are no keyframes. The list must be sorted by time. */
    public static Keyframe sample(List<Keyframe> keys, int time) {
        if (keys.isEmpty()) return null;
        if (time <= keys.get(0).time()) return keys.get(0).at(time);
        int i = keys.size() - 1;
        while (keys.get(i).time() > time) i--;
        Keyframe a = keys.get(i);
        if (i == keys.size() - 1 || a.easing() == Keyframe.Easing.CUT) return a.at(time);
        Keyframe b = keys.get(i + 1);
        double t = (double) (time - a.time()) / (b.time() - a.time());
        double e = switch (a.easing()) {
            case EASE_IN -> t * t;
            case EASE_OUT -> t * (2 - t);
            case EASE_IN_OUT -> t * t * (3 - 2 * t);
            default -> t;
        };
        double x, y, z;
        if (a.easing() == Keyframe.Easing.SMOOTH) {
            // A curve through the neighbouring keyframes, so movement does not turn sharply.
            Keyframe before = keys.get(Math.max(0, i - 1));
            Keyframe after = keys.get(Math.min(keys.size() - 1, i + 2));
            x = curve(before.x(), a.x(), b.x(), after.x(), t);
            y = curve(before.y(), a.y(), b.y(), after.y(), t);
            z = curve(before.z(), a.z(), b.z(), after.z(), t);
        } else {
            x = a.x() + (b.x() - a.x()) * e;
            y = a.y() + (b.y() - a.y()) * e;
            z = a.z() + (b.z() - a.z()) * e;
        }
        // Turn the short way round, for example from 170 to -170 degrees.
        float turn = ((b.yaw() - a.yaw()) % 360 + 540) % 360 - 180;
        return new Keyframe(time, x, y, z,
                (float) (a.yaw() + turn * e),
                (float) (a.pitch() + (b.pitch() - a.pitch()) * e),
                (float) (a.fov() + (b.fov() - a.fov()) * e),
                a.easing());
    }

    private static double curve(double p0, double p1, double p2, double p3, double t) {
        return 0.5 * (2 * p1 + (p2 - p0) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t
                + (3 * p1 - p0 - 3 * p2 + p3) * t * t * t);
    }

    private CameraPath() {}
}
