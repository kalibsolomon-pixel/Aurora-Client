package com.aurora.client.screen.setting;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ToggleSwitch;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.HoverAnim;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Per-particle summary with a quick visibility switch and a local expandable editor. */
public class ParticleRowSetting extends FeatureSetting {
    /**
     * Card height and the inset that aligns cards with the search field above them. 32 since the
     * summary became a caption (2026-12-11), on the 4 px grid; the name-over-caption pair is
     * shorter than the two body lines it replaced.
     */
    private static final int CARD_H = 32, INSET = 12;
    /** Right-edge slot for the chevron, and the gap before the switch. */
    private static final int CHEV_SLOT = 18, GAP = 6;
    /** Material expand_more, rotated a quarter turn to point right. */
    private static final String CHEVRON = com.aurora.client.screen.FeatureIcons.get("_dropdown_expand_more");
    private static final long HOVER_MS = 140L;

    private final String particleId;
    /** Package-private so {@link ParticleConfigSetting} can match against
     *  the raw registry id (e.g. {@code "minecraft:flame"}) in addition to
     *  the humanized display label. */
    String particleId() { return particleId; }

    private final BooleanSetting visibleRow;
    private final SliderSetting scaleRow;
    private final ColorSetting colorRow;
    private final ToggleSwitch toggle;
    private final SemanticActionControl openControl, toggleControl;
    private final HoverAnim hover = HoverAnim.symmetric(HOVER_MS);
    private final List<FeatureSetting> editor;
    private final List<SemanticActionControl> collapsedControls;
    private List<SemanticActionControl> editorControls;
    private final AuroraConfig defaults;
    private ParticleConfigSetting host;
    private boolean expanded;
    private int editorY;
    private FeatureSetting pressed;

    /** Memoized summary line, rebuilt only when the particle's settings or the available width change. */
    private long summaryKey = Long.MIN_VALUE;
    private String summary = "";
    private String fittedTitle = "", fittedSummary = "";
    private int fittedWidth = -1;
    private long fittedFont = Long.MIN_VALUE;

    public ParticleRowSetting(String particleId, String displayName, AuroraConfig defaults) {
        super(displayName);
        this.particleId = particleId;
        this.defaults = defaults;
        this.visibleRow = new BooleanSetting("Visible", this::visible, this::setVisible);
        visibleRow.resetDefault(() -> defaults.particleVisibility.getOrDefault(particleId, true)).description("Shows or hides the " + displayName + " particle.");
        this.scaleRow = SliderSetting.of("Scale",
                () -> {
                    Float s = AuroraConfig.get().particleScale.get(particleId);
                    return s == null ? 1.0 : s.doubleValue();
                },
                v -> { AuroraConfig.get().particleScale.put(particleId, (float) v); changed(); },
                0.0, 1.5, 0.05).resetDefault(() -> defaults.particleScale.getOrDefault(particleId, 1f)).percent();
        scaleRow.description("The " + displayName + " particle's size. 100% is vanilla.");
        ColorSetting color = new ColorSetting("Color Overlay",
                () -> {
                    Integer c = AuroraConfig.get().particleColor.get(particleId);
                    return c == null ? 0 : c;
                },
                v -> {
                    // Treat alpha==0 (fully transparent) as "no tint" and
                    // remove the entry so the config stays clean and the
                    // mixin's fast-path (`color == 0`) skips the particle.
                    if ((v >>> 24) == 0) {
                        AuroraConfig.get().particleColor.remove(particleId);
                    } else {
                        AuroraConfig.get().particleColor.put(particleId, v);
                    }
                    changed();
                });
        color.resetDefault(() -> defaults.particleColor.getOrDefault(particleId, 0));
        color.description("Tints this particle with the chosen color. The alpha channel controls tint strength — lower alpha gives a subtle wash, full alpha recolors it completely. Set alpha to 0 to clear the tint and use vanilla colors.");
        this.colorRow = color;
        this.editor = List.of(visibleRow, scaleRow, colorRow,
                ButtonSetting.semantic("Reset this particle", "Reset", this::resetParticle));

        this.toggle = new ToggleSwitch(this::visible, this::setVisible);
        this.openControl = new SemanticActionControl(SemanticAction.button(
                Component.literal(displayName),
                () -> Component.literal("Opens the " + displayName + " particle's settings."),
                () -> Component.literal(summaryText()),
                () -> true,
                () -> host.toggle(this)),
                MinecraftSemanticFeedback.INSTANCE,
                null,
                SemanticActionControl.PointerRouting.MANUAL);
        this.toggleControl = new SemanticActionControl(SemanticAction.button(
                Component.literal(displayName + " visible"),
                () -> Component.literal("Shows or hides the " + displayName + " particle."),
                () -> Component.literal(visible() ? "On" : "Off"),
                () -> true,
                () -> {
                    toggle.toggle();
                    AuroraConfig.save();
                }),
                MinecraftSemanticFeedback.INSTANCE,
                null,
                SemanticActionControl.PointerRouting.MANUAL);
        collapsedControls = List.of(openControl, toggleControl);
    }

    boolean visible() {
        Boolean v = AuroraConfig.get().particleVisibility.get(particleId);
        return v == null || v;
    }

    private void setVisible(boolean v) {
        AuroraConfig.get().particleVisibility.put(particleId, v);
        changed();
    }

    void attach(ParticleConfigSetting owner) {
        host = owner;
        for (var part : editor) part.pairIn(owner);
    }

    private void changed() { if (host != null) host.changed(); }

    boolean modified() { return visibleRow.isModified() || scaleRow.isModified() || colorRow.isModified(); }

    private void resetParticle() {
        var cfg = AuroraConfig.get();
        restore(cfg.particleVisibility, defaults.particleVisibility);
        restore(cfg.particleScale, defaults.particleScale);
        restore(cfg.particleColor, defaults.particleColor);
        changed();
        AuroraConfig.save();
    }

    private <T> void restore(java.util.Map<String, T> live, java.util.Map<String, T> factory) {
        if (factory.containsKey(particleId)) live.put(particleId, factory.get(particleId));
        else live.remove(particleId);
    }

    void expand(boolean value) {
        expanded = value;
        if (!value) {
            for (var part : editor) part.onDetailScreenClose();
            pressed = null;
        }
    }

    List<FeatureSetting> editors() { return editor; }

    boolean editingColor() { return getFocused() == colorRow; }

    boolean clickColor(double mx, double my, int button, int x, int width) {
        return click(colorRow, mx, my, button, x, editorY + visibleRow.height() + scaleRow.height(), width);
    }

    private boolean click(FeatureSetting part, double mx, double my, int button, int x, int y, int width) {
        if (!part.mouseClicked(mx, my, button, x, y, width)) return false;
        pressed = part;
        return true;
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy, int x, int y, int w) {
        return pressed != null && pressed.mouseDragged(mx, my, button, dx, dy, x, y, w);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        var part = pressed;
        pressed = null;
        return part != null && part.mouseReleased(mx, my, button);
    }

    private String summaryText() {
        AuroraConfig cfg = AuroraConfig.get();
        boolean on = visible();
        Float s = cfg.particleScale.get(particleId);
        int pct = Math.round((s == null ? 1f : s) * 100f);
        Integer c = cfg.particleColor.get(particleId);
        int tint = c == null ? 0 : c;
        long key = (on ? 1L : 0L) | ((long) (pct & 0xFFF) << 1) | ((long) tint << 13);
        if (key != summaryKey) {
            summaryKey = key;
            summary = (on ? "Visible" : "Hidden") + " · " + pct + "% · "
                    + (tint == 0 ? "No tint" : String.format("#%08X", tint));
            fittedWidth = -1;
        }
        return summary;
    }

    @Override public int baseHeight() {
        int height = CARD_H;
        if (expanded) for (var part : editor) height += part.height();
        return height;
    }
    @Override public int height() { return baseHeight(); }

    @Override public List<SemanticActionControl> interactionControls() {
        if (!expanded) return collapsedControls;
        if (editorControls == null) {
            var controls = new ArrayList<>(collapsedControls);
            for (var part : editor) controls.addAll(part.controlsWithReset());
            editorControls = List.copyOf(controls);
        }
        return editorControls;
    }

    @Override public void renderGlassPass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!expanded) return;
        int top = y + CARD_H;
        for (var part : editor) {
            part.renderGlassPass(ctx, x, top, width);
            top += part.height();
        }
    }

    @Override
    public void onInteractionAvailabilityChanged(boolean available) {
        if (!available) toggle.focusedVisual(false);
    }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        Font tr = Minecraft.getInstance().font;
        float cx = x + INSET, cw = width - 2f * INSET, right = cx + cw;
        float radius = MaterialSurface.inspector() ? 6 : AuroraTheme.RADIUS_SMALL;

        // Right cluster, right to left: chevron, switch. The switch shows on/off itself and the
        // summary says "Hidden" when off, so no On/Off word beside it (DESIGN_LANGUAGE section
        // 12.5: do not duplicate state an obvious control already shows; polish sweep 2026-12-11).
        float tw = UiDensity.TOGGLE_W, th = UiDensity.TOGGLE_H;
        float tx = right - CHEV_SLOT - tw, ty = y + (CARD_H - th) / 2f;
        int zoneX = Math.round(tx) - GAP, zoneR = Math.round(tx + tw + 4);

        boolean overCard = mouseX >= cx && mouseX < right && mouseY >= y && mouseY < y + CARD_H;
        float hoverT = hover.update(overCard);
        MaterialSurface.selection(ctx, cx, y, cw, CARD_H, radius, false, hoverT);
        // Disjoint zones: the open action owns the card left of the switch
        // zone (the chevron still opens through mouseClicked), so a click on
        // the switch never hands focus to the card.
        openControl.setBounds((int) cx, y, Math.max(1, zoneX - (int) cx), CARD_H);
        openControl.updatePointer(mouseX, mouseY);
        toggleControl.setBounds(zoneX, y, zoneR - zoneX, CARD_H);
        toggleControl.updatePointer(mouseX, mouseY);
        if (openControl.isFocused()) {
            RenderUtil.drawRoundedOutlineAA(ctx, cx, y, cw, CARD_H, radius, 1.0f,
                    ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ACCENT), 0x99));
        }

        // Title over summary, each fitted once per width/font/state change.
        int textX = Math.round(cx) + 10, textW = Math.max(1, zoneX - 8 - textX);
        String line = summaryText();
        long font = ThemeManager.generation();
        if (fittedWidth != textW || fittedFont != font) {
            fittedWidth = textW;
            fittedFont = font;
            fittedTitle = AuroraFontRenderer.ellipsize(tr, label, textW, 1);
            fittedSummary = AuroraFontRenderer.ellipsizeCaption(tr, line, textW);
        }
        // The summary is a caption (§4.1), a step below the name.
        int labelY = AuroraFontRenderer.labelOverCaptionY(tr, y, CARD_H);
        ctx.text(tr, fittedTitle, textX, labelY, MaterialSurface.color(ThemeToken.ON_BACKGROUND), false);
        ctx.text(tr, AuroraFontRenderer.caption(fittedSummary), textX, AuroraFontRenderer.captionUnder(tr, labelY),
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED), false);

        toggle.layout(tx, ty, tw, th);
        toggle.renderShapes(ctx, tx, ty, tw, th);
        toggle.renderOverlay(ctx, tx, ty, tw, th, mouseX, mouseY);
        toggle.focusedVisual(toggleControl.isFocused());

        // Chevron: expand_more turned a quarter counter-clockwise to point right.
        int chev = com.aurora.client.util.AuroraAnim.lerpArgb(
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED),
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), hoverT);
        float chevX = right - CHEV_SLOT / 2f, chevY = y + CARD_H / 2f;
        ctx.pose().pushMatrix();
        ctx.pose().translate(chevX, chevY);
        ctx.pose().rotate((float) (expanded ? Math.PI : -Math.PI / 2));
        MaterialIconRenderer.drawIcon(ctx, tr, CHEVRON, 0, 0, 12, chev);
        ctx.pose().popMatrix();
        if (expanded) {
            int top = editorY = y + CARD_H;
            for (var part : editor) {
                part.render(ctx, x, top, width, mouseX, mouseY);
                top += part.height();
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        if (button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) return false;
        if (expanded && mouseY >= rowY + CARD_H) {
            int top = rowY + CARD_H;
            for (var part : editor) {
                if (mouseY < top + part.height()) return click(part, mouseX, mouseY, button, rowX, top, rowWidth);
                top += part.height();
            }
        }
        float cx = rowX + INSET, right = rowX + rowWidth - INSET;
        if (mouseX < cx || mouseX >= right || mouseY < rowY || mouseY >= rowY + CARD_H) return false;
        // The switch zone (its label through the switch) toggles; the rest of the card opens.
        if (toggleControl.getWidth() > 0 && mouseX >= toggleControl.getX()
                && mouseX < toggleControl.getX() + toggleControl.getWidth()) {
            if (!toggleControl.activateFromPointer(mouseX, mouseY, button)) {
                toggle.toggle();
                AuroraConfig.save();
            }
            return true;
        }
        if (!openControl.activateFromPointer(mouseX, mouseY, button)) host.toggle(this);
        return true;
    }
}
