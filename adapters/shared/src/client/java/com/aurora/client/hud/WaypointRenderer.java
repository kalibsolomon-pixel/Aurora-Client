package com.aurora.client.hud;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.hud.module.HudModule;
import com.aurora.client.hud.module.KeystrokesModule;
import com.aurora.client.hud.module.MinimapModule;
import com.aurora.client.worldmap.MapMarkers;
import com.aurora.client.worldmap.WaypointBlocks;
import com.aurora.client.ui.util.MaterialIconRenderer;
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
    private final com.aurora.client.worldmap.MarkerLabelLayout labelLayout = new com.aurora.client.worldmap.MarkerLabelLayout();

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
        double scale = com.aurora.client.worldmap.MapTransform.bounded(cfg.waypointLabelScale, .5, 3);
        int maxPlateWidth = (int) ((sw - 8) / scale);
        int lineH = font.lineHeight;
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
            double rdx = (w.x + 0.5) - camPos.x;
            double rdz = (w.z + 0.5) - camPos.z;
            // Bring the anchor down with the fading column. Looking straight at
            // the marked block up close must not produce an off-screen arrow.
            double anchorY = w.y + 1.0 + 1.2 * beamOpacity(Math.hypot(rdx, rdz));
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
                    projected = mc.gameRenderer.projectPointToScreen(new Vec3(w.x + 0.5, anchorY, w.z + 0.5));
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
            String dist = selected ? destinationDistance(meters, w.y + 1 - mc.player.blockPosition().getY())
                    : metersLabel(meters);
            int arrowW = chevron == null ? 0 : 12;
            int distW = selected ? font.width(dist) : metersWidth(font, meters, dist);
            if (selected && distW + arrowW + 12 > maxPlateWidth) {
                dist = metersLabel(meters);
                distW = metersWidth(font, meters, dist);
            }
            int maxNameW = selected ? Math.min(164, maxPlateWidth - 26)
                    : Math.min(96, maxPlateWidth - 26 - distW - arrowW);
            if (maxNameW <= 0) continue;
            String rawName = (w.name == null || w.name.isEmpty()) ? "Waypoint" : w.name;
            FittedName fitted = fitName(font, rawName, maxNameW);
            String name = fitted.text();
            int nameW = fitted.width();
            int boxW = selected ? Math.max(nameW + 26, distW + arrowW + 12)
                    : nameW + 26 + distW + arrowW;
            int boxH = selected ? lineH * 2 + 10 : lineH + 6;
            if (!labelLayout.placeHud(screenX, screenY, (float) (boxW * scale), (float) (boxH * scale),
                    sw, sh, selected)) continue;
            drawHudLabel(g, font, labelLayout.centerX(), labelLayout.bottomY(), name, dist,
                    nameW, distW, boxW, boxH, w, selected, (float) scale, chevron);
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

    /** One line per ordinary marker. The destination gets a second line for elevation. */
    private static void drawHudLabel(GuiGraphicsExtractor g, Font font, float screenX, float screenY,
                                     String name, String dist, int nameW, int distW, int boxW, int boxH,
                                     Waypoint waypoint, boolean selected, float scale, String chevron) {
        g.pose().pushMatrix();
        g.pose().translate(screenX, screenY);
        g.pose().scale(scale, scale);
        g.pose().translate(-boxW / 2f, -boxH);

        MapMarkers.hudPlate(g, boxW, boxH, waypoint.color, selected);
        float nameX = selected ? (boxW + 14 - nameW) * .5f : 15;
        float nameY = selected ? 5 : 3;
        MapMarkers.waypoint(g, nameX - 8, nameY + font.lineHeight * .5f, waypoint, selected);
        MapMarkers.text(g, font, name, nameX, nameY, 0xFFFFFFFF, false);
        float distanceX = selected ? (boxW - distW + (chevron == null ? 0 : 12)) * .5f : boxW - distW - 5;
        float distanceY = selected ? boxH - font.lineHeight - 3 : nameY;
        MapMarkers.text(g, font, dist, distanceX, distanceY, 0xFFD6DCE5, false);
        if (chevron != null) {
            float gui = Minecraft.getInstance().getWindow().getGuiScale();
            float em = 12 * MapMarkers.density(g) / gui;
            float cx = MapMarkers.pixelX(g, distanceX - 7, distanceY + font.lineHeight * .5f) / gui;
            float cy = MapMarkers.pixelY(g, distanceX - 7, distanceY + font.lineHeight * .5f) / gui;
            g.pose().pushMatrix(); g.pose().identity();
            MaterialIconRenderer.drawIcon(g, font, chevron, cx, cy, em, 0xFFFFFFFF);
            g.pose().popMatrix();
        }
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

    private static int drawBlocks(PoseStack matrices, WorldGeometryBuffers consumers, Waypoint w, Vec3 camera,
                                  int radius, int rgb, int alpha, int remaining) {
        drawBlockHighlight(matrices, consumers, w.x, w.y, w.z, camera, w.blocks == null ? radius : 0, rgb, alpha);
        if (w.blocks != null) {
            var offsets = w.blocks.offsets();
            for (int i = 0; i < offsets.size() && remaining > 0; i++, remaining--) {
                var o = offsets.get(i);
                drawBlockHighlight(matrices, consumers, w.x + o.x(), w.y + o.y(), w.z + o.z(), camera, 0, rgb, alpha);
            }
        }
        return remaining;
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
