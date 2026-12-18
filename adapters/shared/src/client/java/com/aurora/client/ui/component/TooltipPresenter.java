package com.aurora.client.ui.component;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.ui.util.OverlayLayout;
import com.aurora.client.ui.util.WordWrap;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.util.HoverAnim;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

public final class TooltipPresenter {
    public static final long DWELL_MS = 1000;
    public static final long FADE_MS = 200;
    private static final int MAX_TEXT_WIDTH = 220;
    private static final int PAD_X = 9, PAD_Y = 6;
    private static HoverAnim fade = HoverAnim.symmetric(FADE_MS);
    private static Screen screen;
    private static Screen sourceScreen;
    private static Object hovered, previous;
    private static int hoveredPart, previousPart;
    private static String offered, showing;
    private static Object focusedKey;
    private static int focusedPart;
    private static String focusedText;
    private static Screen focusedScreen;
    private static int focusedX, focusedY, focusedW, focusedH;
    private static long started;
    private static int lastX, lastY;
    private static int anchorX, anchorY, anchorW, anchorH;
    private static int shownX, shownY, shownW, shownH;
    private static Prepared layout;
    private static boolean suppressed;

    private record Prepared(String text, Font font, Language language, long generation, int style,
                            int widthLimit, int lineLimit, List<FormattedCharSequence> lines, int width) {}

    private TooltipPresenter() {}

    public static void suppressFrame() { suppressed = true; }

    public static void beginFrame(Screen current) {
        hovered = null;
        offered = null;
        sourceScreen = null;
        focusedKey = null;
        focusedText = null;
        focusedScreen = null;
        suppressed = false;
        if (screen != current) reset(current);
    }

    private static void reset(Screen current) {
        screen = current;
        previous = null;
        showing = null;
        layout = null;
        focusedKey = null;
        focusedText = null;
        focusedScreen = null;
        fade = HoverAnim.symmetric(FADE_MS);
    }

    public static boolean hit(int x, int y, int width, int height, int mouseX, int mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    public static void offer(Object key, String text, int x, int y, int width, int height) {
        offer(key, 0, text, x, y, width, height);
    }

    public static void offer(Object key, int part, String text, int x, int y, int width, int height) {
        if (key == null || text == null || text.isBlank()
                || com.aurora.client.ui.util.RenderUtil.isCapturing()) return;
        sourceScreen = NativeUi.screen(Minecraft.getInstance());
        hovered = key;
        hoveredPart = part;
        offered = text;
        anchorX = x;
        anchorY = y;
        anchorW = width;
        anchorH = height;
    }

    /**
     * Offers a tooltip for a keyboard-focused control or setting row (Q35).
     * Ignored when the last input was a mouse click so pointer interaction
     * never leaves a stale tooltip behind; pointer hover always takes priority.
     */
    public static void offerFocused(Object key, String text, int x, int y, int width, int height) {
        offerFocused(key, 0, text, x, y, width, height);
    }

    public static void offerFocused(Object key, int part, String text, int x, int y, int width, int height) {
        if (key == null || text == null || text.isBlank()
                || com.aurora.client.ui.util.RenderUtil.isCapturing()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || !mc.getLastInputType().isKeyboard()) return;
        focusedScreen = NativeUi.screen(mc);
        focusedKey = key;
        focusedPart = part;
        focusedText = text;
        focusedX = x;
        focusedY = y;
        focusedW = width;
        focusedH = height;
    }

    public static void draw(GuiGraphicsExtractor graphics, int left, int top, int width, int height) {
        draw(graphics, left, top, width, height, AuroraConfig.get().reducedMotion);
    }

    public static void draw(GuiGraphicsExtractor graphics, int left, int top, int width, int height, boolean reduced) {
        draw(graphics, left, top, width, height, reduced, Backing.WINDOW);
    }

    /** Tooltips are opaque at rest. WINDOW uses the same rounded surface as popup lists. */
    public enum Backing { WINDOW, FLOATING, TOOLBAR }

    public static void draw(GuiGraphicsExtractor graphics, int left, int top, int width, int height,
                            boolean reduced, Backing backing) {
        draw(graphics, left, top, width, height, reduced, false, backing, left);
    }

    /** Keep each hint inside the pane that owns its trigger, including while fading. */
    public static void drawInPanes(GuiGraphicsExtractor graphics, int left, int top, int width, int height, int divider) {
        draw(graphics, left, top, width, height, AuroraConfig.get().reducedMotion, false, Backing.WINDOW, divider);
    }

    /** Return the top of the drawn hint so notices can sit above it without shifting chat. */
    public static int drawAbove(GuiGraphicsExtractor graphics, int width, int height, int stripTop) {
        boolean fits = stripTop >= 2 * OverlayLayout.MARGIN + 2 * PAD_Y + OverlayLayout.GAP
                + 3 * AuroraFontRenderer.linePitch(Minecraft.getInstance().font);
        return Math.min(stripTop, draw(graphics, 0, 0, width, fits ? stripTop : height,
                AuroraConfig.get().reducedMotion, fits, Backing.FLOATING, 0));
    }

    private static int draw(GuiGraphicsExtractor graphics, int left, int top, int width, int height,
                             boolean reduced, boolean above, Backing backing, int divider) {
        var minecraft = Minecraft.getInstance();
        Screen current = NativeUi.screen(minecraft);
        if (screen != current) reset(current);
        if (sourceScreen != screen) {
            hovered = null;
            offered = null;
        }
        if (focusedScreen != screen) {
            focusedKey = null;
            focusedText = null;
        }
        // Pointer hover takes priority; keyboard focus supplies the tooltip when nothing is hovered.
        if (hovered == null && focusedKey != null) {
            hovered = focusedKey;
            hoveredPart = focusedPart;
            offered = focusedText;
            anchorX = focusedX;
            anchorY = focusedY;
            anchorW = focusedW;
            anchorH = focusedH;
        }
        if (suppressed) {
            hovered = null;
            showing = null;
            layout = null;
            fade.update(false);
            suppressed = false;
        }
        long now = System.nanoTime();
        // Each control earns its own dwell, including when scrolling underneath a still pointer.
        if (hovered != previous || hoveredPart != previousPart || (hovered != null &&
                (anchorX != lastX || anchorY != lastY))) started = now;
        lastX = anchorX;
        lastY = anchorY;
        previous = hovered;
        previousPart = hoveredPart;
        boolean claimed = hovered != null && now - started >= DWELL_MS * 1_000_000;
        if (claimed) {
            showing = offered;
            shownX = anchorX;
            shownY = anchorY;
            shownW = anchorW;
            shownH = anchorH;
        }
        hovered = null;
        offered = null;
        sourceScreen = null;
        focusedKey = null;
        focusedText = null;
        focusedScreen = null;
        float alpha = fade.update(claimed);
        if (reduced) alpha = claimed ? 1 : 0;
        if (showing == null) return top + height;
        if (!claimed && alpha == 0) {
            showing = null;
            layout = null;
            return top + height;
        }
        if (alpha < .015f) return top + height;

        Font font = minecraft.font;
        int pitch = AuroraFontRenderer.linePitch(font);
        var space = MenuScaleContext.currentSpace();
        int right = Math.min(left + width, space == null ? graphics.guiWidth() : space.auroraWidth());
        int bottom = Math.min(top + height, space == null ? graphics.guiHeight() : space.auroraHeight());
        left = Math.max(0, left);
        top = Math.max(0, top);
        if (divider > left && divider < right) {
            if (shownX + shownW <= divider) right = divider;
            else if (shownX >= divider) left = divider;
        }
        int maxWidth = Math.min(MAX_TEXT_WIDTH, right - left - 2 * (OverlayLayout.MARGIN + PAD_X));
        int anchorTop = above ? bottom : shownY;
        int maxHeight = Math.max(anchorTop - top, bottom - anchorTop - shownH) - OverlayLayout.MARGIN - OverlayLayout.GAP;
        if (!above && maxHeight < 2 * PAD_Y + pitch) {
            // Leave placement to the side fallback when the trigger fills the vertical band.
            maxHeight = bottom - top - 2 * OverlayLayout.MARGIN;
        }
        int maxLines = (maxHeight - 2 * PAD_Y) / pitch;
        if (maxWidth <= 0 || maxLines <= 0) return top + height;

        long generation = ThemeManager.generation();
        int style = AuroraFontRenderer.styleKey();
        Language language = Language.getInstance();
        if (layout == null || !showing.equals(layout.text()) || font != layout.font() || language != layout.language()
                || generation != layout.generation() || style != layout.style()
                || maxWidth != layout.widthLimit() || (maxLines != layout.lineLimit() && layout.lines().size() >= Math.min(maxLines, layout.lineLimit()))) {
            var lines = WordWrap.lines(showing, maxWidth, maxLines, font::width).stream()
                    .map(line -> Component.literal(line).getVisualOrderText()).toList();
            int textWidth = 0;
            for (var line : lines) textWidth = Math.max(textWidth, font.width(line));
            layout = new Prepared(showing, font, language, generation, style, maxWidth, maxLines, lines, textWidth);
        }
        if (layout.lines().isEmpty()) return top + height;
        int boxWidth = layout.width() + 2 * PAD_X;
        int boxHeight = layout.lines().size() * pitch + 2 * PAD_Y;
        long position = OverlayLayout.tooltip(left, top, right, bottom, shownX, anchorTop, shownW, shownH, boxWidth, boxHeight);
        if (position == OverlayLayout.NO_POSITION) return top + height;
        int x = OverlayLayout.x(position), y = OverlayLayout.y(position);
        graphics.nextStratum();
        float radius = Math.min(7, Math.min(boxWidth, boxHeight) * .5f);
        if (backing == Backing.TOOLBAR)
            MaterialSurface.floating(graphics, x, y, boxWidth, boxHeight, MaterialSurface.FIELD_RADIUS, alpha);
        else if (backing == Backing.FLOATING)
            MaterialSurface.floating(graphics, x, y, boxWidth, boxHeight, Math.round(radius), alpha);
        else MaterialSurface.tooltipFace(graphics, x, y, boxWidth, boxHeight, radius,
                MaterialSurface.windowCornerClearance(radius, PAD_X, PAD_Y), alpha);
        int color = AuroraAnim.scaleAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND), alpha);
        int textY = AuroraFontRenderer.blockY(font, y, boxHeight, layout.lines().size());
        for (int index = 0; index < layout.lines().size(); index++) {
            graphics.text(font, layout.lines().get(index), x + PAD_X, textY, color, false);
            textY += pitch;
        }
        return y;
    }
}
