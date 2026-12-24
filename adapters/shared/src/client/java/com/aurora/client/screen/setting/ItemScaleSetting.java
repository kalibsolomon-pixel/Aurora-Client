package com.aurora.client.screen.setting;

import com.aurora.client.adapter.NativeGame;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.search.SearchMatcher;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.GlassEditBox;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.Widget;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.ui.util.ItemSpriteRenderer;

import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.AuroraShapes;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.*;

/**
 * Smart search and custom item scaling configuration UI row.
 * Extends FeatureSetting to act as a single setting container inside FeatureDetailScreen.
 *
 * <p>Depth pass (2026-11-17): the "+" add button renders as the raised
 * control recipe on unified screens (pressed recipe while pressed,
 * glyph centred through the shared box-centring helper), and each
 * per-item editor card is a raised opaque card — hover through the
 * cached-state blend, no resting outline. Non-unified screens keep the
 * flat pill and translucent band + hover outline.
 *
 * <p>Icon rendering: each item tab renders its real item icon through
 * {@link ItemSpriteRenderer} — the crisp flat-sprite path (resolved GUI
 * sprite blitted pixel-aligned from the block atlas), falling back to the
 * 3D {@link GuiGraphicsExtractor#renderItem} for tinted/multi-layer models. The
 * expand/collapse chevrons use the Material Symbols glyphs already in the
 * font subset (the {@code EnumSetting} dropdown convention), not ASCII
 * stand-ins.
 *
 * <p>Design language §4: collapsed item rows hide all seven configured
 * values behind the expand chevron — exactly the "state not visible at a
 * glance from the control itself" case — so each collapsed row carries a
 * small {@code ON_BACKGROUND_SECONDARY} subtitle beneath the label
 * surfacing the headline figure ("Scale 140%"). Expanded rows drop the
 * subtitle: the scale slider's own readout then shows the value at a
 * glance, and the spec's exclusion clause governs.
 */
public class ItemScaleSetting extends FeatureSetting {

    /** Material Symbols chevrons — already in the font subset (EnumSetting). */
    private static final String CHEV_UP = "\uE5CE";    // expand_less
    private static final String CHEV_DOWN = "\uE5CF";  // expand_more

    private static final int ICON_SIZE = 16;

    /**
     * Collapsed item-row header height and stride. Grew from 26/30 when the
     * §4 live-value subtitle ("Scale 140%") was added beneath each item
     * label — the label block is 9 (label) + 2 (gap) + 9 (subtitle) = 20px,
     * so 38 keeps the same breathing room the 26px single-line row had.
     */
    private static final int ITEM_ROW_H = 38;
    private static final int ITEM_ROW_STRIDE = ITEM_ROW_H + 7;
    private int listTop() { return fixedHeaderHeight() + 6; }

    private static final Component ADD_ITEM = Component.translatable("aurora.item_scale.add");
    private final EditBox searchField;

    private static int addWidth(int width) {
        int labeled = Minecraft.getInstance().font.width(ADD_ITEM) + 20;
        return width - labeled >= 180 ? labeled : 20;
    }
    private Item foundItem;
    private ItemStack previewStack = ItemStack.EMPTY;
    private String previewName = "";

    /**
     * Glass-pass bookkeeping (the {@code Button} scheme, §6 convention 6):
     * frame stamp + result for the "+" add button. In the stamped frame
     * {@link #render} paints content only (flat button on decline);
     * otherwise the surface paints in place — legacy, pixel-identical.
     * The search field carries its own stamp inside {@code EditBoxMixin}
     * and is driven from {@link #renderGlassPass} below.
     */
    private long glassPassFrame = -1L;
    private boolean passDrewPlus = false;

    private final Map<String, Boolean> expandedStates = new HashMap<>();

    // Keep active SliderSetting instances per item and per field to handle drag events cleanly
    private final Map<String, List<FeatureSetting>> editors = new HashMap<>();
    private final AuroraConfig defaults;
    private final Map<SemanticActionControl, FeatureSetting> editorOwners = new IdentityHashMap<>();
    private List<SemanticActionControl> visibleControls = List.of();
    private List<String> visibleIds = List.of();

    // Cached search index (built once per Language instance instead of allocating ~1,400 ItemStacks per keystroke)
    private record SearchEntry(Item item, String path, String name, String nameLower) {}
    private static net.minecraft.locale.Language cachedSearchLang;
    private static SearchEntry[] cachedSearchEntries;

    private static SearchEntry[] searchIndex() {
        net.minecraft.locale.Language lang = net.minecraft.locale.Language.getInstance();
        if (cachedSearchEntries != null && cachedSearchLang == lang) return cachedSearchEntries;
        int n = BuiltInRegistries.ITEM.size();
        SearchEntry[] entries = new SearchEntry[n];
        int i = 0;
        for (Item item : BuiltInRegistries.ITEM) {
            Identifier id = BuiltInRegistries.ITEM.getKey(item);
            String path = id != null ? id.getPath() : "";
            String name = displayName(item);
            entries[i++] = new SearchEntry(item, path, name, name.toLowerCase(java.util.Locale.ROOT));
        }
        cachedSearchLang = lang;
        cachedSearchEntries = entries;
        return entries;
    }

    // Per-row display cache (avoids parsing Identifier, building ItemStack, humanizing & formatting every frame)
    private static final class RowCache {
        ItemStack stack;
        boolean stackResolved;
        String label;
        int labelWidth, labelStyle;
        List<String> lines;
        double lastScale = Double.NaN;
        Component scaleCaption;
    }
    private final Map<String, RowCache> rowCaches = new HashMap<>();

    private RowCache rowCache(String idStr) {
        return rowCaches.computeIfAbsent(idStr, k -> {
            RowCache c = new RowCache();
            c.label = humanizeItemId(k);
            return c;
        });
    }

    // ---- Phase C-4 rollout: the search-then-add action ----
    //
    // The "+" pill as the canonical icon action (the C-4A EffectExpiry add
    // pilot's exact shape — the two search-then-add twins share one
    // contract): Material add glyph, pointer-only symmetric-140 hover
    // driving BOTH the pill's flat fallback and the glyph, focus hairline,
    // Tab/Enter/Space, exactly one activation click. The enabled gate IS
    // the can-add state (a match exists and is not already customized) —
    // the authoritative disabled contract: no hover target, no activation,
    // glyph painted muted. (A duplicate suggestion used to consume its
    // click silently; it now reads — honestly — as disabled, and the click
    // falls through unconsumed, which nothing else can reach.)
    private final com.aurora.client.ui.component.IconAction addAction =
            new com.aurora.client.ui.component.IconAction(
                    com.aurora.client.screen.IconCatalog.glyph("add"),
                    com.aurora.client.ui.interaction.SemanticAction.button(
                            ADD_ITEM,
                            () -> Component.literal(foundItem == null
                                    ? "Search for an item to add."
                                    : "Adds the matched item to the customized item list."),
                            null,
                            this::canAddFoundItem,
                            this::addFoundItem),
                    () -> AuroraTheme.TEXT_SECONDARY,
                    () -> 0xFFFFFFFF);

    private boolean canAddFoundItem() {
        if (foundItem == null) return false;
        Identifier id = BuiltInRegistries.ITEM.getKey(foundItem);
        return id != null && !AuroraConfig.get().itemScales.containsKey(id.toString());
    }

    /** The ONE add path — the action's behavior and the legacy fallback both land here. */
    private void addFoundItem() {
        if (foundItem == null) return;
        Identifier id = BuiltInRegistries.ITEM.getKey(foundItem);
        if (id == null) return;
        String idStr = id.toString();
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.itemScales.containsKey(idStr)) {
            cfg.itemScales.put(idStr, new AuroraConfig.ItemScaleData());
            expandedStates.put(idStr, true);
            searchField.setValue("");
            // Persist immediately — matches how sibling widgets save at
            // commit; relying on a later save loses the change on a crash.
            AuroraConfig.save();
            rebuildRowControlList();
        }
    }

    // ---- Phase C-4 rollout: the per-row disclosure actions ----
    //
    // The expand/collapse chevrons as STATEFUL disclosure icon actions (the
    // C-4A classification): one long-lived IconAction per item id whose
    // glyph SUPPLIER flips expand_less/expand_more with the row's state —
    // the instance (and with it the semantic control and keyboard focus)
    // survives the toggle. The pointer target is the row header body — the
    // exact zone the legacy body click toggled — so there is ONE toggle
    // path for pointer and keyboard, not a chevron action beside a legacy
    // body mutation. Narration carries the row label ("Toggle <name>") and
    // the Expanded/Collapsed state; the glyph is presentation only.
    private final Map<String, com.aurora.client.ui.component.IconAction> rowDiscloseActions = new LinkedHashMap<>();

    private com.aurora.client.ui.component.IconAction rowDiscloseAction(String idStr) {
        return rowDiscloseActions.computeIfAbsent(idStr, id -> {
            String label = humanizeItemId(id);
            return new com.aurora.client.ui.component.IconAction(
                    () -> expandedStates.getOrDefault(id, false) ? CHEV_UP : CHEV_DOWN,
                    com.aurora.client.ui.interaction.SemanticAction.button(
                            Component.literal("Toggle " + label),
                            () -> Component.literal("Shows or hides the scale sliders for " + label + "."),
                            () -> Component.literal(
                                    expandedStates.getOrDefault(id, false) ? "Expanded" : "Collapsed"),
                            () -> true,
                            () -> toggleExpanded(id)),
                    () -> AuroraTheme.IOS_SECONDARY_LABEL,
                    () -> AuroraTheme.IOS_LABEL);
        });
    }

    /** The ONE disclosure toggle path — action behavior and legacy fallback converge. */
    private void toggleExpanded(String idStr) {
        expandedStates.put(idStr, !expandedStates.getOrDefault(idStr, false));
        refilter();
        FeatureSetting.clearFocus();
    }

    // ---- Phase C-4 pilot A: the per-row remove action ----
    //
    // One long-lived IconAction per customized item (identity-keyed by item
    // id, created lazily by the render walk, pruned by the removal itself) —
    // the C-4 icon-action primitive supplies the canonical contract
    // (Material close glyph, pointer-only symmetric-140 hover, focus
    // hairline, Tab/Enter/Space, exactly one activation click). The domain
    // behavior is unchanged verbatim; the accessible label is textual
    // ("Remove item" + the row's name in the description), never the glyph.
    private final Map<String, com.aurora.client.ui.component.IconAction> rowRemoveActions = new LinkedHashMap<>();
    /**
     * The host-visible control list, rebuilt on mutation only (never per
     * frame). The rebuild swaps in a FRESH instance — the detail screen's
     * dynamic-set diff is identity-based, so clearing the same list in
     * place would hide the mutation and leave a removed row's control
     * registered (found live by the C-4 pilot boots).
     */
    private List<com.aurora.client.ui.interaction.SemanticActionControl> rowControlList = new ArrayList<>();

    private com.aurora.client.ui.component.IconAction rowRemoveAction(String idStr) {
        return rowRemoveActions.computeIfAbsent(idStr, id -> {
            String label = humanizeItemId(id);
            return new com.aurora.client.ui.component.IconAction(
                    com.aurora.client.screen.FeatureIcons.get("_action_close"),
                    com.aurora.client.ui.interaction.SemanticAction.button(
                            Component.literal("Remove item"),
                            () -> Component.literal("Removes " + label + " from the customized item list."),
                            null,
                            () -> true,
                            () -> removeItem(id)),
                    () -> AuroraTheme.IOS_SECONDARY_LABEL,
                    () -> ThemeManager.color(ThemeToken.SEMANTIC_ERROR));
        });
    }

    /** The ONE removal path — the action's behavior and the legacy fallback both land here. */
    private void removeItem(String idStr) {
        AuroraConfig cfg = AuroraConfig.get();
        cfg.itemScales.remove(idStr);
        editors.remove(idStr);
        rowCaches.remove(idStr);
        expandedStates.remove(idStr);
        // The row's controls are stale the moment its row dies: prune them
        // here so the host's diff unregisters them next frame (no semantic
        // child outlives its row).
        rowRemoveActions.remove(idStr);
        rowDiscloseActions.remove(idStr);
        rebuildRowControlList();
        AuroraConfig.save();
    }

    /** Re-syncs the host-visible control list to the sorted visual row order (mutation-time only). */
    private void rebuildRowControlList() {
        var ids = AuroraConfig.get().itemScales.keySet();
        rowRemoveActions.keySet().retainAll(ids);
        rowDiscloseActions.keySet().retainAll(ids);
        editors.keySet().retainAll(ids);
        rowCaches.keySet().retainAll(ids);
        expandedStates.keySet().retainAll(ids);
        sortedIds = new ArrayList<>(ids);
        Collections.sort(sortedIds);
        List<com.aurora.client.ui.interaction.SemanticActionControl> fresh = new ArrayList<>(1 + 2 * ids.size());
        // The search-then-add pill hosts first (it sits above the row list);
        // then reading order per row: the disclosure (chevron side), then
        // the remove action (trailing edge).
        fresh.add(addAction.interactionControl());
        for (String id : sortedIds) {
            fresh.add(rowDiscloseAction(id).interactionControl());
            fresh.add(rowRemoveAction(id).interactionControl());
        }
        rowControlList = fresh; // fresh instance — the host diff sees the swap
        refilter();
    }

    private List<String> sortedIds = List.of();

    /** A profile can replace one item with another without changing the row count. */
    static boolean rowsCurrent(Set<String> ids, List<String> order, int controlCount) {
        return controlCount == ids.size() * 2 + 1 && order.size() == ids.size() && ids.containsAll(order);
    }

    private List<String> orderedIds() {
        if (!rowsCurrent(AuroraConfig.get().itemScales.keySet(), sortedIds, rowControlList.size())) {
            rebuildRowControlList();
        }
        return visibleIds;
    }

    /** Rebuild filtered controls only after search, membership or disclosure changes. */
    private void refilter() {
        var query = SearchMatcher.query(searchField.getValue(), SearchMatcher.configuredTolerance());
        var visible = new ArrayList<String>();
        var controls = new ArrayList<SemanticActionControl>();
        controls.add(addAction.interactionControl());
        editorOwners.clear();
        for (String id : sortedIds) {
            if (!SearchMatcher.matches(query, id, rowCache(id).label)) continue;
            visible.add(id);
            controls.add(rowDiscloseAction(id).interactionControl());
            controls.add(rowRemoveAction(id).interactionControl());
            if (expandedStates.getOrDefault(id, false)) {
                for (var part : editor(id)) for (var control : part.controlsWithReset()) {
                    controls.add(control);
                    editorOwners.put(control, part);
                }
            }
        }
        visibleIds = visible;
        visibleControls = controls;
    }

    @Override public boolean controlVisible(SemanticActionControl control) {
        FeatureSetting part = editorOwners.get(control);
        return part == null || part.controlVisible(control);
    }

    @Override public boolean resetKeyPressed(Object focused, net.minecraft.client.input.KeyEvent event) {
        FeatureSetting part = editorOwners.get(focused);
        return part != null && part.resetKeyPressed(focused, event);
    }

    /** C-4: the add control + two controls per row (disclosure + remove), in visual order. */
    @Override
    public List<com.aurora.client.ui.interaction.SemanticActionControl> interactionControls() {
        orderedIds();
        return visibleControls;
    }

    public ItemScaleSetting(AuroraConfig defaults) {
        super("Item Scale Configurator");
        this.defaults = defaults;
        Font font = Minecraft.getInstance().font;
        this.searchField = new EditBox(font, 0, 0, 150, 20, Component.literal("Search Items..."));
        this.searchField.setHint(Component.literal("Find or add an item"));
        // Disable the vanilla border — we draw our own hi-res AA rounded
        // outline on top (see render()) so the vanilla hairline border
        // doesn't double-stroke behind it.
        this.searchField.setBordered(false);
        this.searchField.setTextColor(AuroraTheme.IOS_LABEL);
        this.searchField.setResponder(s -> {
            foundItem = findMatchingItem(s);
            previewStack = foundItem == null ? ItemStack.EMPTY : defaultStackOrEmpty(foundItem);
            previewName = foundItem == null ? "" : displayName(foundItem);
            refilter();
        });
    }

    public static Item findMatchingItem(String query) {
        if (query == null) return null;
        String clean = query.trim().toLowerCase();
        if (clean.isEmpty()) return null;

        // A qualified id can go straight to the registry. A missing key in
        // the defaulted item registry can resolve to air, so verify the key.
        if (clean.indexOf(':') > 0) {
            Identifier key = Identifier.tryParse(clean);
            if (key != null) {
                Item item = BuiltInRegistries.ITEM.getValue(key);
                if (item != null && key.equals(BuiltInRegistries.ITEM.getKey(item))) return item;
            }
        } else {
            // A later exact path outranks an earlier substring. Keep registry
            // order for items from different namespaces sharing a path.
            Item firstPartial = null;
            for (Item item : BuiltInRegistries.ITEM) {
                Identifier id = BuiltInRegistries.ITEM.getKey(item);
                if (id == null) continue;
                String path = id.getPath();
                if (path.equals(clean)) return item;
                if (firstPartial == null && path.contains(clean)) firstPartial = item;
            }
            if (firstPartial != null) return firstPartial;
        }

        // Use the language-keyed search index instead of building ~1,400 ItemStacks per keystroke.
        SearchEntry[] entries = searchIndex();
        for (SearchEntry entry : entries) {
            if (entry.nameLower().contains(clean)) return entry.item();
        }

        var fuzzy = SearchMatcher.query(clean, SearchMatcher.configuredTolerance());
        Item best = null;
        int bestScore = -1;
        for (SearchEntry entry : entries) {
            if (entry.path().isEmpty()) continue;
            int score = SearchMatcher.scoreEither(fuzzy, entry.path(), entry.name());
            if (score > bestScore) {
                bestScore = score;
                best = entry.item();
            }
        }
        return best;
    }

    /**
     * Builds {@code item}'s default stack only when its registry holder has
     * bound data components. Before a world or server binds registry components
     * (for example on the title screen) or mid-reload, {@link Item#getDefaultInstance}
     * throws {@code NullPointerException: Components not bound yet}.
     */
    static ItemStack defaultStackOrEmpty(Item item) {
        if (item == null || item == net.minecraft.world.item.Items.AIR) return ItemStack.EMPTY;
        var holder = item.builtInRegistryHolder();
        if (holder == null || !NativeGame.componentsBound(holder)) return ItemStack.EMPTY;
        try {
            ItemStack stack = item.getDefaultInstance();
            return stack != null ? stack : ItemStack.EMPTY;
        } catch (NullPointerException | IllegalStateException ignored) {
            return ItemStack.EMPTY;
        }
    }

    /**
     * Resolves {@code item}'s localized display name without requiring bound
     * item components, falling back to its translation key when no default
     * stack can be constructed yet.
     */
    public static String displayName(Item item) {
        if (item == null) return "";
        ItemStack stack = defaultStackOrEmpty(item);
        if (!stack.isEmpty()) {
            return item.getName(stack).getString();
        }
        return Component.translatable(item.getDescriptionId()).getString();
    }

    private int compactChildrenWidth = -1;
    @Override protected void measureCompactChildren(int width) {
        compactChildrenWidth = Math.max(1, width - 16);
        for (var sliders : editors.values()) for (var slider : sliders) slider.measureCompact(compactChildrenWidth);
    }
    @Override protected void clearCompactChildren() {
        compactChildrenWidth = -1;
        for (var sliders : editors.values()) for (var slider : sliders) slider.clearCompactMeasurement();
    }

    @Override
    public int baseHeight() {
        var ids = orderedIds();
        int h = listTop() + 6 + ids.size() * ITEM_ROW_STRIDE;
        for (String id : ids) if (expandedStates.getOrDefault(id, false)) {
            for (var part : editor(id)) h += part.height();
        }
        return h;
    }

    /**
     * Pre-dim surface (the split's surface half): the "+" add button's
     * raised glass, plus the search field's own pre-dim surface (driven
     * through {@link GlassEditBox} — {@code EditBoxMixin} carries the same
     * frame-stamp scheme). The field's geometry is set HERE as well because
     * the pass runs before {@link #render} positions it; a scroll frame
     * would otherwise drive the field's surface at a one-frame-stale rect.
     */
    @Override
    public void renderGlassPass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!isHeaderPinned()) renderFixedHeaderGlass(ctx, x, y, width);
        int top = y + listTop();
        for (String id : orderedIds()) {
            top += ITEM_ROW_STRIDE;
            if (!expandedStates.getOrDefault(id, false)) continue;
            for (var part : editor(id)) {
                if (hostBand().intersects(x, top, width, part.height()))
                    part.renderGlassPass(ctx, x + 8, top, width - 16);
                top += part.height();
            }
        }
    }

    @Override public int fixedHeaderHeight() { return foundItem == null ? 32 : 54; }
    private java.util.List<com.aurora.client.ui.interaction.SemanticActionControl> pinnedControls;
    @Override public java.util.List<com.aurora.client.ui.interaction.SemanticActionControl> fixedHeaderControls() {
        if (pinnedControls == null) pinnedControls = java.util.List.of(addAction.interactionControl());
        return pinnedControls;
    }

    @Override public void renderFixedHeaderGlass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!GlassSurface.passOpen()) return; // legacy frame order — render paints in place
        glassPassFrame = GlassSurface.frame();
        int plusW = addWidth(width);
        int searchW = width - 22 - plusW;
        searchField.setX(x + 8);
        searchField.setY(y + 5);
        searchField.setWidth(searchW);
        if (searchField instanceof GlassEditBox glassField) glassField.aurora$renderGlassPass(ctx);
        int plusX = x + width - 8 - plusW;
        int plusY = y + 5;
        float plusR = 10f;
        passDrewPlus = GlassSurface.control(ctx, plusX, plusY, plusW, 20, plusR);
    }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        Font tr = Minecraft.getInstance().font;
        AuroraConfig cfg = AuroraConfig.get();

        if (!isHeaderPinned()) renderFixedHeader(ctx, x, y, width, mouseX, mouseY);

        int currentY = y + listTop();

        // 2. Draw Customized Items List
        var viewport = hostBand();
        int rightX = x + width - 8;
        for (String idStr : orderedIds()) {
            boolean expanded = expandedStates.getOrDefault(idStr, false);
            if (viewport.intersects(x, currentY, width, ITEM_ROW_H)) {
                drawItemHeader(ctx, tr, cfg, idStr, expanded, x, currentY, width, rightX, mouseX, mouseY);
            } else {
                // Tab navigation needs current bounds even before it scrolls a row into view.
                rowRemoveActions.get(idStr).syncChannels(rightX - 16, currentY + (ITEM_ROW_H - 16) / 2,
                        16, 16, mouseX, mouseY);
                rowDiscloseActions.get(idStr).syncChannels(x + 2, currentY, width - 26, ITEM_ROW_H, mouseX, mouseY);
            }

            currentY += ITEM_ROW_STRIDE;

            if (expanded) {
                // The card may be clipped while its sliders are still visible.
                for (FeatureSetting slider : editor(idStr)) {
                    int height = slider.height();
                    if (slider == getFocused() || viewport.intersects(x + 8, currentY, width - 16, height)) {
                        slider.render(ctx, x + 8, currentY, width - 16, mouseX, mouseY);
                    }
                    currentY += height;
                }
            }
        }
    }

    private void drawItemHeader(GuiGraphicsExtractor ctx, Font tr, AuroraConfig cfg, String idStr, boolean expanded,
                                int x, int rowY, int width, int rightX, int mouseX, int mouseY) {
        // Header Background Panel — the hover band matches so there is
        // no hover-without-click strip at the row's bottom edge.
        // Unified (owner report 2026-11-17): a raised OPAQUE card (the
        // raised control recipe, hover through the cached-state blend);
        // the bevel defines the edge, so the old resting/hover outline
        // is gone. Legacy screens keep the translucent band + hover
        // outline exactly as before.
        boolean rowHover = Widget.inBounds(mouseX, mouseY, x + 2, rowY, width, ITEM_ROW_H);
        if (com.aurora.client.ui.component.MaterialSurface.unified()) {
            com.aurora.client.ui.component.MaterialSurface.control(ctx, x + 2, rowY, width, ITEM_ROW_H,
                    com.aurora.client.ui.component.MaterialSurface.CARD_RADIUS, false, false, false, rowHover ? 1f : 0f, 0);
        } else {
            AuroraShapes.panel(ctx, x + 2, rowY, width, ITEM_ROW_H,
                    ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND), 0x1A),
                    AuroraTheme.RADIUS_SMALL);
            if (rowHover) {
                AuroraShapes.outline(ctx, x + 2, rowY, width, ITEM_ROW_H, AuroraTheme.BORDER_OFF, AuroraTheme.RADIUS_SMALL);
            }
        }

        // Real item icon (crisp flat-sprite path, 3D fallback) when the
        // item's registry components are bound, then the cached humanized label.
        RowCache rc = rowCache(idStr);
        if (!rc.stackResolved) {
            Identifier itemId = Identifier.tryParse(idStr);
            Item item = itemId != null ? BuiltInRegistries.ITEM.getValue(itemId) : null;
            ItemStack resolved = defaultStackOrEmpty(item);
            rc.stack = resolved;
            if (!resolved.isEmpty()) {
                rc.label = item.getName(resolved).getString();
                rc.lines = null;
            }
            // Only lock in once components are bound (or item is invalid) so joining a world populates icons.
            rc.stackResolved = !resolved.isEmpty() || item == null || item == net.minecraft.world.item.Items.AIR;
        }
        int textPadX = x + 12;
        if (rc.stack != null && !rc.stack.isEmpty()) {
            ItemSpriteRenderer.renderIcon(ctx, rc.stack, textPadX, rowY + (ITEM_ROW_H - ICON_SIZE) / 2);
            textPadX += ICON_SIZE + 5;
        }
        int room = Math.max(1, rightX - 42 - textPadX);
        int style = AuroraFontRenderer.styleKey();
        if (rc.lines == null || rc.labelWidth != room || rc.labelStyle != style) {
            rc.lines = com.aurora.client.ui.util.WordWrap.lines(rc.label, room, 2, tr::width);
            rc.labelWidth = room;
            rc.labelStyle = style;
        }
        // §4.1 label-over-caption pair: collapsed rows centre the name and
        // live-value caption together; expanded rows centre the name alone.
        int textTop = expanded
                ? AuroraFontRenderer.textY(tr, rowY, ITEM_ROW_H)
                : AuroraFontRenderer.labelOverCaptionY(tr, rowY, ITEM_ROW_H);
        int step = AuroraFontRenderer.linePitch(tr);
        if (rc.lines.size() > 1) textTop -= step / 2;
        for (int line = 0; line < rc.lines.size(); line++) {
            if (line > 0) textTop += step;
            ctx.text(tr, rc.lines.get(line), textPadX, textTop, AuroraTheme.IOS_LABEL, false);
        }

        if (!expanded) {
            AuroraConfig.ItemScaleData d = cfg.itemScales.get(idStr);
            if (d != null) {
                if (rc.scaleCaption == null || Double.compare(rc.lastScale, d.scale) != 0) {
                    rc.lastScale = d.scale;
                    rc.scaleCaption = AuroraFontRenderer.caption(
                            "Scale " + Math.round(d.scale * 100) + "%");
                }
                ctx.text(tr, rc.scaleCaption,
                        textPadX, AuroraFontRenderer.captionUnder(tr, textTop), AuroraTheme.TEXT_SECONDARY, false);
            }
        }

        // chevron and trash icon
        // Remove action (C-4 pilot A): the Material close glyph through
        // the icon-action primitive — canonical 140 ms hover (tertiary →
        // error red, animated — was immediate), focus hairline, and the
        // control sync, in the same 16×16 zone the click walk tests.
        rowRemoveAction(idStr).paint(ctx, tr, rightX - 16, rowY + (ITEM_ROW_H - 16) / 2, 16, 16,
                mouseX, mouseY);

        FeatureSetting.hoverTooltip(rowRemoveAction(idStr), "Remove override · Use main or off hand defaults",
                rightX - 16, rowY + (ITEM_ROW_H - 16) / 2, 16, 16, mouseX, mouseY);

        // Disclosure action (C-4 rollout): the expand/collapse chevron as
        // a stateful disclosure icon action. Same Material glyph pair the
        // static path drew (the EnumSetting convention); the pointer
        // target is the row header body (the legacy toggle zone), the
        // hover animates the glyph secondary→label, and the focus
        // hairline paints on the chevron box — where keyboard focus for
        // this row visually lives.
        com.aurora.client.ui.component.IconAction disclose = rowDiscloseAction(idStr);
        disclose.syncChannels(x + 2, rowY, width - 26, ITEM_ROW_H, mouseX, mouseY);
        disclose.paintGlyph(ctx, tr, rightX - 38, rowY + (ITEM_ROW_H - 16) / 2, 16, 16);
    }

    private String humanizeItemId(String idStr) {
        if (idStr == null) return "Unknown";
        int colon = idStr.indexOf(':');
        String path = colon >= 0 ? idStr.substring(colon + 1) : idStr;
        StringBuilder sb = new StringBuilder();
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

    static void resetPosition(AuroraConfig.ItemScaleData live, AuroraConfig.ItemScaleData factory) {
        live.translationX = factory.translationX;
        live.translationY = factory.translationY;
        live.translationZ = factory.translationZ;
    }

    static void resetRotation(AuroraConfig.ItemScaleData live, AuroraConfig.ItemScaleData factory) {
        live.pitch = factory.pitch;
        live.yaw = factory.yaw;
        live.roll = factory.roll;
    }

    private List<FeatureSetting> editor(String idStr) {
        return editors.computeIfAbsent(idStr, id -> {
            var factory = defaults.itemScales.getOrDefault(id, new AuroraConfig.ItemScaleData());
            List<FeatureSetting> list = new ArrayList<>();
            list.add(new ItemTransformPreview(id));
            // Each axis resets independently. Group actions touch only the three named fields.
            list.add(SliderSetting.of("Scale",
                    () -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        return d != null ? d.scale : 1.0;
                    },
                    v -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        if (d != null) d.scale = (float) v;
                    }, 0.1, 2.0, 0.05).resetDefault(() -> factory.scale).percent());

            list.add(ButtonSetting.semantic("Position", "Reset", () -> {
                var live = AuroraConfig.get().itemScales.get(id);
                if (live == null) return;
                resetPosition(live, factory);
                AuroraConfig.save();
            }));
            list.add(SliderSetting.of("Position X",
                    () -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        return d != null ? d.translationX : 0.0;
                    },
                    v -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        if (d != null) d.translationX = (float) v;
                    }, -2.0, 2.0, 0.1).resetDefault(() -> factory.translationX));

            list.add(SliderSetting.of("Position Y",
                    () -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        return d != null ? d.translationY : 0.0;
                    },
                    v -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        if (d != null) d.translationY = (float) v;
                    }, -2.0, 2.0, 0.1).resetDefault(() -> factory.translationY));

            list.add(SliderSetting.of("Position Z",
                    () -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        return d != null ? d.translationZ : 0.0;
                    },
                    v -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        if (d != null) d.translationZ = (float) v;
                    }, -2.0, 2.0, 0.1).resetDefault(() -> factory.translationZ));

            list.add(ButtonSetting.semantic("Rotation", "Reset", () -> {
                var live = AuroraConfig.get().itemScales.get(id);
                if (live == null) return;
                resetRotation(live, factory);
                AuroraConfig.save();
            }));
            list.add(SliderSetting.of("Pitch",
                    () -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        return d != null ? d.pitch : 0.0;
                    },
                    v -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        if (d != null) d.pitch = (float) v;
                    }, -180.0, 180.0, 15.0).resetDefault(() -> factory.pitch).valueFormatter(v -> Math.round(v) + "\u00b0"));

            list.add(SliderSetting.of("Yaw",
                    () -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        return d != null ? d.yaw : 0.0;
                    },
                    v -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        if (d != null) d.yaw = (float) v;
                    }, -180.0, 180.0, 15.0).resetDefault(() -> factory.yaw).valueFormatter(v -> Math.round(v) + "\u00b0"));

            list.add(SliderSetting.of("Roll",
                    () -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        return d != null ? d.roll : 0.0;
                    },
                    v -> {
                        AuroraConfig.ItemScaleData d = AuroraConfig.get().itemScales.get(id);
                        if (d != null) d.roll = (float) v;
                    }, -180.0, 180.0, 15.0).resetDefault(() -> factory.roll).valueFormatter(v -> Math.round(v) + "\u00b0"));

            for (var part : list) part.pairIn(this);
            // Subsequent layout changes are handled by measureCompactChildren.
            if (compactChildrenWidth > 0) for (var slider : list) slider.measureCompact(compactChildrenWidth);
            return list;
        });
    }

    @Override public void renderFixedHeader(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        Font tr = Minecraft.getInstance().font;
        // 1. Search bar — the themed background, centered text, and
        // outline are all drawn by EditBoxMixin (which fully replaces
        // the vanilla EditBox render on FeatureDetailScreen), so we
        // just position the field and let it render itself.
        int plusW = addWidth(width);
        int searchW = width - 22 - plusW;
        searchField.setX(x + 8);
        searchField.setY(y + 5);
        searchField.setWidth(searchW);
        if (FeatureSetting.getFocused() != this && searchField.isFocused()) searchField.setFocused(false);
        searchFrame = com.aurora.client.ui.component.GlassSurface.frame();
        NativeGui.render(searchField, ctx, mouseX, mouseY, 0f);

        // Keep the match next to its action even when the item list scrolls.
        if (foundItem != null) {
            int textX = x + 12;
            if (!previewStack.isEmpty()) {
                ItemSpriteRenderer.renderIcon(ctx, previewStack, textX, y + 30);
                textX += ICON_SIZE + 5;
            }
            String match = canAddFoundItem() ? previewName : previewName + " (already added)";
            ctx.text(tr, AuroraFontRenderer.ellipsize(tr, match, x + width - 12 - textX, 1),
                    textX, AuroraFontRenderer.textY(tr, y + 30, ICON_SIZE),
                    ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        }

        // Draw "+" add button — the raised control recipe on unified
        // screens (owner report 2026-11-17: the icon action's face was
        // flat translucent glass), raised glass (flat pill on decline)
        // elsewhere. If the screen ran this row's glass pass this frame
        // the surface is already on screen UNDER the dim and only its
        // result matters here; otherwise (legacy frame order) it is
        // painted in place now through the shared GlassSurface helper
        // (identical calls). C-4 rollout: the canonical hover (one
        // animator) drives the material face AND the glyph — the whole
        // action eases (was an immediate boolean).
        int plusX = x + width - 8 - plusW;
        int plusY = y + 5;
        addAction.syncChannels(plusX, plusY, plusW, 20, mouseX, mouseY);
        float plusT = addAction.hoverT();
        int plusBg = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND),
                (int) (0x2E + (0x66 - 0x2E) * plusT));
        int plusBorder = AuroraAnim.lerpArgb(
                AuroraTheme.BORDER_OFF, AuroraTheme.BORDER_ON_HOVER, plusT);
        float plusR = 10f;
        boolean plusGlass;
        if (glassPassFrame == GlassSurface.frame()) {
            plusGlass = passDrewPlus;
        } else {
            plusGlass = GlassSurface.control(ctx, plusX, plusY, plusW, 20, plusR);
        }
        if (com.aurora.client.ui.component.MaterialSurface.unified()) {
            addAction.paintFace(ctx, plusX, plusY, plusW, 20, plusR);
        } else if (!plusGlass) {
            com.aurora.client.ui.util.RenderUtil.drawRoundedRectAA(ctx, plusX, plusY, plusW, 20, plusR, plusBg);
            com.aurora.client.ui.util.RenderUtil.drawRoundedOutlineAA(ctx, plusX, plusY, plusW, 20, plusR, 1, plusBorder);
        }
        if (plusW == 20) {
            addAction.paintGlyph(ctx, tr, plusX, plusY, 20, 20);
        } else {
            int ink = ThemeManager.color(canAddFoundItem() ? ThemeToken.ON_BACKGROUND : ThemeToken.ON_BACKGROUND_MUTED);
            AuroraFontRenderer.drawCentered(ctx, tr, ADD_ITEM.getString(), plusX + plusW / 2,
                    AuroraFontRenderer.textY(tr, plusY, 20), ink);
            addAction.paintHairline(ctx, plusX, plusY, plusW, 20);
        }

    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        // The "+" button's own painted rect (at rowY+5), tested before the search field's
        // band: inside that band (rowY+6..+24) the button lost its top and bottom pixel rows.
        // Click on "+" button (C-4 rollout): routes through the semantic
        // action (exactly-once + the one click); the disabled gate IS
        // the can-add state, so a no-match or already-listed click falls
        // through to the legacy fallback and stays unconsumed exactly
        // as a no-match click always did.
        int plusW = addWidth(rowWidth);
        int plusX = rowX + rowWidth - 8 - plusW, plusY = rowY + 5;
        if (mouseX >= plusX && mouseX < plusX + plusW && mouseY >= plusY && mouseY < plusY + 20) {
            searchField.setFocused(false);
            addAction.pressPulse();
            if (addAction.clicked(mouseX, mouseY, button)) {
                return true;
            }
            if (!canAddFoundItem()) return false;
            addFoundItem();
            return true;
        }

        // Forward click to search bar — the field's EXACT painted rect
        // ([rowY+5, rowY+25); the old click band was taller
        // than the painted field — C-8, half-open at both edges).
        if (mouseY >= searchField.getY() && mouseY < searchField.getY() + searchField.getHeight()) {
            int searchW = rowWidth - 22 - plusW;
            if (mouseX >= rowX + 8 && mouseX < rowX + 8 + searchW) {
                searchField.setFocused(true);
                requestFocus();
                return true;
            } else {
                searchField.setFocused(false);
            }

            return true;
        }

        // Click on customized items list
        int currentY = rowY + listTop();

        for (String idStr : orderedIds()) {
            boolean expanded = expandedStates.getOrDefault(idStr, false);
            int rowHeaderY = currentY;

            if (mouseY >= rowHeaderY && mouseY < rowHeaderY + ITEM_ROW_H) {
                int rightX = rowX + rowWidth - 8;
                // Remove click (C-4 pilot A): routes through the semantic
                // action — exactly-once activation + the one click — with the
                // legacy direct path beside it for the pre-first-ask window
                // (the EnumSetting discipline). Both land in removeItem.
                if (mouseX >= rightX - 16 && mouseX < rightX) {
                    com.aurora.client.ui.component.IconAction remove = rowRemoveActions.get(idStr);
                    if (remove != null && remove.clicked(mouseX, mouseY, button)) {
                        return true;
                    }
                    removeItem(idStr);
                    return true;
                }

                // Expand / Collapse click (C-4 rollout): routes through the
                // stateful disclosure action — exactly-once toggle + the one
                // click — with the shared toggle path beside it for the
                // pre-first-ask window (the EnumSetting discipline).
                if (mouseX >= rowX + 2 && mouseX < rightX - 16) {
                    com.aurora.client.ui.component.IconAction disclose = rowDiscloseActions.get(idStr);
                    if (disclose != null && disclose.clicked(mouseX, mouseY, button)) {
                        return true;
                    }
                    toggleExpanded(idStr);
                    return true;
                }
            }

            currentY += ITEM_ROW_STRIDE;

            if (expanded) {
                List<FeatureSetting> sliders = editor(idStr);
                for (FeatureSetting s : sliders) {
                    int h = s.height();
                    if (mouseY >= currentY && mouseY < currentY + h) {
                        if (s.mouseClicked(mouseX, mouseY, button, rowX + 8, currentY, rowWidth - 16)) {
                            return true;
                        }
                    }
                    currentY += h;
                }
            }
        }

        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY, int rowX, int rowY, int rowWidth) {
        int currentY = rowY + listTop();

        for (String idStr : orderedIds()) {
            boolean expanded = expandedStates.getOrDefault(idStr, false);
            currentY += ITEM_ROW_STRIDE;

            if (expanded) {
                List<FeatureSetting> sliders = editor(idStr);
                for (FeatureSetting s : sliders) {
                    int h = s.height();
                    if (s.mouseDragged(mouseX, mouseY, button, deltaX, deltaY, rowX + 8, currentY, rowWidth - 16)) {
                        return true;
                    }
                    currentY += h;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        AuroraConfig cfg = AuroraConfig.get();
        for (List<FeatureSetting> sliders : editors.values()) {
            for (FeatureSetting s : sliders) {
                if (s.mouseReleased(mouseX, mouseY, button)) {
                    return true;
                }
            }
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

        // Delegate to active slider if focused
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
     * this row cannot hold the static focus registry across screens — same
     * lifecycle contract as ParticleConfigSetting.
     */
    @Override
    public void onDetailScreenClose() {
        for (var parts : editors.values()) for (var part : parts) part.onDetailScreenClose();
        searchField.setValue("");
        searchField.setFocused(false);
        searchField.moveCursorToEnd(false);
        releaseFocus();
        foundItem = null;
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
