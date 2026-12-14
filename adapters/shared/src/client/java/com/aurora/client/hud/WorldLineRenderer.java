package com.aurora.client.hud;

import com.aurora.client.compat.EphemeraBridge;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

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

        // Subtract camera position in double precision BEFORE casting to float.
        // This keeps the per-vertex coordinate a small camera-relative offset,
        // preserving full float precision regardless of distance from origin.
        double rx1 = x1 - camPos.x;
        double ry1 = y1 - camPos.y;
        double rz1 = z1 - camPos.z;
        double rx2 = x2 - camPos.x;
        double ry2 = y2 - camPos.y;
        double rz2 = z2 - camPos.z;

        if (sdf) width = Math.min(width, SDF_ROLE - 1f);
        // Each end is transformed once into a reused vector (addVertex(Matrix4f, ...)
        // allocates per call) and shared by the segment and its cap.
        Vector3f p1 = m.transformPosition((float) rx1, (float) ry1, (float) rz1, END_A);
        Vector3f p2 = m.transformPosition((float) rx2, (float) ry2, (float) rz2, END_B);
        emit(buf, p1, argb, nx, ny, nz, width);
        emit(buf, p2, argb, nx, ny, nz, width);
        if (sdf) {
            // Zero-length segments at each end; the shader pushes the second
            // vertex outward (role 1 back, role 2 forward) into a half disc.
            emit(buf, p1, argb, nx, ny, nz, width);
            emit(buf, p1, argb, nx, ny, nz, width + SDF_ROLE);
            emit(buf, p2, argb, nx, ny, nz, width);
            emit(buf, p2, argb, nx, ny, nz, width + 2 * SDF_ROLE);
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
        float rx1 = (float) (minX - camX), rx2 = (float) (maxX - camX);
        float ry = (float) (y - camY);
        float rz1 = (float) (minZ - camZ), rz2 = (float) (maxZ - camZ);
        Vector3f c0 = m.transformPosition(rx1, ry, rz1, CORNERS[0]);
        Vector3f c1 = m.transformPosition(rx2, ry, rz1, CORNERS[1]);
        Vector3f c2 = m.transformPosition(rx2, ry, rz2, CORNERS[2]);
        Vector3f c3 = m.transformPosition(rx1, ry, rz2, CORNERS[3]);
        float sx = Math.signum((float) (maxX - minX));
        float sz = Math.signum((float) (maxZ - minZ));
        if (sx != 0) {
            emit(buf, c0, argb, sx, 0, 0, width);
            emit(buf, c1, argb, sx, 0, 0, width);
            emit(buf, c2, argb, -sx, 0, 0, width);
            emit(buf, c3, argb, -sx, 0, 0, width);
        }
        if (sz != 0) {
            emit(buf, c1, argb, 0, 0, sz, width);
            emit(buf, c2, argb, 0, 0, sz, width);
            emit(buf, c3, argb, 0, 0, -sz, width);
            emit(buf, c0, argb, 0, 0, -sz, width);
        }
        if (sdf && (sx != 0 || sz != 0)) {
            double mx = (minX + maxX) * 0.5 - camX, my = y - camY, mz = (minZ + maxZ) * 0.5 - camZ;
            if (mx * mx + my * my + mz * mz <= CAP_DISTANCE * CAP_DISTANCE) {
                float cx = sx != 0 ? sx : 0, cz = sx != 0 ? 0 : sz;
                for (int i = 0; i < 4; i++) {
                    Vector3f c = CORNERS[i];
                    emit(buf, c, argb, cx, 0, cz, width);
                    emit(buf, c, argb, cx, 0, cz, width + SDF_ROLE);
                    emit(buf, c, argb, cx, 0, cz, width);
                    emit(buf, c, argb, cx, 0, cz, width + 2 * SDF_ROLE);
                }
            }
        }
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

    /** One vertex at an already transformed position; {@code argb} from {@link #argb}. */
    private static void emit(VertexConsumer buf, Vector3f p, int argb,
                             float nx, float ny, float nz, float width) {
        buf.addVertex(p.x, p.y, p.z)
                .setColor(argb)
                .setNormal(nx, ny, nz)
                .setLineWidth(width);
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
        float sx = Math.signum((float) (x2 - x1)), sy = Math.signum((float) (y2 - y1)), sz = Math.signum((float) (z2 - z1));
        for (int i = 0; i < 8; i++) {
            if ((i & 1) == 0 && sx != 0) {
                emit(buf, CORNERS[i], argb, sx, 0, 0, width);
                emit(buf, CORNERS[i | 1], argb, sx, 0, 0, width);
            }
            if ((i & 2) == 0 && sy != 0) {
                emit(buf, CORNERS[i], argb, 0, sy, 0, width);
                emit(buf, CORNERS[i | 2], argb, 0, sy, 0, width);
            }
            if ((i & 4) == 0 && sz != 0) {
                emit(buf, CORNERS[i], argb, 0, 0, sz, width);
                emit(buf, CORNERS[i | 4], argb, 0, 0, sz, width);
            }
        }
        if (!sdf) return;
        // Past CAP_DISTANCE a corner's round cap is under a pixel wide; skip its 32 vertices.
        double mx = (x1 + x2) * 0.5 - camX, my = (y1 + y2) * 0.5 - camY, mz = (z1 + z2) * 0.5 - camZ;
        if (mx * mx + my * my + mz * mz > CAP_DISTANCE * CAP_DISTANCE) return;
        // A degenerate box has no edges to cap.
        float cx = sx != 0 ? sx : 0, cy = sx != 0 ? 0 : (sy != 0 ? sy : 0), cz = (sx == 0 && sy == 0) ? sz : 0;
        if (cx == 0 && cy == 0 && cz == 0) return;
        for (Vector3f c : CORNERS) {
            emit(buf, c, argb, cx, cy, cz, width);
            emit(buf, c, argb, cx, cy, cz, width + SDF_ROLE);
            emit(buf, c, argb, cx, cy, cz, width);
            emit(buf, c, argb, cx, cy, cz, width + 2 * SDF_ROLE);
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

    /** False once the SDF line shader has failed this session. */
    public static boolean sdfAvailable() {
        return SdfLineRenderTypes.linesOrNull() != null;
    }

    /** Depth-tested lines (occluded by geometry) — the waypoint highlight's
     *  established look; unchanged by the see-through removal. */
    public static VertexConsumer getOccludedLineBuffer(WorldGeometryBuffers consumers) {
        return consumers.getBuffer(RenderTypes.lines());
    }
}
