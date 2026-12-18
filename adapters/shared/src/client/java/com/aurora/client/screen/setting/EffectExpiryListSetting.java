package com.aurora.client.screen.setting;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.GlassEditBox;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import com.aurora.client.adapter.NativePipelines;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Alerts feature's Per-Effect Alerts section — the
 * {@link ItemScaleSetting} search-then-add pattern applied to potion
 * effects, replacing the first cut's render-every-effect-with-a-toggle
 * list: a search field with a "+" add button suggests one matching
 * effect (sprite + "Add: <name>"), adding it to the config's curated
 * inclusion list ({@code effectExpiryIncludedEffects}); only effects on
 * that list alert AND render rows, each with the C-4 remove icon action.
 *
 * <p>Match tiers are ItemScale's: exact registry id or path, then path
 * contains, then localized display name contains. Added rows display in
 * alphabetical order (ItemScale sorts its map keys the same way); the
 * row objects are cached per effect id like ItemScale's per-item
 * sliders. Interaction shape, glass handling (search field + "+" via the
 * frame-stamp scheme), and the close-time reset all mirror ItemScale.
 */
public class EffectExpiryListSetting extends FeatureSetting {

    private static final int ICON_SIZE = 16;

    private final EditBox searchField;
    /** Registry id of the effect the current query resolves to, or null. */
    private Identifier foundEffect = null;

    /**
     * Glass-pass bookkeeping (the {@code Button} scheme, §6 convention 6):
     * frame stamp + result for the "+" add button — the exact fields
     * ItemScaleSetting keeps for its own add button. In the stamped frame
     * {@link #render} paints content only (flat pill on decline);
     * otherwise the surface paints in place — legacy, pixel-identical.
     * The search field carries its own stamp inside {@code EditBoxMixin}.
     */
    private long glassPassFrame = -1L;
    private boolean passDrewPlus = false;

    /** Row objects cached per effect id (ItemScale's per-item slider caches). */
    private final Map<String, EffectRowSetting> rowCache = new HashMap<>();

    /**
     * C-4 rollout: one long-lived remove icon action per added effect,
     * identity-keyed by the stable effect id — the C-4A pilot A shape
     * (ItemScale's per-row removes) applied to this list's rows. The
     * canonical contract (close glyph, pointer-only symmetric-140 hover
     * tertiary→error, focus hairline, Tab/Enter/Space, exactly one
     * activation click) replaces the text "x" the row drew; the container
     * stays the sole owner of removal (row + action prune + save all land
     * in {@link #removeEffect}).
     */
    private final Map<String, com.aurora.client.ui.component.IconAction> rowRemoveActions = new HashMap<>();
    /**
     * The host-visible control list (add first, then each row's remove in
     * the sorted visual order), rebuilt on mutation only — swapped as a
     * FRESH instance so the detail screen's identity-based dynamic-set diff
     * sees the change (the C-4A trap: an in-place clear hides the mutation).
     */
    private List<com.aurora.client.ui.interaction.SemanticActionControl> rowControlList = new ArrayList<>();

    /**
     * Phase C-4 pilot B: the "+" add as the canonical icon action — the
     * Material add glyph, pointer-only symmetric-140 hover driving BOTH the
     * glyph and the pill surface, focus hairline, Tab/Enter/Space, exactly
     * one activation click on a genuine add. The enabled gate IS the
     * no-matching-effect state (the authoritative disabled contract: no
     * hover target, no activation, glyph painted muted).
     */
    private final com.aurora.client.ui.component.IconAction addAction =
            new com.aurora.client.ui.component.IconAction(
                    com.aurora.client.screen.FeatureIcons.get("_action_add"),
                    com.aurora.client.ui.interaction.SemanticAction.button(
                            Component.literal("Add effect"),
                            () -> Component.literal(foundEffect == null
                                    ? "Search for an effect to add."
                                    : "Adds the matched effect to the per-effect alert list."),
                            null,
                            () -> foundEffect != null,
                            this::addFoundEffect),
                    () -> AuroraTheme.TEXT_SECONDARY,
                    () -> 0xFFFFFFFF);

    /** The ONE add path — the action's behavior and the legacy fallback both land here. */
    private void addFoundEffect() {
        if (foundEffect == null) return;
        String idStr = foundEffect.toString();
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.effectExpiryIncludedEffects.contains(idStr)) {
            cfg.effectExpiryIncludedEffects.add(idStr);
            searchField.setValue("");
            // Persist immediately — matches ItemScale's add.
            AuroraConfig.save();
        }
    }

    /** C-4: the add action's control (single — the default wrapper picks it up). */
    @Override
    public com.aurora.client.ui.interaction.SemanticActionControl interactionControl() {
        return addAction.interactionControl();
    }

    private com.aurora.client.ui.component.IconAction rowRemoveAction(String effectId) {
        return rowRemoveActions.computeIfAbsent(effectId, id -> {
            String name = rowFor(id).label;
            return new com.aurora.client.ui.component.IconAction(
                    com.aurora.client.screen.FeatureIcons.get("_action_close"),
                    com.aurora.client.ui.interaction.SemanticAction.button(
                            Component.literal("Remove effect " + name),
                            () -> Component.literal("Removes " + name
                                    + " from the per-effect alert list."),
                            null,
                            () -> true,
                            () -> removeEffect(id)),
                    () -> AuroraTheme.IOS_TERTIARY_LABEL,
                    () -> ThemeManager.color(ThemeToken.SEMANTIC_ERROR));
        });
    }

    /** The ONE removal path — the action's behavior and the legacy fallback both land here. */
    private void removeEffect(String effectId) {
        AuroraConfig.get().effectExpiryIncludedEffects.remove(effectId);
        // The row (and with it its remove action) is stale the moment its
        // row dies — prune both so no semantic child outlives its row.
        rowCache.remove(effectId);
        rowRemoveActions.remove(effectId);
        rebuildRowControlList();
        AuroraConfig.save();
    }

    private List<String> configuredIds = List.of();
    private List<String> sortedIds = List.of();
    private Language rowLanguage;
    private Locale sortLocale;

    /** A profile can change the IDs in place, and a resource reload can change their labels. */
    private List<String> sortedIncluded() {
        var included = AuroraConfig.get().effectExpiryIncludedEffects;
        if (rowControlList.size() != included.size() + 1 || !configuredIds.equals(included)
                || rowLanguage != Language.getInstance() || !Locale.getDefault().equals(sortLocale)) {
            rebuildRowControlList();
        }
        return sortedIds;
    }

    /** Keep painting, clicks and keyboard traversal in the same display order. */
    private void rebuildRowControlList() {
        Language language = Language.getInstance();
        List<String> included = AuroraConfig.get().effectExpiryIncludedEffects;
        if (language != rowLanguage) {
            rowCache.clear();
            rowRemoveActions.clear();
        } else {
            var retained = new HashSet<>(included);
            rowCache.keySet().retainAll(retained);
            rowRemoveActions.keySet().retainAll(retained);
        }

        Locale locale = Locale.getDefault();
        List<String> sorted = new ArrayList<>(included);
        sorted.sort(Comparator.comparing(id -> rowFor(id).label.toLowerCase(locale)));
        List<com.aurora.client.ui.interaction.SemanticActionControl> fresh = new ArrayList<>(1 + sorted.size());
        fresh.add(addAction.interactionControl());
        for (String id : sorted) fresh.add(rowRemoveAction(id).interactionControl());
        configuredIds = new ArrayList<>(included);
        sortedIds = sorted;
        rowLanguage = language;
        sortLocale = locale;
        rowControlList = fresh;
    }

    @Override
    public List<com.aurora.client.ui.interaction.SemanticActionControl> interactionControls() {
        sortedIncluded();
        return rowControlList;
    }

    public EffectExpiryListSetting() {
        super("Per-Effect Alert List");
        Font font = Minecraft.getInstance().font;
        this.searchField = new EditBox(font, 0, 0, 150, 18, Component.literal("Search Effects..."));
        this.searchField.setHint(Component.literal("Search effects, e.g. strength"));
        // Disable the vanilla border — EditBoxMixin draws the themed AA
        // outline (same reason as every other search field).
        this.searchField.setBordered(false);
        this.searchField.setTextColor(AuroraTheme.IOS_LABEL);
        this.searchField.setResponder(s -> this.foundEffect = findMatchingEffect(s));
    }

    /** ItemScale's three-tier match, over the potion-effect registry. */
    private Identifier findMatchingEffect(String query) {
        if (query == null || query.trim().isEmpty()) return null;
        String clean = query.trim().toLowerCase();

        // Exact ID match or exact path match
        for (MobEffect eff : BuiltInRegistries.MOB_EFFECT) {
            Identifier id = BuiltInRegistries.MOB_EFFECT.getKey(eff);
            if (id != null && (id.toString().equals(clean) || id.getPath().equals(clean))) {
                return id;
            }
        }
        // Contains in ID
        for (MobEffect eff : BuiltInRegistries.MOB_EFFECT) {
            Identifier id = BuiltInRegistries.MOB_EFFECT.getKey(eff);
            if (id != null && id.getPath().contains(clean)) {
                return id;
            }
        }
        // Contains in display name
        for (MobEffect eff : BuiltInRegistries.MOB_EFFECT) {
            Identifier id = BuiltInRegistries.MOB_EFFECT.getKey(eff);
            if (id != null && displayNameFor(eff, id).toLowerCase().contains(clean)) {
                return id;
            }
        }
        // Typo-tolerant fallback: the best fuzzy match over the id path and name.
        var fuzzy = com.aurora.client.search.SearchMatcher.query(clean,
                com.aurora.client.search.SearchMatcher.configuredTolerance());
        Identifier best = null;
        int bestScore = -1;
        for (MobEffect eff : BuiltInRegistries.MOB_EFFECT) {
            Identifier id = BuiltInRegistries.MOB_EFFECT.getKey(eff);
            if (id == null) continue;
            int score = Math.max(
                    com.aurora.client.search.SearchMatcher.score(fuzzy, com.aurora.client.search.SearchMatcher.target(id.getPath())),
                    com.aurora.client.search.SearchMatcher.score(fuzzy, com.aurora.client.search.SearchMatcher.target(displayNameFor(eff, id))));
            if (score > bestScore) {
                bestScore = score;
                best = id;
            }
        }
        if (best != null) return best;
        return null;
    }

    /** Localized effect name, humanized-path fallback when untranslated. */
    private static String displayNameFor(MobEffect eff, Identifier id) {
        String name = null;
        try {
            name = Component.translatable(eff.getDescriptionId()).getString();
        } catch (Throwable ignored) {
        }
        if (name == null || name.isEmpty() || name.startsWith("effect.")) {
            name = humanizeEffectPath(id.getPath());
        }
        return name;
    }

    private static String humanizeEffectPath(String path) {
        StringBuilder sb = new StringBuilder(path.length());
        boolean upper = true;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '_') {
                sb.append(' ');
                upper = true;
            } else if (upper) {
                sb.append(Character.toUpperCase(c));
                upper = false;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private EffectRowSetting rowFor(String effectId) {
        return rowCache.computeIfAbsent(effectId, id -> {
            Identifier loc = Identifier.parse(id);
            MobEffect eff = BuiltInRegistries.MOB_EFFECT.getValue(loc);
            String name = eff != null ? displayNameFor(eff, loc) : humanizeEffectPath(loc.getPath());
            return new EffectRowSetting(id, loc, name);
        });
    }

    @Override
    public int baseHeight() {
        // Search band (38px, ItemScale's) + suggestion line + added rows.
        int h = 38;
        if (foundEffect != null) h += 12;
        h += AuroraConfig.get().effectExpiryIncludedEffects.size() * EffectRowSetting.STRIDE;
        if (showsEmptyState()) h += 14;
        return h;
    }

    /** Fresh installs curate nothing: say so instead of leaving a blank section. */
    private boolean showsEmptyState() {
        return foundEffect == null && AuroraConfig.get().effectExpiryIncludedEffects.isEmpty();
    }

    /**
     * Pre-dim surface (the split's surface half): the "+" add button's
     * raised glass plus the search field's own, positioned here because
     * the pass runs before {@link #render} — a scroll frame would
     * otherwise drive the field at a one-frame-stale rect. ItemScale's
     * hook verbatim.
     */
    @Override
    public void renderGlassPass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!isHeaderPinned()) renderFixedHeaderGlass(ctx, x, y, width);
    }

    @Override public int fixedHeaderHeight() { return 32; }
    private java.util.List<com.aurora.client.ui.interaction.SemanticActionControl> pinnedControls;
    @Override public java.util.List<com.aurora.client.ui.interaction.SemanticActionControl> fixedHeaderControls() {
        if (pinnedControls == null) pinnedControls = java.util.List.of(addAction.interactionControl());
        return pinnedControls;
    }

    @Override public void renderFixedHeaderGlass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!GlassSurface.passOpen()) return; // legacy frame order — render paints in place
        glassPassFrame = GlassSurface.frame();
        int searchW = width - 56;
        searchField.setX(x + 12);
        searchField.setY(y + 6);
        searchField.setWidth(searchW);
        if (searchField instanceof GlassEditBox glassField) glassField.aurora$renderGlassPass(ctx);
        int plusX = x + width - 36;
        int plusY = y + 5;
        float plusR = com.aurora.client.ui.component.MaterialSurface.CARD_RADIUS;
        passDrewPlus = GlassSurface.control(ctx, plusX, plusY, 24, 20, plusR);
    }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        Font tr = Minecraft.getInstance().font;

        if (!isHeaderPinned()) renderFixedHeader(ctx, x, y, width, mouseX, mouseY);

        // "Suggested effect" preview — its real status-effect sprite
        // beside the text (ItemScale's "Add: <name>" line).
        int currentY = y + 32;
        if (foundEffect != null) {
            MobEffect eff = BuiltInRegistries.MOB_EFFECT.getValue(foundEffect);
            ctx.blitSprite(NativePipelines.GUI_TEXTURED,
                    Identifier.fromNamespaceAndPath(foundEffect.getNamespace(),
                            "mob_effect/" + foundEffect.getPath()),
                    x + 12, currentY - 2, ICON_SIZE, ICON_SIZE);
            ctx.text(tr, "Add: " + displayNameFor(eff, foundEffect), x + 12 + ICON_SIZE + 4, currentY,
                    ThemeManager.color(ThemeToken.SEMANTIC_SUCCESS), false);
            currentY += 12;
        }

        if (showsEmptyState()) {
            String hint = com.aurora.client.ui.util.AuroraFontRenderer.ellipsizeCaption(tr,
                    "No effects added yet — search above to add one.", width - 24);
            ctx.text(tr, com.aurora.client.ui.util.AuroraFontRenderer.caption(hint),
                    x + 12, com.aurora.client.ui.util.AuroraFontRenderer.captionY(tr, currentY, -1),
                    ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED), false);
        }

        var viewport = hostBand();
        int removeX = x + width - 40;
        for (String effectId : sortedIncluded()) {
            int removeY = currentY + (EffectRowSetting.ROW_H - 16) / 2;
            var remove = rowRemoveActions.get(effectId);
            if (viewport.intersects(x, currentY, width, EffectRowSetting.ROW_H)) {
                rowFor(effectId).render(ctx, x, currentY, width, mouseX, mouseY);
                remove.paint(ctx, tr, removeX, removeY, 16, 16, mouseX, mouseY);
            } else {
                // Keep the Tab target positioned for scroll-to-focus.
                remove.syncChannels(removeX, removeY, 16, 16, mouseX, mouseY);
            }
            currentY += EffectRowSetting.STRIDE;
        }
    }

    @Override public void renderFixedHeader(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        Font tr = Minecraft.getInstance().font;
        // 1. Search bar — themed background/outline drawn by EditBoxMixin.
        int searchW = width - 56;
        searchField.setX(x + 12);
        searchField.setY(y + 6);
        searchField.setWidth(searchW);
        searchFrame = com.aurora.client.ui.component.GlassSurface.frame();
        NativeGui.render(searchField, ctx, mouseX, mouseY, 0f);

        // "+" add button — the raised control recipe on unified screens
        // (owner report 2026-11-17), raised glass (flat pill on decline)
        // elsewhere; ItemScale's in-place/stamped split verbatim. C-4 pilot
        // B: the canonical hover (one animator) drives the material face
        // AND the glyph — the whole action eases.
        int plusX = x + width - 36;
        int plusY = y + 5;
        addAction.syncChannels(plusX, plusY, 24, 20, mouseX, mouseY);
        float plusT = addAction.hoverT();
        int plusBg = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND),
                (int) (0x2E + (0x66 - 0x2E) * plusT));
        int plusBorder = AuroraAnim.lerpArgb(AuroraTheme.BORDER_OFF, AuroraTheme.BORDER_ON_HOVER, plusT);
        float plusR = com.aurora.client.ui.component.MaterialSurface.CARD_RADIUS;
        boolean plusGlass;
        if (glassPassFrame == GlassSurface.frame()) {
            plusGlass = passDrewPlus;
        } else {
            plusGlass = GlassSurface.control(ctx, plusX, plusY, 24, 20, plusR);
        }
        if (MaterialSurface.unified()) {
            addAction.paintFace(ctx, plusX, plusY, 24, 20, plusR);
        } else if (!plusGlass) {
            com.aurora.client.ui.util.RenderUtil.drawRoundedRectAA(ctx, plusX, plusY, 24, 20, plusR, plusBg);
            com.aurora.client.ui.util.RenderUtil.drawRoundedOutlineAA(ctx, plusX, plusY, 24, 20, plusR, 1, plusBorder);
        }
        addAction.paintGlyph(ctx, tr, plusX, plusY, 24, 20);

    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        // The "+" button's own painted rect (24x20 at rowY+5), tested before the search field's
        // band: inside that band (rowY+6..+24) the button lost its top and bottom pixel rows.
        // Click on "+" button (C-4 pilot B): routes through the semantic
        // action (exactly-once + the one click); the disabled gate IS
        // the no-match state, so an unmatched click falls through to the
        // legacy path and stays unconsumed exactly as before.
        int plusX = rowX + rowWidth - 36, plusY = rowY + 5;
        if (mouseX >= plusX && mouseX < plusX + 24 && mouseY >= plusY && mouseY < plusY + 20) {
            searchField.setFocused(false);
            addAction.pressPulse();
            if (addAction.clicked(mouseX, mouseY, button)) {
                return true;
            }
            // Nothing to add (no matching effect) — don't consume.
            if (foundEffect == null) return false;
            addFoundEffect();
            return true;
        }

        // Forward click to search bar — the field's EXACT painted rect
        // ([rowY+6, rowY+24); the old [rowY+5, rowY+25) band was 2px taller
        // than the painted field — C-8, half-open at both edges).
        if (mouseY >= searchField.getY() && mouseY < searchField.getY() + searchField.getHeight()) {
            int searchW = rowWidth - 56;
            if (mouseX >= rowX + 12 && mouseX < rowX + 12 + searchW) {
                searchField.setFocused(true);
                requestFocus();
                return true;
            } else {
                searchField.setFocused(false);
            }

        }

        // Click on added-effects list — trash removes (ItemScale's
        // division: the container owns the backing list).
        int currentY = rowY + 32;
        if (foundEffect != null) {
            currentY += 12;
        }

        for (String effectId : sortedIncluded()) {
            if (mouseY >= currentY && mouseY < currentY + EffectRowSetting.ROW_H) {
                if (rowFor(effectId).trashHit(mouseX, mouseY, rowX, currentY, rowWidth)) {
                    // C-4 rollout: routes through the semantic action
                    // (exactly-once + the one click); the legacy direct path
                    // beside it covers the pre-first-ask window. Both land
                    // in removeEffect — the ONE removal path.
                    com.aurora.client.ui.component.IconAction remove = rowRemoveActions.get(effectId);
                    if (remove != null && remove.clicked(mouseX, mouseY, button)) {
                        return true;
                    }
                    removeEffect(effectId);
                    return true;
                }
            }
            currentY += EffectRowSetting.STRIDE;
        }

        return false;
    }

    @Override
    public boolean onKeyPress(net.minecraft.client.input.KeyEvent _kev) {
        if (searchField != null && searchField.isFocused()) {
            // C-8 Escape rule: unfocus + consume while typing (the
            // fall-through used to close the whole screen); the second
            // press reaches the screen.
            if (_kev.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
                searchField.setFocused(false);
                releaseFocus();
                return true;
            }
            if (searchField.keyPressed(_kev)) {
                return true;
            }
        }
        FeatureSetting f = FeatureSetting.getFocused();
        if (f != null && f != this) {
            return f.onKeyPress(_kev);
        }
        return false;
    }

    @Override
    public boolean onCharTyped(net.minecraft.client.input.CharacterEvent _ev) {
        if (searchField != null && searchField.isFocused()) {
            if (searchField.charTyped(_ev)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Reset the search state on screen close so reopening starts clean and
     * this row cannot hold the static focus registry across screens —
     * ItemScale's lifecycle contract (and the previous container's).
     */
    @Override
    public void onDetailScreenClose() {
        searchField.setValue("");
        searchField.setFocused(false);
        searchField.moveCursorToEnd(false);
        releaseFocus();
        foundEffect = null;
    }
    private long searchFrame = Long.MIN_VALUE;
    @Override public boolean resumeSearch(net.minecraft.client.input.CharacterEvent event) {
        var band = FeatureSetting.hostBand();
        long frame=com.aurora.client.ui.component.GlassSurface.frame();
        if (isDisabled() || searchFrame < frame-1
                || (!isHeaderPinned() && !band.intersects(searchField.getX(),searchField.getY(),searchField.getWidth(),searchField.getHeight()))) return false;
        searchField.setFocused(true);
        requestFocus();
        return searchField.charTyped(event);
    }

}
