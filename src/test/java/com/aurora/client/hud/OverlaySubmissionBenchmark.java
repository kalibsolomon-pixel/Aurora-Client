package com.aurora.client.hud;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** CPU submission only. Set AURORA_OVERLAY_BENCHMARK=1 and run :test --tests '*OverlaySubmissionBenchmark' --rerun --info. */
@EnabledIfEnvironmentVariable(named = "AURORA_OVERLAY_BENCHMARK", matches = "1")
class OverlaySubmissionBenchmark {
    private static final int BATCH = 64, WARMUP = 8000, SAMPLES = 3000;
    private static final Vec3 CAMERA = new Vec3(12345.67, 68.42, -9876.54);
    private final Matrix4f pose = new Matrix4f();
    private final BlockPos[] targets = new BlockPos[BATCH];

    @Test
    void measureOverlays() throws Exception {
        for (int i = 0; i < BATCH; i++) {
            targets[i] = new BlockPos(12345 + i % 7 - 3, 67 + i / 7 % 4, -9877 + i / 28);
        }
        hitboxes("near", 3, false);
        hitboxes("near+eye", 3, true);
        hitboxes("far+eye", 24, true);
        var cube = new BlockOverlayRenderer();
        cube.cacheGeometry(Shapes.block(), true, true);
        var stair = new BlockOverlayRenderer();
        stair.cacheGeometry(Shapes.or(Shapes.box(0, 0, 0, 1, .5, 1),
                Shapes.box(0, .5, .5, 1, 1, 1)), true, true);
        blocks("cube", cube, 24, 144);
        blocks("stair", stair, 56, 216);
        pose.translate(.125f, -.25f, .375f).rotateY(.42f).rotateX(-.27f);
        hitboxes("rotated+eye", 3, true);
        blocks("rotated-cube", cube, 24, 144);
    }

    private void hitboxes(String name, int distance, boolean eye) throws Exception {
        int vertices = (distance < 16 ? 112 : 48) + (eye ? (distance < 16 ? 48 : 16) : 0);
        measure(name, 0, vertices, (fill, line, i) -> {
            var pos = targets[i];
            double x = pos.getX(), y = pos.getY(), z = pos.getZ() + distance;
            int color = 0xff55ccff + i;
            WorldLineRenderer.drawBoxOutline(line, pose, CAMERA, x, y, z, x + .6, y + 1.8, z + .6, color, 2, true);
            if (eye) WorldLineRenderer.drawHorizontalRect(line, pose, CAMERA, x, x + .6, y + 1.62, z, z + .6, color, 2, true);
        });
    }

    private void blocks(String name, BlockOverlayRenderer block, int faces, int edges) throws Exception {
        Submission draw = (fill, line, i) -> {
            if (fill != null) block.drawFill(fill, pose, CAMERA, targets[i], 0x4455ccff + i);
            if (line != null) block.drawOutline(line, pose, CAMERA, targets[i], 0xee55ccff + i, 2.5f, true);
        };
        measure(name + "-both", faces, edges, draw);
        measure(name + "-fill", faces, 0, draw);
        measure(name + "-outline", 0, edges, draw);
    }

    @FunctionalInterface
    private interface Submission {
        void draw(VertexConsumer fill, VertexConsumer line, int index);
    }

    private static void measure(String name, int fillCount, int lineCount, Submission draw) throws Exception {
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        long[] times = new long[SAMPLES];
        long allocated = 0;
        try (var lines = new ByteBufferBuilder(BATCH * 6144);
             var fills = new ByteBufferBuilder(BATCH * 1024)) {
            for (int sample = -WARMUP; sample < SAMPLES; sample++) {
                BufferBuilder fill = fillCount == 0 ? null : OverlayVerticesTest.builder(fills, false);
                BufferBuilder line = lineCount == 0 ? null : OverlayVerticesTest.builder(lines, true);
                long before = bean.getThreadAllocatedBytes(thread);
                long start = System.nanoTime();
                for (int i = 0; i < BATCH; i++) draw.draw(fill, line, i);
                long elapsed = System.nanoTime() - start;
                if (sample >= 0) {
                    times[sample] = elapsed;
                    allocated += bean.getThreadAllocatedBytes(thread) - before;
                }
                if (fill != null) verify(fill, fillCount);
                if (line != null) verify(line, lineCount);
            }
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "overlay %-24s p50 %.1f ns  p95 %.1f ns  %.1f B/op%n",
                name, (double) times[SAMPLES / 2] / BATCH, (double) times[SAMPLES * 95 / 100] / BATCH,
                (double) allocated / (BATCH * SAMPLES));
    }

    private static void verify(BufferBuilder buf, int expected) {
        try (var mesh = buf.buildOrThrow()) {
            assertEquals(expected * BATCH, mesh.drawState().vertexCount());
        }
    }
}
