package com.aurora.client.screen.setting;

import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.component.ColorSwatch;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.Widget;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.util.AuroraShapes;
import com.aurora.client.util.AuroraTheme;
import com.aurora.client.util.ColorEntryHelper;
import com.aurora.client.ui.util.ColorPickerRaster;
import com.aurora.client.ui.util.ClipBand;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.ui.util.OverlayLayout;
import com.aurora.client.ui.util.SettingRowLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.function.Consumer;
import java.util.function.IntSupplier;

/**
 * Color setting — collapsed swatch + expanded HSL picker. Wave D rebuild
 * swaps {@link com.aurora.client.util.RoundedRect} chrome for AuroraShapes
 * + theme colors and adds a hover halo to the swatch ring. HSL math and the
 * drag state machine are unchanged from prior waves; the pad/strips render
 * per device pixel (2026-10-30 — see the surface fields below).
 *
 * <p><b>Phase B ROLLOUT (2026-09-16):</b> canonical swatch states are this
 * row class's only behavior (see {@link ColorSwatch}'s class javadoc —
 * represented color is literal data, all interaction treatment on chrome)
 * plus the Enum-trigger interaction contract: a
 * {@link SemanticActionControl} (focus traversal, Enter/Space open/close
 * with exactly one activation click, narration carrying the current value
 * as hex plus expanded/collapsed), and the narrow keyboard adapter (Escape
 * while expanded collapses the picker without closing the screen). The
 * expanded editor's own surfaces (pad/strips/preview) are DATA by
 * convention — untouched. The Waypoint manager's display chips construct
 * {@link ColorSwatch} directly and stay legacy by construction.
 */
public class ColorSetting extends FeatureSetting {
    private static final int ROW_H_COLLAPSED = 28;

    private static final int PAD_SIZE   = 130;
    private static final int STRIP_W    = 16;
    private static final int STRIP_GAP  = 10;
    /** Square preview sample (owner ruling, 2026-10-30 — was totalW×22). */
    private static final int PREVIEW_S  = 22;
    private static final int PANEL_PAD = 8;
    private static final int PANEL_HEIGHT = PAD_SIZE + PREVIEW_S + 3 * PANEL_PAD;

    private final IntSupplier getter;
    private final Consumer<Integer> setter;

    private boolean expanded = false;
    private final com.aurora.client.ui.util.OverlayMotion editorMotion = new com.aurora.client.ui.util.OverlayMotion();
    private int editorX, editorY, editorWidth, editorPivot, editorHeight, padSize = PAD_SIZE;
    private float editorProgress;
    /** Opaque colours only (theme accent/background): no opacity strip, alpha pinned to 1. */
    private boolean opaque;

    private float h, s, l, a;

    private int swatchX, swatchY, swatchW = com.aurora.client.ui.util.UiDensity.SWATCH_W, swatchH = com.aurora.client.ui.util.UiDensity.SWATCH_H;
    private int padX, padY;
    private int hueX, hueY;
    private int alphaX, alphaY;
    private int previewX, previewY, previewW;

    private enum DragTarget { NONE, PAD, HUE, ALPHA }
    private DragTarget dragging = DragTarget.NONE;

    // ---- Per-pixel editing surfaces (2026-10-30) ----
    // The pad/strips rasterize per DEVICE pixel (UiLayerCache.writeArgbRows) into
    // small buffers and blit per frame — the former 32×32 GUI-cell pad and
    // 1-GUI-px strip rows banded visibly at every GUI scale. Version keys:
    // pad ← scale+hue, hue ← scale, alpha ← scale+h/s/l. Buffers are dropped
    // while collapsed (dispose is idempotent) so a closed editor owns no
    // GPU memory.
    private final com.aurora.client.ui.util.UiLayerCache padSurface = new com.aurora.client.ui.util.UiLayerCache();
    private final com.aurora.client.ui.util.UiLayerCache hueSurface = new com.aurora.client.ui.util.UiLayerCache();
    private final com.aurora.client.ui.util.UiLayerCache alphaSurface = new com.aurora.client.ui.util.UiLayerCache();
    private final com.aurora.client.ui.util.UiLayerCache previewSurface = new com.aurora.client.ui.util.UiLayerCache();
    /** Stable version contribution for a float. */
    private static long bits(float f) { return Float.floatToIntBits(f) & 0xFFFFFFFFL; }
    private static int checkerSize() {
        return Math.max(1, Math.round(4 * MenuScaleContext.activeScale()));
    }

    /** Shared themed swatch — owns the checkerboard + fill + ring/halo rendering. */
    private final ColorSwatch swatch;
    /** Phase B: focus/keyboard/narration adapter (lazy — see {@link #interactionControl()}). */
    private SemanticActionControl interactionControl;

    private static final int HEX_GAP = 8;
    private static final java.util.HexFormat HEX = java.util.HexFormat.of().withUpperCase();
    private int originalColor;
    private Integer factorySwatch;
    private int cachedArgb;
    private String cachedHex;

    /** {@code #RRGGBB}, or {@code #RRGGBBAA} when the colour is translucent. */
    static String hexOf(int argb) {
        return "#" + (argb >>> 24 == 255 ? HEX.toHexDigits(argb, 6) : HEX.toHexDigits(Integer.rotateLeft(argb, 8)));
    }

    String readout(int argb) {
        if (cachedHex == null || argb != cachedArgb) {
            cachedHex = hexOf(argb);
            cachedArgb = argb;
        }
        return cachedHex;
    }

    public ColorSetting(String label, IntSupplier getter, Consumer<Integer> setter) {
        super(label);
        this.getter = getter;
        this.setter = setter;
        // Phase B ROLLOUT: canonical swatch states are this row class's only
        // behavior — every production color row constructs here (the Enum
        // seam). The Waypoint manager's data-only chips construct ColorSwatch
        // directly and stay legacy BY CONSTRUCTION (the component-level opt-in
        // exists exactly for them).
        this.swatch = new ColorSwatch(getter, null).canonicalStates();
    }

    /**
     * Hides the opacity strip and pins alpha to 1 — for colours whose
     * translucency is owned elsewhere (the theme colours; window opacity has
     * its own slider).
     */
    public ColorSetting resetDefault(IntSupplier supplier) {
        int value = supplier.getAsInt();
        if (this instanceof AccentSetting) factorySwatch = value;
        installReset(() -> getter.getAsInt() != value, () -> {
            dragging = DragTarget.NONE;
            setExpanded(false);
            applyResetColor(value);
        }, () -> hexOf(value));
        return this;
    }

    /** A shared editor can change groups after its reset action and tooltip have been built. */
    public ColorSetting resetGroupDefault(IntSupplier factory) {
        installReset(() -> getter.getAsInt() != factory.getAsInt(), () -> {
            dragging = DragTarget.NONE;
            setExpanded(false);
            applyResetColor(factory.getAsInt());
        }, () -> "group color");
        return this;
    }

    /** Nullable overrides must restore inheritance, rather than pinning today's resolved colour. */
    public ColorSetting resetDefault(java.util.function.Supplier<Integer> stored,
                                     java.util.function.Supplier<Integer> supplier, IntSupplier display) {
        Integer value = supplier.get();
        int shown = display.getAsInt();
        installReset(() -> !java.util.Objects.equals(stored.get(), value),
                () -> { dragging = DragTarget.NONE; setExpanded(false); setter.accept(value); }, () -> hexOf(shown));
        return this;
    }

    protected void applyResetColor(int value) {
        applyValue(value);
    }

    public ColorSetting opaqueOnly() { opaque = true; return this; }

    private boolean combinedField() { return compactRow != null && compactRow.control().width() > swatchW; }

    private void layoutSwatch(int x, int y, int width) {
        swatchX = controlX(x, width, swatchW);
        swatchY = controlY(y, ROW_H_COLLAPSED, swatchH);
        if (combinedField()) {
            swatchX += compactRow.control().width() - swatchW - 1;
            swatchY += (compactRow.control().height() - swatchH) / 2;
        }
    }

    @Override public int baseHeight() { return compactRow == null ? ROW_H_COLLAPSED : compactRow.height(); }
    @Override public int height() { return baseHeight(); }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        var tr = Minecraft.getInstance().font;
        boolean disabled = isDisabled();
        // The value as text beside the swatch (2026-11-14): a swatch close to the window tone (the
        // factory graphite background) read as an empty box. Same slot as a slider's value.
        String hex = com.aurora.client.ui.component.MaterialSurface.unified() ? readout(getter.getAsInt()) : null;
        int hexW = hex == null ? 0 : tr.width(hex) + HEX_GAP; // the compact layout reserves HEX_W itself
        if (compactRow != null) renderCompactLabel(ctx, x, y, mouseX, mouseY, AuroraTheme.TEXT_PRIMARY);
        else renderWrappedLabel(ctx, label, x + 12, AuroraFontRenderer.textY(tr, y, ROW_H_COLLAPSED), Math.max(0,width-(swatchW+38+hexW)), AuroraTheme.TEXT_PRIMARY, mouseX, mouseY, disabled);

        layoutSwatch(x, y, width);
        if (combinedField()) {
            var box = compactRow.control();
            boolean focus = interactionControl != null && interactionControl.isFocused();
            MaterialSurface.inspectorField(ctx, x + box.x(), y + box.y(), box.width(), box.height(),
                    expanded || focus || !disabled && compactControlContains(mouseX, mouseY, x, y));
        }
        if (hex != null) {
            // A value is data: primary text, like slider values (council 2026-11-18).
            int secondary = com.aurora.client.ui.component.MaterialSurface.color(com.aurora.client.theme.ThemeToken.ON_BACKGROUND);
            int textY = compactRow != null ? AuroraFontRenderer.textY(tr, swatchY, swatchH) : AuroraFontRenderer.textY(tr, y, ROW_H_COLLAPSED);
            int hexX = combinedField() ? x + compactRow.control().x()
                    + (compactRow.control().width() - swatchW - tr.width(hex)) / 2 : swatchX - hexW;
            ctx.text(tr, hex, hexX, textY,
                    disabled ? AuroraTheme.TEXT_DIM : secondary, false);
        }
        swatch.disabled(disabled);
        int pad = combinedField() ? 2 : 0;
        swatch.layout(swatchX + pad, swatchY + pad, swatchW - 2 * pad, swatchH - 2 * pad);
        // Mirror the semantic control's geometry, pointer, and vanilla focus
        // into the swatch every frame (the BooleanSetting sync discipline).
        if (interactionControl != null) {
            if (compactRow == null) interactionControl.setBounds(swatchX, swatchY, swatchW, swatchH); else syncCompactControl(x, y);
            interactionControl.updatePointer(mouseX, mouseY);
            swatch.focusedVisual(interactionControl.isFocused());
        }
        swatch.renderOverlay(ctx, swatchX + pad, swatchY + pad, swatchW - 2 * pad, swatchH - 2 * pad, mouseX, mouseY);
        

        // Hover halo around swatch â€â€  translucent white outer ring that brightens on hover.
        // Swatch ring â€â€  aurora cyan.

        if (compactRow == null) renderFloatingEditor(ctx);
    }

    public static int editorHeight() { return PANEL_HEIGHT; }

    @Override
    public boolean dismissPopup() {
        if (!expanded) return false;
        setExpanded(false);
        return true;
    }

    /** Use the full height beside the value. A paired row can also open to the right. */
    boolean layoutEditor(ClipBand band, int swatchX, int swatchY) {
        int horizontalChrome = 2 * PANEL_PAD + (STRIP_GAP + STRIP_W) * (opaque ? 1 : 2);
        int verticalChrome = PANEL_HEIGHT - PAD_SIZE;
        int left = swatchX - PANEL_PAD - band.x;
        int right = band.xEnd() - (swatchX + swatchW + PANEL_PAD);
        int above = swatchY - PANEL_PAD, below = swatchY + swatchH + PANEL_PAD;
        int sidePad = Math.min(Math.max(left, right) - horizontalChrome, band.height - verticalChrome);
        int stackedPad = Math.min(band.width - horizontalChrome,
                Math.max(above - band.y, band.yEnd() - below) - verticalChrome);
        padSize = Math.min(PAD_SIZE, Math.max(sidePad, stackedPad));
        if (padSize < 8) return false;
        editorWidth = padSize + horizontalChrome;
        editorHeight = padSize + verticalChrome;
        if (sidePad >= padSize) {
            // Leave the whole hex readout visible whenever the column fits.
            int readout = SettingRowLayout.HEX_W + HEX_GAP;
            editorX = left >= editorWidth
                    ? swatchX - PANEL_PAD - editorWidth - (left >= editorWidth + readout ? readout : 0)
                    : swatchX + swatchW + PANEL_PAD;
            editorPivot = Math.clamp(swatchY + swatchH / 2, band.y, band.yEnd());
            editorY = Math.clamp(editorPivot - editorHeight / 2, band.y, band.yEnd() - editorHeight);
        } else {
            editorX = Math.clamp(swatchX + swatchW - editorWidth, band.x, band.xEnd() - editorWidth);
            editorY = OverlayLayout.popupTop(below, above, editorHeight, band.y, band.yEnd());
            editorPivot = editorY < swatchY ? editorY + editorHeight : editorY;
        }
        return true;
    }

    public void renderFloatingEditor(GuiGraphicsExtractor ctx) {
        if (!expanded && editorProgress == 0) return;
        editorProgress = editorMotion.progress(System.nanoTime(), reducedMotion());
        if (editorProgress <= 0) {
            if (!expanded) disposeEditor();
            return;
        }

        if (expanded) com.aurora.client.ui.component.TooltipPresenter.suppressFrame();
        if (!layoutEditor(hostBand(), swatchX, swatchY)) {
            onDetailScreenClose();
            return;
        }
        ctx.nextStratum();
        boolean posed = com.aurora.client.ui.component.OverlayPose.push(ctx, swatchX + swatchW, editorPivot, editorProgress);
        float radius = MaterialSurface.inspector() ? 7 : AuroraTheme.RADIUS_SMALL;
        // Opaque floating face (glass rule 4: color-picker surfaces are always opaque so rows behind never bleed through).
        com.aurora.client.ui.component.MaterialSurface.tooltipFace(ctx, editorX, editorY, editorWidth, editorHeight,
                radius, com.aurora.client.ui.component.MaterialSurface.windowCornerClearance(radius, PANEL_PAD, PANEL_PAD), 1);
        padX = editorX + PANEL_PAD;
        padY = editorY + PANEL_PAD;
        hueX = padX + padSize + STRIP_GAP;
        hueY = padY;
        alphaX = hueX + STRIP_W + STRIP_GAP;
        alphaY = padY;
        previewX = padX;
        previewY = padY + padSize + PANEL_PAD;
        previewW = PREVIEW_S;

        drawSatLitPadCached(ctx);
        int cx = Math.clamp(padX + Math.round(s * padSize), padX + 4, padX + padSize - 4);
        int cy = Math.clamp(padY + Math.round((1f - l) * padSize), padY + 4, padY + padSize - 4);
        ctx.fill(cx - 4, cy - 4, cx + 4, cy + 4, fade(0xB0000000));
        ctx.fill(cx - 3, cy - 3, cx + 3, cy + 3, fade(0xFFFFFFFF));
        ctx.fill(cx - 2, cy - 2, cx + 2, cy + 2, fade(ColorEntryHelper.hslaToArgb(h, s, l, 1f)));

        drawHueStrip(ctx);
        int hueMark = hueY + Math.round(h * padSize);
        ctx.fill(hueX - 2, hueMark - 1, hueX + STRIP_W + 2, hueMark + 1, fade(0xFFFFFFFF));

        if (!opaque) {
            drawAlphaStrip(ctx);
            int alphaMark = alphaY + Math.round((1f - a) * padSize);
            ctx.fill(alphaX - 2, alphaMark - 1, alphaX + STRIP_W + 2, alphaMark + 1, fade(0xFFFFFFFF));
        }

        drawPreview(ctx);
        int left = previewX + PREVIEW_S + 4;
        int end = editorX + editorWidth - PANEL_PAD;
        if (left + PREVIEW_S <= end) {
            ctx.fill(left, previewY, left + PREVIEW_S, previewY + PREVIEW_S, fade(originalColor));
            AuroraShapes.outline(ctx, left, previewY, PREVIEW_S, PREVIEW_S, fade(AuroraTheme.TEXT_DIM), 0);
        }
        if (factorySwatch != null && left + PREVIEW_S * 2 + 4 <= end) {
            int swatch = end - PREVIEW_S;
            ctx.fill(swatch, previewY, end, previewY + PREVIEW_S, fade(factorySwatch | 0xFF000000));
            AuroraShapes.outline(ctx, swatch, previewY, PREVIEW_S, PREVIEW_S, fade(AuroraTheme.TEXT_DIM), 0);
            var font = Minecraft.getInstance().font;
            int room = swatch - left - PREVIEW_S - 8;
            if (room > 0) ctx.text(font, AuroraFontRenderer.ellipsize(font, "Default", room, 0),
                    left + PREVIEW_S + 4, AuroraFontRenderer.textY(font, previewY, PREVIEW_S), fade(AuroraTheme.TEXT_DIM), false);
        }
        if (posed) ctx.pose().popMatrix();
    }

    private int fade(int color) { return com.aurora.client.util.AuroraAnim.scaleAlpha(color, editorProgress); }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        if (!expanded && resetMouseClicked(mouseX, mouseY, button)) return true;
        syncCompactControl(rowX, rowY);
        if (isDisabled()) return false;
        if (button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) return false;
        if (compactRow != null) layoutSwatch(rowX, rowY, rowWidth);

        if (compactRow != null ? compactControlContains(mouseX, mouseY, rowX, rowY) : (mouseX >= swatchX && mouseX < swatchX + swatchW
                && mouseY >= swatchY && mouseY < swatchY + swatchH)) {
            // Semantic host: the control owns activation — exactly-once
            // behavior + one activation click on open/close. Hosts that
            // never ask for the control keep the direct path.
            if (interactionControl != null && interactionControl.isAvailable()) {
                return interactionControl.activateFromPointer(mouseX, mouseY, button);
            }
            toggleExpanded();
            return true;
        }
        if (!expanded) return false;
        if (editorProgress <= 0) return dismissPopup();
        mouseX = com.aurora.client.ui.util.OverlayMotion.unscale(mouseX, swatchX + swatchW, editorProgress);
        mouseY = com.aurora.client.ui.util.OverlayMotion.unscale(mouseY, editorPivot, editorProgress);

        int end = editorX + editorWidth - PANEL_PAD;
        if (factorySwatch != null && previewX + PREVIEW_S * 3 + 8 <= end
                && Widget.inBounds(mouseX, mouseY, end - PREVIEW_S, previewY, PREVIEW_S, PREVIEW_S)) {
            applyResetColor(factorySwatch);
            com.aurora.client.config.AuroraConfig.save();
            seedFromCurrent();
            return true;
        }
        if (previewX + PREVIEW_S * 2 + 4 <= end
                && Widget.inBounds(mouseX, mouseY, previewX + PREVIEW_S + 4, previewY, PREVIEW_S, PREVIEW_S)) {
            applyResetColor(originalColor);
            com.aurora.client.config.AuroraConfig.save();
            seedFromCurrent();
            return true;
        }
        if (Widget.inBounds(mouseX, mouseY, padX, padY, padSize, padSize)) {
            dragging = DragTarget.PAD;
            updateFromPad(mouseX, mouseY);
            return true;
        }
        if (Widget.inBounds(mouseX, mouseY, hueX, hueY, STRIP_W, padSize)) {
            dragging = DragTarget.HUE;
            updateFromHue(mouseY);
            return true;
        }
        if (!opaque && Widget.inBounds(mouseX, mouseY, alphaX, alphaY, STRIP_W, padSize)) {
            dragging = DragTarget.ALPHA;
            updateFromAlpha(mouseY);
            return true;
        }
        if (Widget.inBounds(mouseX, mouseY, editorX, editorY, editorWidth, editorHeight)) return true;
        setExpanded(false);
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy, int rowX, int rowY, int rowWidth) {
        if (button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT || dragging == DragTarget.NONE) return false;
        mouseX = com.aurora.client.ui.util.OverlayMotion.unscale(mouseX, swatchX + swatchW, editorProgress);
        mouseY = com.aurora.client.ui.util.OverlayMotion.unscale(mouseY, editorPivot, editorProgress);
        switch (dragging) {
            case PAD   -> updateFromPad(mouseX, mouseY);
            case HUE   -> updateFromHue(mouseY);
            case ALPHA -> updateFromAlpha(mouseY);
            default    -> {}
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging != DragTarget.NONE) {
            dragging = DragTarget.NONE;
            com.aurora.client.config.AuroraConfig.save();
            return true;
        }
        return false;
    }

    private void seedFromCurrent() {
        int argb = getter.getAsInt();
        float[] hsla = ColorEntryHelper.argbToHsla(argb);
        h = hsla[0]; s = hsla[1]; l = hsla[2]; a = opaque ? 1f : hsla[3];
    }

    /**
     * Swatch activation toggles the anchored editor and holds the focus
     * registry so the keyboard adapter can dismiss it.
     */
    private void toggleExpanded() {
        if (!expanded) {
            originalColor = getter.getAsInt();
            seedFromCurrent();
            setExpanded(true);
            requestFocus();
        } else {
            setExpanded(false);
            releaseFocus();
        }
    }

    private void setExpanded(boolean open) {
        expanded = open;
        editorMotion.setOpen(open, System.nanoTime());
        if (!open) {
            dragging = DragTarget.NONE;
            releaseFocus();
            if (editorProgress == 0) disposeEditor();
        }
    }

    private static boolean reducedMotion() {
        return com.aurora.client.config.AuroraConfig.get().reducedMotion;
    }

    /**
     * The row's semantic control (focus traversal, Enter/Space activation,
     * the activation click, narration with the current value as hex — the
     * established color-value vocabulary the picker's hex field uses — plus
     * expanded/collapsed). Lazy by design: it materializes only when a host
     * asks for it.
     */
    @Override
    public SemanticActionControl interactionControl() {
        if (interactionControl == null) {
            interactionControl = new SemanticActionControl(SemanticAction.button(
                    Component.literal(label),
                    () -> {
                        String description = currentDescription();
                        return description != null
                                ? Component.literal(description)
                                : Component.empty();
                    },
                    () -> Component.literal(String.format("#%06X", getter.getAsInt() & 0x00FFFFFF)
                            + (expanded ? ", expanded" : ", collapsed")),
                    () -> !isDisabled(),
                    this::toggleExpanded),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL);
        }
        return interactionControl;
    }

    /**
     * Keyboard adapter, the Enum-trigger narrow set: Escape while expanded
     * collapses the picker without closing the screen. Collapsed Escape is
     * not consumed (screen close stays vanilla). Picker VALUE editing stays
     * pointer-driven; keyboard color entry is future accessibility work,
     * deliberately not built here.
     */
    @Override
    public boolean onKeyPress(int keyCode, int modifiers) {
        if (!expanded) return false;
        if (keyCode == InputConstants.KEY_ESCAPE) return dismissPopup();
        if (keyCode == InputConstants.KEY_TAB) dismissPopup();
        return false;
    }

    /**
     * Reset transient popup state on screen close (the EnumSetting lifecycle
     * contract — without this, an expanded picker and its registry focus
     * leak across screen opens because settings are long-lived singletons).
     */
    @Override
    public void onDetailScreenClose() {
        expanded = false;
        dragging = DragTarget.NONE;
        editorMotion.reset();
        editorProgress = 0;
        disposeEditor();
        releaseFocus();
    }

    @Override
    public void onInteractionAvailabilityChanged(boolean available) {
        if (!available && (expanded || editorProgress != 0)) onDetailScreenClose();
    }

    private void disposeEditor() {
        padSurface.retireCurrent();
        hueSurface.retireCurrent();
        alphaSurface.retireCurrent();
        previewSurface.retireCurrent();
    }

    private void commit() { applyValue(ColorEntryHelper.hslaToArgb(h, s, l, a)); }

    /** The commit seam — subclasses (AccentSetting's throttled live apply)
     *  intercept here; the plain row writes straight through. */
    void applyValue(int argb) { setter.accept(argb); }

    private void updateFromPad(double mouseX, double mouseY) {
        s = clamp01((float) ((mouseX - padX) / padSize));
        l = clamp01(1f - (float) ((mouseY - padY) / padSize));
        commit();
    }

    private void updateFromHue(double mouseY) {
        h = clamp(((float) (mouseY - hueY)) / padSize, 0f, 0.9999f);
        commit();
    }

    private void updateFromAlpha(double mouseY) {
        a = clamp01(1f - (float) ((mouseY - alphaY) / padSize));
        commit();
    }

    private static void drawSquareBorder(GuiGraphicsExtractor ctx, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        com.aurora.client.ui.util.RenderUtil.fillLogical(ctx, 0, 0, w, 1, color);
        com.aurora.client.ui.util.RenderUtil.fillLogical(ctx, 0, h - 1, w, h, color);
        com.aurora.client.ui.util.RenderUtil.fillLogical(ctx, 0, 1, 1, h - 1, color);
        com.aurora.client.ui.util.RenderUtil.fillLogical(ctx, w - 1, 1, w, h - 1, color);
    }

    private void drawSatLitPadCached(GuiGraphicsExtractor ctx) {
        long version = (MenuScaleContext.activeScaleKey() * 31L + padSize) << 32 ^ bits(h);
        if (padSurface.isCurrent(version)) {
            padSurface.blitAt(ctx, padX, padY, padSize, padSize, fade(-1));
            return;
        }
        com.aurora.client.ui.util.UiLayerCache.drawSurface(ctx, padSurface,
                version, padX, padY, padSize, padSize, fade(-1), () -> {
                    ColorPickerRaster.pad(padSurface, h);
                    drawSquareBorder(ctx, padSize, padSize, AuroraTheme.ACCENT_BLUE);
                });
    }

    private void drawHueStrip(GuiGraphicsExtractor ctx) {
        long version = MenuScaleContext.activeScaleKey() * 31L + padSize;
        if (hueSurface.isCurrent(version)) {
            hueSurface.blitAt(ctx, hueX, hueY, STRIP_W, padSize, fade(-1));
            return;
        }
        com.aurora.client.ui.util.UiLayerCache.drawSurface(ctx, hueSurface,
                version, hueX, hueY, STRIP_W, padSize, fade(-1), () -> {
                    ColorPickerRaster.hue(hueSurface);
                    drawSquareBorder(ctx, STRIP_W, padSize, AuroraTheme.ACCENT_BLUE);
                });
    }

    private void drawAlphaStrip(GuiGraphicsExtractor ctx) {
        long version = (MenuScaleContext.activeScaleKey() * 31L + padSize) << 32 ^ bits(h) * 31L ^ bits(s) * 17L ^ bits(l);
        if (alphaSurface.isCurrent(version)) {
            alphaSurface.blitAt(ctx, alphaX, alphaY, STRIP_W, padSize, fade(-1));
            return;
        }
        com.aurora.client.ui.util.UiLayerCache.drawSurface(ctx, alphaSurface,
                version, alphaX, alphaY, STRIP_W, padSize, fade(-1), () -> {
                    ColorPickerRaster.alpha(alphaSurface, h, s, l, checkerSize());
                    drawSquareBorder(ctx, STRIP_W, padSize, AuroraTheme.ACCENT_BLUE);
                });
    }

    private void drawPreview(GuiGraphicsExtractor ctx) {
        if (a < 1f) drawPreviewChecker(ctx);
        ctx.fill(previewX, previewY, previewX + previewW, previewY + PREVIEW_S, fade(ColorEntryHelper.hslaToArgb(h, s, l, a)));
        AuroraShapes.outline(ctx, previewX, previewY, previewW, PREVIEW_S, fade(AuroraTheme.ACCENT_BLUE), 0);
    }

    private void drawPreviewChecker(GuiGraphicsExtractor ctx) {
        long version = MenuScaleContext.activeScaleKey() * 31L;
        if (previewSurface.isCurrent(version)) {
            previewSurface.blitAt(ctx, previewX, previewY, PREVIEW_S, PREVIEW_S, fade(-1));
        } else {
            com.aurora.client.ui.util.UiLayerCache.drawSurface(ctx, previewSurface, version,
                    previewX, previewY, PREVIEW_S, PREVIEW_S, fade(-1), () -> {
                        int cell = checkerSize();
                        previewSurface.writeArgb((px, py) -> ((px / cell) + (py / cell)) % 2 == 0 ? 0xFF555555 : 0xFFAAAAAA);
                    });
        }
    }

    private static float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }
    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
