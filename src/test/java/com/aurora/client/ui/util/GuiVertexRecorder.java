package com.aurora.client.ui.util;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.joml.Matrix3x2f;

import static org.junit.jupiter.api.Assertions.*;

/** Capture untextured GUI vertices without starting a client or a graphics backend. */
public final class GuiVertexRecorder {
    private GuiVertexRecorder() {}

    public record Vertex(float x, float y, int ink) {}

    public static List<Vertex> record(Matrix3x2f pose, Consumer<VertexConsumer> emit) {
        var vertices = new ArrayList<Vertex>();
        float[] xy = new float[2];
        var out = (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
                new Class<?>[] {VertexConsumer.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "addVertexWith2DPose" -> {
                            assertSame(pose, args[0]);
                            xy[0] = (float) args[1];
                            xy[1] = (float) args[2];
                        }
                        case "setColor" -> vertices.add(new Vertex(xy[0], xy[1], (int) args[0]));
                        default -> fail(method.toString());
                    }
                    return proxy;
                });

        emit.accept(out);
        return vertices;
    }
}
