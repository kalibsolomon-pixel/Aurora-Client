package com.aurora.client.ui.component;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.ListStateText;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.util.AuroraAnim;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * Shared centered list-state presentation (2026-12-06, Q10–Q12), extracted from
 * {@code ManagerListScreen}'s empty state and extended to cover all four list
 * states uniformly across Aurora's screens and searchable settings:
 *
 * <ul>
 *   <li>{@link Kind#EMPTY} — list has no items yet (optional icon, headline, hint, CTA).</li>
 *   <li>{@link Kind#NO_RESULTS} — search or filter matched nothing
 *       ({@code No <things> match “<query>”} + short hint).</li>
 *   <li>{@link Kind#LOADING} — async data fetch in flight (spinner + {@code …}).</li>
 *   <li>{@link Kind#ERROR} — full-screen load failure (error icon, headline, hint +
 *       optional inline <b>Retry</b> button).</li>
 * </ul>
 */
public final class ListStateView {
    public enum Kind { EMPTY, NO_RESULTS, LOADING, ERROR }

    /**
     * Immutable description of one empty, no-results, loading or error state.
     *
     * @param kind  visual variant
     * @param icon  Material Symbols glyph (from {@link IconCatalog#glyph}), or {@code null}
     * @param title primary headline (normalized to never carry a trailing period)
     * @param hint  optional secondary guidance line, or {@code null}
     */
    public record Spec(Kind kind, String icon, String title, String hint) {}

    /** Minimum vertical space reserved by inline searchable settings (sound mixer, particle list). */
    public static final int COMPACT_HEIGHT = 76;

    private static final int LARGE_ICON = 32;
    private static final int COMPACT_ICON = 20;
    private static final int SPINNER_SIZE = 16;
    private static final int ICON_GAP = 8;
    private static final int HINT_GAP = 4;
    private static final int ACTION_GAP = 14;

    private static final String SEARCH_OFF_GLYPH = IconCatalog.glyph("search_off");
    private static final String ERROR_GLYPH = IconCatalog.glyph("cloud_off");

    private ListStateView() {}

    public static Spec empty(String icon, String title, String hint) {
        return new Spec(Kind.EMPTY, nonEmpty(icon), ListStateText.cleanTitle(title), nonEmpty(hint));
    }

    public static Spec noResults(String pluralThings, String query) {
        return noResults(pluralThings, query, ListStateText.noResultsHint());
    }

    public static Spec noResults(String pluralThings, String query, String hint) {
        return new Spec(Kind.NO_RESULTS, SEARCH_OFF_GLYPH,
                ListStateText.noResultsTitle(pluralThings, query), nonEmpty(hint));
    }

    public static Spec loading(String what) {
        return loading(what, null);
    }

    public static Spec loading(String what, String hint) {
        return new Spec(Kind.LOADING, null, ListStateText.loadingTitle(what), nonEmpty(hint));
    }

    public static Spec error(String title, String hint) {
        return new Spec(Kind.ERROR, ERROR_GLYPH, ListStateText.cleanTitle(title), nonEmpty(hint));
    }

    /**
     * Positions {@code actionBtn} at the bottom of the centered state group so
     * callers that run a pre-dim glass pass can stamp the button's exact bounds
     * before {@link #render} runs (glass rule 6).
     */
    public static void layoutAction(Font font, int x, int y, int width, int height,
                                    Spec spec, ButtonWidget actionBtn) {
        if (font == null || spec == null || actionBtn == null) return;
        int visualH = visualSize(spec, height);
        boolean hasHint = spec.hint() != null;
        int groupH = (visualH > 0 ? visualH + ICON_GAP : 0)
                + font.lineHeight
                + (hasHint ? HINT_GAP + font.lineHeight : 0)
                + ACTION_GAP + actionBtn.getHeight();
        int top = Math.max(y + 4, y + (height - groupH) / 2);
        int cx = x + width / 2;
        actionBtn.setX(cx - actionBtn.getWidth() / 2);
        actionBtn.setY(top + groupH - actionBtn.getHeight());
    }

    /** Renders {@code spec} centered within the rectangle {@code (x, y, width, height)}. */
    public static void render(GuiGraphicsExtractor ctx, Font font,
                              int x, int y, int width, int height, Spec spec) {
        render(ctx, font, x, y, width, height, spec, null);
    }

    /**
     * Renders {@code spec} centered within {@code (x, y, width, height)} and
     * keeps an optional {@code actionBtn} aligned beneath the text group.
     */
    public static void render(GuiGraphicsExtractor ctx, Font font,
                              int x, int y, int width, int height, Spec spec,
                              ButtonWidget actionBtn) {
        if (ctx == null || font == null || spec == null || width <= 0 || height <= 0) return;
        String title = spec.title();
        if ((title == null || title.isEmpty()) && spec.kind() != Kind.LOADING) return;

        int visualH = visualSize(spec, height);
        boolean hasHint = spec.hint() != null;
        boolean hasAction = actionBtn != null && NativeGui.visible(actionBtn);
        int groupH = (visualH > 0 ? visualH + ICON_GAP : 0)
                + font.lineHeight
                + (hasHint ? HINT_GAP + font.lineHeight : 0)
                + (hasAction ? ACTION_GAP + actionBtn.getHeight() : 0);

        int cx = x + width / 2;
        int cursorY = Math.max(y + 4, y + (height - groupH) / 2);
        if (hasAction) {
            actionBtn.setX(cx - actionBtn.getWidth() / 2);
            actionBtn.setY(cursorY + groupH - actionBtn.getHeight());
        }

        if (visualH > 0) {
            if (spec.kind() == Kind.LOADING) {
                drawSpinner(ctx, cx, cursorY + visualH / 2);
            } else {
                int iconColor = spec.kind() == Kind.ERROR
                        ? ThemeManager.color(ThemeToken.SEMANTIC_ERROR)
                        : ThemeManager.color(ThemeToken.MATERIAL_TEXT_SECONDARY);
                MaterialIconRenderer.drawIcon(ctx, font, spec.icon(),
                        cx, cursorY + visualH / 2f, visualH, iconColor);
            }
            cursorY += visualH + ICON_GAP;
        }

        int maxTextW = Math.max(16, width - 16);
        if (!hasHint && visualH == 0) {
            String fitted = AuroraFontRenderer.ellipsize(font, title, maxTextW, 0);
            int color = spec.kind() == Kind.ERROR
                    ? ThemeManager.color(ThemeToken.SEMANTIC_ERROR)
                    : ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
            AuroraFontRenderer.drawCentered(ctx, font, fitted, cx, cursorY, color);
        } else {
            String fittedTitle = AuroraFontRenderer.ellipsizeRole(font, title, maxTextW, AuroraFontRenderer.Role.HEADING);
            Component headline = AuroraFontRenderer.role(fittedTitle, AuroraFontRenderer.Role.HEADING);
            int titleColor = spec.kind() == Kind.ERROR
                    ? ThemeManager.color(ThemeToken.SEMANTIC_ERROR)
                    : MaterialSurface.color(ThemeToken.ON_BACKGROUND);
            AuroraFontRenderer.drawCentered(ctx, font, headline, cx, cursorY, titleColor);
            if (hasHint) {
                // The hint is a caption (§4.1) under the headline.
                String fittedHint = AuroraFontRenderer.ellipsizeCaption(font, spec.hint(), maxTextW);
                AuroraFontRenderer.drawCentered(ctx, font, AuroraFontRenderer.caption(fittedHint),
                        cx, AuroraFontRenderer.captionY(font, cursorY + font.lineHeight + HINT_GAP, -1),
                        ThemeManager.color(ThemeToken.MATERIAL_TEXT_SECONDARY));
            }
        }
    }

    private static int visualSize(Spec spec, int availH) {
        if (spec.kind() == Kind.LOADING) {
            return availH >= 48 ? SPINNER_SIZE : 0;
        }
        if (spec.icon() == null || spec.icon().isEmpty()) return 0;
        if (availH >= 120) return LARGE_ICON;
        if (availH >= 72) return COMPACT_ICON;
        return 0;
    }

    /** Calm 8-dot circular spinner; stays static under Reduced Motion. */
    private static void drawSpinner(GuiGraphicsExtractor ctx, int cx, int cy) {
        float angleDeg = AuroraConfig.get().reducedMotion
                ? 0f
                : (float) ((System.nanoTime() / 1_000_000.0) * 0.24 % 360.0);
        float r = 6f;
        int segments = 8;
        int baseColor = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        for (int i = 0; i < segments; i++) {
            float a = (float) Math.toRadians(angleDeg + i * (360f / segments));
            int px = cx + Math.round((float) Math.cos(a) * r) - 1;
            int py = cy + Math.round((float) Math.sin(a) * r) - 1;
            float fade = 1f - (i / (float) segments);
            ctx.fill(px, py, px + 2, py + 2, AuroraAnim.scaleAlpha(baseColor, fade * 0.9f));
        }
    }

    private static String nonEmpty(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
