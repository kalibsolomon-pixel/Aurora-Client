package com.aurora.client.hud;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.BlockOverlayFeature;
import com.aurora.client.render.ShapeSurface;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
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
 * no seams inside the shape and blends once where boxes overlap. Both are
 * computed when the targeted shape changes and reused while it stays.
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
    private double[] cachedEdges = new double[0];
    private double[] cachedFaces = new double[0];

    public boolean onBeforeBlockOutline(LevelRenderContext ctx, BlockOutlineRenderState bors) {
        if (com.aurora.client.adapter.NativeUi.deferredBlockOverlay()) {
            pendingOutline = bors;
            return true;
        }
        renderOutline(ctx, bors);
        return true;
    }

    public void render(LevelRenderContext ctx) {
        BlockOutlineRenderState bors = pendingOutline;
        pendingOutline = null; // no stale highlight if vanilla skips its outline next frame
        renderOutline(ctx, bors);
    }

    private void renderOutline(LevelRenderContext ctx, BlockOutlineRenderState bors) {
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
        float oa = drawOutline ? ((outColor >>> 24) & 0xFF) / 255f : 0f;
        int fillColor = drawFill ? BlockOverlayFeature.currentFillColor() : 0;
        float fa = drawFill ? ((fillColor >>> 24) & 0xFF) / 255f : 0f;
        if (oa <= 0f && fa <= 0f) return;

        PoseStack matrices = ctx.poseStack();
        Camera cam = com.aurora.client.adapter.NativeUi.mainCamera(mc);
        if (matrices == null || cam == null) return;
        Matrix4f model = matrices.last().pose();
        Vec3 camPos = cam.position();
        double blockX = pos.getX(), blockY = pos.getY(), blockZ = pos.getZ();
        cacheGeometry(shape);

        try (WorldGeometryBuffers consumers = WorldGeometryBuffers.begin(ctx)) {
            if (consumers == null) return;
            // ---- Fill (debugQuads: no diffuse shading, colors exactly as set) ----
            if (fa > 0f) {
                float fr = ((fillColor >> 16) & 0xFF) / 255f;
                float fg = ((fillColor >> 8)  & 0xFF) / 255f;
                float fb = ( fillColor        & 0xFF) / 255f;
                VertexConsumer quadBuf = consumers.getBuffer(
                        net.minecraft.client.renderer.rendertype.RenderTypes.debugQuads());
                double ox = blockX - camPos.x, oy = blockY - camPos.y, oz = blockZ - camPos.z;
                double[] faces = cachedFaces;
                for (int c = 0; c < faces.length; c += 3) {
                    quadBuf.addVertex(model, (float) (ox + faces[c]), (float) (oy + faces[c + 1]),
                            (float) (oz + faces[c + 2])).setColor(fr, fg, fb, fa);
                }
            }

            // ---- Outline ----
            if (oa > 0f) {
                float or = ((outColor >> 16) & 0xFF) / 255f;
                float og = ((outColor >> 8)  & 0xFF) / 255f;
                float ob = ( outColor        & 0xFF) / 255f;
                float widthPx = (float) Math.max(1.0, cfg.blockOverlayLineWidth);

                boolean sdf = WorldLineRenderer.sdfAvailable();
                VertexConsumer lineBuf = WorldLineRenderer.getBlockOutlineBuffer(consumers, sdf);
                double[] edges = cachedEdges;
                for (int e = 0; e < edges.length; e += 6) {
                    WorldLineRenderer.drawLine(lineBuf, model, camPos,
                            blockX + edges[e],     blockY + edges[e + 1], blockZ + edges[e + 2],
                            blockX + edges[e + 3], blockY + edges[e + 4], blockZ + edges[e + 5],
                            or, og, ob, oa, widthPx, sdf);
                }
            }
        }
    }

    private void cacheGeometry(VoxelShape shape) {
        if (shape == cachedShape) return;
        Coords edges = new Coords();
        shape.forAllEdges(edges::add);
        Coords boxes = new Coords();
        shape.forAllBoxes(boxes::add);
        cachedEdges = Arrays.copyOf(edges.values, edges.size);
        cachedFaces = ShapeSurface.exteriorFaces(boxes.values, boxes.size / ShapeSurface.BOX_STRIDE, FILL_INFLATE);
        cachedShape = shape;
    }

    /** Six coordinates per edge or box, as the shape reports them. */
    private static final class Coords {
        double[] values = new double[6 * 12];
        int size;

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
