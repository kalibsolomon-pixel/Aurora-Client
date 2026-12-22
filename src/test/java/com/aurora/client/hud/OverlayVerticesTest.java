package com.aurora.client.hud;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class OverlayVerticesTest {
    // The topology enum moved twice between 26.1 and 26.4.
    static BufferBuilder builder(ByteBufferBuilder storage, boolean lines) throws ReflectiveOperationException {
        var ctor = BufferBuilder.class.getConstructors()[0];
        Object topology = Arrays.stream(ctor.getParameterTypes()[1].getEnumConstants())
                .filter(value -> ((Enum<?>) value).name().equals(lines ? "LINES" : "QUADS")).findFirst().orElseThrow();
        return (BufferBuilder) ctor.newInstance(storage, topology,
                lines ? DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH : DefaultVertexFormat.POSITION_COLOR);
    }

    @Test
    void fastPathActuallyRuns() throws Exception {
        try (var storage = new ByteBufferBuilder(32)) {
            var buf = builder(storage, true);
            var batch = OverlayVertices.lines(buf, 2, 0xff123456);
            var fallback = OverlayVertices.class.getDeclaredField("fallback");
            fallback.setAccessible(true);
            assertNull(fallback.get(batch));
            batch.line(new org.joml.Vector3f(), 1, 0, 0, 2);
            batch.line(new org.joml.Vector3f(1, 0, 0), 1, 0, 0, 2);
            try (var mesh = buf.buildOrThrow()) {
                assertEquals(4, mesh.drawState().vertexCount());
            }
        }
    }

    @Test
    void mixedWritesMatchVanillaIncludingPendingEndpointAndBufferGrowth() throws Exception {
        for (boolean lines : new boolean[]{false, true}) {
            for (boolean sdf : new boolean[]{false, true}) {
                assertArrayEquals(render(lines, sdf, true), render(lines, sdf, false));
            }
        }
    }

    private static byte[] render(boolean lines, boolean sdf, boolean wrap) throws Exception {
        try (var storage = new ByteBufferBuilder(32)) {
            BufferBuilder builder = builder(storage, lines);
            // Force the standard consumer route for the reference mesh.
            VertexConsumer buf = wrap ? (VertexConsumer) Proxy.newProxyInstance(
                    VertexConsumer.class.getClassLoader(), new Class<?>[]{VertexConsumer.class},
                    (proxy, method, args) -> method.invoke(builder, args)) : builder;
            var overlay = new BlockOverlayRenderer();
            var shape = Shapes.or(Shapes.box(0, 0, 0, 1, .5, 1), Shapes.box(0, .5, .5, 1, 1, 1));
            overlay.cacheGeometry(shape, lines, !lines);
            var model = new Matrix4f().rotateY(.45f).rotateX(-.16f);
            var camera = new Vec3(25000000.625, 64.125, -3000000.375);
            var pos = new BlockPos(25000001, 65, -3000000);
            int color = 0x7fa17d2e;
            if (lines) {
                WorldLineRenderer.drawBoxOutline(buf, model, camera, pos.getX(), 65, pos.getZ(),
                        pos.getX() + .6, 66.8, pos.getZ() + .6, color, 3.5f, sdf);
                builder.addVertex(1, 2, 3).setColor(color).setNormal(0, 1, 0).setLineWidth(1);
                WorldLineRenderer.drawHorizontalRect(buf, model, camera, 1, 2, 3, 4, 4, color, 1, sdf);
                WorldLineRenderer.drawBoxOutline(buf, model, camera, 1, 2, 3, 1, 4, 5, color, 1, sdf);
                WorldLineRenderer.drawLine(buf, model, camera, 2, 4, 6, 8, 1, 0, color, 2, sdf);
                if (wrap) {
                    shape.forAllEdges((x1, y1, z1, x2, y2, z2) -> WorldLineRenderer.drawLine(buf, model, camera,
                            pos.getX() + x1, pos.getY() + y1, pos.getZ() + z1,
                            pos.getX() + x2, pos.getY() + y2, pos.getZ() + z2, color, 2.5f, sdf));
                } else {
                    overlay.drawOutline(buf, model, camera, pos, color, 2.5f, sdf);
                }
            } else {
                overlay.drawFill(buf, model, camera, pos, color);
                for (int i = 0; i < 4; i++) builder.addVertex(i, 2, 3).setColor(color);
                overlay.drawFill(buf, model.identity(), camera, pos, ~color);
                overlay.cacheGeometry(Shapes.box(.1, .2, .3, .7, .8, .9), false, true);
                overlay.drawFill(buf, model, camera, pos, color);
                overlay.drawFill(buf, model.translate(.125f, -.25f, .375f).rotateY(.42f).rotateX(-.27f),
                        camera, pos, ~color);
                overlay.cacheGeometry(Shapes.block(), false, true);
                overlay.drawFill(buf, model.rotateZ(.72f).scale(-.5f, 1.3f, .85f), camera, pos, color);
                overlay.cacheGeometry(Shapes.box(0, 0, 0, 1, .5, 1), false, true);
                overlay.drawFill(buf, model, camera, pos, color);
                overlay.cacheGeometry(shape, false, true);
                overlay.drawFill(buf, model, camera, pos, color);
            }
            try (var mesh = builder.buildOrThrow()) {
                ByteBuffer bytes = mesh.vertexBuffer();
                int stride = lines ? (com.aurora.client.SourceTree.REMAPPED ? 23 : 24) : 16;
                assertEquals(mesh.drawState().vertexCount() * stride, bytes.remaining());
                byte[] copy = new byte[bytes.remaining()];
                bytes.get(copy);
                // Normal padding isn't initialized by vanilla.
                if (stride == 24) for (int i = 19; i < copy.length; i += stride) copy[i] = 0;
                return copy;
            }
        }
    }
}
