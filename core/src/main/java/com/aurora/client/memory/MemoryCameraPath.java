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

    /** One turn in twelve seconds of footage, independent of frame rate, pauses and seeks. */
    public static float orbitYaw(long footageMs) {
        return Math.floorMod(footageMs, 12_000L) * 0.03f;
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
        int i = MemoryEdits.bound(keys, timeMs, true, k -> k.timeMs) - 1;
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
        if (toMs <= fromMs || keys.size() < 2) return false;
        int next = Math.max(1, MemoryEdits.bound(keys, fromMs, true, k -> k.timeMs));
        for (int i = next; i < keys.size() && keys.get(i).timeMs <= toMs; i++) {
            if (HOLD.equals(keys.get(i - 1).interpolation)) return true;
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
        return shakeBy(timeMs, SHAKE_DEGREES[Math.min(level, SHAKE_DEGREES.length - 1)]);
    }

    /** Keyed shake is a percentage of the Strong preset. */
    public static final double MAX_SHAKE_PERCENT = 400;

    /** The keyed strength that matches a {@link MemoryEdits#cameraShake} level. */
    public static double shakePercent(int level) {
        return Math.round(100 * SHAKE_DEGREES[Math.clamp(level, 0, SHAKE_DEGREES.length - 1)] / SHAKE_DEGREES[2]);
    }

    public static float[] shakePercent(long timeMs, double percent) {
        return percent > 0 ? shakeBy(timeMs, (float) (Math.min(percent, MAX_SHAKE_PERCENT) / 100 * SHAKE_DEGREES[2])) : ZERO_SHAKE;
    }

    private static float[] shakeBy(long timeMs, float amp) {
        double t = timeMs / 1000.0;
        double yaw = 0.55 * Math.sin(t * 1.31 + 0.4) + 0.30 * Math.sin(t * 2.17 + 1.9) + 0.15 * Math.sin(t * 3.73 + 4.2);
        double pitch = 0.55 * Math.sin(t * 1.07 + 2.6) + 0.30 * Math.sin(t * 2.59 + 0.7) + 0.15 * Math.sin(t * 4.11 + 3.3);
        return new float[]{(float) (yaw * amp), (float) (pitch * amp)};
    }

    /**
     * The corners of a camera's view {@code depth} blocks ahead of it, as
     * {x, y, z} offsets from the camera: top left, top right, bottom right and
     * bottom left as seen through it, then the tip of the "up" mark. Yaw,
     * pitch and roll follow the game's conventions; {@code fov} is vertical.
     */
    public static double[] frustum(float yaw, float pitch, float roll, float fov, double aspect, double depth) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch), r = Math.toRadians(roll);
        double fx = -Math.sin(y) * Math.cos(p), fy = -Math.sin(p), fz = Math.cos(y) * Math.cos(p);
        // The camera's right and up before roll: right is level, up is perpendicular to both.
        double rx = -Math.cos(y), rz = -Math.sin(y);
        double ux = -Math.sin(y) * Math.sin(p), uy = Math.cos(p), uz = Math.cos(y) * Math.sin(p);
        double c = Math.cos(r), n = Math.sin(r);
        double rrx = rx * c - ux * n, rry = -uy * n, rrz = rz * c - uz * n;
        double urx = ux * c + rx * n, ury = uy * c, urz = uz * c + rz * n;
        double h = Math.tan(Math.toRadians(Math.clamp(fov, 5, 150)) / 2) * depth, w = h * aspect;
        double[] out = new double[15];
        int[] sx = {-1, 1, 1, -1}, sy = {1, 1, -1, -1};
        for (int i = 0; i < 4; i++) {
            out[i * 3] = fx * depth + rrx * w * sx[i] + urx * h * sy[i];
            out[i * 3 + 1] = fy * depth + rry * w * sx[i] + ury * h * sy[i];
            out[i * 3 + 2] = fz * depth + rrz * w * sx[i] + urz * h * sy[i];
        }
        out[12] = fx * depth + urx * h * 1.45;
        out[13] = fy * depth + ury * h * 1.45;
        out[14] = fz * depth + urz * h * 1.45;
        return out;
    }

    /**
     * Cuts a line of {x, y, z, x, y, z} segments into dashes, longer ones on a
     * long path so there are never many more than {@code max}. A segment that
     * does not start where the last one ended begins a new dash.
     */
    public static double[] dashes(double[] segments, double dash, double gap, int max) {
        double length = 0;
        for (int i = 0; i + 5 < segments.length; i += 6) length += span(segments, i);
        double grow = Math.max(1, length / ((dash + gap) * Math.max(1, max)));
        double on = dash * grow, period = (dash + gap) * grow, phase = 0;
        double[] out = new double[segments.length];
        int count = 0;
        for (int i = 0; i + 5 < segments.length; i += 6) {
            if (i > 0 && (segments[i] != segments[i - 3] || segments[i + 1] != segments[i - 2] || segments[i + 2] != segments[i - 1])) phase = 0;
            double span = span(segments, i);
            for (double at = 0; at < span; ) {
                boolean drawn = phase < on;
                double step = Math.min(span - at, (drawn ? on : period) - phase);
                if (drawn && step > 1e-9) {
                    if (count + 6 > out.length) out = java.util.Arrays.copyOf(out, Math.max(12, out.length * 2));
                    for (int end = 0; end < 2; end++) {
                        double t = (at + end * step) / span;
                        for (int axis = 0; axis < 3; axis++) out[count++] = lerp(segments[i + axis], segments[i + 3 + axis], t);
                    }
                }
                at += step;
                phase += step;
                if (phase >= period - 1e-9) phase = 0;
                // A step lost to rounding must not stall the walk.
                if (step <= 1e-9) at += 1e-6;
            }
        }
        return java.util.Arrays.copyOf(out, count);
    }

    private static double span(double[] s, int i) {
        double x = s[i + 3] - s[i], y = s[i + 4] - s[i + 1], z = s[i + 5] - s[i + 2];
        return Math.sqrt(x * x + y * y + z * z);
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
