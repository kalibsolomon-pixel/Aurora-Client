package com.aurora.client.memory;

import java.util.List;

/**
 * Camera keyframes for the viewer (ADR 0012): where the camera is, where it
 * looks, its field of view and roll at a recorded time, and how it moves on
 * to the next keyframe.
 *
 * <ul>
 *   <li>{@link Interpolation#LINEAR}: constant speed.</li>
 *   <li>{@link Interpolation#SMOOTH}: eases out of one keyframe and into the next.</li>
 *   <li>{@link Interpolation#HERMITE}: a Catmull-Rom spline through the keyframes
 *       around it, so a path of several keyframes curves without stopping. A
 *       cut bounds the curve: keyframes on the other side of one never bend it.</li>
 *   <li>{@link Interpolation#HOLD}: stays on the keyframe, then cuts to the next
 *       one at its time, the hard cut between two shots.</li>
 * </ul>
 * Yaw turns the short way round. Before the first keyframe and after the last,
 * the camera holds still.
 */
public final class MemoryCameraPath {
    public enum Interpolation {
        SMOOTH("Smooth"), LINEAR("Linear"), HERMITE("Spline"), HOLD("Hold");

        public final String label;

        Interpolation(String label) { this.label = label; }

        public Interpolation next() { return values()[(ordinal() + 1) % values().length]; }

        public static Interpolation parse(String name) {
            try {
                return name == null ? SMOOTH : valueOf(name);
            } catch (IllegalArgumentException e) {
                return SMOOTH;
            }
        }
    }

    /** One camera position, view and lens. */
    public record Pose(double x, double y, double z, float yaw, float pitch, float fov, float roll) {}

    private MemoryCameraPath() {}

    /** The pose at recorded time {@code timeMs}, or null with no keyframes. {@code keys} are in time order. */
    public static Pose sample(List<MemoryEdits.CameraKeyframe> keys, long timeMs) {
        if (keys.isEmpty()) return null;
        MemoryEdits.CameraKeyframe first = keys.get(0);
        MemoryEdits.CameraKeyframe last = keys.get(keys.size() - 1);
        if (timeMs <= first.timeMs || keys.size() == 1) return pose(first);
        if (timeMs >= last.timeMs) return pose(last);
        int size = keys.size();
        int i;
        if (size <= 8) {
            i = 0;
            while (i < size - 2 && keys.get(i + 1).timeMs <= timeMs) i++;
        } else {
            int lo = 0, hi = size - 2;
            while (lo < hi) {
                int mid = (lo + hi + 1) >>> 1;
                if (keys.get(mid).timeMs <= timeMs) lo = mid;
                else hi = mid - 1;
            }
            i = lo;
        }
        MemoryEdits.CameraKeyframe a = keys.get(i);
        MemoryEdits.CameraKeyframe b = keys.get(i + 1);
        double u = (double) (timeMs - a.timeMs) / Math.max(1, b.timeMs - a.timeMs);
        String mode = a.interpolation;
        if (HOLD.equals(mode)) return pose(a);
        if ("HERMITE".equals(mode)) {
            // A keyframe across a cut belongs to another shot, so the curve ends at the cut.
            MemoryEdits.CameraKeyframe p0 = i > 0 && !HOLD.equals(keys.get(i - 1).interpolation) ? keys.get(i - 1) : a;
            MemoryEdits.CameraKeyframe p3 = i + 2 < size && !HOLD.equals(b.interpolation) ? keys.get(i + 2) : b;
            float yaw0 = a.yaw + wrap(p0.yaw - a.yaw);
            float yaw2 = a.yaw + wrap(b.yaw - a.yaw);
            float yaw3 = yaw2 + wrap(p3.yaw - b.yaw);
            return new Pose(
                    catmullRom(p0.x, a.x, b.x, p3.x, u),
                    catmullRom(p0.y, a.y, b.y, p3.y, u),
                    catmullRom(p0.z, a.z, b.z, p3.z, u),
                    (float) catmullRom(yaw0, a.yaw, yaw2, yaw3, u),
                    (float) catmullRom(p0.pitch, a.pitch, b.pitch, p3.pitch, u),
                    (float) catmullRom(p0.fov, a.fov, b.fov, p3.fov, u),
                    (float) catmullRom(p0.roll, a.roll, b.roll, p3.roll, u));
        }
        double t = "LINEAR".equals(mode) ? u : u * u * (3 - 2 * u);
        return new Pose(
                lerp(a.x, b.x, t), lerp(a.y, b.y, t), lerp(a.z, b.z, t),
                (float) (a.yaw + wrap(b.yaw - a.yaw) * t),
                (float) lerp(a.pitch, b.pitch, t),
                (float) lerp(a.fov, b.fov, t),
                (float) lerp(a.roll, b.roll, t));
    }

    private static final String HOLD = Interpolation.HOLD.name();

    /**
     * Whether a Hold keyframe cuts to the next one after {@code fromMs} and at or before {@code
     * toMs}: the camera should jump there, not glide. {@code keys} are in time order.
     */
    public static boolean cuts(List<MemoryEdits.CameraKeyframe> keys, long fromMs, long toMs) {
        for (int i = 0; i + 1 < keys.size(); i++) {
            long at = keys.get(i + 1).timeMs;
            if (at > toMs) break;
            if (at > fromMs && HOLD.equals(keys.get(i).interpolation)) return true;
        }
        return false;
    }

    private static Pose pose(MemoryEdits.CameraKeyframe k) {
        return new Pose(k.x, k.y, k.z, k.yaw, k.pitch, k.fov, k.roll);
    }

    /** Peak handheld shake in degrees for each {@link MemoryEdits#cameraShake} level (off, subtle, strong). */
    static final float[] SHAKE_DEGREES = {0f, 0.6f, 1.8f};
    public static final String[] SHAKE_LABELS = {"Off", "Subtle", "Strong"};
    private static final float[] ZERO_SHAKE = {0f, 0f};

    /**
     * Handheld camera shake at recorded time {@code timeMs}: {yaw, pitch}
     * offsets in degrees. Sums of slow sines at unrelated frequencies, so it
     * wanders without repeating, is smooth between ticks, and is the same
     * every time the clip plays (an export matches the preview).
     */
    public static float[] shake(long timeMs, int level) {
        if (level <= 0) return ZERO_SHAKE;
        float amp = SHAKE_DEGREES[Math.min(level, SHAKE_DEGREES.length - 1)];
        double t = timeMs / 1000.0;
        double yaw = 0.55 * Math.sin(t * 1.31 + 0.4) + 0.30 * Math.sin(t * 2.17 + 1.9) + 0.15 * Math.sin(t * 3.73 + 4.2);
        double pitch = 0.55 * Math.sin(t * 1.07 + 2.6) + 0.30 * Math.sin(t * 2.59 + 0.7) + 0.15 * Math.sin(t * 4.11 + 3.3);
        return new float[]{(float) (yaw * amp), (float) (pitch * amp)};
    }

    /** {@code degrees} brought into [-180, 180). */
    static float wrap(float degrees) {
        float d = degrees % 360f;
        if (d >= 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double catmullRom(double p0, double p1, double p2, double p3, double t) {
        double t2 = t * t;
        double t3 = t2 * t;
        return 0.5 * (2 * p1 + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2 + (-p0 + 3 * p1 - 3 * p2 + p3) * t3);
    }
}
