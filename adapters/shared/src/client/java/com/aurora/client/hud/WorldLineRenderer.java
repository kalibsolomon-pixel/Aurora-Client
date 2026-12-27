package com.aurora.client.hud;

import com.aurora.client.compat.EphemeraBridge;
import com.aurora.client.render.ShaderPackState;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static org.joml.Math.fma;

/**
 * Shared world-space line rendering utility used by both {@link HitboxRenderer}
 * and {@link BlockOverlayRenderer}.
 *
 * <p>In Minecraft 1.21.11, Mojang introduced per-vertex line width via
 * {@link VertexConsumer#setLineWidth(float)} on the {@code lines()} render
 * type. This uses a GPU-side line expansion shader — not {@code GL_LINE_WIDTH}
 * — so the old "modern OpenGL caps line width at 1px" limitation no longer
 * applies. Thick, clean wireframe lines render correctly on all GPUs.
 *
 * <p>The rendering pattern mirrors vanilla's {@code ShapeRenderer.renderShape}:
 * for each line segment, two vertices are emitted with position, color, a
 * normalized direction normal, and the per-vertex line width. The GPU shader
 * expands each line segment to the requested pixel width perpendicular to the
 * view direction.
 *
 * <h3>Camera-relative double precision (critical fix)</h3>
 * World coordinates (e.g. x=12500.5) lose precision when cast directly to
 * {@code float}, which only has ~7 significant digits. At 10000 blocks from
 * spawn, precision drops to ~1mm; at 50000 blocks, to ~4mm. This causes
 * visible jitter, misaligned outlines, and "block outline doesn't conform
 * to block" artifacts — the classic "works near spawn, breaks far away" bug.
 *
 * <p>The fix mirrors vanilla {@code LevelEntityDirectRenderer} and
 * {@code ShapeRenderer}: the camera position is subtracted in {@code double}
 * precision <i>before</i> casting to {@code float}. The resulting float is a
 * small camera-relative offset (typically < 1000 blocks) that retains full
 * sub-millimeter precision regardless of distance from the world origin.
 *
 * <p><b>Important:</b> the {@link Matrix4f} passed in must NOT be pre-translated
 * by the camera position. Callers must pass the raw model-view matrix (with
 * identity translation in the world-space portion), and the camera position
 * separately, so all position data goes through the double-precision subtraction
 * in {@code drawLineRelative}.
 *
 * <h3>See-through mode</h3>
 * When {@code seeThrough} is true, lines are drawn to the
 * {@link RenderTypes#linesTranslucent()} buffer instead of {@link RenderTypes#lines()}.
 * Combined with disabling depth test around the flush, this gives the signature
 * Lunar/NoRisk look where the full hitbox wireframe is visible through the
 * entity model. When false, standard depth-tested lines are used so edges
 * behind geometry are properly occluded.
 */
public final class WorldLineRenderer {

    private WorldLineRenderer() {}

    /**
     * Draws a single world-space line segment using camera-relative double
     * precision. This is the core method that prevents float-precision jitter
     * at large world coordinates.
     *
     * @param buf        the line-mode VertexConsumer (from {@code RenderTypes.lines()})
     * @param m          the raw model-view matrix (NOT pre-translated by camera)
     * @param camPos     the camera position (world space)
     * @param x1 y1 z1   start point (world space)
     * @param x2 y2 z2   end point (world space)
     * @param r g b a    color components [0..1]
     * @param width      line width in pixels
     */
    public static void drawLine(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                double x1, double y1, double z1,
                                double x2, double y2, double z2,
                                float r, float g, float b, float a,
                                float width) {
        drawLine(buf, m, camPos, x1, y1, z1, x2, y2, z2, r, g, b, a, width, false);
    }

    /**
     * As above; with {@code sdf} the buffer must come from
     * {@link #getLineBuffer(WorldGeometryBuffers, boolean)} with SDF on, and
     * each end also gets a round cap so box corners join cleanly.
     */
    public static void drawLine(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                double x1, double y1, double z1,
                                double x2, double y2, double z2,
                                float r, float g, float b, float a,
                                float width, boolean sdf) {
        if (EphemeraBridge.writeLine(buf, m, camPos, x1, y1, z1, x2, y2, z2, r, g, b, a, width, sdf)) {
            return;
        }
        drawLinePacked(buf, m, camPos, x1, y1, z1, x2, y2, z2, argb(r, g, b, a), width, sdf);
    }

    /** Packed ARGB overload avoiding float-to-int-to-float round-trips on hot paths. */
    public static void drawLine(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                double x1, double y1, double z1,
                                double x2, double y2, double z2,
                                int argb, float width, boolean sdf) {
        if (EphemeraBridge.isLoaded() && EphemeraBridge.writeLine(buf, m, camPos, x1, y1, z1, x2, y2, z2,
                ((argb >> 16) & 0xFF) / 255f, ((argb >> 8) & 0xFF) / 255f,
                (argb & 0xFF) / 255f, ((argb >>> 24) & 0xFF) / 255f, width, sdf)) {
            return;
        }
        drawLinePacked(buf, m, camPos, x1, y1, z1, x2, y2, z2, argb, width, sdf);
    }

    private static void drawLinePacked(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                       double x1, double y1, double z1,
                                       double x2, double y2, double z2,
                                       int argb, float width, boolean sdf) {
        // Normalized direction of the line segment — the GPU shader uses this
        // to expand the line perpendicular to both the direction and the view.
        double dx = x2 - x1;
        double dy = y2 - y1;
        double dz = z2 - z1;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6) return; // degenerate
        float nx = (float) (dx / len);
        float ny = (float) (dy / len);
        float nz = (float) (dz / len);

        long ptr = OverlayVertices.reserveLines(buf, sdf ? 6 : 2);
        if (ptr != 0L) {
            if (sdf) width = Math.min(width, SDF_ROLE - 1f);
            float rx1 = (float) (x1 - camPos.x), ry1 = (float) (y1 - camPos.y), rz1 = (float) (z1 - camPos.z);
            float rx2 = (float) (x2 - camPos.x), ry2 = (float) (y2 - camPos.y), rz2 = (float) (z2 - camPos.z);
            float p1x, p1y, p1z, p2x, p2y, p2z;
            if ((m.properties() & Matrix4f.PROPERTY_IDENTITY) != 0) {
                p1x = rx1; p1y = ry1; p1z = rz1;
                p2x = rx2; p2y = ry2; p2z = rz2;
            } else {
                float m00 = m.m00(), m01 = m.m01(), m02 = m.m02();
                float m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
                float m20 = m.m20(), m21 = m.m21(), m22 = m.m22();
                float m30 = m.m30(), m31 = m.m31(), m32 = m.m32();
                p1x = fma(m00, rx1, fma(m10, ry1, fma(m20, rz1, m30)));
                p1y = fma(m01, rx1, fma(m11, ry1, fma(m21, rz1, m31)));
                p1z = fma(m02, rx1, fma(m12, ry1, fma(m22, rz1, m32)));
                p2x = fma(m00, rx2, fma(m10, ry2, fma(m20, rz2, m30)));
                p2y = fma(m01, rx2, fma(m11, ry2, fma(m21, rz2, m31)));
                p2z = fma(m02, rx2, fma(m12, ry2, fma(m22, rz2, m32)));
            }
            int abgr = OverlayVertices.toAbgr(argb);
            int normal = OverlayVertices.packNormal(nx, ny, nz);
            if (sdf) {
                OverlayVertices.putSdfSeg(ptr, p1x, p1y, p1z, p2x, p2y, p2z, abgr, normal,
                        width, width + SDF_ROLE, width + 2 * SDF_ROLE, true);
            } else {
                OverlayVertices.putSegLast(ptr, p1x, p1y, p1z, p2x, p2y, p2z, abgr, normal, width);
            }
            return;
        }
        segment(OverlayVertices.lines(buf, sdf ? 6 : 2, argb), m, camPos,
                x1, y1, z1, x2, y2, z2, nx, ny, nz, width, sdf);
    }

    /** Reused pre-packed (xy, za) unique-vertex scratch for cached VoxelShape edges (render thread only). */
    private static long[] EDGE_PACKED = new long[64 * 2];

    /**
     * Indexed VoxelShape edges: transforms each unique vertex of the cached shape once, packs
     * its (x, y) and (z, abgr) 64-bit words once, and emits every edge with its precomputed axis normal.
     */
    static void drawBlockEdgesIndexed(VertexConsumer buf, Matrix4f m, Vec3 camera, double x, double y, double z,
                                      double[] uniqueCoords, int uniqueCount, int[] edgeData, int edgeCount,
                                      double[] rawEdges, int argb, float width, boolean sdf) {
        if (edgeCount <= 0) return;
        long ptr = OverlayVertices.reserveLines(buf, edgeCount * (sdf ? 6 : 2));
        if (ptr == 0L) {
            drawBlockEdges(buf, m, camera, x, y, z, rawEdges, argb, width, sdf);
            return;
        }
        if (sdf) width = Math.min(width, SDF_ROLE - 1f);
        int abgr = OverlayVertices.toAbgr(argb);
        int needed = uniqueCount * 2;
        long[] packed = EDGE_PACKED;
        if (packed.length < needed) EDGE_PACKED = packed = new long[needed];
        double camX = camera.x, camY = camera.y, camZ = camera.z;
        if ((m.properties() & Matrix4f.PROPERTY_IDENTITY) != 0) {
            for (int u = 0, ci = 0, pi = 0; u < uniqueCount; u++, ci += 3, pi += 2) {
                float rx = (float) ((x + uniqueCoords[ci])     - camX);
                float ry = (float) ((y + uniqueCoords[ci + 1]) - camY);
                float rz = (float) ((z + uniqueCoords[ci + 2]) - camZ);
                packed[pi]     = OverlayVertices.packXY(rx, ry);
                packed[pi + 1] = OverlayVertices.packZA(rz, abgr);
            }
        } else {
            float m00 = m.m00(), m01 = m.m01(), m02 = m.m02();
            float m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
            float m20 = m.m20(), m21 = m.m21(), m22 = m.m22();
            float m30 = m.m30(), m31 = m.m31(), m32 = m.m32();
            for (int u = 0, ci = 0, pi = 0; u < uniqueCount; u++, ci += 3, pi += 2) {
                float rx = (float) ((x + uniqueCoords[ci])     - camX);
                float ry = (float) ((y + uniqueCoords[ci + 1]) - camY);
                float rz = (float) ((z + uniqueCoords[ci + 2]) - camZ);
                float px = fma(m00, rx, fma(m10, ry, fma(m20, rz, m30)));
                float py = fma(m01, rx, fma(m11, ry, fma(m21, rz, m31)));
                float pz = fma(m02, rx, fma(m12, ry, fma(m22, rz, m32)));
                packed[pi]     = OverlayVertices.packXY(px, py);
                packed[pi + 1] = OverlayVertices.packZA(pz, abgr);
            }
        }
        int lastIdx = (edgeCount - 1) * 3;
        if (sdf) {
            float r1 = width + SDF_ROLE, r2 = width + 2 * SDF_ROLE;
            long wBits = (long) Float.floatToRawIntBits(width) << 32;
            long r1Bits = (long) Float.floatToRawIntBits(r1) << 32;
            long r2Bits = (long) Float.floatToRawIntBits(r2) << 32;
            for (int e = 0; e <= lastIdx; e += 3) {
                int i1 = edgeData[e], i2 = edgeData[e + 1], norm = edgeData[e + 2];
                long normL = norm & 0xFFFFFFFFL;
                ptr = OverlayVertices.putSdfSegPacked(ptr,
                        packed[i1], packed[i1 + 1], packed[i2], packed[i2 + 1],
                        norm, width, r1, r2, normL | wBits, normL | r1Bits, normL | r2Bits, e == lastIdx);
            }
        } else {
            long wBits = (long) Float.floatToRawIntBits(width) << 32;
            for (int e = 0; e < lastIdx; e += 3) {
                int i1 = edgeData[e], i2 = edgeData[e + 1], norm = edgeData[e + 2];
                ptr = OverlayVertices.putSegPacked2(ptr,
                        packed[i1], packed[i1 + 1], packed[i2], packed[i2 + 1],
                        norm, width, (norm & 0xFFFFFFFFL) | wBits);
            }
            int i1 = edgeData[lastIdx], i2 = edgeData[lastIdx + 1], norm = edgeData[lastIdx + 2];
            OverlayVertices.putSegPackedLast(ptr,
                    packed[i1], packed[i1 + 1], packed[i2], packed[i2 + 1],
                    norm, width, (norm & 0xFFFFFFFFL) | wBits);
        }
    }

    /** VoxelShape edges run along a single axis. Keep each edge's original caps and blending order. */
    static void drawBlockEdges(VertexConsumer buf, Matrix4f m, Vec3 camera, double x, double y, double z,
                               double[] edges, int argb, float width, boolean sdf) {
        OverlayVertices batch = OverlayVertices.lines(buf, edges.length / 6 * (sdf ? 6 : 2), argb);
        for (int i = 0; i < edges.length; i += 6) {
            double x1 = x + edges[i], y1 = y + edges[i + 1], z1 = z + edges[i + 2];
            double x2 = x + edges[i + 3], y2 = y + edges[i + 4], z2 = z + edges[i + 5];
            segment(batch, m, camera, x1, y1, z1, x2, y2, z2,
                    (float) Math.signum(x2 - x1), (float) Math.signum(y2 - y1), (float) Math.signum(z2 - z1),
                    width, sdf);
        }
    }

    private static void segment(OverlayVertices batch, Matrix4f m, Vec3 camera,
                                double x1, double y1, double z1, double x2, double y2, double z2,
                                float nx, float ny, float nz, float width, boolean sdf) {
        if (sdf) width = Math.min(width, SDF_ROLE - 1f);
        // Keep the camera subtraction in double precision before transforming each end once.
        Vector3f p1 = m.transformPosition((float) (x1 - camera.x), (float) (y1 - camera.y), (float) (z1 - camera.z), END_A);
        Vector3f p2 = m.transformPosition((float) (x2 - camera.x), (float) (y2 - camera.y), (float) (z2 - camera.z), END_B);
        batch.line(p1, nx, ny, nz, width);
        batch.line(p2, nx, ny, nz, width);
        if (sdf) {
            // Zero-length segments at each end; the shader pushes the second
            // vertex outward (role 1 back, role 2 forward) into a half disc.
            batch.line(p1, nx, ny, nz, width);
            batch.line(p1, nx, ny, nz, width + SDF_ROLE);
            batch.line(p2, nx, ny, nz, width);
            batch.line(p2, nx, ny, nz, width + 2 * SDF_ROLE);
        }
    }

    /**
     * Draws a horizontal axis-aligned rectangle at height {@code y}: transforms
     * its 4 corners once with constant axis normals (no {@code Math.sqrt}).
     */
    public static void drawHorizontalRect(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                          double minX, double maxX, double y,
                                          double minZ, double maxZ,
                                          int argb, float width, boolean sdf) {
        if (EphemeraBridge.isLoaded()) {
            boolean cap = sdf;
            if (cap) {
                double mx = (minX + maxX) * 0.5 - camPos.x, my = y - camPos.y, mz = (minZ + maxZ) * 0.5 - camPos.z;
                cap = mx * mx + my * my + mz * mz <= CAP_DISTANCE * CAP_DISTANCE;
            }
            float a = ((argb >>> 24) & 0xFF) / 255f;
            float r = ((argb >> 16) & 0xFF) / 255f;
            float g = ((argb >> 8) & 0xFF) / 255f;
            float b = (argb & 0xFF) / 255f;
            drawLine(buf, m, camPos, minX, y, minZ, maxX, y, minZ, r, g, b, a, width, cap);
            drawLine(buf, m, camPos, maxX, y, minZ, maxX, y, maxZ, r, g, b, a, width, cap);
            drawLine(buf, m, camPos, maxX, y, maxZ, minX, y, maxZ, r, g, b, a, width, cap);
            drawLine(buf, m, camPos, minX, y, maxZ, minX, y, minZ, r, g, b, a, width, cap);
            return;
        }
        if (sdf) width = Math.min(width, SDF_ROLE - 1f);
        double camX = camPos.x, camY = camPos.y, camZ = camPos.z;
        float sx = Math.signum((float) (maxX - minX));
        float sz = Math.signum((float) (maxZ - minZ));
        int axes = (sx != 0 ? 1 : 0) + (sz != 0 ? 1 : 0);
        if (axes == 0) return;
        boolean caps = sdf && near((minX + maxX) * 0.5 - camX, y - camY, (minZ + maxZ) * 0.5 - camZ);
        if (axes == 2) {
            long ptr = OverlayVertices.reserveLines(buf, 8 + (caps ? 16 : 0));
            if (ptr != 0L) {
                emitHorizontalRectFast(ptr, m, camX, camY, camZ, minX, maxX, y, minZ, maxZ,
                        sx, sz, OverlayVertices.toAbgr(argb), width, caps, true);
                return;
            }
        }
        float rx1 = (float) (minX - camX), rx2 = (float) (maxX - camX);
        float ry = (float) (y - camY);
        float rz1 = (float) (minZ - camZ), rz2 = (float) (maxZ - camZ);
        Vector3f c0 = m.transformPosition(rx1, ry, rz1, CORNERS[0]);
        Vector3f c1 = m.transformPosition(rx2, ry, rz1, CORNERS[1]);
        Vector3f c2 = m.transformPosition(rx2, ry, rz2, CORNERS[2]);
        Vector3f c3 = m.transformPosition(rx1, ry, rz2, CORNERS[3]);
        OverlayVertices batch = OverlayVertices.lines(buf, axes * 4 + (caps ? 16 : 0), argb);
        if (sx != 0) {
            batch.line(c0, sx, 0, 0, width);
            batch.line(c1, sx, 0, 0, width);
            batch.line(c2, -sx, 0, 0, width);
            batch.line(c3, -sx, 0, 0, width);
        }
        if (sz != 0) {
            batch.line(c1, 0, 0, sz, width);
            batch.line(c2, 0, 0, sz, width);
            batch.line(c3, 0, 0, -sz, width);
            batch.line(c0, 0, 0, -sz, width);
        }
        if (caps) {
            float cx = sx != 0 ? sx : 0, cz = sx != 0 ? 0 : sz;
            for (int i = 0; i < 4; i++) {
                Vector3f c = CORNERS[i];
                batch.line(c, cx, 0, cz, width);
                batch.line(c, cx, 0, cz, width + SDF_ROLE);
                batch.line(c, cx, 0, cz, width);
                batch.line(c, cx, 0, cz, width + 2 * SDF_ROLE);
            }
        }
    }

    private static long emitHorizontalRectFast(long ptr, Matrix4f m, double camX, double camY, double camZ,
                                               double minX, double maxX, double y, double minZ, double maxZ,
                                               float sx, float sz, int abgr, float width, boolean caps, boolean endReservation) {
        float rx1 = (float) (minX - camX), rx2 = (float) (maxX - camX);
        float ry = (float) (y - camY);
        float rz1 = (float) (minZ - camZ), rz2 = (float) (maxZ - camZ);
        int nxP = sx > 0 ? OverlayVertices.NORM_POS_X : OverlayVertices.NORM_NEG_X;
        int nxN = sx > 0 ? OverlayVertices.NORM_NEG_X : OverlayVertices.NORM_POS_X;
        int nzP = sz > 0 ? OverlayVertices.NORM_POS_Z : OverlayVertices.NORM_NEG_Z;
        int nzN = sz > 0 ? OverlayVertices.NORM_NEG_Z : OverlayVertices.NORM_POS_Z;
        long xy0, za0, xy1, za1, xy2, za2, xy3, za3;
        if ((m.properties() & Matrix4f.PROPERTY_IDENTITY) != 0) {
            xy0 = OverlayVertices.packXY(rx1, ry);
            xy1 = OverlayVertices.packXY(rx2, ry);
            xy2 = xy1;
            xy3 = xy0;
            za0 = za1 = OverlayVertices.packZA(rz1, abgr);
            za2 = za3 = OverlayVertices.packZA(rz2, abgr);
        } else {
            float m00 = m.m00(), m01 = m.m01(), m02 = m.m02();
            float m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
            float m20 = m.m20(), m21 = m.m21(), m22 = m.m22();
            float m30 = m.m30(), m31 = m.m31(), m32 = m.m32();
            float u1 = fma(m10, ry, fma(m20, rz1, m30));
            float v1 = fma(m11, ry, fma(m21, rz1, m31));
            float w1 = fma(m12, ry, fma(m22, rz1, m32));
            float u2 = fma(m10, ry, fma(m20, rz2, m30));
            float v2 = fma(m11, ry, fma(m21, rz2, m31));
            float w2 = fma(m12, ry, fma(m22, rz2, m32));
            xy0 = OverlayVertices.packXY(fma(m00, rx1, u1), fma(m01, rx1, v1)); za0 = OverlayVertices.packZA(fma(m02, rx1, w1), abgr);
            xy1 = OverlayVertices.packXY(fma(m00, rx2, u1), fma(m01, rx2, v1)); za1 = OverlayVertices.packZA(fma(m02, rx2, w1), abgr);
            xy2 = OverlayVertices.packXY(fma(m00, rx2, u2), fma(m01, rx2, v2)); za2 = OverlayVertices.packZA(fma(m02, rx2, w2), abgr);
            xy3 = OverlayVertices.packXY(fma(m00, rx1, u2), fma(m01, rx1, v2)); za3 = OverlayVertices.packZA(fma(m02, rx1, w2), abgr);
        }
        long nwxP = OverlayVertices.packNW(nxP, width);
        long nwxN = OverlayVertices.packNW(nxN, width);
        long nwzP = OverlayVertices.packNW(nzP, width);
        long nwzN = OverlayVertices.packNW(nzN, width);
        ptr = OverlayVertices.putSegPacked2(ptr, xy0, za0, xy1, za1, nxP, width, nwxP);
        ptr = OverlayVertices.putSegPacked2(ptr, xy2, za2, xy3, za3, nxN, width, nwxN);
        ptr = OverlayVertices.putSegPacked2(ptr, xy1, za1, xy2, za2, nzP, width, nwzP);
        if (!caps) {
            if (endReservation) {
                OverlayVertices.putSegPackedLast(ptr, xy3, za3, xy0, za0, nzN, width, nwzN);
                return 0L;
            }
            return OverlayVertices.putSegPacked2(ptr, xy3, za3, xy0, za0, nzN, width, nwzN);
        }
        ptr = OverlayVertices.putSegPacked2(ptr, xy3, za3, xy0, za0, nzN, width, nwzN);
        float r1 = width + SDF_ROLE, r2 = width + 2 * SDF_ROLE;
        long nwxP1 = OverlayVertices.packNW(nxP, r1);
        long nwxP2 = OverlayVertices.packNW(nxP, r2);
        ptr = OverlayVertices.putCapPacked(ptr, xy0, za0, nxP, width, r1, r2, nwxP, nwxP1, nwxP2, false);
        ptr = OverlayVertices.putCapPacked(ptr, xy1, za1, nxP, width, r1, r2, nwxP, nwxP1, nwxP2, false);
        ptr = OverlayVertices.putCapPacked(ptr, xy2, za2, nxP, width, r1, r2, nwxP, nwxP1, nwxP2, false);
        return OverlayVertices.putCapPacked(ptr, xy3, za3, nxP, width, r1, r2, nwxP, nwxP1, nwxP2, endReservation);
    }

    /** Blocks beyond which SDF box corners are drawn without round caps. */
    private static final double CAP_DISTANCE = 16.0;

    /** Role step packed above the width in the SDF shader's LineWidth attribute. */
    private static final float SDF_ROLE = 1024f;

    /** Reused transformed positions; world lines are drawn on the render thread only. */
    private static final Vector3f END_A = new Vector3f(), END_B = new Vector3f();
    private static final Vector3f[] CORNERS = new Vector3f[8];
    static {
        for (int i = 0; i < CORNERS.length; i++) CORNERS[i] = new Vector3f();
    }

    /**
     * Packs the colour once per line or box, byte for byte what
     * {@code setColor(float, float, float, float)} would write on every vertex.
     */
    private static int argb(float r, float g, float b, float a) {
        return ((int) (a * 255.0F) & 0xFF) << 24 | ((int) (r * 255.0F) & 0xFF) << 16
                | ((int) (g * 255.0F) & 0xFF) << 8 | ((int) (b * 255.0F) & 0xFF);
    }

    private static boolean near(double x, double y, double z) {
        return x * x + y * y + z * z <= CAP_DISTANCE * CAP_DISTANCE;
    }

    /**
     * Draws a wireframe box: each of the 8 corners is transformed once and the
     * 12 axis-aligned edges use constant axis normals (no {@code Math.sqrt}).
     * With {@code sdf}, corners within {@link #CAP_DISTANCE} also get one full
     * round cap (back + forward half discs).
     */
    private static void drawBoxPacked(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                      double x1, double y1, double z1,
                                      double x2, double y2, double z2,
                                      int argb, float width, boolean sdf) {
        if (sdf) width = Math.min(width, SDF_ROLE - 1f);
        double camX = camPos.x, camY = camPos.y, camZ = camPos.z;
        float sx = Math.signum((float) (x2 - x1)), sy = Math.signum((float) (y2 - y1)), sz = Math.signum((float) (z2 - z1));
        int axes = (sx != 0 ? 1 : 0) + (sy != 0 ? 1 : 0) + (sz != 0 ? 1 : 0);
        if (axes == 0) return;
        boolean caps = sdf && near((x1 + x2) * 0.5 - camX, (y1 + y2) * 0.5 - camY, (z1 + z2) * 0.5 - camZ);
        if (axes == 3) {
            long ptr = OverlayVertices.reserveLines(buf, 24 + (caps ? 32 : 0));
            if (ptr != 0L) {
                emitBoxFast(ptr, m, camX, camY, camZ, x1, y1, z1, x2, y2, z2,
                        sx, sy, sz, OverlayVertices.toAbgr(argb), width, caps, true);
                return;
            }
        }
        float rx1 = (float) (x1 - camX), rx2 = (float) (x2 - camX);
        float ry1 = (float) (y1 - camY), ry2 = (float) (y2 - camY);
        float rz1 = (float) (z1 - camZ), rz2 = (float) (z2 - camZ);
        m.transformPosition(rx1, ry1, rz1, CORNERS[0]);
        m.transformPosition(rx2, ry1, rz1, CORNERS[1]);
        m.transformPosition(rx1, ry2, rz1, CORNERS[2]);
        m.transformPosition(rx2, ry2, rz1, CORNERS[3]);
        m.transformPosition(rx1, ry1, rz2, CORNERS[4]);
        m.transformPosition(rx2, ry1, rz2, CORNERS[5]);
        m.transformPosition(rx1, ry2, rz2, CORNERS[6]);
        m.transformPosition(rx2, ry2, rz2, CORNERS[7]);
        // Edges along each axis: corner i to the corner differing in that axis' bit.
        OverlayVertices batch = OverlayVertices.lines(buf, axes * 8 + (caps ? 32 : 0), argb);
        for (int i = 0; i < 8; i++) {
            if ((i & 1) == 0 && sx != 0) {
                batch.line(CORNERS[i], sx, 0, 0, width);
                batch.line(CORNERS[i | 1], sx, 0, 0, width);
            }
            if ((i & 2) == 0 && sy != 0) {
                batch.line(CORNERS[i], 0, sy, 0, width);
                batch.line(CORNERS[i | 2], 0, sy, 0, width);
            }
            if ((i & 4) == 0 && sz != 0) {
                batch.line(CORNERS[i], 0, 0, sz, width);
                batch.line(CORNERS[i | 4], 0, 0, sz, width);
            }
        }
        if (!caps) return;
        float cx = sx != 0 ? sx : 0, cy = sx != 0 ? 0 : (sy != 0 ? sy : 0), cz = (sx == 0 && sy == 0) ? sz : 0;
        for (Vector3f c : CORNERS) {
            batch.line(c, cx, cy, cz, width);
            batch.line(c, cx, cy, cz, width + SDF_ROLE);
            batch.line(c, cx, cy, cz, width);
            batch.line(c, cx, cy, cz, width + 2 * SDF_ROLE);
        }
    }

    private static long emitBoxFast(long ptr, Matrix4f m, double camX, double camY, double camZ,
                                    double x1, double y1, double z1, double x2, double y2, double z2,
                                    float sx, float sy, float sz, int abgr, float width, boolean caps, boolean endReservation) {
        float rx1 = (float) (x1 - camX), rx2 = (float) (x2 - camX);
        float ry1 = (float) (y1 - camY), ry2 = (float) (y2 - camY);
        float rz1 = (float) (z1 - camZ), rz2 = (float) (z2 - camZ);
        int nx = sx > 0 ? OverlayVertices.NORM_POS_X : OverlayVertices.NORM_NEG_X;
        int ny = sy > 0 ? OverlayVertices.NORM_POS_Y : OverlayVertices.NORM_NEG_Y;
        int nz = sz > 0 ? OverlayVertices.NORM_POS_Z : OverlayVertices.NORM_NEG_Z;
        long xy0, za0, xy1, za1, xy2, za2, xy3, za3, xy4, za4, xy5, za5, xy6, za6, xy7, za7;
        if ((m.properties() & Matrix4f.PROPERTY_IDENTITY) != 0) {
            xy0 = xy4 = OverlayVertices.packXY(rx1, ry1);
            xy1 = xy5 = OverlayVertices.packXY(rx2, ry1);
            xy2 = xy6 = OverlayVertices.packXY(rx1, ry2);
            xy3 = xy7 = OverlayVertices.packXY(rx2, ry2);
            za0 = za1 = za2 = za3 = OverlayVertices.packZA(rz1, abgr);
            za4 = za5 = za6 = za7 = OverlayVertices.packZA(rz2, abgr);
        } else {
            // Factored JOML transformPosition: share z-terms (2x) and (y,z)-terms (4x) across x1/x2.
            float m00 = m.m00(), m01 = m.m01(), m02 = m.m02();
            float m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
            float m20 = m.m20(), m21 = m.m21(), m22 = m.m22();
            float m30 = m.m30(), m31 = m.m31(), m32 = m.m32();
            float z1x = fma(m20, rz1, m30), z1y = fma(m21, rz1, m31), z1z = fma(m22, rz1, m32);
            float z2x = fma(m20, rz2, m30), z2y = fma(m21, rz2, m31), z2z = fma(m22, rz2, m32);
            float u0 = fma(m10, ry1, z1x), v0 = fma(m11, ry1, z1y), w0 = fma(m12, ry1, z1z);
            float u2 = fma(m10, ry2, z1x), v2 = fma(m11, ry2, z1y), w2 = fma(m12, ry2, z1z);
            float u4 = fma(m10, ry1, z2x), v4 = fma(m11, ry1, z2y), w4 = fma(m12, ry1, z2z);
            float u6 = fma(m10, ry2, z2x), v6 = fma(m11, ry2, z2y), w6 = fma(m12, ry2, z2z);
            xy0 = OverlayVertices.packXY(fma(m00, rx1, u0), fma(m01, rx1, v0)); za0 = OverlayVertices.packZA(fma(m02, rx1, w0), abgr);
            xy1 = OverlayVertices.packXY(fma(m00, rx2, u0), fma(m01, rx2, v0)); za1 = OverlayVertices.packZA(fma(m02, rx2, w0), abgr);
            xy2 = OverlayVertices.packXY(fma(m00, rx1, u2), fma(m01, rx1, v2)); za2 = OverlayVertices.packZA(fma(m02, rx1, w2), abgr);
            xy3 = OverlayVertices.packXY(fma(m00, rx2, u2), fma(m01, rx2, v2)); za3 = OverlayVertices.packZA(fma(m02, rx2, w2), abgr);
            xy4 = OverlayVertices.packXY(fma(m00, rx1, u4), fma(m01, rx1, v4)); za4 = OverlayVertices.packZA(fma(m02, rx1, w4), abgr);
            xy5 = OverlayVertices.packXY(fma(m00, rx2, u4), fma(m01, rx2, v4)); za5 = OverlayVertices.packZA(fma(m02, rx2, w4), abgr);
            xy6 = OverlayVertices.packXY(fma(m00, rx1, u6), fma(m01, rx1, v6)); za6 = OverlayVertices.packZA(fma(m02, rx1, w6), abgr);
            xy7 = OverlayVertices.packXY(fma(m00, rx2, u6), fma(m01, rx2, v6)); za7 = OverlayVertices.packZA(fma(m02, rx2, w6), abgr);
        }
        long nwx = OverlayVertices.packNW(nx, width);
        long nwy = OverlayVertices.packNW(ny, width);
        long nwz = OverlayVertices.packNW(nz, width);
        // Exact same edge order as the i = 0..7 bit-flip loop above.
        ptr = OverlayVertices.putSegPacked2(ptr, xy0, za0, xy1, za1, nx, width, nwx);
        ptr = OverlayVertices.putSegPacked2(ptr, xy0, za0, xy2, za2, ny, width, nwy);
        ptr = OverlayVertices.putSegPacked2(ptr, xy0, za0, xy4, za4, nz, width, nwz);
        ptr = OverlayVertices.putSegPacked2(ptr, xy1, za1, xy3, za3, ny, width, nwy);
        ptr = OverlayVertices.putSegPacked2(ptr, xy1, za1, xy5, za5, nz, width, nwz);
        ptr = OverlayVertices.putSegPacked2(ptr, xy2, za2, xy3, za3, nx, width, nwx);
        ptr = OverlayVertices.putSegPacked2(ptr, xy2, za2, xy6, za6, nz, width, nwz);
        ptr = OverlayVertices.putSegPacked2(ptr, xy3, za3, xy7, za7, nz, width, nwz);
        ptr = OverlayVertices.putSegPacked2(ptr, xy4, za4, xy5, za5, nx, width, nwx);
        ptr = OverlayVertices.putSegPacked2(ptr, xy4, za4, xy6, za6, ny, width, nwy);
        ptr = OverlayVertices.putSegPacked2(ptr, xy5, za5, xy7, za7, ny, width, nwy);
        if (!caps) {
            if (endReservation) {
                OverlayVertices.putSegPackedLast(ptr, xy6, za6, xy7, za7, nx, width, nwx);
                return 0L;
            }
            return OverlayVertices.putSegPacked2(ptr, xy6, za6, xy7, za7, nx, width, nwx);
        }
        ptr = OverlayVertices.putSegPacked2(ptr, xy6, za6, xy7, za7, nx, width, nwx);
        float r1 = width + SDF_ROLE, r2 = width + 2 * SDF_ROLE;
        long nwx1 = OverlayVertices.packNW(nx, r1);
        long nwx2 = OverlayVertices.packNW(nx, r2);
        ptr = OverlayVertices.putCapPacked(ptr, xy0, za0, nx, width, r1, r2, nwx, nwx1, nwx2, false);
        ptr = OverlayVertices.putCapPacked(ptr, xy1, za1, nx, width, r1, r2, nwx, nwx1, nwx2, false);
        ptr = OverlayVertices.putCapPacked(ptr, xy2, za2, nx, width, r1, r2, nwx, nwx1, nwx2, false);
        ptr = OverlayVertices.putCapPacked(ptr, xy3, za3, nx, width, r1, r2, nwx, nwx1, nwx2, false);
        ptr = OverlayVertices.putCapPacked(ptr, xy4, za4, nx, width, r1, r2, nwx, nwx1, nwx2, false);
        ptr = OverlayVertices.putCapPacked(ptr, xy5, za5, nx, width, r1, r2, nwx, nwx1, nwx2, false);
        ptr = OverlayVertices.putCapPacked(ptr, xy6, za6, nx, width, r1, r2, nwx, nwx1, nwx2, false);
        return OverlayVertices.putCapPacked(ptr, xy7, za7, nx, width, r1, r2, nwx, nwx1, nwx2, endReservation);
    }

    /**
     * Combined single-reservation hitbox submission (box outline + optional eye-level rectangle +
     * optional look vector) sharing one native buffer reservation per entity.
     */
    public static void drawEntityHitbox(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                        double minX, double minY, double minZ,
                                        double maxX, double maxY, double maxZ,
                                        boolean eyeLine, double eyeY,
                                        boolean lookLine, double lx1, double ly1, double lz1,
                                        double lx2, double ly2, double lz2,
                                        int argb, float width, boolean sdf) {
        if ((!eyeLine && !lookLine) || EphemeraBridge.isLoaded()) {
            drawBoxOutline(buf, m, camPos, minX, minY, minZ, maxX, maxY, maxZ, argb, width, sdf);
            if (eyeLine) drawHorizontalRect(buf, m, camPos, minX, maxX, eyeY, minZ, maxZ, argb, width, sdf);
            if (lookLine) drawLine(buf, m, camPos, lx1, ly1, lz1, lx2, ly2, lz2, argb, width, sdf);
            return;
        }
        double camX = camPos.x, camY = camPos.y, camZ = camPos.z;
        float sx = Math.signum((float) (maxX - minX));
        float sy = Math.signum((float) (maxY - minY));
        float sz = Math.signum((float) (maxZ - minZ));
        if (sx == 0f || sy == 0f || sz == 0f) {
            drawBoxPacked(buf, m, camPos, minX, minY, minZ, maxX, maxY, maxZ, argb, width, sdf);
            if (eyeLine) drawHorizontalRect(buf, m, camPos, minX, maxX, eyeY, minZ, maxZ, argb, width, sdf);
            if (lookLine) drawLinePacked(buf, m, camPos, lx1, ly1, lz1, lx2, ly2, lz2, argb, width, sdf);
            return;
        }
        double ldx = 0, ldy = 0, ldz = 0, lLen = 0;
        boolean emitLook = false;
        if (lookLine) {
            ldx = lx2 - lx1; ldy = ly2 - ly1; ldz = lz2 - lz1;
            lLen = Math.sqrt(ldx * ldx + ldy * ldy + ldz * ldz);
            emitLook = lLen >= 1e-6;
        }
        double midX = (minX + maxX) * 0.5 - camX, midZ = (minZ + maxZ) * 0.5 - camZ;
        boolean boxCaps = sdf && near(midX, (minY + maxY) * 0.5 - camY, midZ);
        boolean eyeCaps = eyeLine && sdf && near(midX, eyeY - camY, midZ);
        int total = (24 + (boxCaps ? 32 : 0))
                + (eyeLine ? (8 + (eyeCaps ? 16 : 0)) : 0)
                + (emitLook ? (sdf ? 6 : 2) : 0);
        long ptr = OverlayVertices.reserveLines(buf, total);
        if (ptr == 0L) {
            drawBoxPacked(buf, m, camPos, minX, minY, minZ, maxX, maxY, maxZ, argb, width, sdf);
            if (eyeLine) drawHorizontalRect(buf, m, camPos, minX, maxX, eyeY, minZ, maxZ, argb, width, sdf);
            if (emitLook) drawLinePacked(buf, m, camPos, lx1, ly1, lz1, lx2, ly2, lz2, argb, width, sdf);
            return;
        }
        if (sdf) width = Math.min(width, SDF_ROLE - 1f);
        int abgr = OverlayVertices.toAbgr(argb);
        ptr = emitBoxFast(ptr, m, camX, camY, camZ, minX, minY, minZ, maxX, maxY, maxZ,
                sx, sy, sz, abgr, width, boxCaps, !eyeLine && !emitLook);
        if (eyeLine) {
            ptr = emitHorizontalRectFast(ptr, m, camX, camY, camZ, minX, maxX, eyeY, minZ, maxZ,
                    sx, sz, abgr, width, eyeCaps, !emitLook);
        }
        if (emitLook) {
            float rx1 = (float) (lx1 - camX), ry1 = (float) (ly1 - camY), rz1 = (float) (lz1 - camZ);
            float rx2 = (float) (lx2 - camX), ry2 = (float) (ly2 - camY), rz2 = (float) (lz2 - camZ);
            float p1x, p1y, p1z, p2x, p2y, p2z;
            if ((m.properties() & Matrix4f.PROPERTY_IDENTITY) != 0) {
                p1x = rx1; p1y = ry1; p1z = rz1;
                p2x = rx2; p2y = ry2; p2z = rz2;
            } else {
                float m00 = m.m00(), m01 = m.m01(), m02 = m.m02();
                float m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
                float m20 = m.m20(), m21 = m.m21(), m22 = m.m22();
                float m30 = m.m30(), m31 = m.m31(), m32 = m.m32();
                p1x = fma(m00, rx1, fma(m10, ry1, fma(m20, rz1, m30)));
                p1y = fma(m01, rx1, fma(m11, ry1, fma(m21, rz1, m31)));
                p1z = fma(m02, rx1, fma(m12, ry1, fma(m22, rz1, m32)));
                p2x = fma(m00, rx2, fma(m10, ry2, fma(m20, rz2, m30)));
                p2y = fma(m01, rx2, fma(m11, ry2, fma(m21, rz2, m31)));
                p2z = fma(m02, rx2, fma(m12, ry2, fma(m22, rz2, m32)));
            }
            int norm = OverlayVertices.packNormal((float) (ldx / lLen), (float) (ldy / lLen), (float) (ldz / lLen));
            if (sdf) {
                OverlayVertices.putSdfSeg(ptr, p1x, p1y, p1z, p2x, p2y, p2z, abgr, norm,
                        width, width + SDF_ROLE, width + 2 * SDF_ROLE, true);
            } else {
                OverlayVertices.putSegLast(ptr, p1x, p1y, p1z, p2x, p2y, p2z, abgr, norm, width);
            }
        }
    }

    /**
     * Draws the 12 edges of an AABB as wireframe lines using camera-relative
     * double precision.
     *
     * @param buf     the line-mode VertexConsumer
     * @param m       the raw model-view matrix (NOT pre-translated by camera)
     * @param camPos  the camera position (world space)
     * @param box     the AABB to outline (world space)
     * @param r g b a color components [0..1]
     * @param width   line width in pixels
     */
    public static void drawBoxOutline(VertexConsumer buf, Matrix4f m, Vec3 camPos, AABB box,
                                      float r, float g, float b, float a, float width) {
        drawBoxOutline(buf, m, camPos, box, r, g, b, a, width, false);
    }

    /** As above, optionally with SDF lines (see {@link #drawLine}). */
    public static void drawBoxOutline(VertexConsumer buf, Matrix4f m, Vec3 camPos, AABB box,
                                      float r, float g, float b, float a, float width, boolean sdf) {
        drawBoxOutline(buf, m, camPos,
                box.minX, box.minY, box.minZ,
                box.maxX, box.maxY, box.maxZ,
                r, g, b, a, width, sdf);
    }

    /**
     * Draws the 12 edges of a box defined by min/max corners, using camera-relative
     * double precision.
     */
    public static void drawBoxOutline(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                      double x1, double y1, double z1,
                                      double x2, double y2, double z2,
                                      float r, float g, float b, float a, float width) {
        drawBoxOutline(buf, m, camPos, x1, y1, z1, x2, y2, z2, r, g, b, a, width, false);
    }

    /** As above, optionally with SDF lines (see {@link #drawLine}). */
    public static void drawBoxOutline(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                      double x1, double y1, double z1,
                                      double x2, double y2, double z2,
                                      float r, float g, float b, float a, float width, boolean sdf) {
        if (sdf && EphemeraBridge.writeSdfBox(buf, m, camPos, x1, y1, z1, x2, y2, z2, r, g, b, a, width)) {
            return;
        }
        drawBoxPacked(buf, m, camPos, x1, y1, z1, x2, y2, z2, argb(r, g, b, a), width, sdf);
    }

    /** Packed ARGB overload avoiding float-to-int-to-float round-trips on hot paths. */
    public static void drawBoxOutline(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                      double x1, double y1, double z1,
                                      double x2, double y2, double z2,
                                      int argb, float width, boolean sdf) {
        if (sdf && EphemeraBridge.isLoaded() && EphemeraBridge.writeSdfBox(buf, m, camPos, x1, y1, z1, x2, y2, z2,
                ((argb >> 16) & 0xFF) / 255f, ((argb >> 8) & 0xFF) / 255f,
                (argb & 0xFF) / 255f, ((argb >>> 24) & 0xFF) / 255f, width)) {
            return;
        }
        drawBoxPacked(buf, m, camPos, x1, y1, z1, x2, y2, z2, argb, width, sdf);
    }

    /** Resets cached SDF line pipeline readiness after a resource/shader reload. */
    public static void invalidateShaders() {
        SdfLineRenderTypes.invalidate();
    }

    /**
     * Convenience: resolves the correct line VertexConsumer from a
     * WorldGeometryBuffers. Uses {@link RenderTypes#linesTranslucent()} — the
     * see-through look (the see-through option itself was removed with the
     * 2026-10-30 owner ruling; every caller keeps the former default).
     */
    public static VertexConsumer getLineBuffer(WorldGeometryBuffers consumers) {
        return getLineBuffer(consumers, false);
    }

    /**
     * The translucent line buffer, drawn by Aurora's SDF line shader when
     * {@code sdf} is set: one pixel of anti-aliased edge and round caps
     * instead of vanilla's hard-edged quads. Callers pass
     * {@code option && sdfAvailable()}, and the same flag to {@link #drawLine}.
     */
    public static VertexConsumer getLineBuffer(WorldGeometryBuffers consumers, boolean sdf) {
        var type = sdf ? SdfLineRenderTypes.linesOrNull() : null;
        return consumers.getBuffer(type != null ? type : RenderTypes.linesTranslucent());
    }

    /**
     * The block outline's line buffer: as {@link #getLineBuffer(WorldGeometryBuffers, boolean)}, with
     * the outline's SDF variant, whose depth pull grows with the line's width so the
     * surfaces beside an edge do not cut into a thick outline at shallow angles.
     */
    public static VertexConsumer getBlockOutlineBuffer(WorldGeometryBuffers consumers, boolean sdf) {
        var type = sdf ? SdfLineRenderTypes.blockOutlineOrNull() : null;
        return consumers.getBuffer(type != null ? type : RenderTypes.linesTranslucent());
    }

    /** Choose vanilla geometry and buffers together while Iris owns world shaders. */
    public static boolean sdfAvailable() {
        return !ShaderPackState.irisPackInUse() && SdfLineRenderTypes.linesOrNull() != null;
    }

    /** Depth-tested lines (occluded by geometry) — the waypoint highlight's
     *  established look; unchanged by the see-through removal. */
    public static VertexConsumer getOccludedLineBuffer(WorldGeometryBuffers consumers) {
        return consumers.getBuffer(RenderTypes.lines());
    }
}
