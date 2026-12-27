package com.aurora.client.screen.setting;

import com.aurora.client.ui.util.AuroraFontRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.util.AuroraTheme;
import com.aurora.client.util.HoverAnim;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A section caption that groups the rows after it — and, since the compact pass
 * (2026-10-30), an expandable category: clicking the caption (or Enter/Space when focused)
 * collapses or expands every row up to the next caption. Collapsed rows are simply not
 * visible, so painting, scroll extent, hit testing and keyboard availability all follow the
 * existing visibility path.
 *
 * <p>Owners call {@link #bind} once per screen open. Long lists (three or more sections)
 * open with only their first section expanded so the window shows the categories at a
 * glance; shorter lists open fully expanded. A player's choice is remembered for the session
 * per feature and caption.
 *
 * <p>The caption renders as authored in the muted caption color, with the shared
 * expand/collapse chevron at the row's trailing edge. Hover brightens the caption; focus is
 * the shared accent ring.
 */
public class SectionHeaderSetting extends FeatureSetting {

    private static final int ROW_H = com.aurora.client.ui.util.UiDensity.SECTION_ROW;
    /** Blank band above a non-leading caption (more space above a group than inside it). */
    private static final int SECTION_GAP_ABOVE = com.aurora.client.ui.util.UiDensity.SECTION_GAP;
    private static final int LABEL_Y = 3;
    /** Matches the row label indent so captions align with the labels under them. */
    private static final int LABEL_PAD = 12;
    /** Lists with at least this many sections open with only the first expanded. */
    static final int COLLAPSE_FROM = 3;

    /** Session memory of collapsed state, keyed "ownerId/caption". */
    private static final Map<String, Boolean> COLLAPSED = new HashMap<>();

    /** True when this caption is the first visible row of its list (no band above it). */
    private boolean leading;
    private String key;
    private boolean collapsed;
    /** True while the state is the automatic default (the player has not toggled it). */
    private boolean defaulted;
    private final HoverAnim hover = HoverAnim.symmetric(140);
    private final com.aurora.client.ui.util.TimedTransition expandAnim = new com.aurora.client.ui.util.TimedTransition(
            com.aurora.client.ui.util.Motion.EXPAND_MS, com.aurora.client.ui.util.CubicBezier.EASE_OUT, 1);
    private int lastExpandedHeight;
    private final SemanticActionControl interactionControl;

    private final FeatureSetting titledRow;
    private final java.util.ArrayList<String> examples = new java.util.ArrayList<>(3);
    private int previewWidth = -1;
    private long previewStyle;
    private Component preview;
    private int previewInk;

    // Prepare a few recognizable control names at bind time, never by walking children during paint.
    private void rememberExamples(FeatureSetting row) {
        for (var part : row.rowParts()) {
            String raw = part.label;
            if (examples.size() == 3 || raw == null || raw.isBlank() || raw.equals(label)
                    || raw.equals("Enabled")) continue;
            String name = raw.endsWith("\u2026") ? raw.substring(0, raw.length() - 1) : raw;
            if (name.isBlank() || examples.contains(name)) continue;
            examples.add(name);
        }
    }

    private void drawExamples(GuiGraphicsExtractor g, Font font, int right, int room, int top, int height) {
        if (!collapsed || !MaterialSurface.inspector() || examples.isEmpty() || room < 36) return;
        long style = compactMeasurementKey();
        if (room != previewWidth || style != previewStyle) {
            previewWidth = room;
            previewStyle = style;
            preview = null;
            for (int n = examples.size(); n > 0; n--) {
                var candidate = AuroraFontRenderer.caption(String.join(", ", examples.subList(0, n)));
                int w = font.width(candidate);
                if (w <= room) {
                    preview = candidate;
                    previewInk = w;
                    break;
                }
            }
        }
        if (preview != null) g.text(font, preview, right - previewInk,
                AuroraFontRenderer.captionTextY(font, top, height),
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
    }

    public SectionHeaderSetting(String label) {
        this(label, null);
    }

    /** Give a conditional editor a foldable title without losing its help or hiding the title on collapse. */
    public SectionHeaderSetting(FeatureSetting editor) {
        this(editor.label, editor);
        visibleWhen(editor::meetsVisibilityCondition);
    }

    boolean titles(FeatureSetting row) { return titledRow == row; }

    private SectionHeaderSetting(String label, FeatureSetting titledRow) {
        super(label);
        this.titledRow = titledRow;
        SemanticAction action = SemanticAction.button(Component.literal(label),
                () -> Component.literal(collapsed ? "Expand this section" : "Collapse this section"),
                () -> Component.literal(collapsed ? "Collapsed" : "Expanded"),
                () -> true, this::toggle);
        this.interactionControl = new SemanticActionControl(action, MinecraftSemanticFeedback.INSTANCE,
                () -> {}, SemanticActionControl.PointerRouting.MANUAL);
    }

    /**
     * Groups each row under the caption above it and restores (or defaults) each caption's
     * collapsed state. Call before measuring/painting the list.
     */
    public static void bind(List<? extends FeatureSetting> settings, String ownerId) {
        int sections = 0;
        for (FeatureSetting s : settings) if (s instanceof SectionHeaderSetting) sections++;
        SectionHeaderSetting current = null;
        int index = 0;
        for (FeatureSetting s : settings) {
            if (s instanceof SectionHeaderSetting h) {
                String nextKey = ownerId + "/" + h.label;
                boolean sameKey = nextKey.equals(h.key) && !h.examples.isEmpty();
                h.key = nextKey;
                h.defaulted = !COLLAPSED.containsKey(h.key);
                h.collapsed = COLLAPSED.getOrDefault(h.key, sections >= COLLAPSE_FROM && index > 0);
                h.expandAnim.snap(h.collapsed ? 0 : 1, System.nanoTime());
                h.section(null);
                if (!sameKey) {
                    h.examples.clear();
                    h.previewWidth = -1;
                }
                current = h;
                index++;
            } else {
                s.section(current);
                if (current != null && current.examples.size() < 3) current.rememberExamples(s);
            }
        }
    }

    /**
     * Marks captions that need no band above them: the first visible row (the window header
     * already separates it) and a caption directly under a collapsed caption (a run of
     * collapsed categories reads as one compact list).
     */
    public static void markLeading(List<? extends FeatureSetting> settings) {
        boolean first = true;
        SectionHeaderSetting previousCollapsed = null;
        for (FeatureSetting s : settings) {
            if (!s.isVisible()) continue;
            if (s instanceof SectionHeaderSetting h) {
                h.leading = first || previousCollapsed != null;
                previousCollapsed = h.collapsed ? h : null;
            } else previousCollapsed = null;
            first = false;
        }
    }

    public boolean expanded() { return !collapsed; }

    /**
     * Applies an automatic default to every caption the player has not toggled: owners that
     * can measure (the detail screen) open everything when the fully expanded list fits the
     * window, and keep the collapsed default only when it would scroll.
     * Returns whether any caption was affected.
     */
    public static boolean setDefaultExpanded(List<? extends FeatureSetting> settings, boolean expandAll) {
        int sections = 0, index = 0;
        for (FeatureSetting s : settings) if (s instanceof SectionHeaderSetting) sections++;
        boolean any = false;
        for (FeatureSetting s : settings) {
            if (!(s instanceof SectionHeaderSetting h)) continue;
            if (h.defaulted) {
                h.collapsed = !expandAll && sections >= COLLAPSE_FROM && index > 0;
                h.expandAnim.snap(h.collapsed ? 0 : 1, System.nanoTime());
                any = true;
            }
            index++;
        }
        return any;
    }

    /** Start paired columns open, respecting an explicit collapse from a previous visit. */
    public void expandByDefault() {
        if (defaulted) {
            collapsed = false;
            expandAnim.snap(1, System.nanoTime());
        }
    }

    /** Search scrolls once on the first frame, so its target needs the final row heights now. */
    public void expandForReveal() {
        if (collapsed) toggle();
        expandAnim.snap(1, System.nanoTime());
    }

    public void toggle() {
        collapsed = !collapsed;
        defaulted = false;
        expandAnim.update(collapsed ? 0 : 1, System.nanoTime(), com.aurora.client.config.AuroraConfig.get().reducedMotion);
        // Spacing of the following captions depends on this state; owners re-mark every frame.
        if (key != null) COLLAPSED.put(key, collapsed);
    }

    /** Animated expand progress in {@code [0, 1]} over {@link com.aurora.client.ui.util.Motion#EXPAND_MS} (snaps under reduced motion). */
    public float expandProgress(long nowNs, boolean reduced) {
        return expandAnim.update(collapsed ? 0 : 1, nowNs, reduced);
    }

    /** Records the full measured height of this section's visible rows so collapsing animates smoothly shut. */
    public void recordExpandedHeight(int height) {
        if (!collapsed && height >= 0) this.lastExpandedHeight = height;
    }

    /** Remaining animated tail height while collapsing ({@code 0} when expanded, settled, or under reduced motion). */
    public int collapsingTailHeight(long nowNs, boolean reduced) {
        if (!collapsed || lastExpandedHeight <= 0) return 0;
        float p = expandProgress(nowNs, reduced);
        return p <= 0f ? 0 : Math.round(lastExpandedHeight * p);
    }

    private int gapAbove() { return leading || MaterialSurface.inspector() ? 0 : SECTION_GAP_ABOVE; }

    @Override public int baseHeight() { return gapAbove() + (compactRow == null ? ROW_H : compactRow.height()); }
    @Override public int height()     { return baseHeight(); }

    @Override public SemanticActionControl interactionControl() { return interactionControl; }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        Font tr = Minecraft.getInstance().font;
        int gap = gapAbove();
        int top = y + gap;
        int h = baseHeight() - gap;
        if (gap > 0 && MaterialSurface.unified()) {
            // Subtle structural rule in the gap above a non-leading section so groups separate clearly
            // without boxing rows in cards.
            // The launcher's groove (a dark over a light device pixel) instead of a light hairline.
            int ruleY = y + gap / 2;
            MaterialSurface.groove(ctx, x + LABEL_PAD, ruleY, width - 8 - LABEL_PAD);
        }
        interactionControl.setBounds(x, top, width, h);
        interactionControl.updatePointer(mouseX, mouseY);
        boolean over = mouseX >= x && mouseX < x + width && mouseY >= top && mouseY < top + h;
        float t = hover.update(over);
        // Focus rides the SAME caption channel as hover — the caption and
        // chevron brighten (never a boxed outline around the row: in Square
        // mode that outline degenerated to four straight rules reading as a
        // doubled divider around the section — owner ruling 2026-10-30).
        float emphasis = Math.max(t, interactionControl.isFocused() ? 1f : 0f);
        if (MaterialSurface.unified() && t > 0f) {
            MaterialSurface.peerHover(ctx, x + LABEL_PAD - 4, top, Math.max(0, width - LABEL_PAD - 4), h,
                    AuroraTheme.RADIUS_SMALL, t);
        }
        // Unified windows: a collapsed caption sits clearly readable between secondary and primary;
        // an open one reads as the heading of the rows under it, in primary text.
        int rest = !MaterialSurface.unified() ? AuroraTheme.sectionCaption()
                : collapsed ? AuroraAnim.lerpArgb(MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY),
                        MaterialSurface.color(ThemeToken.ON_BACKGROUND), .4f)
                : MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        if (MaterialSurface.inspector()) rest = MaterialSurface.inspectorInk();
        int color = AuroraAnim.lerpArgb(rest, MaterialSurface.color(ThemeToken.ON_BACKGROUND), emphasis * .6f);
        // In the inspector the chevron carries emphasis, keeping peer titles the same color.
        int titleColor = MaterialSurface.inspector() ? rest : color;
        int textY = AuroraFontRenderer.roleTextY(tr, top, h, AuroraFontRenderer.Role.HEADING);
        // The heading role in the caption colour: a sub-section reads as the same
        // family as the group headings above it, clearly distinct from setting rows.
        var role = AuroraFontRenderer.Role.HEADING;
        var title = AuroraFontRenderer.role(AuroraFontRenderer.ellipsizeRole(tr, label,
                Math.max(0, width - LABEL_PAD - 24), role), role);
        ctx.text(tr, title, x + LABEL_PAD, textY, titleColor, false);
        int right = x + width - 26;
        drawExamples(ctx, tr, right, right - (x + LABEL_PAD + tr.width(title) + 14), top, h);
        if (over && titledRow == null && currentDescription() != null) {
            trackLabelHover(tooltipKey(), this::currentDescription, x + LABEL_PAD, top,
                    width - LABEL_PAD, h, mouseX, mouseY, false);
        }
        if (titledRow != null && over) {
            trackLabelHover(titledRow.tooltipKey(), titledRow::currentDescription, x + LABEL_PAD, textY,
                    tr.width(title), tr.lineHeight, mouseX, mouseY, titledRow.isDisabled());
        }
        // Trailing chevron (native-resolution icon): down = collapsed, up = expanded. Its visible
        // stroke ends on the rows' control edge, 8 px in.
        com.aurora.client.ui.util.MaterialIconRenderer.drawIcon(ctx, tr,
                com.aurora.client.screen.FeatureIcons.get(collapsed ? "_dropdown_expand_more" : "_dropdown_expand_less"),
                x + width - 11, top + h / 2f, 10, color);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button,
                                int rowX, int rowY, int rowWidth) {
        if (button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) return false;
        int top = rowY + gapAbove();
        int h = baseHeight() - gapAbove();
        if (mouseX < rowX || mouseX >= rowX + rowWidth || mouseY < top || mouseY >= top + h) return false;
        interactionControl.setBounds(rowX, top, rowWidth, h);
        return interactionControl.activateFromPointer(mouseX, mouseY, button);
    }
}
