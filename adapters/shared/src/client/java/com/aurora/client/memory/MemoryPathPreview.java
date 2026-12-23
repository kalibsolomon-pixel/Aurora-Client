package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.adapter.NativeWorld;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.MemorySettings;
import com.aurora.client.hud.WorldGeometryBuffers;
import com.aurora.client.hud.WorldLineRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;

/**
 * Draws the clip's camera path in the world while a clip plays and the camera
 * is not flying it: the flight as a dashed line, broken where a Hold key cuts
 * to the next shot, and at each key the frame it films, at the lens and shape
 * of the export. Keys picked on the timeline are highlighted, and a lighter
 * frame rides the path at the playhead. The geometry is cached until the
 * clip's edits or the export's shape change.
 */
public final class MemoryPathPreview {
    /** How finely the flight is followed: at least this often, and at most {@link #MAX_SAMPLES} times in all. */
    private static final long STEP_MS = 100;
    private static final int MAX_SAMPLES = 2_000, MAX_DASHES = 400;
    /** Blocks from the camera to the frame it films. */
    private static final double DEPTH = 0.8;
    /** A frame around the eye itself is only lines across the view. */
    private static final double NEAR = 0.7, FAR = 128;
    private static final int MAX_FRAMES = 128;
    private static final int PATH = 0xFF7AA2FF, KEY = 0xFFFFD24A, PICKED = 0xFFFFFFFF, OFF = 0x80B0B4C0, PLAYHEAD = 0xE0FFFFFF;
    private static final float WIDTH = 2f;

    /** Where a camera stands, then the 15 offsets of {@link MemoryCameraPath#frustum}. */
    private record Frame(double x, double y, double z, double[] corners) {
        static Frame of(MemoryViewer.Session s, double x, double y, double z, float yaw, float pitch, float roll, float fov,
                        long timeMs, double aspect) {
            var keyed = s.edits.active(MemoryTrack.FOV);
            float lens = keyed.isEmpty() ? fov : (float) MemoryKeyTrack.sample(keyed, timeMs);
            return new Frame(x, y, z, MemoryCameraPath.frustum(yaw, pitch, roll, lens, aspect, DEPTH));
        }
    }

    private static MemoryViewer.Session cachedSession;
    private static String cachedEditsJson;
    private static double cachedAspect;
    private static double[] dashes = {};
    private static Frame[] frames = {};
    private static long playheadMs = -1;
    private static Frame playhead;

    private MemoryPathPreview() {}

    /** Releases cached path geometry when leaving a clip. */
    static void clearCache() {
        cachedSession = null;
        cachedEditsJson = null;
        dashes = new double[0];
        frames = new Frame[0];
        playhead = null;
    }

    /** Width over height of the picture an export would make now. */
    static double exportAspect(Minecraft mc) {
        var cfg = AuroraConfig.get();
        int w = mc.getWindow().getWidth(), h = Math.max(1, mc.getWindow().getHeight());
        var resolution = cfg.memoryExportResolution;
        if (resolution == null || resolution.isWindow()) return Math.max(1, w) / (double) h;
        if (resolution != MemoryExportPlan.Resolution.CUSTOM) return resolution.width / (double) resolution.height;
        var size = MemorySettings.export(cfg);
        return size.width() / (double) size.height();
    }

    public static void render(NativeWorld ctx) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.edits.camera.isEmpty() || s.mode == MemoryCamera.Mode.PATH || s.loading
                || MemoryExport.active() || !MemoryVisuals.shows(MemoryVisuals.Guide.CAMERA_PATH)) return;
        Minecraft mc = Minecraft.getInstance();
        Camera cam = NativeUi.mainCamera(mc);
        PoseStack matrices = ctx.poseStack();
        if (cam == null || matrices == null) return;

        ensureCache(s, exportAspect(mc));
        boolean on = s.edits.enabled(MemoryTrack.CAMERA);
        Vec3 eye = cam.position();
        try (WorldGeometryBuffers consumers = WorldGeometryBuffers.begin(ctx)) {
            if (consumers == null) return;
            boolean sdf = WorldLineRenderer.sdfAvailable();
            VertexConsumer buf = WorldLineRenderer.getLineBuffer(consumers, sdf);
            Matrix4f model = matrices.last().pose();
            for (int i = 0; i + 5 < dashes.length; i += 6)
                WorldLineRenderer.drawLine(buf, model, eye, dashes[i], dashes[i + 1], dashes[i + 2],
                        dashes[i + 3], dashes[i + 4], dashes[i + 5], on ? PATH : OFF, WIDTH, sdf);
            var picked = s.selection();
            int drawn = 0;
            for (int i = 0; i < frames.length && drawn < MAX_FRAMES; i++) {
                if (!inReach(frames[i], eye)) continue;
                boolean hot = !picked.isEmpty() && picked.contains(new MemoryEdits.KeyRef(MemoryTrack.CAMERA, i));
                draw(buf, model, eye, frames[i], hot ? PICKED : on ? KEY : OFF, hot ? 1.5f * WIDTH : WIDTH, sdf);
                drawn++;
            }
            if (playhead != null && inReach(playhead, eye)) draw(buf, model, eye, playhead, PLAYHEAD, WIDTH, sdf);
        }
    }

    private static boolean inReach(Frame f, Vec3 eye) {
        double d = eye.distanceToSqr(f.x, f.y, f.z);
        return d > NEAR * NEAR && d < FAR * FAR;
    }

    /** The four edges from the lens, the frame itself, and a mark on its upper side. */
    private static void draw(VertexConsumer buf, Matrix4f model, Vec3 eye, Frame f, int color, float width, boolean sdf) {
        double[] c = f.corners;
        for (int i = 0; i < 4; i++) {
            int a = i * 3, b = (i + 1) % 4 * 3;
            line(buf, model, eye, f, 0, 0, 0, c[a], c[a + 1], c[a + 2], color, width, sdf);
            line(buf, model, eye, f, c[a], c[a + 1], c[a + 2], c[b], c[b + 1], c[b + 2], color, width, sdf);
        }
        for (int a = 0; a < 6; a += 3) {
            // Two thirds in from each upper corner, so the mark sits over the middle of the frame.
            double t = 0.3, x = c[a] + (c[3 - a] - c[a]) * t, y = c[a + 1] + (c[4 - a] - c[a + 1]) * t, z = c[a + 2] + (c[5 - a] - c[a + 2]) * t;
            line(buf, model, eye, f, x, y, z, c[12], c[13], c[14], color, width, sdf);
        }
    }

    private static void line(VertexConsumer buf, Matrix4f model, Vec3 eye, Frame f, double x1, double y1, double z1,
                             double x2, double y2, double z2, int color, float width, boolean sdf) {
        WorldLineRenderer.drawLine(buf, model, eye, f.x + x1, f.y + y1, f.z + z1, f.x + x2, f.y + y2, f.z + z2, color, width, sdf);
    }

    private static void ensureCache(MemoryViewer.Session s, double aspect) {
        List<MemoryEdits.CameraKeyframe> keys = s.edits.camera;
        if (s != cachedSession || s.editsJson != cachedEditsJson || aspect != cachedAspect) {
            cachedSession = s;
            cachedEditsJson = s.editsJson;
            cachedAspect = aspect;
            playheadMs = -1;
            frames = new Frame[keys.size()];
            for (int i = 0; i < frames.length; i++) {
                var k = keys.get(i);
                frames[i] = Frame.of(s, k.x, k.y, k.z, k.yaw, k.pitch, k.roll, k.fov, k.timeMs, aspect);
            }
            dashes = keys.size() < 2 ? new double[0] : MemoryCameraPath.dashes(flight(keys), 0.35, 0.25, MAX_DASHES);
        }
        long at = s.playback.positionMs();
        if (at == playheadMs) return;
        playheadMs = at;
        playhead = null;
        if (!MemoryCamera.pathReady(s) || at < keys.getFirst().timeMs || at > keys.getLast().timeMs) return;
        // On a key, its own frame already shows where the camera is.
        if (MemoryEdits.nearest(keys, at, 1, k -> k.timeMs) >= 0) return;
        var pose = MemoryCameraPath.sample(keys, at);
        if (pose != null) playhead = Frame.of(s, pose.x(), pose.y(), pose.z(), pose.yaw(), pose.pitch(), pose.roll(), pose.fov(), at, aspect);
    }

    /** The flight as line segments, with a gap wherever a cut moves the camera without flying it. */
    private static double[] flight(List<MemoryEdits.CameraKeyframe> keys) {
        long from = keys.getFirst().timeMs, to = keys.getLast().timeMs;
        long step = Math.max(STEP_MS, Math.ceilDiv(to - from, MAX_SAMPLES));
        double[] out = new double[(int) (Math.ceilDiv(to - from, step) + 1) * 6];
        int count = 0;
        var previous = MemoryCameraPath.sample(keys, from);
        for (long t = from; t < to; ) {
            long next = Math.min(to, t + step);
            var pose = MemoryCameraPath.sample(keys, next);
            if (!MemoryCameraPath.cuts(keys, t, next)) {
                out[count++] = previous.x();
                out[count++] = previous.y();
                out[count++] = previous.z();
                out[count++] = pose.x();
                out[count++] = pose.y();
                out[count++] = pose.z();
            }
            previous = pose;
            t = next;
        }
        return java.util.Arrays.copyOf(out, count);
    }
}
