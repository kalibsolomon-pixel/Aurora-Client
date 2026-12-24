package com.aurora.client.worldmap.screen;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeKeyboard;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.screen.FeatureDetailScreen;
import com.aurora.client.screen.FeatureRegistry;
import com.aurora.client.screen.WaypointEditScreen;
import com.aurora.client.screen.WaypointManagerScreen;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.OverlayLayout;
import com.aurora.client.util.KeyCombo;
import com.aurora.client.worldmap.*;
import com.aurora.client.worldmap.cache.OverviewCache;
import com.aurora.client.worldmap.cache.RegionCache;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import com.aurora.client.adapter.NativePipelines;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.List;

/** Unified explored map: cursor-anchored smooth zoom, clipped region LOD,
 * separate archive browsing, shared waypoint editor and coordinate navigation. */
public final class WorldMapScreen extends NativeGui.ScreenBase implements ThemedScreen {
    /** The window owns the one backdrop capture; child buttons/rows use cached faces
     *  (a per-button blur tinted each control by whatever sat behind it). */
    @Override public boolean parentGlassOnly() { return true; }
    /** Full-screen world map stays in Minecraft's GUI units (ADR 0011). */
    @Override public boolean usesMenuScale() { return false; }
    private final MapViewport viewport = new MapViewport();
    private boolean follow = true, dragging;
    private ButtonWidget dimensionButton;
    private EditBox coordinates;
    private long lastFrame;
    private List<Waypoint> markers = List.of();
    private Waypoint target;
    private long markerRevision = -1, lastMarkers;
    private double markerX, markerZ, markerScale;
    private String markerDimension = "";
    private String status = "";
    private final MarkerLabelLayout nameLayout = new MarkerLabelLayout();

    private final Screen parent;
    private boolean actionsOpen;
    private ButtonWidget actions;
    private int menuX, menuY, menuW, menuH;
    private Waypoint menuPoint;
    private int menuWorldX, menuWorldZ;

    public WorldMapScreen() { this(null); }

    public WorldMapScreen(Screen parent) {
        super(Component.literal("World Map"));
        this.parent = parent;
    }

    // ---- Chrome geometry (premium-design audit, 2026-10-19) ----
    // One top toolbar bar (navigation leading, screen actions trailing, Done
    // last) and one slim bottom status bar. On narrow windows the toolbar
    // wraps to two rows instead of overlapping. Everything between the bars
    // is map; click/scroll guards use these same bounds.
    private static final int BAR_PAD = 4, CTRL_H = 22, GAP = 6, STATUS_H = 20;
    private static final int ICON_RADIUS = 4, HIT_RADIUS = 8;
    private int topBarH = 30;
    private int topBarBottom() { return BAR_PAD + topBarH; }
    private int statusTop() { return height - BAR_PAD - STATUS_H; }

    @Override protected void rebuildWidgets() {
        boolean editing = coordinates != null && coordinates.isFocused();
        super.rebuildWidgets();
        if (editing) setFocused(coordinates);
    }

    @Override protected void init() {
        viewport.constrainSize(width, height);
        markerRevision = -1;
        int inner = width - 2 * BAR_PAD - 2 * 6;
        int left = BAR_PAD + 6, right = width - BAR_PAD - 6;
        int dimW = 100, coordW = 96, goW = 36, doneW = 52;
        int lead = dimW + GAP + coordW + 4 + goW;
        int wideAction = 70;
        int trail = 3 * wideAction + 2 * GAP + GAP + doneW;
        boolean wide = lead + 12 + trail <= inner;
        int actionW = wide ? wideAction : Math.max(40, (inner - dimW - 3 * GAP) / 3);
        topBarH = wide ? 30 : 56;
        int row1 = BAR_PAD + 4, row2 = row1 + CTRL_H + 4;
        dimensionButton = addRenderableWidget(ButtonWidget.semantic(left, row1, dimW, CTRL_H,
                Component.literal(dimensionLabel(dimW)), "Browse dimension maps; live terrain capture continues.", () -> {
                    WorldMapClient engine = WorldMapClient.get();
                    if (engine != null) engine.cycleDimension();
                    follow = false; markerRevision = -1;
                    dimensionButton.setMessage(Component.literal(dimensionLabel(dimensionButton.getWidth())));
                }));
        // The field shares the row's control height and gap, so it lines up with Go and Done.
        int coordX = wide ? left + dimW + GAP : left, coordY = wide ? row1 : row2;
        if (coordinates == null) {
            coordinates = new EditBox(font, coordX, coordY, coordW - (GAP - 4), CTRL_H, Component.literal("Go to X Z"));
            coordinates.setMaxLength(40);
            coordinates.setHint(Component.literal("X Z or X Y Z"));
            coordinates.setResponder(value -> status = "");
        } else {
            coordinates.setX(coordX);
            coordinates.setY(coordY);
        }
        addRenderableWidget(coordinates);
        addRenderableWidget(ButtonWidget.semantic(coordX + coordW + 4, coordY, goW, CTRL_H, Component.literal("Go"),
                "Enter X Z or paste X Y Z from Waypoints.", this::goToCoordinates));
        int doneX = right - doneW, doneY = wide ? row1 : row2;
        addRenderableWidget(ButtonWidget.semantic(doneX, doneY, doneW, CTRL_H,
                Component.literal("Done"), "Close the map.", this::onClose)
                .glassStyle(com.aurora.client.ui.component.Button.GlassStyle.STAINED).primary(true));
        int actionsRight = wide ? doneX - GAP : right;
        int ax = actionsRight - 3 * actionW - 2 * GAP;
        addRenderableWidget(ButtonWidget.semantic(ax, row1, actionW, CTRL_H,
                Component.literal("Player"), "Return to the live dimension and follow the player. Shortcut P.", this::centerPlayer));
        addRenderableWidget(ButtonWidget.semantic(ax + actionW + GAP, row1, actionW, CTRL_H,
                Component.literal("Waypoints"), "Search, edit and organize this world's waypoints.",
                () -> com.aurora.client.adapter.NativeUi.setScreen(minecraft, new WaypointManagerScreen(this))));
        addRenderableWidget(ButtonWidget.semantic(ax + 2 * (actionW + GAP), row1, actionW, CTRL_H,
                Component.literal("Settings"), "Map appearance, caching and legacy import.",
                () -> com.aurora.client.adapter.NativeUi.setScreen(minecraft, new FeatureDetailScreen(this,
                        FeatureRegistry.modules().stream().filter(f -> f.id.equals("world_map")).findFirst().orElseThrow()))));
        int actionsW = Math.min(width / 3, Math.max(68, font.width("Actions") + 22));
        actions = addRenderableWidget(ButtonWidget.semantic(right - actionsW, statusTop() + 1,
                actionsW, STATUS_H - 2, Component.literal("Actions"),
                "Map controls and actions at the center. Shift-right-click to choose a point.", () -> {
                    if (actionsOpen) closeActions();
                    else openActions(width / 2, height / 2);
                }));
        if (actionsOpen) buildActions();
        if (follow) centerPlayer();
        lastFrame = System.nanoTime();
    }

    private void openActions(int x, int y) {
        dragging = false;
        actionsOpen = true;
        menuWorldX = (int) Math.floor(viewport.worldX(x, width));
        menuWorldZ = (int) Math.floor(viewport.worldZ(y, height));
        menuPoint = null;
        for (var marker : markers) {
            if (markerHit(x, y, screenX(marker.x + .5), screenZ(marker.z + .5))) {
                menuPoint = marker;
                break;
            }
        }
        setFocused(null);
        rebuildWidgets();
    }

    private void closeActions() {
        actionsOpen = false;
        menuPoint = null;
        rebuildWidgets();
    }

    private void buildActions() {
        menuW = Math.min(width - 2 * BAR_PAD, Math.max(210, font.width("Shift-click a marker to navigate") + 36));
        menuX = width - BAR_PAD - menuW;
        menuH = 3 * CTRL_H + 2 * (font.lineHeight + 4) + 22;
        menuY = statusTop() - menuH - 3;
        int x = menuX + GAP, y = menuY + menuH - 3 * (CTRL_H + 4) - 2, w = menuW - 2 * GAP;
        addRenderableWidget(ButtonWidget.semantic(x, y, w, CTRL_H,
                Component.literal("Add here · Right-click"), "Add a waypoint at " + menuWorldX + ", " + menuWorldZ,
                () -> { closeActions(); addAt(menuWorldX, menuWorldZ); }));
        var point = menuPoint;
        var feature = WaypointFeature.get();
        boolean stop = point != null && feature != null && point.id.equals(feature.navigationId());
        addRenderableWidget(ButtonWidget.semantic(x, y + CTRL_H + 4, w, CTRL_H,
                Component.literal(stop ? "Stop navigation · Shift-click" : "Navigate · Shift-click a marker"),
                "Choose a waypoint with Shift-right-click.", () -> {
                    if (feature != null && point != null) feature.navigateTo(stop ? null : point);
                    closeActions();
                })).active = point != null;
        addRenderableWidget(ButtonWidget.semantic(x, y + 2 * (CTRL_H + 4), w, CTRL_H,
                Component.literal("Follow player · P"), "Return to the live dimension.",
                () -> { closeActions(); centerPlayer(); }));
    }

    private void addAt(int x, int z) {
        int y = minecraft.player == null ? 64 : minecraft.player.blockPosition().getY();
        com.aurora.client.adapter.NativeUi.setScreen(minecraft, new WaypointEditScreen(this,
                new Waypoint("Waypoint", x, y, z, dimension(), 0xFFFFAA00), true));
    }

    private String dimension() {
        WorldMapClient engine = WorldMapClient.get();
        return engine == null ? "" : engine.dimensionId();
    }
    private String dimensionLabel(int width) {
        return AuroraFontRenderer.ellipsize(font, displayDimension(dimension()), width - 10, 1);
    }

    /** "minecraft:the_nether" -> "The Nether"; modded ids keep only their path, title-cased. */
    public static String displayDimension(String id) {
        if (id == null || id.isEmpty()) return "Unknown";
        String path = id.substring(id.indexOf(':') + 1);
        StringBuilder out = new StringBuilder(path.length());
        boolean upper = true;
        for (char c : path.toCharArray()) {
            if (c == '_' || c == '/' || c == '-') { out.append(' '); upper = true; continue; }
            out.append(upper ? Character.toUpperCase(c) : c);
            upper = false;
        }
        return out.toString();
    }

    private void centerPlayer() {
        WorldMapClient engine = WorldMapClient.get();
        if (engine != null) engine.restoreLiveDimension();
        follow = true;
        if (minecraft.player != null) viewport.center(minecraft.player.getX(), minecraft.player.getZ());
        if (dimensionButton != null) dimensionButton.setMessage(Component.literal(dimensionLabel(dimensionButton.getWidth())));
    }

    private void goToCoordinates() {
        if (!viewport.goTo(coordinates.getValue())) {
            status = "Enter X Z or X Y Z";
            return;
        }
        follow = false;
        status = "";
        setFocused(null);
    }

    private void centerDestination() {
        WorldMapClient engine = WorldMapClient.get();
        if (engine == null || target == null) return;
        engine.viewDimension(target.dimension);
        follow = false;
        viewport.center(target.x + .5, target.z + .5);
        markerRevision = -1;
        status = "";
        dimensionButton.setMessage(Component.literal(dimensionLabel(dimensionButton.getWidth())));
    }

    private String location(Waypoint waypoint) {
        if (minecraft.player == null || minecraft.level == null
                || !waypoint.dimension.equals(minecraft.level.dimension().identifier().toString()))
            return displayDimension(waypoint.dimension);
        return Math.round(Math.sqrt(WaypointQuery.distanceSquared(waypoint,
                minecraft.player.getX(), minecraft.player.getZ()))) + "m";
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {}
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        long now = System.nanoTime();
        viewport.advance((now - lastFrame) / 1_000_000_000d, width, height); lastFrame = now;
        if (follow && minecraft.player != null) viewport.center(minecraft.player.getX(), minecraft.player.getZ());
        g.fill(0, 0, width, height, 0xFF121417);
        g.enableScissor(0, 0, width, height);
        drawTerrain(g);
        var feature = WaypointFeature.get();
        String destination = feature == null ? null : feature.navigationId();
        updateMarkers(now, feature, destination);
        Waypoint hovered = null;
        boolean showNames = AuroraConfig.get().worldMapShowWaypointNames;
        nameLayout.reset();
        nameLayout.reserve(BAR_PAD, BAR_PAD, width - 2 * BAR_PAD, topBarH);
        nameLayout.reserve(BAR_PAD, statusTop(), width - 2 * BAR_PAD, STATUS_H);
        if (minecraft.player != null && minecraft.level != null
                && dimension().equals(minecraft.level.dimension().identifier().toString()))
            nameLayout.reserve(screenX(minecraft.player.getX()) - 8, screenZ(minecraft.player.getZ()) - 8, 16, 16);
        // Establish every icon's exclusion before offering names. A later icon
        // must never overwrite an already-painted label in a dense group.
        // Draw the highest-priority marker last so the top icon, hover and click agree.
        for (int i = markers.size() - 1; i >= 0; i--) {
            Waypoint marker = markers.get(i);
            int x = screenX(marker.x + .5), y = screenZ(marker.z + .5);
            if (x < -8 || y < -8 || x > width + 8 || y > height + 8) continue;
            boolean selected = marker.id.equals(destination);
            MapMarkers.waypoint(g, x, y, marker, selected);
            nameLayout.reserve(x - 7, y - 7, 14, 14);
            if (markerHit(mx, my, x, y)) hovered = marker;
        }
        for (Waypoint marker : markers) {
            int x = screenX(marker.x + .5), y = screenZ(marker.z + .5);
            if (x < -8 || y < -8 || x > width + 8 || y > height + 8) continue;
            boolean selected = marker.id.equals(destination);
            if (showNames && (viewport.scale() >= 1 || selected)) {
                String name = AuroraFontRenderer.ellipsize(font, marker.name, Math.min(150, width - 24), 1);
                int textWidth = font.width(name);
                float labelW = textWidth + 8, labelH = font.lineHeight + 6;
                if (nameLayout.place(x + 12 + labelW * .5f, y + labelH * .5f, labelW, labelH, width, height)
                        || nameLayout.place(x - 12 - labelW * .5f, y + labelH * .5f, labelW, labelH, width, height)
                        || nameLayout.place(x, y - 10, labelW, labelH, width, height)
                        || nameLayout.place(x, y + 10 + labelH, labelW, labelH, width, height)) {
                    MapMarkers.labelPlate(g, nameLayout.centerX(), nameLayout.bottomY() - (font.lineHeight + 6) * .5f,
                            textWidth + 8, font.lineHeight + 6, marker.color);
                    MapMarkers.text(g, font, name, nameLayout.centerX() - textWidth * .5f,
                            nameLayout.bottomY() - font.lineHeight - 3, 0xFFFFFFFF, false);
                }
            }
        }
        if (minecraft.player != null && minecraft.level != null
                && dimension().equals(minecraft.level.dimension().identifier().toString())) {
            double yaw = Math.toRadians(minecraft.player.getYRot());
            int x = screenX(minecraft.player.getX()), y = screenZ(minecraft.player.getZ());
            if (x >= 0 && y >= 0 && x < width && y < height) MapMarkers.player(g, x, y, -Math.sin(yaw), Math.cos(yaw));
        }
        g.disableScissor();
        // Opaque semantic surfaces keep controls readable over deferred terrain tiles.
        int barR = Math.round(AuroraTheme.RADIUS);
        MaterialSurface.floatingPanel(g, BAR_PAD, BAR_PAD, width - 2 * BAR_PAD, topBarH, barR);
        MaterialSurface.floatingPanel(g, BAR_PAD, statusTop(), width - 2 * BAR_PAD, STATUS_H,
                Math.round(AuroraTheme.RADIUS_SMALL));
        int textY = statusTop() + (STATUS_H - font.lineHeight) / 2 + 1;
        String position = (int) Math.floor(viewport.worldX(mx, width)) + ", "
                + (int) Math.floor(viewport.worldZ(my, height)) + "  \u00b7  " +
                String.format(java.util.Locale.ROOT, "%.2f px/block", viewport.scale());
        position = AuroraFontRenderer.ellipsize(font, position, actions.getX() - BAR_PAD - 14, 1);
        g.text(font, position, BAR_PAD + 8, textY, ThemeManager.color(ThemeToken.ON_SURFACE), false);
        // Right side of the status bar: a transient status message, else the
        // gesture hint (muted; dropped entirely when there is no room).
        int trailingRoom = actions.getX() - BAR_PAD - 30 - font.width(position);
        String trailing = !status.isEmpty() ? status : target == null ? gestureHint(trailingRoom)
                : "D to center  ·  " + location(target) + "  ·  " + target.name;
        if (trailingRoom > 40 && !trailing.isEmpty()) {
            String fitted = AuroraFontRenderer.ellipsize(font, trailing, trailingRoom, 1);
            g.text(font, fitted, actions.getX() - 6 - font.width(fitted), textY,
                    ThemeManager.color(status.isEmpty() ? ThemeToken.ON_BACKGROUND_MUTED : ThemeToken.ON_SURFACE), false);
        }
        if (actionsOpen) {
            MaterialSurface.floatingPanel(g, menuX, menuY, menuW, menuH, 5);
            String at = menuPoint == null ? menuWorldX + ", " + menuWorldZ : menuPoint.name;
            g.text(font, AuroraFontRenderer.ellipsize(font, at, menuW - 16, 1), menuX + 8, menuY + 6,
                    MaterialSurface.color(ThemeToken.ON_SURFACE), false);
            g.text(font, AuroraFontRenderer.ellipsize(font, "Drag to pan · Wheel to zoom", menuW - 16, 1),
                    menuX + 8, menuY + 10 + font.lineHeight, MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        }
        super.extractRenderState(g, mx, my, delta);
        if (!actionsOpen && hovered != null && my >= topBarBottom() && my < statusTop()) {
            String details = hovered.x + ", " + hovered.y + ", " + hovered.z + "  ·  " + location(hovered);
            String action = hovered.id.equals(destination) ? "Shift-click to stop navigation" : "Shift-click to navigate";
            int tw = Math.min(width - 16, Math.max(font.width(hovered.name),
                    Math.max(font.width(details), font.width(action))) + 16);
            int line = font.lineHeight + 3, th = 3 * line + 10;
            long pos = OverlayLayout.tooltip(0, topBarBottom(), width, statusTop(), mx - 5, my - 5, 10, 10, tw, th);
            if (pos == OverlayLayout.NO_POSITION) return;
            int tx = OverlayLayout.x(pos), ty = OverlayLayout.y(pos);
            MaterialSurface.floatingTooltip(g, tx, ty, tw, th, 4, 6, 7);
            g.text(font, AuroraFontRenderer.ellipsize(font, hovered.name, tw - 12, 1), tx + 6, ty + 7,
                    ThemeManager.color(ThemeToken.ON_SURFACE), false);
            g.text(font, AuroraFontRenderer.ellipsize(font, details, tw - 12, 1), tx + 6, ty + 7 + line,
                    ThemeManager.color(ThemeToken.ON_SURFACE), false);
            g.text(font, AuroraFontRenderer.ellipsize(font, action, tw - 12, 1), tx + 6, ty + 7 + 2 * line,
                    ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        }
    }

    private static final String[] GESTURE_HINTS = {
            "Drag to pan", "Scroll to zoom", "Right-click to add", "Click to edit", "Shift-click to navigate", "P to follow"};

    private int cachedHintRoom = Integer.MIN_VALUE;
    private int cachedHintStyle = Integer.MIN_VALUE;
    private String cachedHint = "";

    /**
     * The gesture hints that fit {@code room} as whole phrases, most important first; a phrase
     * that does not fit is dropped rather than cut mid-word (owner overflow rule).
     */
    private String gestureHint(int room) {
        int styleKey = AuroraFontRenderer.styleKey();
        if (room == cachedHintRoom && styleKey == cachedHintStyle) return cachedHint;
        String joined = "";
        for (String hint : GESTURE_HINTS) {
            String next = joined.isEmpty() ? hint : joined + "  ·  " + hint;
            if (font.width(next) > room) break;
            joined = next;
        }
        cachedHintRoom = room;
        cachedHintStyle = styleKey;
        cachedHint = joined;
        return joined;
    }

    private int screenX(double x) { return (int) Math.floor((x - viewport.x) * viewport.scale() + width * .5); }
    private int screenZ(double z) { return (int) Math.floor((z - viewport.z) * viewport.scale() + height * .5); }

    private void drawTerrain(GuiGraphicsExtractor g) {
        WorldMapClient engine = WorldMapClient.get();
        if (engine == null) return;
        double left = viewport.worldX(0, width), top = viewport.worldZ(0, height);
        int rx0 = (int) Math.floor(left / 512), rz0 = (int) Math.floor(top / 512);
        int rx1 = (int) Math.floor(viewport.worldX(width, width) / 512);
        int rz1 = (int) Math.floor(viewport.worldZ(height, height) / 512);
        boolean overview = viewport.scale() <= .25 || (rx1 - rx0 + 1L) * (rz1 - rz0 + 1L)
                > MapTransform.bounded(AuroraConfig.get().worldMapCacheRegions, 8, 256);
        int cx = (rx0 + rx1) >> 1, cz = (rz0 + rz1) >> 1;
        int rings = Math.max(Math.max(cx - rx0, rx1 - cx), Math.max(cz - rz0, rz1 - cz));
        // Center-first IO and texture requests: a large pan never has to load an
        // entire top-left quadrant before showing the area under the cursor.
        for (int ring = 0; ring <= rings; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                int rx = cx + dx;
                if (rx < rx0 || rx > rx1) continue;
                if (cz - ring >= rz0) drawRegion(g, engine, rx, cz - ring, overview);
                if (ring > 0 && cz + ring <= rz1) drawRegion(g, engine, rx, cz + ring, overview);
            }
            for (int dz = -ring + 1; dz < ring; dz++) {
                int rz = cz + dz;
                if (rz < rz0 || rz > rz1) continue;
                if (cx - ring >= rx0) drawRegion(g, engine, cx - ring, rz, overview);
                if (cx + ring <= rx1) drawRegion(g, engine, cx + ring, rz, overview);
            }
        }
    }

    private void drawRegion(GuiGraphicsExtractor g, WorldMapClient engine, int rx, int rz, boolean overview) {
        long key = RegionCache.key(rx, rz);
        net.minecraft.resources.Identifier texture;
        int source;
        if (overview) {
            var tile = engine.acquireOverviewForRender(key);
            if (tile == null) return;
            texture = tile.textureId(); source = OverviewCache.SIZE;
        } else {
            var tile = engine.acquireForRender(key);
            if (tile == null) return;
            texture = tile.textureId(); source = 512;
        }
        int x = screenX(rx * 512d), y = screenZ(rz * 512d);
        int w = screenX((rx + 1) * 512d) - x, h = screenZ((rz + 1) * 512d) - y;
        g.blit(NativePipelines.GUI_TEXTURED, texture, x, y, 0, 0, w, h, source, source, source, source);
    }

    private void updateMarkers(long now, WaypointFeature feature, String destination) {
        if (feature == null) { markers = List.of(); target = null; return; }
        if (markerRevision == feature.revision() && markerDimension.equals(dimension())
                && markerX == viewport.x && markerZ == viewport.z && markerScale == viewport.scale()) return;
        if (now - lastMarkers < 50_000_000L && markerRevision == feature.revision()) return;
        var cfg = AuroraConfig.get();
        var points = feature.currentWorldWaypoints();
        if (markerRevision != feature.revision()) {
            target = null;
            if (destination != null) for (Waypoint w : points) {
                if (destination.equals(w.id) && WaypointQuery.shown(w, cfg.waypointHiddenGroups)) {
                    target = w;
                    break;
                }
            }
        }
        markerRevision = feature.revision(); markerDimension = dimension(); lastMarkers = now;
        markerX = viewport.x; markerZ = viewport.z; markerScale = viewport.scale();
        markers = WaypointQuery.inView(points, markerDimension, cfg.waypointHiddenGroups,
                destination, viewport, width, height, topBarBottom(), statusTop(), ICON_RADIUS, cfg.waypointMaxVisible);
    }

    private static boolean markerHit(double mx, double my, int x, int y) {
        return Math.abs(mx - x) < HIT_RADIUS && Math.abs(my - y) < HIT_RADIUS;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (actionsOpen && !actions.isMouseOver(event.x(), event.y())
                && (event.x() < menuX || event.x() >= menuX + menuW || event.y() < menuY || event.y() >= statusTop())) {
            closeActions();
            return true;
        }
        if (super.mouseClicked(event, doubleClick) || actionsOpen) return true;
        if (event.y() < topBarBottom() || event.y() >= statusTop()) return true;
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            for (Waypoint waypoint : markers) {
                if (!markerHit(event.x(), event.y(), screenX(waypoint.x + .5), screenZ(waypoint.z + .5))) continue;
                if (event.hasShiftDown()) {
                    WaypointFeature feature = WaypointFeature.get();
                    if (feature != null) feature.navigateTo(waypoint.id.equals(feature.navigationId()) ? null : waypoint);
                    status = "";
                    setFocused(null);
                    return true;
                }
                com.aurora.client.adapter.NativeUi.setScreen(minecraft, new WaypointEditScreen(this, waypoint, false)); return true;
            }
            dragging = true; follow = false; setFocused(null); return true;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            if (event.hasShiftDown()) openActions((int) event.x(), (int) event.y());
            else addAt((int) Math.floor(viewport.worldX(event.x(), width)), (int) Math.floor(viewport.worldZ(event.y(), height)));
            return true;
        }
        return false;
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!dragging) return super.mouseDragged(event, dx, dy);
        viewport.pan(dx, dy); return true;
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) { dragging = false; return super.mouseReleased(event); }
    @Override public boolean mouseScrolled(double x, double y, double sx, double sy) {
        if (actionsOpen) return true;
        if (sy == 0 || y < topBarBottom() || y >= statusTop()) return false;
        follow = false; viewport.zoom(sy > 0 ? 2 : .5, x, y, width, height); return true;
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (actionsOpen && (event.key() == InputConstants.KEY_ESCAPE || event.key() == InputConstants.KEY_P)) {
            closeActions();
            if (event.key() == InputConstants.KEY_P) centerPlayer();
            return true;
        }
        if (coordinates.isFocused()) {
            if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
                goToCoordinates(); return true;
            }
            return super.keyPressed(event);
        }
        int binding = AuroraConfig.get().worldMapKey;
        int held = (event.hasControlDown() ? KeyCombo.CTRL : 0) | (event.hasShiftDown() ? KeyCombo.SHIFT : 0)
                | (event.hasAltDown() ? KeyCombo.ALT : 0);
        if (NativeKeyboard.toStored(event.key()) == KeyCombo.key(binding) && KeyCombo.resolves(binding, held)) {
            onClose(); return true;
        }
        if (event.key() == InputConstants.KEY_P) { centerPlayer(); return true; }
        if (event.key() == InputConstants.KEY_D && target != null) { centerDestination(); return true; }
        if (event.key() == InputConstants.KEY_EQUALS || event.key() == InputConstants.KEY_ADD) { follow = false; viewport.zoom(2, width * .5, height * .5, width, height); return true; }
        if (event.key() == InputConstants.KEY_MINUS || com.aurora.client.adapter.NativeKeyboard.isKpMinus(event.key())) { follow = false; viewport.zoom(.5, width * .5, height * .5, width, height); return true; }
        return super.keyPressed(event);
    }
    @Override public void tick() {
        if (minecraft.level == null || !AuroraConfig.get().worldMapEnabled) { onClose(); return; }
        if (dimensionButton != null) dimensionButton.setMessage(Component.literal(dimensionLabel(dimensionButton.getWidth())));
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void removed() { dragging = false; }
    @Override public void onClose() {
        WorldMapClient engine = WorldMapClient.get();
        if (engine != null) engine.restoreLiveDimension();
        com.aurora.client.adapter.NativeUi.setScreen(minecraft, parent);
    }
}
