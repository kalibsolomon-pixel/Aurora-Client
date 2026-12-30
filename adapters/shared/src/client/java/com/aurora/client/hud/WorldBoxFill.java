package com.aurora.client.hud;

import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class WorldBoxFill {
    private static final Vector3f VERTEX = new Vector3f();

    private WorldBoxFill() {}

    static void emitQuadVertex(VertexConsumer buf, Matrix4f m, float x, float y, float z, int argb) {
        Vector3f v = m.transformPosition(x, y, z, VERTEX);
        buf.addVertex(v.x, v.y, v.z).setColor(argb);
    }

    private static void quad(VertexConsumer buf, Matrix4f m,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz,
                             int argb) {
        emitQuadVertex(buf, m, ax, ay, az, argb);
        emitQuadVertex(buf, m, bx, by, bz, argb);
        emitQuadVertex(buf, m, cx, cy, cz, argb);
        emitQuadVertex(buf, m, dx, dy, dz, argb);
    }

    /** Debug quads are two-sided. Only submit near faces for a single layer of hitbox opacity. */
    static void draw(VertexConsumer buf, Matrix4f m,
                     float x1, float y1, float z1,
                     float x2, float y2, float z2,
                     int argb, boolean nearOnly) {
        // -Y / +Y
        if (!nearOnly || y1 > 0) quad(buf, m, x1, y1, z2, x2, y1, z2, x2, y1, z1, x1, y1, z1, argb);
        if (!nearOnly || y2 < 0) quad(buf, m, x1, y2, z1, x2, y2, z1, x2, y2, z2, x1, y2, z2, argb);
        // -Z / +Z
        if (!nearOnly || z1 > 0) quad(buf, m, x1, y1, z1, x2, y1, z1, x2, y2, z1, x1, y2, z1, argb);
        if (!nearOnly || z2 < 0) quad(buf, m, x2, y1, z2, x1, y1, z2, x1, y2, z2, x2, y2, z2, argb);
        // -X / +X
        if (!nearOnly || x1 > 0) quad(buf, m, x1, y1, z2, x1, y1, z1, x1, y2, z1, x1, y2, z2, argb);
        if (!nearOnly || x2 < 0) quad(buf, m, x2, y1, z1, x2, y1, z2, x2, y2, z2, x2, y2, z1, argb);
    }
}
