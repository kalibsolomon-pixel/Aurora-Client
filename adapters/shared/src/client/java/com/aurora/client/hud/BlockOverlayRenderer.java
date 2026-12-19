package com.aurora.client.hud;

import com.aurora.client.compat.EphemeraBridge;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.BlockOverlayFeature;
import com.aurora.client.render.ShapeSurface;
import com.aurora.client.adapter.NativeWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;

import java.util.Arrays;

/**
 * Renders the translucent face fill and the outline over the targeted block.
 * The outline event selects the state; drawing runs after translucent
 * features, once 26.2's terrain and feature passes are present.
 *
 * <p><b>Shape.</b> The outline strokes {@link VoxelShape#forAllEdges}, the
 * creases of the whole shape as vanilla draws them, not the 12 edges of every
 * box the shape is built from (a stair is two boxes, a lectern several). The
 * fill covers only the shape's exterior faces ({@link ShapeSurface}), so it has
 * no seams inside the shape and blends once where boxes overlap. Each part
 * is built on its first visible frame and reused until the target shape changes.
 *
 * <p><b>Order and depth.</b> The fill is drawn first: lines write depth, so a
 * fill drawn after them stopped at the outline's inner edge. The outline uses
 * the block outline's SDF type, whose depth pull grows with the line's width so
 * the surfaces beside an edge do not hide part of a thick line at shallow
 * angles; edges behind the block stay hidden. Vanilla's own wireframe is hidden
 * by {@code VertexRenderingMixin}.
 *
 * <p><b>Camera-relative double precision.</b> Camera position is subtracted in
 * {@code double} before casting to {@code float}, preventing float-precision
 * jitter at large world coordinates. The PoseStack is not pre-translated by
 * the camera, as in vanilla {@code ShapeRenderer}.
 */
public final class BlockOverlayRenderer {

    /** Outward offset of the fill's faces, in blocks, so it never z-fights with the block's own faces. */
    private static final double FILL_INFLATE = 0.001;

    private BlockOutlineRenderState pendingOutline;

    /** The last targeted shape and its geometry in block-local coordinates; vanilla shares shapes per block state. */
    private VoxelShape cachedShape;
    private double[] cachedEdges;
    private boolean batchEdges;
    private double[] cachedFaces;
    /** Retain the original bounds only for a single cuboid, including slabs. */
    private double[] cachedBox;

    public boolean onBeforeBlockOutline(NativeWorld ctx, BlockOutlineRenderState bors) {
        if (!AuroraConfig.get().blockOverlayEnabled) {
            pendingOutline = null;
            return true;
        }
        if (com.aurora.client.adapter.NativeUi.deferredBlockOverlay()) {
            pendingOutline = bors;
            return false;
        }
        renderOutline(ctx, bors);
        return false;
    }

    public void render(NativeWorld ctx) {
        BlockOutlineRenderState bors = pendingOutline;
        pendingOutline = null; // no stale highlight if vanilla skips its outline next frame
        renderOutline(ctx, bors);
    }

    private void renderOutline(NativeWorld ctx, BlockOutlineRenderState bors) {
        AuroraConfig cfg = AuroraConfig.get();
        boolean drawFill    = BlockOverlayFeature.isFillVisible();
        boolean drawOutline = BlockOverlayFeature.isOutlineVisible();
        if (!drawFill && !drawOutline) return;

        if (bors == null) return;
        VoxelShape shape = bors.shape();
        if (shape == null || shape.isEmpty()) return;
        BlockPos pos = bors.pos();
        if (pos == null) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return;

        int outColor = drawOutline ? BlockOverlayFeature.currentOutlineColor() : 0;
        boolean hasOutline = drawOutline && (outColor >>> 24) != 0;
        int fillColor = drawFill ? BlockOverlayFeature.currentFillColor() : 0;
        boolean hasFill = drawFill && (fillColor >>> 24) != 0;
        if (!hasOutline && !hasFill) return;

        PoseStack matrices = ctx.poseStack();
        Camera cam = com.aurora.client.adapter.NativeUi.mainCamera(mc);
        if (matrices == null || cam == null) return;
        Matrix4f model = matrices.last().pose();
        Vec3 camPos = cam.position();
        cacheGeometry(shape, hasOutline, hasFill);

        try (WorldGeometryBuffers consumers = WorldGeometryBuffers.begin(ctx)) {
            if (consumers == null) return;
            // Switching render types can finish the preceding builder. Submit the fill first.
            if (hasFill && cachedFaces.length != 0) {
                VertexConsumer quads = consumers.getBuffer(
                        net.minecraft.client.renderer.rendertype.RenderTypes.debugQuads());
                drawFill(quads, model, camPos, pos, fillColor);
            }
            if (hasOutline && cachedEdges.length != 0) {
                boolean sdf = WorldLineRenderer.sdfAvailable();
                VertexConsumer lines = WorldLineRenderer.getBlockOutlineBuffer(consumers, sdf);
                drawOutline(lines, model, camPos, pos, outColor, (float) Math.max(1.0, cfg.blockOverlayLineWidth), sdf);
            }
        }
    }

    void drawFill(VertexConsumer quadBuf, Matrix4f model, Vec3 camPos, BlockPos pos, int fillColor) {
        double ox = pos.getX() - camPos.x, oy = pos.getY() - camPos.y, oz = pos.getZ() - camPos.z;
        OverlayVertices.fill(quadBuf, model, ox, oy, oz, cachedFaces, cachedBox, fillColor);
    }

    void drawOutline(VertexConsumer lineBuf, Matrix4f model, Vec3 camPos, BlockPos pos,
                     int outColor, float widthPx, boolean sdf) {
        double blockX = pos.getX(), blockY = pos.getY(), blockZ = pos.getZ();
        double[] edges = cachedEdges;
        if (batchEdges && !EphemeraBridge.isLoaded()) {
            WorldLineRenderer.drawBlockEdges(lineBuf, model, camPos, blockX, blockY, blockZ, edges, outColor, widthPx, sdf);
            return;
        }
        for (int e = 0; e < edges.length; e += 6) {
            WorldLineRenderer.drawLine(lineBuf, model, camPos,
                    blockX + edges[e],     blockY + edges[e + 1], blockZ + edges[e + 2],
                    blockX + edges[e + 3], blockY + edges[e + 4], blockZ + edges[e + 5],
                    outColor, widthPx, sdf);
        }
    }

    void cacheGeometry(VoxelShape shape, boolean outline, boolean fill) {
        if (shape != cachedShape) {
            cachedShape = shape;
            cachedEdges = cachedFaces = cachedBox = null;
        }
        // The player can turn either part on without moving the crosshair.
        if (outline && cachedEdges == null) {
            Coords edges = new Coords(12);
            batchEdges = true;
            shape.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
                // Near the generic line cutoff, world-coordinate rounding can change
                // whether an edge is skipped. Use the per-edge path for such shapes.
                if (Math.abs(x2 - x1) + Math.abs(y2 - y1) + Math.abs(z2 - z1) < 2e-6) batchEdges = false;
                edges.add(x1, y1, z1, x2, y2, z2);
            });
            cachedEdges = edges.size == edges.values.length ? edges.values : Arrays.copyOf(edges.values, edges.size);
        }
        if (fill && cachedFaces == null) {
            Coords boxes = new Coords(2);
            shape.forAllBoxes(boxes::add);
            if (boxes.size == ShapeSurface.BOX_STRIDE) cachedBox = boxes.values;
            cachedFaces = ShapeSurface.exteriorFaces(boxes.values, boxes.size / ShapeSurface.BOX_STRIDE, FILL_INFLATE);
        }
    }

    /** Six coordinates per edge or box, as the shape reports them. */
    private static final class Coords {
        double[] values;
        int size;

        Coords(int capacity) {
            values = new double[6 * capacity];
        }

        void add(double x1, double y1, double z1, double x2, double y2, double z2) {
            if (size + 6 > values.length) values = Arrays.copyOf(values, values.length * 2);
            values[size++] = x1;
            values[size++] = y1;
            values[size++] = z1;
            values[size++] = x2;
            values[size++] = y2;
            values[size++] = z2;
        }
    }
}
