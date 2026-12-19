package com.aurora.client.hud;

import com.aurora.client.compat.EphemeraBridge;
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

/** Bulk submission for Aurora's own overlays. No global change to vanilla vertex building. */
final class OverlayVertices {
    private static final int LINE = 24, FILL = 16;
    private static final int MAX_VERTICES = 0xffffff;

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
            var field = BufferBuilder.class.getDeclaredField(name);
            if (!type.isAssignableFrom(field.getType()) || java.lang.reflect.Modifier.isStatic(field.getModifiers())) return null;
            return MethodHandles.privateLookupIn(BufferBuilder.class, MethodHandles.lookup()).unreflectVarHandle(field);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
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

    static void fill(VertexConsumer buf, Matrix4f model, double ox, double oy, double oz, double[] faces, int argb) {
        if (faces.length % 12 != 0) throw new IllegalArgumentException("Incomplete overlay quad");
        long start = reserve(buf, faces.length / 3, false);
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
        Vector3f v = new Vector3f();
        for (int i = 0; i < faces.length; i += 3) {
            model.transformPosition((float) (ox + faces[i]), (float) (oy + faces[i + 1]),
                    (float) (oz + faces[i + 2]), v);
            vertex(start, v.x, v.y, v.z, color);
            start += FILL;
        }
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

    void line(Vector3f p, float nx, float ny, float nz, float width) {
        if (--left < 0) throw new IllegalStateException("Overlay line exceeded its reservation");
        if (fallback != null) {
            fallback.addVertex(p.x, p.y, p.z).setColor(color).setNormal(nx, ny, nz).setLineWidth(width);
            if (left == 0) fallback = null;
            return;
        }
        int normal = ((int) (nx * 127) & 255) | (((int) (ny * 127) & 255) << 8) | (((int) (nz * 127) & 255) << 16);
        endpoint(next, p, normal, width);
        if (left != 0) endpoint(next + LINE, p, normal, width);
        next = left == 0 ? 0 : next + 2 * LINE;
    }

    private void endpoint(long ptr, Vector3f p, int normal, float width) {
        vertex(ptr, p.x, p.y, p.z, color);
        MemoryUtil.memPutInt(ptr + 16, normal);
        MemoryUtil.memPutFloat(ptr + 20, width);
    }

    private static void vertex(long ptr, float x, float y, float z, int color) {
        MemoryUtil.memPutFloat(ptr, x);
        MemoryUtil.memPutFloat(ptr + 4, y);
        MemoryUtil.memPutFloat(ptr + 8, z);
        MemoryUtil.memPutInt(ptr + 12, color);
    }
}
