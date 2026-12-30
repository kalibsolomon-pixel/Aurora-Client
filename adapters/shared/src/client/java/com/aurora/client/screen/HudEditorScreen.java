package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;

import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.HudAnchor;
import com.aurora.client.hud.HudAlignment;
import com.aurora.client.hud.module.HudEditorFrame;
import com.aurora.client.hud.module.HudModule;
import com.aurora.client.hud.module.HudModuleManager;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.IconAction;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * In-game HUD editor. Opened via RShift.
 *
 * <p>Wave 3 controls:
 * <ul>
 *   <li><b>Left-click + drag (body)</b> — reposition.</li>
 *   <li><b>Left-click + drag (corner)</b> — resize uniformly. The opposite
 *       corner stays fixed. Works on every module that has scale.</li>
 *   <li><b>Shift + left-click</b> — open the module's Aurora settings detail.</li>
 *   <li><b>Right-click</b> — toggle editor visibility (existing behavior).</li>
 *   <li><b>Shift + right-click</b> — toggle lock. Locked modules refuse
 *       drag and resize input.</li>
 *   <li><b>Click the X icon</b> — disable the module (same as toggling its
 *       feature off in the modules grid).</li>
 *   <li><b>ESC</b> — save layout and exit.</li>
 *   <li><b>Reset Positions</b> — clears saved layouts. Destructive: press
 *       again within 3 s to confirm; ESC or any other click disarms (design
 *       language §8.7).</li>
 * </ul>
 *
 * <p>Outlines, handles and badges convey editing state. Widget names remain
 * available to the disable action's narration without covering the canvas.
 */
public class HudEditorScreen extends NativeGui.ScreenBase implements ThemedScreen {

    // ------------------------------------------------------------------
    // Resolve status colors at draw time so profile changes update the editor.
    private int outlineEnabled()  { return ThemeManager.color(ThemeToken.ON_OVERLAY); }
    private int outlineDisabled() { return ThemeManager.color(ThemeToken.SEMANTIC_ERROR); }
    private int outlineDrag()     { return MaterialSurface.inspectorInk(); }
    private int outlineLocked()   { return ThemeManager.color(ThemeToken.SECONDARY_ACCENT); }
    private static final String CLOSE = IconCatalog.glyph("close");
    private static final String LOCK = IconCatalog.glyph("lock");

    private final Map<HudModule, HudEditorFrame> frames = new java.util.LinkedHashMap<>();
    private static final int X_ICON_SIZE = HudEditorFrame.BADGE;
    private static final int LOCK_ICON_SIZE    = 9;

    private record Placement(HudModule module, com.aurora.client.hud.HudAnchor anchor, int x, int y,
                             float scale, boolean enabled, boolean locked, FeatureMetadata feature, boolean on) {
        Placement(HudModule m, FeatureMetadata feature) {
            this(m, m.anchor, m.offsetX, m.offsetY, m.scale, m.enabled, m.locked, feature,
                    feature != null && feature.isEnabled());
        }
        void apply() {
            if (feature != null && feature.isEnabled() != on) feature.setEnabled(on, false);
            module.anchor = anchor;
            module.offsetX = x;
            module.offsetY = y;
            module.scale = scale;
            module.enabled = enabled;
            module.locked = locked;
        }
    }
    private com.aurora.client.hud.HudArrangement<java.util.List<Placement>> history = new com.aurora.client.hud.HudArrangement<>();
    private final java.util.Set<HudModule> selection = new java.util.LinkedHashSet<>();
    private java.util.List<Placement> dragStart;

    private java.util.List<Placement> snapshot() {
        Map<String, FeatureMetadata> features = new HashMap<>();
        for (var feature : FeatureRegistry.modules()) features.put(feature.id, feature);
        return AuroraClient.modules().all().stream()
                .map(m -> new Placement(m, features.get(m.featureRegistryId()))).toList();
    }

    private void changed(java.util.List<Placement> before) {
        history.commit(before, snapshot());
        AuroraClient.captureLayouts(AuroraClient.modules());
    }

    private void distribute(boolean across) {
        var sorted = selection.stream().filter(m -> m.enabled && m.isConfigEnabled() && !m.locked)
                .sorted(java.util.Comparator.comparingInt(m -> across ? frames.get(m).x() : frames.get(m).y()))
                .toList();
        var spans = sorted.stream().map(frames::get).map(f -> across
                ? new com.aurora.client.hud.HudArrangement.Span(f.x(), f.width())
                : new com.aurora.client.hud.HudArrangement.Span(f.y(), f.height())).toList();
        int[] positions = com.aurora.client.hud.HudArrangement.distribute(spans);
        if (positions.length == 0) {
            resetToast.flash("Select 3+ widgets with room", 1800L);
            return;
        }
        var before = snapshot();
        for (int i = 1; i < positions.length - 1; i++) {
            HudModule m = sorted.get(i);
            HudEditorFrame frame = frames.get(m);
            m.moveTo(across ? positions[i] : frame.x(), across ? frame.y() : positions[i],
                    frame.width(), frame.height(), width, height);
            reanchorWithoutSnap(m);
            frame.place(width, height);
        }
        changed(before);
    }

    private enum DragMode { NONE, MOVE, RESIZE }

    private DragMode dragMode = DragMode.NONE;
    private HudModule active;
    private int dragOffsetX, dragOffsetY;

    // Frozen original drag state (move + resize use these).
    private int dragW, dragH;

    // Resize: pivot stays fixed in screen space; original scale captured.
    private float resizeOrigScale;
    private int   resizePivotX, resizePivotY;
    private int resizeDiagonalX, resizeDiagonalY;

    private final Screen parent;
    private String requestedWidget;

    public HudEditorScreen() {
        this(null, null);
    }

    HudEditorScreen(Screen parent, String requestedWidget) {
        super(Component.literal("Aurora HUD Editor"));
        this.parent = parent;
        this.requestedWidget = requestedWidget;
    }

    /** Press-again confirmation for Reset Positions (design language §8.7). */
    private final com.aurora.client.ui.interaction.ArmedAction resetConfirm = new com.aurora.client.ui.interaction.ArmedAction();
    /** The label/styling state {@link #syncResetButton} last applied (change detection only). */
    private boolean resetBtnArmed;
    private ButtonWidget settingsBtn;
    private ButtonWidget resetBtn;
    private long resetMetrics = Long.MIN_VALUE;
    private int cachedResetW = -1, cachedResetScreenW = -1;
    private long cachedResetWMetrics = Long.MIN_VALUE;
    private final java.util.Set<String> registeredXActions = new java.util.HashSet<>();
    /** Transient bottom-center confirmation after a completed reset (the manager screens' Toast). */
    private final com.aurora.client.ui.component.Toast resetToast = new com.aurora.client.ui.component.Toast();

    private java.util.List<String> guideLines = java.util.List.of();
    private boolean guideKeyDown;
    private int guideWidth = -1;
    private int guideTextWidth;
    private int columnWidth;
    private static final String[] SHORTCUTS = {
            "Drag to move", "Resize at corners",
            "Right-click to hide/show", "Shift+right-click to lock",
            "Shift+click for settings", "Click X to disable feature",
            "Ctrl+Z / Y to undo / redo", "Ctrl+click to select",
            "Ctrl+X / V for equal gaps", "Ctrl+R for size layout"
    };
    private static final String BYPASS = "Hold Alt to reach covered widgets";
    /** The instruction pill's visibility: fades out while the cursor is over it. */
    private final com.aurora.client.ui.util.TimedTransition guideFade =
            new com.aurora.client.ui.util.TimedTransition(com.aurora.client.ui.util.Motion.MICRO_MS, com.aurora.client.ui.util.CubicBezier.EASE, 1);
    private long guideMetrics = Long.MIN_VALUE;

    @Override
    protected void init() {
        if (AuroraClient.modules() != null) AuroraClient.modules().viewport(width, height);
        if (requestedWidget != null && AuroraClient.modules() != null) {
            HudModule module = AuroraClient.modules().get(requestedWidget);
            if (module != null) selection.add(module);
            requestedWidget = null;
        }
        active = null;
        dragStart = null;
        drawAlignment = false;
        dragMode = DragMode.NONE;
        int w = 120;
        int h = 20;

        // Owner corrections (2026-10-19): Aurora Settings sits over the
        // crosshair and Reset Positions is a compact corner action (bottom right). Both are the
        // drawn over live terrain, so the neutral action needs an opaque backing.
        settingsBtn = this.addRenderableWidget(ButtonWidget.semantic(
                (this.width - w) / 2, (this.height - h) / 2, w, h,
                Component.literal("Aurora Settings"),
                "Captures the current layout and opens Aurora's settings.",
                () -> {
                    AuroraClient.captureLayouts(AuroraClient.modules());
                    AuroraConfig.save();
                    if (this.minecraft != null) {
                        com.aurora.client.adapter.NativeUi.setScreen(this.minecraft, AuroraScreen.openMenu());
                    }
                }).primary(true));
        settingsBtn.setTabOrderGroup(100);

        int resetW = resetWidth();
        resetMetrics = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        int resetH = com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_H;
        // Bottom-right corner (2026-11-18 council pass): the top-right corner is the default
        // Potion Effects anchor, whose editor frame ran through the button.
        resetBtn = ButtonWidget.semantic(
                this.width - resetW - 8, resetY(resetW, resetH), resetW, resetH,
                resetLabel(resetConfirm.isArmed()),
                "Restore positions and widget sizes in this layout. Extra scale, hidden widgets and locks stay unchanged. Press again to confirm.",
                this::resetPressed);
        resetBtn.setTabOrderGroup(200);
        resetBtn.destructive(resetConfirm.isArmed());
        resetBtnArmed = resetConfirm.isArmed();
        this.addRenderableWidget(resetBtn);

        frames.clear();
        registeredXActions.clear();
        HudModuleManager modules = AuroraClient.modules();
        if (modules != null) {
            int idx = 0;
            for (HudModule m : modules.all()) {
                frames.put(m, new HudEditorFrame(m));
                if (m.isConfigEnabled()) {
                    registeredXActions.add(m.id());
                    var ctrl = xAction(m).interactionControl();
                    ctrl.setTabOrderGroup(1000 + idx);
                    this.addWidget(ctrl);
                }
                idx++;
            }
        }
    }

    private void select(HudModule module) {
        selection.clear();
        if (module != null) selection.add(module);
    }

    private void restoreHistory(boolean redo) {
        var current = snapshot();
        var result = redo ? history.redo(current) : history.undo(current);
        if (result == current) {
            resetToast.flash(redo ? "Nothing to redo" : "Nothing to undo", 1200L);
            return;
        }
        result.forEach(Placement::apply);
        invalidateFrames();
        AuroraClient.captureLayouts(AuroraClient.modules());
        com.aurora.client.config.profile.ProfileManager.getInstance().saveEdits();
    }

    private void changeLayout() {
        var mgr = AuroraClient.modules();
        mgr.toggleViewport(width, height);
        invalidateFrames();
        history = new com.aurora.client.hud.HudArrangement<>();
        select(null);
        resetToast.flash(mgr.layoutPrefix().isEmpty() ? "Shared HUD restored" : "HUD for " + width + "x" + height, 1800L);
        AuroraConfig.save();
    }

    // ---- Phase C-4 pilot C: the X badge's semantic layer ----

    private final Map<String, IconAction> xActions = new HashMap<>();

    /** The module's disable action — lazily constructed & registered per enabled module id. */
    private IconAction xAction(HudModule m) {
        return xActions.computeIfAbsent(m.id(), id ->
                new IconAction(
                        com.aurora.client.screen.FeatureIcons.get("_action_close"),
                        com.aurora.client.ui.interaction.SemanticAction.button(
                                Component.literal("Disable " + m.displayName()),
                                () -> Component.literal("Turns off the " + m.displayName()
                                        + " HUD module (same as toggling it off in Aurora's settings)."),
                                null,
                                () -> true,
                                () -> disableViaRegistry(m)),
                        () -> 0xFFFFFFFF,
                        () -> 0xFFFFFFFF));
    }

    private IconAction xAction(HudModule m, int moduleIndex) {
        IconAction action = xAction(m);
        if (registeredXActions.add(m.id())) {
            action.interactionControl().setTabOrderGroup(1000 + moduleIndex);
            this.addWidget(action.interactionControl());
        }
        return action;
    }

    /** Reset Positions' press path: arm, or fire on the confirm press (design language §8.7). */
    private void resetPressed() {
        if (resetConfirm.press()) {
            resetLayouts();
            resetToast.flash("Reset HUD positions", 1500L);
        }
        syncResetButton();
    }

    /**
     * Re-labels and re-styles Reset Positions from the confirmation state —
     * called on press and once per frame, so the 3 s timeout restores the
     * label with no timer. Armed state is carried by the LABEL and the shared
     * destructive styling; never by a new tint (§6 convention 9).
     */
    private void syncResetButton() {
        if (resetBtn == null) return;
        // Themed fonts may become active only inside the screen's draw pass.
        long metrics = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (metrics != resetMetrics) {
            resetMetrics = metrics;
            int w = resetWidth();
            resetBtn.setWidth(w);
            resetBtn.setMessage(resetLabel(resetConfirm.isArmed()));
            resetBtn.setX(this.width - w - 8);
            resetBtn.setY(resetY(w, resetBtn.getHeight()));
        }
        boolean armed = resetConfirm.isArmed();
        if (armed == resetBtnArmed) return;
        resetBtnArmed = armed;
        resetBtn.setMessage(resetLabel(armed));
        resetBtn.destructive(armed);
    }

    private int resetY(int w, int h) {
        // Lift the button above the hotbar when its right-hand margin is too narrow.
        return height - h - (width / 2 - w < 104 ? 30 : 8);
    }

    private boolean shortReset;

    private Component resetLabel(boolean armed) {
        if (shortReset) return Component.literal(armed ? "Confirm" : "Reset");
        return Component.literal(armed ? "Confirm reset" : "Reset Positions");
    }

    private int resetWidth() {
        long metrics = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (cachedResetW >= 0 && cachedResetScreenW == width && cachedResetWMetrics == metrics) {
            return cachedResetW;
        }
        // Reserve the painter's 20 px padding plus two pixels for rounding in either state.
        int text = Math.max(font.width("Reset Positions"), font.width("Confirm reset"));
        shortReset = width / 2 - 104 < text + 22;
        if (shortReset) text = Math.max(font.width("Reset"), font.width("Confirm"));
        cachedResetW = Math.min(120, text + 22);
        cachedResetScreenW = width;
        cachedResetWMetrics = metrics;
        return cachedResetW;
    }

    private void resetLayouts() {
        var before = snapshot();
        HudModuleManager mgr = AuroraClient.modules();
        if (mgr == null) return;
        for (var m : mgr.all()) {
            boolean visible = m.enabled, locked = m.locked;
            m.resetLayoutToDefaults();
            m.enabled = visible;
            m.locked = locked;
        }
        invalidateFrames();
        changed(before);
    }

    /**
     * Glass rollout: with a live world behind the screen, skip vanilla's
     * background sandwich — the glass buttons must sample the LIVE world.
     * The editor is only ever opened in-game, but the guard mirrors the
     * renderer's own menu-context check so the fallback keeps its vanilla
     * backdrop in any context where glass cannot engage.
     */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (this.minecraft != null && this.minecraft.level != null) return;
        com.aurora.client.ui.component.GlassSurface.renderMenuPanorama(this,g,delta);
    }

    private void showControls(boolean visible) {
        NativeGui.visible(settingsBtn, visible);
        NativeGui.visible(resetBtn, visible);
        if (!visible && (getFocused() == settingsBtn || getFocused() == resetBtn)) setFocused(null);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        showControls(dragMode == DragMode.NONE && !minecraft.hasAltDown());
        syncResetButton(); // the confirm timeout restores the label with no timer
        // Themed overlay dim, alpha-scaled to this screen's original 0x60
        // strength (full-strength OVERLAY_DIM is 0x99).
        // Keep the editing canvas visible; the shared controls own their opaque faces.
        ctx.fill(0, 0, this.width, this.height,
                ThemeManager.withAlpha(ThemeManager.color(ThemeToken.OVERLAY_DIM), 0x60));

        HudModuleManager mgr = AuroraClient.modules();
        if (mgr != null) {
            boolean wasHud = AuroraFontRenderer.isDrawingHud();
            AuroraFontRenderer.setDrawingHud(true);
            try {
                applyDrag(mouseX, mouseY);
                mgr.renderAll(ctx);
                // Use gameplay font metrics, including when Aurora text styling is menu-only.
                for (var entry : frames.entrySet()) {
                    HudModule m = entry.getKey();
                    if (m.isConfigEnabled() || selection.contains(m)) {
                        entry.getValue().refresh(width, height, mouseX, mouseY, m == active);
                    } else {
                        entry.getValue().invalidate();
                    }
                }
            } finally {
                AuroraFontRenderer.setDrawingHud(wasHud);
            }
            if (drawAlignment) {
                int ink = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ACCENT), 0xb0);
                int x = horizontal.line(), y = vertical.line();
                if (x >= 0) ctx.fill(x, 0, x + 1, height, ink);
                if (y >= 0) ctx.fill(0, y, width, y + 1, ink);
            }
            drawOutlines(ctx, mouseX, mouseY);
        }

        if (NativeGui.visible(resetBtn)) {
            MaterialSurface.cached(ctx, resetBtn.getX(), resetBtn.getY(), resetBtn.getWidth(),
                    resetBtn.getHeight(), resetBtn.getHeight() / 2f,
                    MaterialSurface.color(ThemeToken.MATERIAL_PANEL), 0, 0, false);
        }
        super.extractRenderState(ctx, mouseX, mouseY, delta);

        // Post-reset confirmation (the manager screens' toast): 1.5 s, bottom-center.
        resetToast.render(ctx, this.font, this.width, this.height,
                MaterialSurface.CARD_RADIUS);

        // Instructions: one compact floating pill above the hotbar instead of a
        // full-width line across the top that collided with corner modules.
        // Hidden while a drag is in progress so it never covers the target.
        if (!NativeGui.visible(settingsBtn) || AuroraConfig.get().hudEditorGuideHidden) return;
        int hintWidth = Math.max(1, Math.min(this.width - 32, 420));
        long curGuideMetrics = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (hintWidth != guideWidth || curGuideMetrics != guideMetrics) {
            guideWidth = hintWidth; guideMetrics = curGuideMetrics;
            columnWidth = 0;
            for (String shortcut : SHORTCUTS) columnWidth = Math.max(columnWidth, font.width(shortcut));
            int table = columnWidth * 2 + 20;
            if (table <= hintWidth - 20 && font.width(BYPASS) <= table) {
                guideTextWidth = table;
                guideLines = java.util.List.of();
            } else {
                // Keep complete words on small canvases or with wider fonts.
                java.util.List<String> lines = new java.util.ArrayList<>();
                for (int i = 0; i < SHORTCUTS.length; i += 2) {
                    lines.addAll(com.aurora.client.ui.util.WordWrap.lines(
                            SHORTCUTS[i] + "  /  " + SHORTCUTS[i + 1], hintWidth - 20, 2, font::width));
                }
                lines.addAll(com.aurora.client.ui.util.WordWrap.lines(BYPASS, hintWidth - 20, 2, font::width));
                guideLines = lines;
                guideTextWidth = 0;
                for (String line : lines) guideTextWidth = Math.max(guideTextWidth, font.width(line));
            }
        }
        boolean table = guideLines.isEmpty();
        int lineH = this.font.lineHeight + (table ? 4 : 2);
        int heading = this.height >= 265 ? lineH + 5 : 0;
        int pillH = (table ? SHORTCUTS.length / 2 + 1 : guideLines.size()) * lineH + (table ? 14 : 10) + heading;
        int pillW = Math.min(hintWidth, guideTextWidth + 20);
        int pillX = (this.width - pillW) / 2;
        // Clear of the vanilla hotbar (22) and the armor readouts that sit above it (12), plus 8
        // of air (council 2026-11-18: the pill covered the readouts).
        int pillY = Math.min(settingsBtn.getY() + settingsBtn.getHeight() + 11,
                this.height - 22 - 12 - 8 - pillH);
        if (pillY < settingsBtn.getY() + settingsBtn.getHeight() + 4
                && pillY + pillH > settingsBtn.getY() - 4) {
            pillY = settingsBtn.getY() - pillH - 5;
        }
        // Keep the reset target free even when there is no space beside the hotbar.
        if (pillX + pillW + 4 > resetBtn.getX() && pillY + pillH + 4 > resetBtn.getY()) {
            int above = resetBtn.getY() - pillH - 4;
            pillY = above > settingsBtn.getY() + settingsBtn.getHeight() + 4
                    ? above : settingsBtn.getY() - pillH - 4;
        }
        pillY = clearOfModules(pillX, pillY, pillW, pillH);
        if (pillY < 2) return;
        // Fades out quickly while the cursor is over it, so modules can be placed and
        // configured in the space it covers (owner, 2026-11-18).
        boolean over = mouseX >= pillX && mouseX < pillX + pillW && mouseY >= pillY && mouseY < pillY + pillH;
        float visibility = guideFade.update(over ? 0 : 1, System.nanoTime());
        if (visibility <= 0.01f) return;
        MaterialSurface.cached(ctx, pillX, pillY, pillW, pillH, MaterialSurface.CARD_RADIUS,
                MaterialSurface.color(ThemeToken.MATERIAL_PANEL), MaterialSurface.color(ThemeToken.MATERIAL_BORDER_STRONG),
                0, false, visibility);
        if (heading > 0 && visibility > .04f) {
            String title = "HUD Editor";
            ctx.text(font, title, (this.width - font.width(title)) / 2, pillY + 5,
                    ThemeManager.withAlpha(MaterialSurface.inspectorInk(), Math.round(255 * visibility)), false);
            String hide = "H hides help";
            if (font.width(hide) + 12 < (pillW - font.width(title)) / 2)
                ctx.text(font, hide, pillX + pillW - 10 - font.width(hide), pillY + 5,
                        ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), Math.round(255 * visibility)), false);
            ctx.fill(pillX + 8, pillY + heading, pillX + pillW - 8, pillY + heading + 1,
                    ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND), Math.round(32 * visibility)));
        }
        // Primary text: the pill floats over bright terrain, where secondary grey washed out.
        int text = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int textAlpha = Math.round((text >>> 24) * visibility);
        // Below ~4 the font treats alpha as opaque; skip the text instead.
        if (textAlpha < 8) return;
        int body = pillY + heading + 6;
        if (table) {
            for (int i = 0; i < SHORTCUTS.length; i++) {
                int columnX = pillX + 10 + i % 2 * (columnWidth + 20);
                String shortcut = SHORTCUTS[i];
                ctx.text(font, shortcut, columnX, body + i / 2 * lineH,
                        ThemeManager.withAlpha(text, textAlpha), false);
            }
            ctx.text(font, BYPASS, (width - font.width(BYPASS)) / 2, body + SHORTCUTS.length / 2 * lineH + 4,
                    ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), textAlpha), false);
        } else {
            com.aurora.client.ui.util.RenderUtil.drawCenteredLines(font, ctx, guideLines,
                    (width - hintWidth) / 2, body, hintWidth, ThemeManager.withAlpha(text, textAlpha));
        }
    }

    /** Raise the guide past visible widgets. Omit it if neither side of Settings has space. */
    private int clearOfModules(int pillX, int pillY, int pillW, int pillH) {
        HudModuleManager mgr = AuroraClient.modules();
        if (mgr == null) return pillY;
        int floor = pillY < settingsBtn.getY() ? 4 : settingsBtn.getY() + settingsBtn.getHeight() + 4;
        int y = pillY;
        var modules = mgr.all();
        for (int pass = 0; pass < 8; pass++) {
            int top = Integer.MAX_VALUE;
            for (HudModule m : modules) {
                if ((!m.isConfigEnabled() || !m.enabled) && !selection.contains(m)) continue;
                HudEditorFrame frame = frames.get(m);
                int w = frame.width(), h = frame.height();
                int x = frame.x(), my = frame.y();
                // Leave room for the resize handles outside the module bounds.
                int pad = 6;
                if (x - pad < pillX + pillW && x + w + pad > pillX && my - pad < y + pillH && my + h + pad > y)
                    top = Math.min(top, my - pad);
            }
            if (top == Integer.MAX_VALUE) return y;
            y = top - 4 - pillH;
            if (y < floor) {
                // A low module may leave plenty of space on the other side of the button.
                int above = settingsBtn.getY() - 8 - pillH;
                if (above < 4 || floor == 4) return -1;
                floor = 4;
                y = above;
            }
        }
        return -1;
    }

    @Override
    public void removed() {
        guideKeyDown = false;
        super.removed();
    }

    private final HudAlignment horizontal = new HudAlignment(), vertical = new HudAlignment();
    private int grabX, grabY;
    private boolean drawAlignment, moved;

    /** Apply the active drag (move or resize) using current MouseHandler position. */
    private void applyDrag(int mouseX, int mouseY) {
        drawAlignment = false;
        if (active == null) return;
        switch (dragMode) {
            case MOVE -> {
                int newX = mouseX - dragOffsetX;
                int newY = mouseY - dragOffsetY;
                newX = Math.max(0, Math.min(this.width  - dragW, newX));
                newY = Math.max(0, Math.min(this.height - dragH, newY));

                var cfg = AuroraConfig.get();
                moved |= mouseX != grabX || mouseY != grabY;
                if (!moved) return;
                boolean snap = cfg.hudEditorSnapping && !minecraft.hasShiftDown();
                drawAlignment = cfg.hudEditorAlignmentGuides;
                if (snap || drawAlignment) {
                    horizontal.reset(newX, dragW, width);
                    vertical.reset(newY, dragH, height);
                    for (HudModule other : AuroraClient.modules().all()) {
                        if (other == active || !other.enabled || !other.isConfigEnabled()) continue;
                        HudEditorFrame frame = frames.get(other);
                        int w = frame.width(), h = frame.height();
                        if (w <= 0 || h <= 0) continue;
                        horizontal.include(frame.x(), w);
                        vertical.include(frame.y(), h);
                    }
                    if (snap) {
                        newX = horizontal.snapped();
                        newY = vertical.snapped();
                    }
                }
                active.moveTo(newX, newY, dragW, dragH, this.width, this.height);
            }
            case RESIZE -> {
                moved |= mouseX != grabX || mouseY != grabY;
                if (!moved) return;
                active.scale = HudEditorFrame.resizeScale(resizeOrigScale, mouseX - grabX, mouseY - grabY,
                        resizeDiagonalX, resizeDiagonalY);
                HudEditorFrame frame = frames.get(active);
                int sw = frame.scaledWidth(active.scale);
                int sh = frame.scaledHeight(active.scale);
                // resizePivotX/Y is the corner OPPOSITE to where the user grabbed.
                // Convert it back to a top-left position.
                int newTopLeftX = resizeDiagonalX < 0 ? resizePivotX - sw : resizePivotX;
                int newTopLeftY = resizeDiagonalY < 0 ? resizePivotY - sh : resizePivotY;
                // C-8: a resize grows away from its fixed pivot and could
                // previously push the moving edge off-screen — the editor's
                // standing policy (MOVE clamps to the screen) now applies
                // to RESIZE too: the resulting AABB stays on-screen. When
                // the clamp bites, the pivot gives up its fixed position to
                // the screen edge (the honest resolution — the alternative,
                // shrinking the scale, would fight the user's gesture).
                newTopLeftX = Math.max(0, Math.min(this.width - sw, newTopLeftX));
                newTopLeftY = Math.max(0, Math.min(this.height - sh, newTopLeftY));
                active.moveTo(newTopLeftX, newTopLeftY, sw, sh, this.width, this.height);
            }
            default -> {}
        }
        frames.get(active).place(width, height);
    }

    private void invalidateFrames() {
        for (HudEditorFrame frame : frames.values()) frame.invalidate();
    }

    private void drawOutlines(GuiGraphicsExtractor ctx, int mouseX, int mouseY) {
        HudModuleManager mgr = AuroraClient.modules();
        if (mgr == null) return;

        // C-4 availability sweep (the manager-screen rule): every X action
        // starts the frame unavailable; the walk below re-marks the ones
        // whose badge actually paints (module enabled). A module disabled
        // mid-session cannot keep invisible focus or activation.
        for (IconAction action : xActions.values()) {
            action.interactionControl().setAvailable(false);
        }

        HudModule hoveredModule = dragMode == DragMode.NONE ? findAt(mouseX, mouseY, NativeGui.visible(settingsBtn)) : active;
        int moduleIdx = 0;
        for (HudModule m : mgr.all()) {
            int curIdx = moduleIdx++;
            HudEditorFrame frame = frames.get(m);
            if (!frame.measured()) continue;
            int w = frame.width(), h = frame.height();
            int x = frame.x(), y = frame.y();

            IconAction action = m.enabled && NativeGui.visible(settingsBtn) ? xAction(m, curIdx) : null;
            boolean emphasized = m == hoveredModule || m == active || (action != null && action.isFocused());
            int color = selection.contains(m) ? ThemeManager.color(ThemeToken.ACCENT) : (m == active) ? outlineDrag()
                    : m.locked ? outlineLocked()
                      : !m.enabled ? outlineDisabled()
                        : outlineEnabled();
            // A dark keyline just outside the frame keeps it visible over white sky and snow.
            outline(ctx, x - 4, y - 4, x + w + 4, y + h + 4, emphasized ? 0x80000000 : 0x40000000);
            outline(ctx, x - 3, y - 3, x + w + 3, y + h + 3,
                    ThemeManager.withAlpha(color, emphasized || selection.contains(m) ? 0xFF : 0x66));

            // Corner handles on every enabled, unlocked module (council 2026-11-18: the legend
            // says "Corner: resize", so the corners show where to grab before any hover).
            if (m.enabled && !m.locked) {
                // Clamped on-screen: a module docked to an edge keeps all four grips visible.
                int left = Math.max(0, x - 6), right = Math.min(this.width - 6, x + w);
                int top = Math.max(0, y - 6), bottom = Math.min(this.height - 6, y + h);
                // Resting grips are half strength, so the hovered or selected module stays clear.
                float grip = emphasized ? 1f : .5f;
                drawCornerHandle(ctx, left, top, grip);               // TL
                drawCornerHandle(ctx, right, top, grip);              // TR
                drawCornerHandle(ctx, left, bottom, grip);            // BL
                drawCornerHandle(ctx, right, bottom, grip);           // BR
            }

            // X icon (top-right INSIDE the AABB). Only on enabled modules — clicking
            // an X on a disabled module would be a no-op. C-4 pilot C: the badge
            // keeps the canonical channels — availability tied to the module being
            // enabled (keyboard focus can still reach it), pointer-only
            // symmetric-140 hover, and the square focus hairline. It paints on the
            // emphasized module only; any pointer that can click it hovers it.
            frame.setBadgeVisible(action != null && emphasized);
            if (action != null) {
                int xIconX = frame.badgeX(), xIconY = frame.badgeY();
                action.interactionControl().setAvailable(true);
                action.syncChannels(xIconX, xIconY, X_ICON_SIZE, X_ICON_SIZE, m == hoveredModule ? mouseX : -1, mouseY);
            }

            // Lock icon (top-left INSIDE the AABB) when locked — state, so always shown.
            if (m.locked) {
                drawLockIcon(ctx, x + 2, y + 2);
            }
        }

        // Paint badges above neighbouring grips and lock icons, in the same order as hit testing.
        for (var entry : frames.entrySet()) {
            HudEditorFrame frame = entry.getValue();
            if (!frame.badgeVisible()) continue;
            IconAction action = xActions.get(entry.getKey().id());
            int xIconX = frame.badgeX(), xIconY = frame.badgeY();
            drawXIcon(ctx, xIconX, xIconY, action.hoverT());
            if (action.isFocused()) {
                int hair = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ACCENT), 0x99);
                ctx.fill(xIconX - 1, xIconY - 1, xIconX, xIconY + X_ICON_SIZE, hair);
                ctx.fill(xIconX + X_ICON_SIZE, xIconY - 1, xIconX + X_ICON_SIZE + 1, xIconY + X_ICON_SIZE, hair);
                ctx.fill(xIconX, xIconY - 1, xIconX + X_ICON_SIZE, xIconY, hair);
                ctx.fill(xIconX, xIconY + X_ICON_SIZE, xIconX + X_ICON_SIZE, xIconY + X_ICON_SIZE + 1, hair);
            }
        }
    }

    private static void drawCornerHandle(GuiGraphicsExtractor ctx, int cx, int cy, float strength) {
        MaterialSurface.cached(ctx, cx, cy, 6, 6, 3f, MaterialSurface.inspectorInk(),
                0xff101116, 0, false, strength);
    }

    private void drawXIcon(GuiGraphicsExtractor ctx, int x, int y, float hoverT) {
        int error = ThemeManager.color(ThemeToken.STATUS_ERROR);
        int ink = com.aurora.client.util.AuroraAnim.lerpArgb(error, 0xffffffff, .45f + hoverT * .55f);
        badge(ctx, x, y, X_ICON_SIZE, CLOSE, ink);
    }

    private void drawLockIcon(GuiGraphicsExtractor ctx, int x, int y) {
        badge(ctx, x, y, LOCK_ICON_SIZE, LOCK, MaterialSurface.inspectorInk());
    }

    private void badge(GuiGraphicsExtractor ctx, int x, int y, int size, String glyph, int ink) {
        MaterialSurface.cached(ctx, x, y, size, size, size / 2f, MaterialSurface.color(ThemeToken.MATERIAL_PANEL),
                0, 0, false);
        MaterialIconRenderer.drawIcon(ctx, font, glyph, x + size / 2f, y + size / 2f, size, ink);
    }

    private static void outline(GuiGraphicsExtractor ctx, int x1, int y1, int x2, int y2, int color) {
        ctx.fill(x1, y1, x2, y1 + 1, color);
        ctx.fill(x1, y2 - 1, x2, y2, color);
        ctx.fill(x1, y1, x1 + 1, y2, color);
        ctx.fill(x2 - 1, y1, x2, y2, color);
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent _ev, boolean _doubleClicked) {
        double mouseX = _ev.x(); double mouseY = _ev.y(); int button = _ev.button();
        if (active != null) return true;
        // Use the event as well as the live modifier. A full gesture can land between draws.
        boolean through = _ev.hasAltDown() || minecraft.hasAltDown();
        showControls(!through && dragMode == DragMode.NONE);
        // An armed Reset Positions disarms on any click that is not its own
        // (design language §8.7) — before dispatch, so the button's own press
        // below is the only click that can arm or fire it.
        if (resetConfirm.isArmed() && (through || !resetBtn.isMouseOver(mouseX, mouseY))) {
            resetConfirm.disarm();
            syncResetButton();
        }
        if (!through && super.mouseClicked(_ev, _doubleClicked)) return true;

        HudModuleManager mgr = AuroraClient.modules();
        if (mgr == null) return false;

        int mx = (int) mouseX;
        int my = (int) mouseY;

        HudModule hit = findAt(mx, my, !through);
        if (hit == null) { select(null); return false; }
        if (button == InputConstants.MOUSE_BUTTON_LEFT && (_ev.hasControlDownWithQuirk() || minecraft.hasControlDown())
                && !hit.locked && hit.enabled) {
            if (!selection.add(hit)) selection.remove(hit);
            return true;
        }

        boolean shift = _ev.hasShiftDown() || minecraft.hasShiftDown();

        // Route the press against exactly what the last frame painted.
        HudEditorFrame frame = frames.get(hit);
        int sw = frame.width(), sh = frame.height();
        int x = frame.x(), y = frame.y();

        if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
            var before = snapshot();
            // Right-click: shift = toggle lock; otherwise hide/show
            if (shift) {
                hit.locked = !hit.locked;
            } else {
                hit.enabled = !hit.enabled;
            }
            select(hit);
            changed(before);
            return true;
        }

        if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            // Shift+left = open settings detail, regardless of icon hits.
            if (shift) {
                openSettingsFor(hit);
                return true;
            }

            // X icon (only present on enabled modules). C-4 pilot C: routes
            // through the semantic action (exactly-once + the one click);
            // the direct call stays as the pre-materialization fallback.
            if (!through && frame.onBadge(mx, my)) {
                if (!xAction(hit).clicked(mx, my, button)) disableViaRegistry(hit);
                return true;
            }

            if (selection.size() != 1 || !selection.contains(hit)) select(hit);
            // Locked modules ignore drag/resize.
            if (hit.locked) return true;

            dragStart = snapshot();
            active = hit;
            grabX = mx;
            grabY = my;
            moved = false;
            // Corner-handle hit detection. Keep the opposite corner fixed.
            if (frame.onCorner(mx, my)) {
                boolean left = mx - x < sw / 2.0;
                boolean top = my - y < sh / 2.0;
                resizeDiagonalX = left ? -sw : sw;
                resizeDiagonalY = top ? -sh : sh;
                resizePivotX = left ? x + sw : x;
                resizePivotY = top ? y + sh : y;
                resizeOrigScale = hit.scale;
                dragMode = DragMode.RESIZE;
                return true;
            }

            dragMode = DragMode.MOVE;
            dragW = sw;
            dragH = sh;
            dragOffsetX = mx - x;
            dragOffsetY = my - y;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent _ev) {
        double mouseX = _ev.x(); double mouseY = _ev.y(); int button = _ev.button();
        if (button == InputConstants.MOUSE_BUTTON_LEFT && active != null) {
            // Mouse-up can arrive after the last draw or even before the first drag frame.
            applyDrag((int) mouseX, (int) mouseY);
            // Save the previewed position relative to its nearest anchor.
            if (dragMode == DragMode.MOVE && moved) reanchorWithoutSnap(active);
            drawAlignment = false;
            if (moved) changed(dragStart);
            dragStart = null;
            active = null;
            dragMode = DragMode.NONE;
            showControls(!_ev.hasAltDown() && !minecraft.hasAltDown());
            return true;
        }
        return super.mouseReleased(_ev);
    }

    /**
     * Reassigns {@code module}'s anchor to whichever screen-quadrant
     * anchor is closest to its current pixel position, then recomputes
     * its offsets from that anchor — without any grid snapping. Keeps
     * the module visually pinned to the chosen screen region across
     * resolution changes while still respecting the user's exact pixel
     * placement.
     */
    private void reanchorWithoutSnap(HudModule module) {
        HudEditorFrame frame = frames.get(module);
        int w = frame.width(), h = frame.height();
        int x = module.screenX(this.width, w);
        int y = module.screenY(this.height, h);
        module.anchor  = HudAnchor.nearest(x, y, w, h, this.width, this.height);
        module.moveTo(x, y, w, h, this.width, this.height);
    }

    private HudModule findAt(int x, int y, boolean badges) {
        HudModule found = null;
        int best = 0;
        for (var entry : frames.entrySet()) {
            HudModule m = entry.getKey();
            if (!m.isConfigEnabled() && !selection.contains(m)) continue;
            int priority = entry.getValue().hitPriority(x, y, badges);
            if (priority > 0 && priority >= best) {
                best = priority;
                found = m;
            }
        }
        return found;
    }

    /**
     * Find the FeatureMetadata matching this module's {@link HudModule#featureRegistryId}
     * and toggle its enable setter to false. Mirrors what the modules-grid X-tile
     * would do.
     *
     * <p>C-8 persistence ruling: the grid path ({@code Module.setEnabled})
     * saves the config IMMEDIATELY on every toggle, and a HUD-editor
     * disable is expected to persist like every other enable/disable path —
     * so the registry write saves too. (The editor previously relied on a
     * later full save — close, Aurora Settings, or the shutdown hook —
     * which lost the disable on a crash before any of those ran.) The
     * fallback editor-local flag flip stays session-only by design (no
     * config field to persist when the registry lookup misses).
     */
    private void disableViaRegistry(HudModule m) {
        var before = snapshot();
        selection.remove(m);
        String regId = m.featureRegistryId();
        boolean splitInfo = m instanceof com.aurora.client.hud.module.InfoModule && AuroraConfig.get().infoSplit;
        for (FeatureMetadata fm : FeatureRegistry.modules()) {
            if (!splitInfo && regId.equals(fm.id)) {
                fm.setEnabled(false);
                changed(before);
                AuroraConfig.save();
                return;
            }
        }
        // A split panel can be hidden independently without disabling every Info HUD panel.
        m.enabled = false;
        changed(before);
        if (splitInfo) AuroraConfig.save();
    }

    /** Open the Aurora detail screen for this module's feature, if it has settings. */
    private void openSettingsFor(HudModule m) {
        String regId = m.featureRegistryId();
        for (FeatureMetadata fm : FeatureRegistry.modules()) {
            if (regId.equals(fm.id) && !fm.settings.isEmpty()) {
                AuroraClient.captureLayouts(AuroraClient.modules());
                AuroraConfig.save();
                if (this.minecraft != null) {
                    com.aurora.client.adapter.NativeUi.setScreen(this.minecraft, FeatureDetailScreen.destination(this, fm));
                }
                return;
            }
        }
    }

    /**
     * Escape unwinds one layer at a time (design language §8.7): while Reset
     * Positions is armed, the first Escape disarms and CONSUMES the press;
     * the next Escape closes the editor and saves the layout. H toggles
     * the saved shortcut guide preference once per press.
     */
    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent _kev) {
        if (_kev.hasControlDownWithQuirk() && active == null && AuroraClient.modules() != null) {
            switch (_kev.key()) {
                case InputConstants.KEY_Z, InputConstants.KEY_Y -> {
                    restoreHistory(_kev.key() == InputConstants.KEY_Y || minecraft.hasShiftDown());
                    return true;
                }
                case InputConstants.KEY_X, InputConstants.KEY_V -> {
                    distribute(_kev.key() == InputConstants.KEY_X);
                    return true;
                }
                case InputConstants.KEY_R -> {
                    changeLayout();
                    return true;
                }
            }
        }
        if (_kev.key() == InputConstants.KEY_H) {
            if (!guideKeyDown) {
                guideKeyDown = true;
                AuroraConfig cfg = AuroraConfig.get();
                cfg.hudEditorGuideHidden = !cfg.hudEditorGuideHidden;
                AuroraConfig.save();
            }
            return true;
        }
        if (_kev.key() == InputConstants.KEY_ESCAPE && resetConfirm.isArmed()) {
            resetConfirm.disarm();
            syncResetButton();
            return true;
        }
        return super.keyPressed(_kev);
    }

    @Override
    public boolean keyReleased(net.minecraft.client.input.KeyEvent event) {
        if (event.key() == InputConstants.KEY_H) {
            guideKeyDown = false;
            return true;
        }
        return super.keyReleased(event);
    }

    @Override
    public void onClose() {
        AuroraClient.captureLayouts(AuroraClient.modules());
        AuroraConfig.save();
        Minecraft client = Minecraft.getInstance();
        if (client != null) com.aurora.client.adapter.NativeUi.setScreen(client, parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
