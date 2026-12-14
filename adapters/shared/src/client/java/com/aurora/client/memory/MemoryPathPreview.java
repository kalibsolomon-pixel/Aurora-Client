package com.aurora.client.memory;

import com.aurora.client.hud.WorldGeometryBuffers;
import com.aurora.client.hud.WorldLineRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Draws the clip's camera path in the world while a clip plays and the
 * camera is not flying it: the path as a line sampled every tenth of a
 * second, broken where a Hold keyframe cuts to the next shot, and each
 * keyframe as a small box. The sampled polyline and keyframe
 * boxes are cached until the clip's edits change, avoiding per-frame
 * interpolation and allocations.
 */
public final class MemoryPathPreview {
    private static final long STEP_MS = 100;
    private static final int PATH = 0xFF7AA2FF;
    private static final float WIDTH = 2f;

    private static MemoryViewer.Session cachedSession;
    private static String cachedEditsJson;
    private static double[] cachedPoints;
    private static AABB[] cachedBoxes;

    private MemoryPathPreview() {}

    /** Releases cached path geometry when leaving a clip. */
    static void clearCache() {
        cachedSession = null;
        cachedEditsJson = null;
        cachedPoints = null;
        cachedBoxes = null;
    }

    public static void render(LevelRenderContext ctx) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.edits.camera.isEmpty() || s.mode == MemoryCamera.Mode.PATH || s.loading
                || MemoryExport.active()) return;
        Minecraft mc = Minecraft.getInstance();
        Camera cam = com.aurora.client.adapter.NativeUi.mainCamera(mc);
        PoseStack matrices = ctx.poseStack();
        if (cam == null || matrices == null) return;

        ensureCache(s);
        double[] points = cachedPoints;
        AABB[] boxes = cachedBoxes;
        if (points == null && boxes == null) return;

        Vec3 camPos = cam.position();
        try (WorldGeometryBuffers consumers = WorldGeometryBuffers.begin(ctx)) {
            if (consumers == null) return;
            boolean sdf = WorldLineRenderer.sdfAvailable();
            VertexConsumer buf = WorldLineRenderer.getLineBuffer(consumers, sdf);
            Matrix4f model = matrices.last().pose();
            if (points != null && points.length >= 6) {
                for (int i = 0; i + 5 < points.length; i += 6) {
                    WorldLineRenderer.drawLine(buf, model, camPos,
                            points[i], points[i + 1], points[i + 2],
                            points[i + 3], points[i + 4], points[i + 5],
                            PATH, WIDTH, sdf);
                }
            }
            if (boxes != null) {
                for (AABB box : boxes) {
                    WorldLineRenderer.drawBoxOutline(buf, model, camPos, box, 1f, 0.82f, 0.29f, 1f, WIDTH, sdf);
                }
            }
        }
    }

    private static void ensureCache(MemoryViewer.Session s) {
        if (s == cachedSession && s.editsJson == cachedEditsJson) return;
        cachedSession = s;
        cachedEditsJson = s.editsJson;

        var keys = s.edits.camera;
        if (keys.isEmpty()) {
            cachedPoints = null;
            cachedBoxes = null;
            return;
        }
        AABB[] boxes = new AABB[keys.size()];
        for (int i = 0; i < keys.size(); i++) {
            MemoryEdits.CameraKeyframe k = keys.get(i);
            boxes[i] = new AABB(k.x - 0.15, k.y - 0.15, k.z - 0.15, k.x + 0.15, k.y + 0.15, k.z + 0.15);
        }
        cachedBoxes = boxes;

        if (keys.size() < 2) {
            cachedPoints = null;
            return;
        }
        long from = keys.get(0).timeMs;
        long to = keys.get(keys.size() - 1).timeMs;
        // Line segments as pairs of points, so a cut leaves a gap instead of a line between shots.
        int steps = (int) Math.max(1, (to - from + STEP_MS - 1) / STEP_MS) + 1;
        double[] pts = new double[steps * 6];
        int count = 0;
        MemoryCameraPath.Pose prev = MemoryCameraPath.sample(keys, from);
        long prevT = from;
        if (prev != null) {
            for (long t = from + STEP_MS; t <= to + STEP_MS; t += STEP_MS) {
                long sampleT = Math.min(t, to);
                MemoryCameraPath.Pose next = MemoryCameraPath.sample(keys, sampleT);
                if (!MemoryCameraPath.cuts(keys, prevT, sampleT)) {
                    if (count + 6 > pts.length) pts = java.util.Arrays.copyOf(pts, pts.length * 2);
                    pts[count++] = prev.x();
                    pts[count++] = prev.y();
                    pts[count++] = prev.z();
                    pts[count++] = next.x();
                    pts[count++] = next.y();
                    pts[count++] = next.z();
                }
                prev = next;
                prevT = sampleT;
                if (sampleT == to) break;
            }
        }
        cachedPoints = count == pts.length ? pts : java.util.Arrays.copyOf(pts, count);
    }
}
