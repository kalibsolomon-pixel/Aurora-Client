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
 * second, and each keyframe as a small box.
 */
final class MemoryPathPreview {
    private static final long STEP_MS = 100;
    private static final int PATH = 0xFF7AA2FF;
    private static final float WIDTH = 2f;

    private MemoryPathPreview() {}

    static void render(LevelRenderContext ctx) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.edits.camera.isEmpty() || s.mode == MemoryCamera.Mode.PATH || s.loading
                || MemoryExport.active()) return;
        Minecraft mc = Minecraft.getInstance();
        Camera cam = com.aurora.client.adapter.NativeUi.mainCamera(mc);
        PoseStack matrices = ctx.poseStack();
        if (cam == null || matrices == null) return;
        Vec3 camPos = cam.position();
        try (WorldGeometryBuffers consumers = WorldGeometryBuffers.begin(ctx)) {
            if (consumers == null) return;
            boolean sdf = WorldLineRenderer.sdfAvailable();
            VertexConsumer buf = WorldLineRenderer.getLineBuffer(consumers, sdf);
            Matrix4f model = matrices.last().pose();
            var keys = s.edits.camera;
            long from = keys.get(0).timeMs;
            long to = keys.get(keys.size() - 1).timeMs;
            MemoryCameraPath.Pose last = MemoryCameraPath.sample(keys, from);
            for (long t = from + STEP_MS; last != null && t <= to + STEP_MS; t += STEP_MS) {
                MemoryCameraPath.Pose next = MemoryCameraPath.sample(keys, Math.min(t, to));
                WorldLineRenderer.drawLine(buf, model, camPos, last.x(), last.y(), last.z(), next.x(), next.y(), next.z(), PATH, WIDTH, sdf);
                last = next;
            }
            for (MemoryEdits.CameraKeyframe k : keys) {
                AABB box = new AABB(k.x - 0.15, k.y - 0.15, k.z - 0.15, k.x + 0.15, k.y + 0.15, k.z + 0.15);
                WorldLineRenderer.drawBoxOutline(buf, model, camPos, box, 1f, 0.82f, 0.29f, 1f, WIDTH, sdf);
            }
        }
    }
}
