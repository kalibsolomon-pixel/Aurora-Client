package com.aurora.client.hud;

import com.aurora.client.adapter.NativeGame;
import com.aurora.client.compat.EphemeraBridge;
import com.aurora.client.render.ShapeSurface;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.ARGB;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

import static org.joml.Math.fma;

/** Bulk submission for Aurora's own overlays. No global change to vanilla vertex building. */
final class OverlayVertices {
    private static final int LINE = NativeGame.LINE_STRIDE, FILL = 16;
    private static final int LINE2 = LINE * 2;
    private static final int WIDTH_OFF = LINE - Float.BYTES;
    private static final boolean LINE_24 = LINE == 24;
    private static final int MAX_VERTICES = 0xffffff;

    static final int NORM_POS_X = 127;
    static final int NORM_NEG_X = (-127) & 255;
    static final int NORM_POS_Y = 127 << 8;
    static final int NORM_NEG_Y = ((-127) & 255) << 8;
    static final int NORM_POS_Z = 127 << 16;
    static final int NORM_NEG_Z = ((-127) & 255) << 16;

    static int packNormal(float nx, float ny, float nz) {
        return ((int) (nx * 127) & 255) | (((int) (ny * 127) & 255) << 8) | (((int) (nz * 127) & 255) << 16);
    }

    // 26.1 calls the topology "mode". The topology and format types change packages
    // across lines, so resolve them once against the running builder. Fail closed.
    private static final VarHandle FORMAT = field("format", Object.class);
    private static final VarHandle TOPOLOGY = topology();
    private static final Object LINE_MODE = mode("LINES"), QUAD_MODE = mode("QUADS");
    private static final VarHandle STRIDE = field("vertexSize", int.class);
    private static final VarHandle BUILDING = field("building", boolean.class);
    private static final VarHandle REMAINING = field("elementsToFill", int.class);
    private static final VarHandle STORAGE = field("buffer", ByteBufferBuilder.class);
    private static final VarHandle COUNT = field("vertices", int.class);
    private static final VarHandle POINTER = field("vertexPointer", long.class);
    private static final boolean AVAILABLE = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN
            && !EphemeraBridge.isLoaded() && FORMAT != null && LINE_MODE != null && QUAD_MODE != null
            && STRIDE != null && BUILDING != null && REMAINING != null && STORAGE != null
            && COUNT != null && POINTER != null
            && COUNT.isAccessModeSupported(VarHandle.AccessMode.SET)
            && POINTER.isAccessModeSupported(VarHandle.AccessMode.SET);

    private static VarHandle topology() {
        VarHandle value = field("primitiveTopology", Enum.class);
        return value != null ? value : field("mode", Enum.class);
    }

    private static Object mode(String name) {
        if (TOPOLOGY == null || !TOPOLOGY.varType().isEnum()) return null;
        for (Object mode : TOPOLOGY.varType().getEnumConstants()) {
            if (((Enum<?>) mode).name().equals(name)) return mode;
        }
        return null;
    }

    private static VarHandle field(String name, Class<?> type) {
        try {
            var field = NativeGame.bufferField(name);
            if (!type.isAssignableFrom(field.getType()) || java.lang.reflect.Modifier.isStatic(field.getModifiers())) return null;
            return MethodHandles.privateLookupIn(BufferBuilder.class, MethodHandles.lookup()).unreflectVarHandle(field);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }

    private static long reserveQuads(VertexConsumer consumer, int count) {
        if (!AVAILABLE || consumer.getClass() != BufferBuilder.class || count <= 0 || count > MAX_VERTICES / 2) return 0;
        BufferBuilder builder = (BufferBuilder) consumer;
        if (FORMAT.get(builder) != DefaultVertexFormat.POSITION_COLOR
                || (int) STRIDE.get(builder) != FILL
                || TOPOLOGY.get(builder) != QUAD_MODE
                || !(boolean) BUILDING.get(builder) || (int) REMAINING.get(builder) != 0) return 0;
        int old = (int) COUNT.get(builder);
        if (old > MAX_VERTICES - count) return 0;
        long start = ((ByteBufferBuilder) STORAGE.get(builder)).reserve(count * FILL);
        POINTER.set(builder, start + (long) (count - 1) * FILL);
        COUNT.set(builder, old + count);
        return start;
    }

    private static long reserve(VertexConsumer consumer, int count, boolean lines) {
        if (!AVAILABLE || consumer.getClass() != BufferBuilder.class || count <= 0 || count > MAX_VERTICES / 2) return 0;
        BufferBuilder builder = (BufferBuilder) consumer;
        int stride = lines ? LINE : FILL;
        if (FORMAT.get(builder) != (lines ? DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH
                                         : DefaultVertexFormat.POSITION_COLOR)
                || (int) STRIDE.get(builder) != stride
                || TOPOLOGY.get(builder) != (lines ? LINE_MODE : QUAD_MODE)
                || !(boolean) BUILDING.get(builder) || (int) REMAINING.get(builder) != 0) return 0;

        // endLastVertex duplicates a pending line endpoint on the next addVertex or build.
        // Finish any preceding endpoint and leave our last one pending for that same rule.
        int old = (int) COUNT.get(builder);
        int added = lines ? 2 * count - (old == 0 ? 1 : 0) : count;
        if (old > MAX_VERTICES - added - (lines ? 1 : 0)) return 0;
        long start = ((ByteBufferBuilder) STORAGE.get(builder)).reserve(added * stride);
        POINTER.set(builder, start + (long) (added - 1) * stride);
        COUNT.set(builder, old + added);
        if (lines && old != 0) {
            // reserve can relocate the storage. Only use addresses relative to its result.
            MemoryUtil.memCopy(start - LINE, start, LINE);
            start += LINE;
        }
        return start;
    }

    static void fill(VertexConsumer buf, Matrix4f model, double ox, double oy, double oz,
                     double[] faces, double[] box, int argb) {
        if (faces.length % ShapeSurface.FACE_STRIDE != 0) throw new IllegalArgumentException("Incomplete overlay quad");
        long start = reserveQuads(buf, faces.length / 3);
        if (start == 0) {
            Vector3f v = new Vector3f();
            for (int i = 0; i < faces.length; i += 3) {
                model.transformPosition((float) (ox + faces[i]), (float) (oy + faces[i + 1]),
                        (float) (oz + faces[i + 2]), v);
                buf.addVertex(v.x, v.y, v.z).setColor(argb);
            }
            return;
        }
        int color = ARGB.toABGR(argb);
        // 26.4's deferred overlay supplies a fresh identity pose. Keep the full
        // transform on adapters or passes with a non-identity model matrix.
        if ((model.properties() & Matrix4f.PROPERTY_IDENTITY) != 0) {
            for (int i = 0; i < faces.length; i += 12) {
                corner(start, faces, i, ox, oy, oz, color);
                corner(start + FILL, faces, i + 3, ox, oy, oz, color);
                corner(start + 2 * FILL, faces, i + 6, ox, oy, oz, color);
                corner(start + 3 * FILL, faces, i + 9, ox, oy, oz, color);
                start += 4 * FILL;
            }
            return;
        }
        if (box != null && faces.length == 6 * ShapeSurface.FACE_STRIDE
                && (model.properties() & Matrix4f.PROPERTY_TRANSLATION) == 0) {
            rotatedBox(start, model, ox, oy, oz, box, faces, color);
            return;
        }
        Vector3f v = new Vector3f();
        for (int i = 0; i < faces.length; i += 3) {
            model.transformPosition((float) (ox + faces[i]), (float) (oy + faces[i + 1]),
                    (float) (oz + faces[i + 2]), v);
            vertex(start, v.x, v.y, v.z, color);
            start += FILL;
        }
    }

    /** Match ShapeSurface.singleBox's six quads in order, inflating only along the face normal. */
    private static void rotatedBox(long ptr, Matrix4f m, double ox, double oy, double oz,
                                   double[] box, double[] faces, int color) {
        float x0 = (float) (ox + box[0]), x1 = (float) (ox + box[3]);
        float y0 = (float) (oy + box[1]), y1 = (float) (oy + box[4]);
        float z0 = (float) (oz + box[2]), z1 = (float) (oz + box[5]);
        // Pair corresponding corners across the two X faces, then within each Y and Z face.
        float lo = (float) (ox + plane(faces, 0, 0)), hi = (float) (ox + plane(faces, 0, 1));
        pair(ptr, 0, 4, m, lo, hi, y0, z0, color);
        pair(ptr, 1, 5, m, lo, hi, y1, z0, color);
        pair(ptr, 2, 6, m, lo, hi, y1, z1, color);
        pair(ptr, 3, 7, m, lo, hi, y0, z1, color);
        lo = (float) (oy + plane(faces, 1, 0));
        hi = (float) (oy + plane(faces, 1, 1));
        pair(ptr, 8, 11, m, x0, x1, lo, z0, color);
        pair(ptr, 9, 10, m, x0, x1, lo, z1, color);
        pair(ptr, 12, 15, m, x0, x1, hi, z0, color);
        pair(ptr, 13, 14, m, x0, x1, hi, z1, color);
        lo = (float) (oz + plane(faces, 2, 0));
        hi = (float) (oz + plane(faces, 2, 1));
        pair(ptr, 16, 17, m, x0, x1, y0, lo, color);
        pair(ptr, 19, 18, m, x0, x1, y1, lo, color);
        pair(ptr, 20, 21, m, x0, x1, y0, hi, color);
        pair(ptr, 23, 22, m, x0, x1, y1, hi, color);
    }

    // ShapeSurface stores the low and high face of each axis consecutively.
    private static double plane(double[] faces, int axis, int side) {
        return faces[(2 * axis + side) * ShapeSurface.FACE_STRIDE + axis];
    }

    // JOML evaluates Z + translation, then Y, then X. Reuse the identical inner terms
    // without regrouping any arithmetic. a and b are vertex indices in the original mesh.
    private static void pair(long ptr, int a, int b, Matrix4f m, float x0, float x1, float y, float z, int color) {
        float u = fma(m.m10(), y, fma(m.m20(), z, m.m30()));
        float v = fma(m.m11(), y, fma(m.m21(), z, m.m31()));
        float w = fma(m.m12(), y, fma(m.m22(), z, m.m32()));
        vertex(ptr + a * FILL, fma(m.m00(), x0, u), fma(m.m01(), x0, v), fma(m.m02(), x0, w), color);
        vertex(ptr + b * FILL, fma(m.m00(), x1, u), fma(m.m01(), x1, v), fma(m.m02(), x1, w), color);
    }

    private static void corner(long ptr, double[] faces, int i, double ox, double oy, double oz, int color) {
        vertex(ptr, (float) (ox + faces[i]), (float) (oy + faces[i + 1]), (float) (oz + faces[i + 2]), color);
    }

    // One borrow per primitive, on the same render thread as WorldLineRenderer's corners.
    private static final ThreadLocal<OverlayVertices> LINES = ThreadLocal.withInitial(OverlayVertices::new);
    private VertexConsumer fallback;
    private int color;
    private long next;
    private int left;

    private OverlayVertices() {}

    static OverlayVertices lines(VertexConsumer consumer, int count, int argb) {
        OverlayVertices batch = LINES.get();
        batch.next = reserve(consumer, count, true);
        batch.fallback = batch.next == 0 ? consumer : null;
        batch.color = batch.next == 0 ? argb : ARGB.toABGR(argb);
        batch.left = count;
        return batch;
    }

    /** Reserve native line storage directly; returns 0 when the consumer requires the standard fallback path. */
    static long reserveLines(VertexConsumer consumer, int count) {
        return reserve(consumer, count, true);
    }

    static int toAbgr(int argb) {
        return ARGB.toABGR(argb);
    }

    static long packXY(float x, float y) {
        return (Float.floatToRawIntBits(x) & 0xFFFFFFFFL) | ((long) Float.floatToRawIntBits(y) << 32);
    }

    static long packZA(float z, int abgr) {
        return (Float.floatToRawIntBits(z) & 0xFFFFFFFFL) | ((long) abgr << 32);
    }

    static long packNW(int normal, float width) {
        return (normal & 0xFFFFFFFFL) | ((long) Float.floatToRawIntBits(width) << 32);
    }

    /** Writes a non-final pre-packed line vertex (duplicated) and returns the next address. */
    static long putPacked2(long ptr, long xy, long za, int normal, float width, long nw) {
        if (LINE_24) {
            MemoryUtil.memPutLong(ptr, xy);
            MemoryUtil.memPutLong(ptr + 8, za);
            MemoryUtil.memPutLong(ptr + 16, nw);
            MemoryUtil.memPutLong(ptr + 24, xy);
            MemoryUtil.memPutLong(ptr + 32, za);
            MemoryUtil.memPutLong(ptr + 40, nw);
            return ptr + 48;
        }
        MemoryUtil.memPutLong(ptr, xy);
        MemoryUtil.memPutLong(ptr + 8, za);
        MemoryUtil.memPutInt(ptr + 16, normal);
        MemoryUtil.memPutFloat(ptr + WIDTH_OFF, width);
        long p2 = ptr + LINE;
        MemoryUtil.memPutLong(p2, xy);
        MemoryUtil.memPutLong(p2 + 8, za);
        MemoryUtil.memPutInt(p2 + 16, normal);
        MemoryUtil.memPutFloat(p2 + WIDTH_OFF, width);
        return ptr + LINE2;
    }

    /** Writes the final pre-packed line vertex of a reservation (pending for endLastVertex). */
    static void putPacked1(long ptr, long xy, long za, int normal, float width, long nw) {
        MemoryUtil.memPutLong(ptr, xy);
        MemoryUtil.memPutLong(ptr + 8, za);
        if (LINE_24) {
            MemoryUtil.memPutLong(ptr + 16, nw);
        } else {
            MemoryUtil.memPutInt(ptr + 16, normal);
            MemoryUtil.memPutFloat(ptr + WIDTH_OFF, width);
        }
    }

    /** Writes a non-final 2-vertex segment from pre-packed longs. */
    static long putSegPacked2(long ptr, long xy1, long za1, long xy2, long za2, int normal, float width, long nw) {
        ptr = putPacked2(ptr, xy1, za1, normal, width, nw);
        return putPacked2(ptr, xy2, za2, normal, width, nw);
    }

    /** Writes the final 2-vertex segment of a reservation from pre-packed longs. */
    static void putSegPackedLast(long ptr, long xy1, long za1, long xy2, long za2, int normal, float width, long nw) {
        ptr = putPacked2(ptr, xy1, za1, normal, width, nw);
        putPacked1(ptr, xy2, za2, normal, width, nw);
    }

    /** Writes a 6-vertex SDF segment from pre-packed longs. */
    static long putSdfSegPacked(long ptr, long xy1, long za1, long xy2, long za2, int normal,
                                float w, float r1, float r2, long nw, long nw1, long nw2, boolean last) {
        ptr = putPacked2(ptr, xy1, za1, normal, w, nw);
        ptr = putPacked2(ptr, xy2, za2, normal, w, nw);
        ptr = putPacked2(ptr, xy1, za1, normal, w, nw);
        ptr = putPacked2(ptr, xy1, za1, normal, r1, nw1);
        ptr = putPacked2(ptr, xy2, za2, normal, w, nw);
        if (last) {
            putPacked1(ptr, xy2, za2, normal, r2, nw2);
            return 0L;
        }
        return putPacked2(ptr, xy2, za2, normal, r2, nw2);
    }

    /** Writes a 4-vertex SDF round corner cap from pre-packed longs. */
    static long putCapPacked(long ptr, long xy, long za, int normal,
                             float w, float r1, float r2, long nw, long nw1, long nw2, boolean last) {
        ptr = putPacked2(ptr, xy, za, normal, w, nw);
        ptr = putPacked2(ptr, xy, za, normal, r1, nw1);
        ptr = putPacked2(ptr, xy, za, normal, w, nw);
        if (last) {
            putPacked1(ptr, xy, za, normal, r2, nw2);
            return 0L;
        }
        return putPacked2(ptr, xy, za, normal, r2, nw2);
    }

    /** Writes a non-final 2-vertex segment (4 physical copies). */
    static long putSeg2(long ptr, float x1, float y1, float z1, float x2, float y2, float z2,
                        int abgr, int normal, float width) {
        long nw = packNW(normal, width);
        return putSegPacked2(ptr, packXY(x1, y1), packZA(z1, abgr), packXY(x2, y2), packZA(z2, abgr), normal, width, nw);
    }

    /** Writes the final 2-vertex segment of a reservation (3 physical copies). */
    static void putSegLast(long ptr, float x1, float y1, float z1, float x2, float y2, float z2,
                           int abgr, int normal, float width) {
        long nw = packNW(normal, width);
        putSegPackedLast(ptr, packXY(x1, y1), packZA(z1, abgr), packXY(x2, y2), packZA(z2, abgr), normal, width, nw);
    }

    /** Writes a 6-vertex SDF segment (segment + back half-disc + forward half-disc); {@code last} marks the end of the reservation. */
    static long putSdfSeg(long ptr, float x1, float y1, float z1, float x2, float y2, float z2,
                          int abgr, int normal, float width, float role1, float role2, boolean last) {
        return putSdfSegPacked(ptr, packXY(x1, y1), packZA(z1, abgr), packXY(x2, y2), packZA(z2, abgr),
                normal, width, role1, role2,
                packNW(normal, width), packNW(normal, role1), packNW(normal, role2), last);
    }

    /** Writes a 4-vertex SDF round corner cap; {@code last} marks the end of the reservation. */
    static long putCap(long ptr, float x, float y, float z, int abgr, int normal,
                       float width, float role1, float role2, boolean last) {
        return putCapPacked(ptr, packXY(x, y), packZA(z, abgr), normal, width, role1, role2,
                packNW(normal, width), packNW(normal, role1), packNW(normal, role2), last);
    }

    void line(Vector3f p, float nx, float ny, float nz, float width) {
        if (--left < 0) throw new IllegalStateException("Overlay line exceeded its reservation");
        if (fallback != null) {
            fallback.addVertex(p.x, p.y, p.z).setColor(color).setNormal(nx, ny, nz).setLineWidth(width);
            if (left == 0) fallback = null;
            return;
        }
        int normal = packNormal(nx, ny, nz);
        endpoint(next, p, normal, width);
        if (left != 0) endpoint(next + LINE, p, normal, width);
        next = left == 0 ? 0 : next + LINE2;
    }

    private void endpoint(long ptr, Vector3f p, int normal, float width) {
        vertex(ptr, p.x, p.y, p.z, color);
        MemoryUtil.memPutInt(ptr + 16, normal);
        MemoryUtil.memPutFloat(ptr + WIDTH_OFF, width);
    }

    private static void vertex(long ptr, float x, float y, float z, int color) {
        MemoryUtil.memPutFloat(ptr, x);
        MemoryUtil.memPutFloat(ptr + 4, y);
        MemoryUtil.memPutFloat(ptr + 8, z);
        MemoryUtil.memPutInt(ptr + 12, color);
    }
}
