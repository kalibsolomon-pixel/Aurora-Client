package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;

import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.HudAnchor;
import com.aurora.client.hud.HudAlignment;
import com.aurora.client.hud.module.HudModule;
import com.aurora.client.hud.module.HudModuleManager;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.Widget;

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
 * <p>On the shared framework: buttons are the canonical themed
 * {@link ButtonWidget}, and every status color (module outlines, badges,
 * label plates, grid, dim) resolves through theme tokens — the semantic
 * status tokens carry the enabled/disabled/dragging/locked meanings, so
 * they read correctly in Dark and Light mode alike.
 *
 * <p>Glass rollout: the top-level chrome (the two floating action buttons)
 * is NEUTRAL raised glass — "Aurora Settings" is a navigation action, not a
 * primary/selected state, so it takes the neutral tint like the Theme
 * screen's Profiles button. The editor's overlay chrome (module outlines,
 * badges, label plates) is editor CONTENT — status semantics carried by the
 * semantic tokens — and stays opaque exactly where it is.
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

    private static final int CORNER_HIT_RADIUS = 6;
    // C-8 halo ruling (recorded, deliberate): the ±6 corner squares and the
    // findAt AABB halo are an intentional grab AFFORDANCE — corner handles
    // paint just outside each corner of the AABB, and
    // a forgiving zone is what makes them grabbable. It cannot hijack a
    // neighbor's painted controls: findAt keeps the LAST hit in manager
    // order, which is the render order — the visually TOPMOST module wins,
    // so pointer routing matches paint truth. Within one module the X
    // badge's rect is tested BEFORE the corner zones: the two painted
    // affordances occupy disjoint pixels (X spans [w-11, w-2)×[2, 11), the
    // TR handle paints [w, w+6)×[-6, 0)), and every pixel of each zone's
    // overlap with the other's RECT belongs to exactly the affordance
    // painted there — X pixels disable, handle-adjacent pixels resize.
    private static final int X_ICON_SIZE       = 9;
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
    private final java.util.LinkedHashSet<HudModule> selection = new java.util.LinkedHashSet<>();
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
                .sorted(java.util.Comparator.comparingInt(m -> across ? m.screenX(width, m.getScaledWidth())
                        : m.screenY(height, m.getScaledHeight()))).toList();
        var spans = sorted.stream().map(m -> across
                ? new com.aurora.client.hud.HudArrangement.Span(m.screenX(width, m.getScaledWidth()), m.getScaledWidth())
                : new com.aurora.client.hud.HudArrangement.Span(m.screenY(height, m.getScaledHeight()), m.getScaledHeight())).toList();
        int[] positions = com.aurora.client.hud.HudArrangement.distribute(spans);
        if (positions.length == 0) {
            resetToast.flash("Select 3+ widgets with room", 1800L);
            return;
        }
        var before = snapshot();
        for (int i = 1; i < positions.length - 1; i++) {
            HudModule m = sorted.get(i);
            int w = m.getScaledWidth(), h = m.getScaledHeight();
            m.moveTo(across ? positions[i] : m.screenX(width, w), across ? m.screenY(height, h) : positions[i],
                    w, h, width, height);
            reanchorWithoutSnap(m);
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
    private int   resizeOrigDiagonal;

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
    private int resetStyle;
    /** Transient bottom-center confirmation after a completed reset (the manager screens' Toast). */
    private final com.aurora.client.ui.component.Toast resetToast = new com.aurora.client.ui.component.Toast();

    private java.util.List<String> guideLines = java.util.List.of();
    private boolean guideKeyDown;
    private int guideWidth = -1;
    private int guideTextWidth;
    private int columnWidth;
    private static final String[] SHORTCUTS = {
            "Drag to move", "Resize at corners",
            "Shift during drag to unsnap", "Next widget finds hidden items",
            "Right-click to hide/show", "Shift+right-click to lock",
            "Shift+click for settings", "Click X to disable feature",
            "Ctrl+Z / Y to undo / redo", "Ctrl+click to select",
            "Ctrl+X / V for equal gaps", "Ctrl+R for size layout"
    };
    private static final String BYPASS = "Hold Alt to reach covered widgets";
    /** The instruction pill's visibility: fades out while the cursor is over it. */
    private final com.aurora.client.ui.util.TimedTransition guideFade =
            new com.aurora.client.ui.util.TimedTransition(com.aurora.client.ui.util.Motion.MICRO_MS, com.aurora.client.ui.util.CubicBezier.EASE, 1);
    private int guideStyle = -1;

    @Override
    protected void init() {
        if (AuroraClient.modules() != null) AuroraClient.modules().viewport(width, height);
        if (requestedWidget != null && AuroraClient.modules() != null) {
            HudModule module = AuroraClient.modules().get(requestedWidget);
            if (module != null) selection.add(module);
            requestedWidget = null;
        }
        active = null;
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

        int resetW = resetWidth();
        resetStyle = com.aurora.client.ui.util.AuroraFontRenderer.styleKey();
        int resetH = com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_H;
        // Bottom-right corner (2026-11-18 council pass): the top-right corner is the default
        // Potion Effects anchor, whose editor frame ran through the button.
        resetBtn = ButtonWidget.semantic(
                this.width - resetW - 8, resetY(resetW, resetH), resetW, resetH,
                resetLabel(resetConfirm.isArmed()),
                "Restore positions and widget sizes in this layout. Extra scale, hidden widgets and locks stay unchanged. Press again to confirm.",
                this::resetPressed);
        resetBtn.destructive(resetConfirm.isArmed());
        resetBtnArmed = resetConfirm.isArmed();
        this.addRenderableWidget(resetBtn);

        installToolbar();
        // Keep the disable actions after the toolbar in keyboard traversal.
        HudModuleManager modules = AuroraClient.modules();
        if (modules != null) {
            for (HudModule m : modules.all()) {
                this.addWidget(xAction(m).interactionControl());
            }
        }
    }

    private enum Tool { NEXT, UNDO, REDO, LAYOUT, GUIDES, SNAP, MOVE, SIZE, HIDE, LOCK, SETTINGS,
                        HORIZONTAL, VERTICAL, DISABLE, LEFT, RIGHT, UP, DOWN, SMALLER, LARGER }
    private final ButtonWidget[] tools = new ButtonWidget[Tool.values().length];
    private Tool adjustment;
    private int toolbarBottom;
    private int toolbarKey;
    private boolean toolbarVisible;
    private final com.aurora.client.ui.interaction.ArmedAction forgetSize =
            new com.aurora.client.ui.interaction.ArmedAction();

    private void tool(Tool tool, String label, String hint, Runnable action) {
        ButtonWidget widget = ButtonWidget.semantic(0, 0, 64, 20, Component.literal(label), hint, () -> {
            // A keyboard activation can arrive between a selection change and the next draw.
            if (tool.ordinal() >= Tool.MOVE.ordinal() && selection.isEmpty()) return;
            action.run();
        });
        widget.tooltip(Component.literal(hint));
        tools[tool.ordinal()] = addRenderableWidget(widget);
    }

    private void installToolbar() {
        tool(Tool.NEXT, "Next widget", "Cycle through visible, covered and hidden widgets.", this::nextWidget);
        tool(Tool.UNDO, "Undo", "Undo the last edit in this layout.", () -> restoreHistory(false));
        tool(Tool.REDO, "Redo", "Redo an undone edit.", () -> restoreHistory(true));
        tool(Tool.LAYOUT, "Shared layout", "Create a layout for this size or remove its overrides to return to Shared.", () -> {
            if (AuroraClient.modules().layoutPrefix().isEmpty() || forgetSize.press()) changeLayout();
            else resetToast.flash("Press again to remove this size and use Shared", 2500L);
        });
        tool(Tool.GUIDES, "Guides", "Show alignment lines while dragging.", () -> {
            var cfg = AuroraConfig.get();
            cfg.hudEditorAlignmentGuides = !cfg.hudEditorAlignmentGuides;
        });
        tool(Tool.SNAP, "Snap", "Snap while dragging. Hold Shift during a drag for free placement.", () -> {
            var cfg = AuroraConfig.get();
            cfg.hudEditorSnapping = !cfg.hudEditorSnapping;
        });
        tool(Tool.MOVE, "Move", "Show one-pixel movement controls.", () -> adjust(Tool.MOVE));
        tool(Tool.SIZE, "Size", "Show size controls. Scoreboard extra scale stays unchanged.", () -> adjust(Tool.SIZE));
        tool(Tool.HIDE, "Hide", "Toggle widget visibility without disabling the feature.", () -> {
            boolean hide = firstSelected().enabled;
            editSelection(m -> m.enabled = !hide);
        });
        tool(Tool.LOCK, "Lock", "Prevent movement and resizing.", () -> {
            boolean lock = !firstSelected().locked;
            editSelection(m -> m.locked = lock);
        });
        tool(Tool.SETTINGS, "Settings", "Open the selected feature.", () -> openSettingsFor(firstSelected()));
        tool(Tool.HORIZONTAL, "Horizontal gaps", "Space unlocked widgets evenly from left to right.", () -> distribute(true));
        tool(Tool.VERTICAL, "Vertical gaps", "Space unlocked widgets evenly from top to bottom.", () -> distribute(false));
        tool(Tool.DISABLE, "Disable feature", "Turn off the whole feature, including its other widgets.", () -> {
            disableViaRegistry(firstSelected(), true);
            select(null);
        });
        tools[Tool.DISABLE.ordinal()].destructive(true);
        tool(Tool.LEFT, "Left", "Move left.", () -> nudge(-1, 0, 0));
        tool(Tool.RIGHT, "Right", "Move right.", () -> nudge(1, 0, 0));
        tool(Tool.UP, "Up", "Move up.", () -> nudge(0, -1, 0));
        tool(Tool.DOWN, "Down", "Move down.", () -> nudge(0, 1, 0));
        tool(Tool.SMALLER, "Smaller", "Reduce widget size by ten percentage points.", () -> nudge(0, 0, -.1f));
        tool(Tool.LARGER, "Larger", "Increase widget size by ten percentage points.", () -> nudge(0, 0, .1f));
        toolbarVisible = false;
        updateToolbar(true);
    }

    private HudModule firstSelected() { return selection.getFirst(); }

    private void select(HudModule module) {
        adjustment = null;
        selection.clear();
        if (module != null) selection.add(module);
    }

    private void nextWidget() {
        HudModule current = selection.isEmpty() ? null : firstSelected(), first = null;
        boolean take = current == null;
        for (HudModule module : AuroraClient.modules().all()) {
            if (module == current) { take = true; continue; }
            if (!module.isConfigEnabled()) continue;
            if (take) { select(module); return; }
            if (first == null) first = module;
        }
        if (first != null) select(first);
        else if (current == null) resetToast.flash("Enable a HUD feature in Settings", 1800L);
    }

    private void adjust(Tool tool) { adjustment = adjustment == tool ? null : tool; }

    private void editSelection(java.util.function.Consumer<HudModule> change) {
        var before = snapshot();
        selection.forEach(change);
        changed(before);
    }

    private void nudge(int dx, int dy, float step) {
        editSelection(m -> {
            if (m.locked) return;
            int x = m.screenX(width, m.getScaledWidth()), y = m.screenY(height, m.getScaledHeight());
            m.scale = clamp(m.scale + step, HudModule.MIN_SCALE, HudModule.MAX_SCALE);
            int w = m.getScaledWidth(), h = m.getScaledHeight();
            m.moveTo(Math.max(0, Math.min(width - w, x + dx)), Math.max(0, Math.min(height - h, y + dy)),
                    w, h, width, height);
            reanchorWithoutSnap(m);
        });
    }

    private void restoreHistory(boolean redo) {
        var current = snapshot();
        var result = redo ? history.redo(current) : history.undo(current);
        if (result == current) {
            resetToast.flash(redo ? "Nothing to redo" : "Nothing to undo", 1200L);
            return;
        }
        result.forEach(Placement::apply);
        AuroraClient.captureLayouts(AuroraClient.modules());
        com.aurora.client.config.profile.ProfileManager.getInstance().saveEdits();
    }

    private void changeLayout() {
        var mgr = AuroraClient.modules();
        mgr.toggleViewport(width, height);
        history = new com.aurora.client.hud.HudArrangement<>();
        select(null);
        forgetSize.disarm();
        resetToast.flash(mgr.layoutPrefix().isEmpty() ? "Shared HUD restored" : "HUD for " + width + "x" + height, 1800L);
        AuroraConfig.save();
    }

    private void caption(Tool tool, String caption) {
        tools[tool.ordinal()].setMessage(Component.literal(caption));
    }

    /** Flow whole buttons onto another line when the active font or viewport needs it. */
    private void updateToolbar(boolean visible) {
        var mgr = AuroraClient.modules();
        if (mgr == null) return;
        var cfg = AuroraConfig.get();
        HudModule selected = selection.isEmpty() ? null : firstSelected();
        int key = 31 * com.aurora.client.ui.util.AuroraFontRenderer.styleKey() + selection.size();
        key = 31 * key + System.identityHashCode(selected);
        key = 31 * key + (selected == null ? 0 : Math.round(selected.scale * 100) * 8
                + (selected.locked ? 1 : 0) + (selected.enabled ? 2 : 0) + (selected.isConfigEnabled() ? 4 : 0));
        key = 31 * key + (cfg.hudEditorAlignmentGuides ? 1 : 0) + (cfg.hudEditorSnapping ? 2 : 0)
                + (mgr.layoutPrefix().isEmpty() ? 4 : 0) + (forgetSize.isArmed() ? 8 : 0);
        key = 31 * key + (adjustment == null ? 0 : adjustment.ordinal());
        if (toolbarVisible == visible && toolbarKey == key) return;
        toolbarVisible = visible;
        toolbarKey = key;
        for (var tool : tools) NativeGui.visible(tool, false);
        if (visible) {
            caption(Tool.NEXT, selected == null ? "Next widget" : selection.size() > 1
                    ? "Next · " + selection.size() + " selected"
                    : "Next · " + selected.displayName() + (!selected.isConfigEnabled() ? " (off)" : !selected.enabled ? " (hidden)" : ""));
            caption(Tool.LAYOUT, mgr.layoutPrefix().isEmpty() ? "Shared layout"
                    : forgetSize.isArmed() ? "Use Shared?" : width + " × " + height);
            caption(Tool.GUIDES, cfg.hudEditorAlignmentGuides ? "Guides on" : "Guides off");
            caption(Tool.SNAP, cfg.hudEditorSnapping ? "Snap on" : "Snap off");
            toolbarBottom = 4;
            toolRow(Tool.NEXT, Tool.UNDO, Tool.REDO, Tool.LAYOUT, Tool.GUIDES, Tool.SNAP);
            if (selected != null) {
                caption(Tool.HIDE, selected.enabled ? "Hide" : "Show");
                caption(Tool.LOCK, selected.locked ? "Unlock" : "Lock");
                caption(Tool.SIZE, selection.size() == 1 ? "Size " + Math.round(selected.scale * 100) + "%" : "Size");
                tools[Tool.MOVE.ordinal()].active = tools[Tool.SIZE.ordinal()].active = selection.size() > 1 || !selected.locked;
                if (selection.size() == 1) {
                    tools[Tool.DISABLE.ordinal()].active = selected.isConfigEnabled();
                    toolRow(Tool.MOVE, Tool.SIZE, Tool.HIDE, Tool.LOCK, Tool.SETTINGS, Tool.DISABLE);
                } else if (selection.size() >= 3) {
                    toolRow(Tool.MOVE, Tool.SIZE, Tool.HIDE, Tool.LOCK, Tool.HORIZONTAL, Tool.VERTICAL);
                } else toolRow(Tool.MOVE, Tool.SIZE, Tool.HIDE, Tool.LOCK);
                if (selection.size() > 1 || !selected.locked) {
                    if (adjustment == Tool.MOVE) toolRow(Tool.LEFT, Tool.RIGHT, Tool.UP, Tool.DOWN);
                    if (adjustment == Tool.SIZE) toolRow(Tool.SMALLER, Tool.LARGER);
                }
            }
        }
        for (var tool : tools) if (!NativeGui.visible(tool) && getFocused() == tool) setFocused(null);
    }

    private void toolRow(Tool... row) {
        int start = 0;
        while (start < row.length) {
            // On narrow screens reclaim the space below each corner widget as soon as
            // the row clears it, so even the movement controls fit above the hotbar.
            if (width < 470 && toolbarBottom == 27) toolbarBottom = 32;
            int left = toolbarBottom < 132 ? 108 : 4;
            int right = toolbarBottom < 32 ? 86 : 4;
            int room = width - left - right;
            int end = start, span = 0;
            while (end < row.length) {
                var button = tools[row[end].ordinal()];
                int w = Math.min(room - 4, button.preferredWidth(font) + 2);
                if (end > start && span + w + 4 > room) break;
                button.setWidth(w);
                span += w + 4;
                end++;
            }
            int x = Math.max(left, (width - span + 4) / 2);
            for (int i = start; i < end; i++) {
                var button = tools[row[i].ordinal()];
                button.setX(x);
                button.setY(toolbarBottom);
                NativeGui.visible(button, true);
                x += button.getWidth() + 4;
            }
            toolbarBottom += 23;
            start = end;
        }
    }

    // ---- Phase C-4 pilot C: the X badge's semantic layer ----

    private final Map<String, com.aurora.client.ui.component.IconAction> xActions = new HashMap<>();

    /** The module's disable action — long-lived, keyed by the stable module id. */
    private com.aurora.client.ui.component.IconAction xAction(HudModule m) {
        return xActions.computeIfAbsent(m.id(), id ->
                new com.aurora.client.ui.component.IconAction(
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
        int style = com.aurora.client.ui.util.AuroraFontRenderer.styleKey();
        if (style != resetStyle) {
            resetStyle = style;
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
        // Reserve the painter's 20 px padding plus two pixels for rounding in either state.
        int text = Math.max(font.width("Reset Positions"), font.width("Confirm reset"));
        shortReset = width / 2 - 104 < text + 22;
        if (shortReset) text = Math.max(font.width("Reset"), font.width("Confirm"));
        return Math.min(120, text + 22);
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
        updateToolbar(visible);
        if (visible) {
            int center = (height - settingsBtn.getHeight()) / 2;
            center = Math.max(center, toolbarBottom + 3);
            boolean crowded = center + settingsBtn.getHeight() > height - 44;
            settingsBtn.setX(crowded ? 8 : (width - settingsBtn.getWidth()) / 2);
            settingsBtn.setY(crowded ? resetBtn.getY() : center);
        }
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
            applyDrag(mouseX, mouseY);
            mgr.renderAll(ctx);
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
        if (hintWidth != guideWidth || com.aurora.client.ui.util.AuroraFontRenderer.styleKey() != guideStyle) {
            guideWidth = hintWidth; guideStyle = com.aurora.client.ui.util.AuroraFontRenderer.styleKey();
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
        int pillY = clearOfModules(pillX, Math.min(settingsBtn.getY() + settingsBtn.getHeight() + 11,
                this.height - 22 - 12 - 8 - pillH), pillW, pillH);
        if (pillY < settingsBtn.getY() + settingsBtn.getHeight() + 4
                && pillY + pillH > settingsBtn.getY() - 4) {
            pillY = settingsBtn.getY() - pillH - 5;
        }
        // Keep the reset target free even when there is no space beside the hotbar.
        if (pillX + pillW + 4 > resetBtn.getX() && pillY + pillH + 4 > resetBtn.getY()) {
            int above = resetBtn.getY() - pillH - 4;
            pillY = above > settingsBtn.getY() + settingsBtn.getHeight() + 4
                    ? above : Math.max(2, settingsBtn.getY() - pillH - 4);
        }
        if (pillY < toolbarBottom + 3) {
            // Use a short reminder when the full reference would cover the tool strip.
            String hint = "Alt reaches covered widgets · H hides help";
            int room = Math.min(width - 20, 420);
            int top = toolbarBottom + 4;
            if (top + lineH + 6 > settingsBtn.getY() || font.width(hint) > room) return;
            int w = font.width(hint);
            MaterialSurface.cached(ctx, (width - w) / 2 - 6, top, w + 12, lineH + 4,
                    MaterialSurface.CARD_RADIUS, MaterialSurface.color(ThemeToken.MATERIAL_PANEL), 0, 0, false);
            ctx.text(font, hint, (width - w) / 2, top + 3, MaterialSurface.inspectorInk(), false);
            return;
        }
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

    /**
     * The instructions' resting top: above the hotbar, raised past any shown module it would
     * cover (polish sweep 2026-12-11: it hid the Health readout above the hunger bar), but never
     * into the Aurora Settings button over the crosshair; if no such spot exists it keeps the
     * default, where hovering fades it out.
     */
    private int clearOfModules(int pillX, int pillY, int pillW, int pillH) {
        HudModuleManager mgr = AuroraClient.modules();
        if (mgr == null) return pillY;
        int floor = this.height / 2 + 10 + 4; // below the centred 20 px Aurora Settings button
        int y = pillY;
        var modules = mgr.all();
        for (int pass = 0; pass < 8; pass++) {
            int top = Integer.MAX_VALUE;
            for (HudModule m : modules) {
                if (!m.isConfigEnabled() || !m.enabled) continue;
                int w = m.getScaledWidth(), h = m.getScaledHeight();
                int x = m.screenX(this.width, w), my = m.screenY(this.height, h);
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
                if (above < 4 || floor == 4) return pillY;
                floor = 4;
                y = above;
            }
        }
        return pillY;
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
                drawAlignment = moved && cfg.hudEditorAlignmentGuides;
                if (moved && (snap || drawAlignment)) {
                    horizontal.reset(newX, dragW, width);
                    vertical.reset(newY, dragH, height);
                    for (HudModule other : AuroraClient.modules().all()) {
                        if (other == active || !other.enabled || !other.isConfigEnabled()) continue;
                        int w = other.getScaledWidth(), h = other.getScaledHeight();
                        if (w <= 0 || h <= 0) continue;
                        horizontal.include(other.screenX(width, w), w);
                        vertical.include(other.screenY(height, h), h);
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
                // New diagonal = distance from cursor to pivot. Scale ratio
                // = newDiag / origDiag * multiplied into the original scale
                // captured when the drag started.
                int dx = mouseX - resizePivotX;
                int dy = mouseY - resizePivotY;
                int newDiag = (int) Math.round(Math.sqrt(dx * dx + dy * dy));
                if (newDiag < 4) newDiag = 4;
                float ratio = newDiag / (float) Math.max(1, resizeOrigDiagonal);
                float newScale = clamp(resizeOrigScale * ratio, HudModule.MIN_SCALE, HudModule.MAX_SCALE);
                active.scale = newScale;

                // Re-derive offset so the pivot corner stays fixed.
                int sw = active.getScaledWidth();
                int sh = active.getScaledHeight();
                // resizePivotX/Y is the corner OPPOSITE to where the user grabbed.
                // Convert it back to a top-left position.
                int newTopLeftX = pivotIsRight() ? resizePivotX - sw : resizePivotX;
                int newTopLeftY = pivotIsBottom() ? resizePivotY - sh : resizePivotY;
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
    }

    // Resize-pivot corner identification — set when grabbing started.
    private boolean grabbedTopLeft, grabbedTopRight, grabbedBottomLeft;
    private boolean pivotIsRight()  { return grabbedTopLeft   || grabbedBottomLeft; }
    private boolean pivotIsBottom() { return grabbedTopLeft   || grabbedTopRight; }

    private void drawOutlines(GuiGraphicsExtractor ctx, int mouseX, int mouseY) {
        HudModuleManager mgr = AuroraClient.modules();
        if (mgr == null) return;

        // C-4 availability sweep (the manager-screen rule): every X action
        // starts the frame unavailable; the walk below re-marks the ones
        // whose badge actually paints (module enabled). A module disabled
        // mid-session cannot keep invisible focus or activation.
        for (com.aurora.client.ui.component.IconAction action : xActions.values()) {
            action.interactionControl().setAvailable(false);
        }

        // Premium-design audit (2026-10-19): only the module under the pointer
        // (or being dragged, or holding keyboard focus) shows its label,
        // corner handles and close badge. Resting modules get a quiet neutral
        // frame instead of a saturated status outline with a glow, so a busy
        // layout no longer stacks overlapping labels and badges.
        HudModule hoveredModule = dragMode == DragMode.NONE ? findAt(mouseX, mouseY) : active;
        for (HudModule m : mgr.all()) {
            if (!m.isConfigEnabled() && !selection.contains(m)) continue;

            int w = (m == active && dragMode == DragMode.MOVE) ? dragW : m.getScaledWidth();
            int h = (m == active && dragMode == DragMode.MOVE) ? dragH : m.getScaledHeight();
            int x = m.screenX(this.width, w);
            int y = m.screenY(this.height, h);

            com.aurora.client.ui.component.IconAction action = m.enabled && NativeGui.visible(settingsBtn) ? xAction(m) : null;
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
            if (action != null) {
                int xIconX = x + w - X_ICON_SIZE - 2;
                int xIconY = y + 2;
                action.interactionControl().setAvailable(true);
                action.syncChannels(xIconX, xIconY, X_ICON_SIZE, X_ICON_SIZE, mouseX, mouseY);
                if (emphasized) drawXIcon(ctx, xIconX, xIconY, action.hoverT());
                if (action.isFocused()) {
                    int hair = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ACCENT), 0x99);
                    ctx.fill(xIconX - 1, xIconY - 1, xIconX, xIconY + X_ICON_SIZE, hair);
                    ctx.fill(xIconX + X_ICON_SIZE, xIconY - 1, xIconX + X_ICON_SIZE + 1, xIconY + X_ICON_SIZE, hair);
                    ctx.fill(xIconX, xIconY - 1, xIconX + X_ICON_SIZE, xIconY, hair);
                    ctx.fill(xIconX, xIconY + X_ICON_SIZE, xIconX + X_ICON_SIZE, xIconY + X_ICON_SIZE + 1, hair);
                }
            }

            // Lock icon (top-left INSIDE the AABB) when locked — state, so always shown.
            if (m.locked) {
                drawLockIcon(ctx, x + 2, y + 2);
            }

            // A module with nothing to show names itself in its frame (council 2026-11-18: an empty
            // Potion Effects frame read as a stray selection rectangle).
            if (m.showsNothing()) {
                String name = m.displayName();
                int nameW = this.font.width(name);
                // Centred on the frame, but clamped on-screen like the hover label: a narrow frame
                // docked to an edge pushed the plate past it.
                int nx = Math.max(6, Math.min(this.width - nameW - 6, x + (w - nameW) / 2));
                int ny = y + (h - this.font.lineHeight) / 2 + 1;
                // On the same plate as the hover label, so it reads over bright sky and snow.
                labelPlate(ctx, nx - 4, ny - 3, nameW + 8, this.font.lineHeight + 5);
                ctx.text(this.font, name, nx, ny, MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
            }

            if (!emphasized) continue;
            // Label below (above when there is no room), clamped on-screen.
            String suffix = (!m.enabled ? " (hidden)" : "")
                    + (m.locked ? " (locked)" : "")
                    + (Math.abs(m.scale - 1f) > 0.01f ? String.format(" %.0f%%", m.scale * 100) : "");
            String label = m.displayName() + suffix;
            int labelW = this.font.width(label) + 8;
            int labelH = this.font.lineHeight + 5;
            int labelX = Math.max(2, Math.min(this.width - labelW - 2, x));
            int labelY = y + h + 3;
            if (labelY + labelH > this.height - 2) {
                labelY = y - labelH - 3;
            }
            labelPlate(ctx, labelX, labelY, labelW, labelH);
            ctx.text(this.font, label, labelX + 4, labelY + 3, MaterialSurface.color(ThemeToken.ON_BACKGROUND), false);
        }
    }

    private static void labelPlate(GuiGraphicsExtractor ctx, int x, int y, int width, int height) {
        MaterialSurface.cached(ctx, x, y, width, height, MaterialSurface.FIELD_RADIUS,
                MaterialSurface.color(ThemeToken.MATERIAL_PANEL), MaterialSurface.color(ThemeToken.MATERIAL_BORDER), 0, false);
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
        if (forgetSize.isArmed() && (through || !tools[Tool.LAYOUT.ordinal()].isMouseOver(mouseX, mouseY)))
            forgetSize.disarm();
        if (!through && super.mouseClicked(_ev, _doubleClicked)) return true;

        HudModuleManager mgr = AuroraClient.modules();
        if (mgr == null) return false;

        int mx = (int) mouseX;
        int my = (int) mouseY;

        HudModule hit = findAt(mx, my);
        if (hit == null) { select(null); return false; }
        if (button == 0 && minecraft.hasControlDown() && !hit.locked && hit.enabled) {
            if (!selection.add(hit)) selection.remove(hit);
            return true;
        }

        boolean shift = Minecraft.getInstance().options != null
                && (Minecraft.getInstance().hasShiftDown());

        // Compute the module's screen rectangle (using SCALED dims).
        int sw = hit.getScaledWidth();
        int sh = hit.getScaledHeight();
        int x = hit.screenX(this.width, sw);
        int y = hit.screenY(this.height, sh);

        if (button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT) {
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

        if (button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
            // Shift+left = open settings detail, regardless of icon hits.
            if (shift) {
                openSettingsFor(hit);
                return true;
            }

            // X icon (only present on enabled modules). C-4 pilot C: routes
            // through the semantic action (exactly-once + the one click);
            // the direct call stays as the pre-materialization fallback.
            if (hit.enabled && !through) {
                int xIconX = x + sw - X_ICON_SIZE - 2;
                int xIconY = y + 2;
                if (Widget.inBounds(mx, my, xIconX, xIconY, X_ICON_SIZE, X_ICON_SIZE)) {
                    if (!xAction(hit).clicked(mx, my, button)) {
                        disableViaRegistry(hit);
                    }
                    return true;
                }
            }

            if (selection.size() != 1 || !selection.contains(hit)) select(hit);
            // Locked modules ignore drag/resize.
            if (hit.locked) return true;

            dragStart = snapshot();
            // Corner-handle hit detection.
            grabbedTopLeft = grabbedTopRight = grabbedBottomLeft = false;
            boolean grabbedBottomRight = false;
            int cx, cy;

            cx = x; cy = y;
            if (within(mx, my, cx, cy, CORNER_HIT_RADIUS)) grabbedTopLeft = true;
            cx = x + sw; cy = y;
            if (within(mx, my, cx, cy, CORNER_HIT_RADIUS)) grabbedTopRight = true;
            cx = x; cy = y + sh;
            if (within(mx, my, cx, cy, CORNER_HIT_RADIUS)) grabbedBottomLeft = true;
            cx = x + sw; cy = y + sh;
            if (within(mx, my, cx, cy, CORNER_HIT_RADIUS)) grabbedBottomRight = true;

            if (grabbedTopLeft || grabbedTopRight || grabbedBottomLeft || grabbedBottomRight) {
                grabX = mx;
                grabY = my;
                moved = false;
                // Start a resize. Pivot = the corner OPPOSITE the grabbed one.
                if      (grabbedTopLeft)     { resizePivotX = x + sw; resizePivotY = y + sh; }
                else if (grabbedTopRight)    { resizePivotX = x;      resizePivotY = y + sh; }
                else if (grabbedBottomLeft)  { resizePivotX = x + sw; resizePivotY = y; }
                else /* bottomRight */       { resizePivotX = x;      resizePivotY = y; }
                int ddx = mx - resizePivotX;
                int ddy = my - resizePivotY;
                resizeOrigDiagonal = Math.max(1, (int) Math.round(Math.sqrt(ddx * ddx + ddy * ddy)));
                resizeOrigScale = hit.scale;
                active = hit;
                dragMode = DragMode.RESIZE;
                return true;
            }

            // Otherwise — a body drag (move).
            active = hit;
            dragMode = DragMode.MOVE;
            moved = false;
            grabX = mx;
            grabY = my;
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
        if (button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT && active != null) {
            // Mouse-up can arrive after the last draw or even before the first drag frame.
            applyDrag((int) mouseX, (int) mouseY);
            // Save the previewed position relative to its nearest anchor.
            if (dragMode == DragMode.MOVE && moved) reanchorWithoutSnap(active);
            changed(dragStart);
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
        int w = module.getScaledWidth();
        int h = module.getScaledHeight();
        int x = module.screenX(this.width, w);
        int y = module.screenY(this.height, h);
        module.anchor  = HudAnchor.nearest(x, y, w, h, this.width, this.height);
        module.moveTo(x, y, w, h, this.width, this.height);
    }

    private HudModule findAt(int x, int y) {
        HudModuleManager mgr = AuroraClient.modules();
        if (mgr == null) return null;
        HudModule found = null;
        for (HudModule m : mgr.all()) {
            if (!m.isConfigEnabled() && !selection.contains(m)) continue;
            int w = m.getScaledWidth();
            int h = m.getScaledHeight();
            int mx = m.screenX(this.width, w);
            int my = m.screenY(this.height, h);
            // Hit testing INCLUDES a CORNER_HIT_RADIUS halo so users can grab
            // corner handles that sit slightly outside the AABB.
            if (x >= mx - CORNER_HIT_RADIUS && x < mx + w + CORNER_HIT_RADIUS
                    && y >= my - CORNER_HIT_RADIUS && y < my + h + CORNER_HIT_RADIUS) {
                // Keep overwriting: the render loop draws mgr.all() in this
                // same order (later entries overdraw earlier ones), so the
                // LAST hit is the visually topmost module — exactly what a
                // click should select.
                found = m;
            }
        }
        return found;
    }

    private static boolean within(int mx, int my, int cx, int cy, int radius) {
        return mx >= cx - radius && mx <= cx + radius
                && my >= cy - radius && my <= cy + radius;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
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
        disableViaRegistry(m, false);
    }

    private void disableViaRegistry(HudModule m, boolean wholeFeature) {
        var before = snapshot();
        String regId = m.featureRegistryId();
        boolean splitInfo = !wholeFeature && m instanceof com.aurora.client.hud.module.InfoModule && AuroraConfig.get().infoSplit;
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
        if (_kev.key() == InputConstants.KEY_ESCAPE && forgetSize.isArmed()) {
            forgetSize.disarm();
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
