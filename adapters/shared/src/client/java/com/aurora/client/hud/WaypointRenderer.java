package com.aurora.client.hud;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.hud.module.HudModule;
import com.aurora.client.hud.module.KeystrokesModule;
import com.aurora.client.hud.module.MinimapModule;
import com.aurora.client.worldmap.MapMarkers;
import com.aurora.client.worldmap.WaypointBlocks;
import com.aurora.client.worldmap.WaypointMesh;
import com.aurora.client.worldmap.WaypointLabel;
import com.aurora.client.worldmap.WaypointQuery;
import com.aurora.client.worldmap.MarkerLabelLayout;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.screen.IconCatalog;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.aurora.client.adapter.NativeWorld;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.List;

/**
 * Beacon-style waypoint visualization with two render passes:
 *
 * <ul>
 *   <li>{@link #renderWorld} — hooks {@code LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES}
 *       and submits 3D geometry: the beam column and/or block highlight
 *       cubes. Pure vertex output via {@code RenderTypes.debugQuads()}.</li>
 *   <li>{@link #renderHud} — is a HUD element ({@code HudElementRegistry}) and draws the
 *       screen-space name + distance labels using {@link GuiGraphicsExtractor}.
 *       Uses {@link net.minecraft.client.renderer.GameRenderer#projectPointToScreen}
 *       (the same projector vanilla 1.21+ uses for tracked waypoints) so
 *       labels stay perfectly aligned with the world point. Drawing on
 *       the HUD layer means the labels are <em>always</em> visible when
 *       the feature is enabled — no depth test, no buffer-flush quirks,
 *       no back-face culling.</li>
 * </ul>
 *
 * <p>Waypoints whose stored dimension differs from the player's current
 * dimension are silently skipped in both passes.
 */
public final class WaypointRenderer {
    private final MarkerLabelLayout labelLayout = new MarkerLabelLayout();
    private final java.util.IdentityHashMap<WaypointBlocks, WaypointMesh> meshes = new java.util.IdentityHashMap<>();

    private WaypointMesh mesh(WaypointBlocks blocks) {
        WaypointMesh mesh = meshes.get(blocks);
        if (mesh == null) {
            if (meshes.size() >= 2 * WaypointQuery.MAX_MARKERS) meshes.clear();
            mesh = new WaypointMesh(blocks);
            meshes.put(blocks, mesh);
        }
        return mesh;
    }

    /** Padding from screen edges when a waypoint is off-screen. */
    private static final int LABEL_EDGE_MARGIN = 24;
    private static final int EXTRA_BLOCK_BUDGET = 256;
    private static final String[] PROGRESS = new String[WaypointBlocks.LIMIT + 1];

    private static final Vector3f VERTEX = new Vector3f();
    private static final String[] METERS_CACHE = new String[1025];
    static {
        for (int i = 1; i < PROGRESS.length; i++) {
            PROGRESS[i] = "Marking " + i + " / " + WaypointBlocks.LIMIT + "  ·  Release to save";
        }
        for (int i = 0; i < METERS_CACHE.length; i++) METERS_CACHE[i] = i + "m";
    }

    private Object lastDimKey;
    private String lastDimStr = "";
    private static final class NameKey {
        String raw;
        int maxW;
        NameKey(String raw, int maxW) { this.raw = raw; this.maxW = maxW; }
        @Override public boolean equals(Object o) {
            return o instanceof NameKey k && maxW == k.maxW && raw.equals(k.raw);
        }
        @Override public int hashCode() { return raw.hashCode() * 31 + maxW; }
    }
    private record FittedName(String text, int width) {}
    private final java.util.HashMap<NameKey, FittedName> fittedNames = new java.util.HashMap<>();
    private final NameKey nameProbe = new NameKey("", 0);
    private final int[] metersWidths = new int[METERS_CACHE.length];
    private Font fittedFont;
    private long fittedStyleKey = Long.MIN_VALUE;

    {
        java.util.Arrays.fill(metersWidths, -1);
    }

    private String dimensionString(Minecraft mc) {
        Object dim = mc.level.dimension();
        if (dim == lastDimKey) return lastDimStr;
        lastDimKey = dim;
        lastDimStr = mc.level.dimension().identifier().toString();
        return lastDimStr;
    }

    private void syncFontMetrics(Font font) {
        long sk = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (font != fittedFont || sk != fittedStyleKey) {
            fittedNames.clear();
            java.util.Arrays.fill(metersWidths, -1);
            fittedFont = font;
            fittedStyleKey = sk;
        }
    }

    private int metersWidth(Font font, int meters, String dist) {
        if (meters >= 0 && meters < metersWidths.length) {
            int w = metersWidths[meters];
            if (w >= 0) return w;
            w = font.width(dist);
            metersWidths[meters] = w;
            return w;
        }
        return font.width(dist);
    }

    private FittedName fitName(Font font, String raw, int maxNameW) {
        nameProbe.raw = raw;
        nameProbe.maxW = maxNameW;
        FittedName hit = fittedNames.get(nameProbe);
        if (hit != null) return hit;
        if (fittedNames.size() >= 128) fittedNames.clear();
        String fitted = com.aurora.client.ui.util.AuroraFontRenderer.ellipsize(font, raw, maxNameW, 1);
        FittedName created = new FittedName(fitted, font.width(fitted));
        fittedNames.put(new NameKey(raw, maxNameW), created);
        return created;
    }

    /** Cached integer distance label ("0m".."1024m") to avoid per-frame allocations. */
    public static String metersLabel(int meters) {
        return meters >= 0 && meters < METERS_CACHE.length ? METERS_CACHE[meters] : meters + "m";
    }

    public void renderWorld(NativeWorld ctx) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) return;
        if (com.aurora.client.adapter.NativeUi.screen(mc) != null) return;

        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.waypointsEnabled) return;

        WaypointFeature feat = WaypointFeature.get();
        if (feat == null) return;

        List<Waypoint> list = feat.nearbyWaypoints();
        Waypoint preview = feat.preview();
        if (list.isEmpty() && preview == null) return;

        Camera cam = com.aurora.client.adapter.NativeUi.mainCamera(mc);
        if (cam == null) return;
        PoseStack matrices = ctx.poseStack();
        if (matrices == null) return;
        try (WorldGeometryBuffers consumers = WorldGeometryBuffers.begin(ctx)) {
            if (consumers == null) return;

            String curDim = dimensionString(mc);
            Vec3 camPos = cam.position();

            if (preview != null && curDim.equals(preview.dimension)) {
                drawBlocks(matrices, consumers, preview, camPos, 0, preview.color & 0xFFFFFF, 255, WaypointBlocks.LIMIT);
            }
            // Bound extra geometry independently so every ordinary marker retains its anchor.
            int extras = EXTRA_BLOCK_BUDGET;
            float beamWidth = (float) com.aurora.client.worldmap.MapTransform.bounded(cfg.waypointBeamWidth, .1, 1);
            int blockRadius = com.aurora.client.worldmap.MapTransform.bounded(cfg.waypointBlockRadius, 0, 16);

            String destination = feat.navigationId();
            int remaining = com.aurora.client.worldmap.MapTransform.bounded(cfg.waypointWorldMarkerLimit, 1, 64);
            for (Waypoint w : list) {
                if (w == null) continue;
                if (w.dimension != null && !w.dimension.equals(curDim)) continue;
                if (remaining-- <= 0) break;

                int a = (w.color >>> 24) & 0xFF;
                if (a == 0) a = 0xFF;
                int rgb = w.color & 0xFFFFFF;

                boolean selected = java.util.Objects.equals(w.id, destination);
                var mode = w.display == null ? cfg.waypointDisplay : w.display;
                boolean drawBlock = mode == AuroraConfig.WaypointDisplay.BLOCK || mode == AuroraConfig.WaypointDisplay.BOTH;
                if (mode != AuroraConfig.WaypointDisplay.BLOCK) {
                    double distance = Math.hypot(w.x + .5 - camPos.x, w.z + .5 - camPos.z);
                    float opacity = beamOpacity(distance);
                    if (opacity > 0) drawBeam(matrices, consumers, w, camPos, beamWidth,
                            beamHeight(distance), rgb, Math.round(a * opacity), selected);
                }
                if (drawBlock) extras = drawBlocks(matrices, consumers, w, camPos, blockRadius, rgb, a, extras);
                // Leave an exact landing mark even when the beam fades at close range.
                if (!drawBlock || selected) {
                    double inset = drawBlock ? .12 : .02;
                    WorldLineRenderer.drawHorizontalRect(WorldLineRenderer.getOccludedLineBuffer(consumers),
                            matrices.last().pose(), camPos, w.x + inset, w.x + 1 - inset,
                            w.y + 1.015, w.z + inset, w.z + 1 - inset,
                            (a << 24) | (selected && drawBlock ? 0xFFFFFF : rgb), selected ? 3 : 2, false);
                }
            }
        }
    }

    /** A camera inside a double-sided beam otherwise sees an opaque full-screen wall. */
    public static float beamOpacity(double horizontalDistance) {
        return (float) com.aurora.client.worldmap.MapTransform.bounded((horizontalDistance - 2) / 6, 0, 1);
    }

    /**
     * HUD-phase label pass. Iterates every active waypoint, projects its
     * anchor point through {@link net.minecraft.client.renderer.GameRenderer#projectPointToScreen},
     * and draws the name + distance with {@link GuiGraphicsExtractor}. Off-screen
     * waypoints are clamped to the screen edge with a small directional
     * arrow so users always know where they are.
     */
    public void renderHud(GuiGraphicsExtractor g, DeltaTracker tickCounter) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) return;
        if (com.aurora.client.adapter.NativeUi.screen(mc) != null) return;
        if (mc.options != null && com.aurora.client.adapter.NativeUi.isHudHidden(mc)) return;
        if (mc.debugEntries != null && mc.debugEntries.isOverlayVisible()) return;

        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.waypointsEnabled) return;

        WaypointFeature feat = WaypointFeature.get();
        if (feat == null) return;
        List<Waypoint> list = feat.nearbyWaypoints();
        Waypoint preview = feat.preview();
        if (preview != null) {
            String progress = PROGRESS[preview.blockCount()];
            g.text(mc.font, progress, (g.guiWidth() - mc.font.width(progress)) / 2, g.guiHeight() / 2 + 18, -1, true);
        }
        if (list.isEmpty() || !cfg.waypointShowLabel) return;

        Camera cam = com.aurora.client.adapter.NativeUi.mainCamera(mc);
        if (cam == null) return;

        String curDim = dimensionString(mc);
        Vec3 camPos = cam.position();
        Vector3fc fwd = cam.forwardVector();
        Vector3fc left = cam.leftVector();
        Font font = mc.font;
        syncFontMetrics(font);
        int sw = g.guiWidth();
        int sh = g.guiHeight();
        String navId = feat.navigationId();

        labelLayout.resetHud(sw, sh);
        var modules = com.aurora.client.AuroraClient.modules();
        if (modules != null) {
            reserveModule(modules.get(MinimapModule.ID), sw, sh);
            reserveModule(modules.get(KeystrokesModule.ID), sw, sh);
        }
        for (Waypoint w : list) {
            if (w == null) continue;
            if (w.dimension != null && !w.dimension.equals(curDim)) continue;

            // Behind-camera check first using dot product against camera forward:
            // behind-camera waypoints clamp to a vertical edge without needing NDC projection.
            if (w.label.layout() == WaypointLabel.Layout.HIDDEN) continue;
            WaypointMesh shape = w.blocks == null ? null : mesh(w.blocks);
            double anchorX = w.x + (shape == null ? .5 : shape.centerX());
            double anchorZ = w.z + (shape == null ? .5 : shape.centerZ());
            double rdx = anchorX - camPos.x;
            double rdz = anchorZ - camPos.z;
            // Bring the anchor down with the fading column. Looking straight at
            // the marked block up close must not produce an off-screen arrow.
            double anchorY = w.y + (shape == null ? 1 : shape.top()) + .25
                    + .85 * beamOpacity(Math.hypot(rdx, rdz));
            double rdy = anchorY - camPos.y;
            boolean inFront = fwd.x() * rdx + fwd.y() * rdy + fwd.z() * rdz > 0;

            float screenX;
            float screenY;
            String chevron = null;
            if (!inFront) {
                double leftDot = left.x() * rdx + left.y() * rdy + left.z() * rdz;
                screenX = leftDot > 0 ? LABEL_EDGE_MARGIN : sw - LABEL_EDGE_MARGIN;
                screenY = sh / 2f;
                chevron = leftDot > 0 ? "\uE5CB" : "\uE5CC";
            } else {
                Vec3 projected;
                try {
                    projected = mc.gameRenderer.projectPointToScreen(new Vec3(anchorX, anchorY, anchorZ));
                } catch (Throwable t) {
                    continue;
                }
                if (projected == null || Double.isNaN(projected.x) || Double.isNaN(projected.y)) continue;
                screenX = (float) ((projected.x * 0.5 + 0.5) * sw);
                screenY = (float) ((1.0 - (projected.y * 0.5 + 0.5)) * sh);
            }
            if (inFront) chevron = edgeChevron(screenX, screenY, sw, sh);
            screenX = Math.clamp(screenX, LABEL_EDGE_MARGIN, sw - LABEL_EDGE_MARGIN);
            screenY = Math.clamp(screenY, LABEL_EDGE_MARGIN, sh - LABEL_EDGE_MARGIN);

            // Direction follows the camera, distance follows the player even in third person.
            boolean selected = java.util.Objects.equals(w.id, navId);
            int meters = (int) Math.round(Math.sqrt(mc.player.position().distanceToSqr(w.x + .5, w.y + 1d, w.z + .5)));
            drawLabel(g, font, w, meters, w.y + 1 - mc.player.blockPosition().getY(), selected, chevron,
                    screenX, screenY, sw, sh, w.label.scale(cfg.waypointLabelScale), true);
        }
    }

    static String destinationDistance(int meters, int rise) {
        if (Math.abs(rise) < 4) return metersLabel(meters);
        return metersLabel(meters) + "  ·  " + metersLabel(Math.abs(rise)) + (rise > 0 ? " up" : " down");
    }

    private void reserveModule(HudModule module, int sw, int sh) {
        if (module == null || !module.enabled || !module.isConfigEnabled()) return;
        int w = module.getScaledWidth(), h = module.getScaledHeight();
        labelLayout.reserve(module.screenX(sw, w), module.screenY(sh, h), w, h);
    }

    /** Pick the first edge a ray from the screen center crosses, even at a corner. */
    static String edgeChevron(float x, float y, int width, int height) {
        float dx = x - width * .5f, dy = y - height * .5f;
        float halfW = width * .5f - LABEL_EDGE_MARGIN, halfH = height * .5f - LABEL_EDGE_MARGIN;
        if (Math.abs(dx) <= halfW && Math.abs(dy) <= halfH) return null;
        if (Math.abs(dx) * halfH > Math.abs(dy) * halfW) return dx < 0 ? "\uE5CB" : "\uE5CC";
        return dy < 0 ? "\uE5CE" : "\uE5CF";
    }

    /** The editor uses the same measurement, icon, text and frame path as the HUD. */
    public void preview(GuiGraphicsExtractor g, Font font, Waypoint w, int cx, int cy, int width, int height) {
        syncFontMetrics(font);
        drawLabel(g, font, w, 42, 0, false, null, cx, cy, width, height,
                w.label.scale(AuroraConfig.get().waypointLabelScale), false);
    }

    private static final int ICON = 20, GAP = 2;
    private final java.util.Map<String, ItemStack> items = new java.util.HashMap<>();

    private static ItemStack item(String key) {
        var id = Identifier.tryParse(key);
        if (id == null) return ItemStack.EMPTY;
        var item = BuiltInRegistries.ITEM.getValue(id);
        if (item == null || !id.equals(BuiltInRegistries.ITEM.getKey(item))) return ItemStack.EMPTY;
        if (!com.aurora.client.adapter.NativeGame.componentsBound(item.builtInRegistryHolder())) return ItemStack.EMPTY;
        return item.getDefaultInstance();
    }

    private void drawLabel(GuiGraphicsExtractor g, Font font, Waypoint w, int meters, int rise,
                           boolean selected, String chevron, float x, float y, int sw, int sh,
                           float scale, boolean hud) {
        var style = w.label;
        if (style.layout() == WaypointLabel.Layout.HIDDEN) return;
        boolean inline = style.layout() == WaypointLabel.Layout.INLINE;
        boolean distance = style.distance() && style.hasName();
        int icon = style.hasIcon() ? ICON : 0;
        int arrow = chevron == null ? 0 : 12;
        int lines = (style.hasName() ? 1 : 0) + (distance && selected ? 1 : 0);
        int textH = lines == 0 ? 0 : lines * (font.lineHeight + 1) + 5;
        int height = inline ? Math.max(icon, textH) : icon + textH + (icon > 0 && textH > 0 ? GAP : 0);
        if (!hud) scale = Math.min(scale, (float) sh / height);
        int available = (int) ((sw - 8) / scale) - arrow - (inline ? ICON + GAP : 0) - 10;
        if (available <= 0) return;
        String dist = distance ? (selected ? destinationDistance(meters, rise) : metersLabel(meters)) : "";
        int distW = !distance ? 0 : selected ? font.width(dist) : metersWidth(font, meters, dist);
        if (distW > available - 8) {
            dist = metersLabel(meters);
            distW = metersWidth(font, meters, dist);
        }
        int suffix = distance && !selected ? distW + 5 : 0;
        FittedName name = fitName(font, style.caption(w.name), Math.max(1, Math.min(selected ? 164 : 112, available - suffix)));
        int textW = lines == 0 ? 0 : 10 + Math.max(name.width() + suffix, distW);
        int contentW = inline ? ICON + GAP + textW : Math.max(icon, textW);
        int width = contentW + arrow;
        if (hud) {
            if (!labelLayout.placeHud(x, y, width * scale, height * scale, sw, sh, selected)) return;
            x = labelLayout.centerX();
            y = labelLayout.bottomY() - height * scale * .5f;
        }
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        g.pose().translate(-width * .5f, -height * .5f);
        if (icon > 0) {
            int ix = inline ? 0 : (contentW - icon) / 2;
            int iy = inline ? (height - icon) / 2 : 0;
            MapMarkers.hudPlate(g, ix, iy, icon, icon, w.color, style, selected);
            drawSymbol(g, font, w, ix + icon / 2, iy + icon / 2);
        }
        if (textH > 0) {
            int tx = inline ? ICON + GAP : (contentW - textW) / 2;
            int ty = inline ? (height - textH) / 2 : height - textH;
            MapMarkers.hudPlate(g, tx, ty, textW, textH, w.color, style, selected);
            float center = tx + textW * .5f;
            MapMarkers.text(g, font, name.text(), center - (name.width() + suffix) * .5f, ty + 3, -1, true);
            if (distance) MapMarkers.text(g, font, dist, selected ? center - distW * .5f : tx + textW - 5 - distW,
                    ty + 3 + (selected ? font.lineHeight + 1 : 0), 0xFFE1E6EE, true);
        }
        if (chevron != null) MaterialIconRenderer.drawIcon(g, font, chevron, contentW + 6, height * .5f, 12, -1);
        g.pose().popMatrix();
    }

    private void drawSymbol(GuiGraphicsExtractor g, Font font, Waypoint w, int cx, int cy) {
        if (!w.label.item().isEmpty()) {
            if (items.size() >= 512) items.clear();
            ItemStack stack = items.computeIfAbsent(w.label.item(), WaypointRenderer::item);
            if (!stack.isEmpty()) {
                g.item(stack, cx - 8, cy - 8);
                return;
            }
        }
        String glyph = IconCatalog.glyph(w.icon);
        if (!glyph.isEmpty() && MaterialIconRenderer.drawIconBudgeted(g, font, glyph, cx, cy, 16, -1)) return;
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().scale(1.65f, 1.65f);
        MapMarkers.waypoint(g, 0, 0, w, false);
        g.pose().popMatrix();
    }

    // ===== Beam =====

    /** Keep the column short nearby and legible over distant terrain. */
    static float beamHeight(double horizontalDistance) {
        return (float) Math.clamp(3 + horizontalDistance * .3, 3, 96);
    }

    private static void drawBeam(PoseStack matrices, WorldGeometryBuffers consumers, Waypoint w,
                                 Vec3 camera, float width, float height, int rgb, int alpha, boolean selected) {
        matrices.pushPose();
        matrices.translate(w.x + .5 - camera.x, w.y + 1d - camera.y, w.z + .5 - camera.z);
        Matrix4f m = matrices.last().pose();
        VertexConsumer buf = consumers.getBuffer(RenderTypes.debugQuads());
        // A narrow, bright core distinguishes the destination with labels disabled.
        beamColumn(buf, m, width * .5f, height, (Math.round(alpha * .33f) << 24) | rgb);
        if (selected) {
            int light = 0x808080 + ((rgb & 0xFEFEFE) >>> 1);
            beamColumn(buf, m, width * .18f, height, (Math.round(alpha * .8f) << 24) | light);
        }
        matrices.popPose();
    }

    private static void beamColumn(VertexConsumer buf, Matrix4f m, float r, float height, int color) {
        beamFace(buf, m, -r, -r, r, -r, height, color);
        beamFace(buf, m, r, -r, r, r, height, color);
        beamFace(buf, m, r, r, -r, r, height, color);
        beamFace(buf, m, -r, r, -r, -r, height, color);
    }

    /** Debug quads are two-sided on every adapter. Fade each face to transparent at its top. */
    private static void beamFace(VertexConsumer buf, Matrix4f m, float x1, float z1, float x2, float z2,
                                 float height, int color) {
        emitQuadVertex(buf, m, x1, 0, z1, color);
        emitQuadVertex(buf, m, x2, 0, z2, color);
        emitQuadVertex(buf, m, x2, height, z2, color & 0xFFFFFF);
        emitQuadVertex(buf, m, x1, height, z1, color & 0xFFFFFF);
    }

    private static void emitQuadVertex(VertexConsumer buf, Matrix4f m, float x, float y, float z, int argb) {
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

    // ===== Block highlight =====

    /**
     * Tiny outward expansion (in blocks) on every face of the highlight so
     * its surfaces sit just proud of the real block they cover. Without
     * this the fill/outline quads are coplanar with the world block faces
     * and depth-fight, which reads as flicker as the camera moves. Matches
     * the epsilon strategy used by {@code BlockOverlayRenderer}.
     */
    private static final float HIGHLIGHT_EPSILON = 0.010f;

    private int drawBlocks(PoseStack matrices, WorldGeometryBuffers consumers, Waypoint w, Vec3 camera,
                           int radius, int rgb, int alpha, int remaining) {
        if (w.blocks == null || w.blocks.offsets().size() > remaining) {
            // A partial mesh would leave open faces. Keep the anchor when the whole shape cannot fit.
            drawBlockHighlight(matrices, consumers, w.x, w.y, w.z, camera, w.blocks == null ? radius : 0, rgb, alpha);
            return remaining;
        }
        var faces = mesh(w.blocks).faces();
        Matrix4f pose = matrices.last().pose();
        double x = w.x - camera.x, y = w.y - camera.y, z = w.z - camera.z;
        int fill = (Math.round(alpha * .2f) << 24) | rgb;
        VertexConsumer buf = consumers.getBuffer(RenderTypes.debugQuads());
        for (int i = 0; i < faces.size(); i++) {
            var face = faces.get(i);
            emitCorner(buf, pose, x, y, z, face.a(), fill);
            emitCorner(buf, pose, x, y, z, face.b(), fill);
            emitCorner(buf, pose, x, y, z, face.c(), fill);
            emitCorner(buf, pose, x, y, z, face.d(), fill);
        }
        int override = AuroraConfig.get().waypointBlockOutlineColorOverride;
        int line = (Math.min(255, alpha + 38) << 24) | (override == 0 ? rgb : override & 0xFFFFFF);
        VertexConsumer lines = WorldLineRenderer.getOccludedLineBuffer(consumers);
        for (int i = 0; i < faces.size(); i++) {
            var face = faces.get(i);
            if (face.firstEdge()) edge(lines, pose, camera, w, face.a(), face.b(), line);
            if (face.lastEdge()) edge(lines, pose, camera, w, face.c(), face.d(), line);
        }
        return remaining - w.blocks.offsets().size();
    }

    private static void emitCorner(VertexConsumer buf, Matrix4f m, double x, double y, double z,
                                   WaypointMesh.Vertex v, int fill) {
        emitQuadVertex(buf, m, (float) (x + v.x()), (float) (y + v.y()), (float) (z + v.z()), fill);
    }

    private static void edge(VertexConsumer lines, Matrix4f pose, Vec3 camera, Waypoint w,
                             WaypointMesh.Vertex a, WaypointMesh.Vertex b, int color) {
        WorldLineRenderer.drawLine(lines, pose, camera, w.x + a.x(), w.y + a.y(), w.z + a.z(),
                w.x + b.x(), w.y + b.y(), w.z + b.z(), color, 2, false);
    }

    /**
     * Draws a translucent filled box + a brighter outline at the waypoint's
     * stored block position. The radius expands only across the horizontal
     * (X/Z) plane centred on the block; the highlight is always exactly one
     * block tall. {@code radius == 0} is a single block; {@code radius == r}
     * is a {@code (2r+1) × (2r+1)} flat slab one block high.
     *
     * <p>The translucent fill retains the existing debug-quad pass. The outline
     * uses Aurora's shared camera-relative GPU-expanded line path at a fixed
     * device-pixel width, so distant edges do not shrink into subpixel slabs.
     */
    private static void drawBlockHighlight(PoseStack matrices, WorldGeometryBuffers consumers,
                                            int x, int y, int z, Vec3 camPos, int radius,
                                            int rgb, int a) {
        matrices.pushPose();
        Matrix4f m = matrices.last().pose();

        // Horizontal radius on X/Z; always a single block of height so the
        // overlay marks the floor tile without rising into a column.
        float x1 = (float) (x - radius - camPos.x) - HIGHLIGHT_EPSILON;
        float y1 = (float) (y - camPos.y) - HIGHLIGHT_EPSILON;
        float z1 = (float) (z - radius - camPos.z) - HIGHLIGHT_EPSILON;
        float x2 = (float) (x + radius + 1 - camPos.x) + HIGHLIGHT_EPSILON;
        float y2 = (float) (y + 1 - camPos.y) + HIGHLIGHT_EPSILON;
        float z2 = (float) (z + radius + 1 - camPos.z) + HIGHLIGHT_EPSILON;

        VertexConsumer buf = consumers.getBuffer(RenderTypes.debugQuads());

        // Preserve the block texture beneath the tint.
        int fillArgb = (Math.round(a * .2f) << 24) | rgb;
        cubeFaces(buf, m, x1, y1, z1, x2, y2, z2, fillArgb);

        // Aurora's shared GPU-expanded lines retain a two-device-pixel stroke
        // at any distance; camera subtraction stays in double precision.
        int override = AuroraConfig.get().waypointBlockOutlineColorOverride;
        int lineArgb = (Math.min(255, a + 38) << 24) | (override == 0 ? rgb : override & 0xFFFFFF);
        WorldLineRenderer.drawBoxOutline(WorldLineRenderer.getOccludedLineBuffer(consumers), m, camPos,
                x - radius - (double) HIGHLIGHT_EPSILON, y - (double) HIGHLIGHT_EPSILON,
                z - radius - (double) HIGHLIGHT_EPSILON,
                x + radius + 1d + HIGHLIGHT_EPSILON, y + 1d + HIGHLIGHT_EPSILON,
                z + radius + 1d + HIGHLIGHT_EPSILON, lineArgb, 2, false);

        matrices.popPose();
    }

    /** Six two-sided faces of the highlight slab. */
    private static void cubeFaces(VertexConsumer buf, Matrix4f m,
                                   float x1, float y1, float z1,
                                   float x2, float y2, float z2,
                                   int argb) {
        // -Y / +Y
        quad(buf, m, x1, y1, z2, x2, y1, z2, x2, y1, z1, x1, y1, z1, argb);
        quad(buf, m, x1, y2, z1, x2, y2, z1, x2, y2, z2, x1, y2, z2, argb);
        // -Z / +Z
        quad(buf, m, x1, y1, z1, x2, y1, z1, x2, y2, z1, x1, y2, z1, argb);
        quad(buf, m, x2, y1, z2, x1, y1, z2, x1, y2, z2, x2, y2, z2, argb);
        // -X / +X
        quad(buf, m, x1, y1, z2, x1, y1, z1, x1, y2, z1, x1, y2, z2, argb);
        quad(buf, m, x2, y1, z1, x2, y1, z2, x2, y2, z2, x2, y2, z1, argb);
    }
}
