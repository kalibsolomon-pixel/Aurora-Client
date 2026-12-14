package com.aurora.client.hud;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix3x2f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CrosshairBatchTest {
    private record Vertex(float x, float y, int color) {}

    private static List<Vertex> vertices(CrosshairBatch batch, int color, boolean invert) {
        var pose = new Matrix3x2f().translate(12.5f, 4).scale(0.5f);
        var result = new ArrayList<Vertex>();
        float[] xy = new float[2];
        var out = (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
                new Class<?>[] {VertexConsumer.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "addVertexWith2DPose" -> {
                            assertSame(pose, args[0]);
                            xy[0] = (float) args[1];
                            xy[1] = (float) args[2];
                        }
                        case "setColor" -> result.add(new Vertex(xy[0], xy[1], (int) args[0]));
                        default -> fail(method.toString());
                    }
                    return proxy;
                });
        batch.emit(out, pose, color, invert);
        return result;
    }

    @Test void sharesGeometryAcrossTintsAndPreservesFillOrderAndCoverage() {
        var batch = new CrosshairBatch(List.of(new CrosshairRaster.Run(-4, -2, 3, 5, 128),
                new CrosshairRaster.Run(2, 3, 1, 1, 1)));
        int ink = 0x407f80ff;
        assertEquals(List.of(new Vertex(-1, 3, ink), new Vertex(-1, -2, ink),
                new Vertex(-4, -2, ink), new Vertex(-4, 3, ink)), vertices(batch, 0x7f7f80ff, false));
        var inverted = vertices(batch, 0xffffffff, true);
        assertEquals(8, inverted.size());
        assertEquals(new Vertex(-1, 3, 0xff808080), inverted.getFirst());
        assertEquals(new Vertex(2, 4, 0xff010101), inverted.getLast());
        assertTrue(vertices(batch, 0x00ffffff, true).isEmpty());
        assertTrue(vertices(new CrosshairBatch(List.of()), -1, false).isEmpty());
    }
}
