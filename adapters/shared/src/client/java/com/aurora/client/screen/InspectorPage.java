package com.aurora.client.screen;

import com.aurora.client.screen.setting.BooleanSetting;
import com.aurora.client.screen.setting.CrosshairPreviewSetting;
import com.aurora.client.screen.setting.FeatureSetting;
import com.aurora.client.screen.setting.KeybindSetting;
import com.aurora.client.screen.setting.PixelCanvasSetting;
import com.aurora.client.screen.setting.SectionHeaderSetting;
import com.aurora.client.screen.setting.SegmentedSetting;
import com.aurora.client.screen.setting.SliderSetting;
import com.aurora.client.screen.setting.ThemeSliderSetting;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.layout.ScreenLayout;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.SplitLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Composes the inspector using the registry's actual rows, including their reset and capture owners. */
final class InspectorPage {
    private static final Map<FeatureMetadata, InspectorPage> FEATURE_CACHE = new IdentityHashMap<>();
    private static final Map<SettingsPages.Page, InspectorPage> SETTINGS_CACHE = new IdentityHashMap<>();

    static InspectorPage cachedForFeature(FeatureMetadata feature) {
        if (feature == null) return null;
        return FEATURE_CACHE.computeIfAbsent(feature, InspectorPage::new);
    }

    static InspectorPage cachedForSettings(SettingsPages.Page page) {
        if (page == null) return null;
        return SETTINGS_CACHE.computeIfAbsent(page, InspectorPage::new);
    }

    /** Drops cached page compositions when the feature/settings catalog is rebuilt. */
    static void clearCaches() {
        FEATURE_CACHE.clear();
        SETTINGS_CACHE.clear();
    }

    /** Resets transient preview selections when leaving a world so state never leaks across sessions. */
    static void resetAllTransientState() {
        for (InspectorPage page : FEATURE_CACHE.values()) page.resetTransientState();
        for (InspectorPage page : SETTINGS_CACHE.values()) page.resetTransientState();
    }

    void resetTransientState() {
        if (preview != null) preview.resetTransientState();
        if (animationPreview != null) animationPreview.resetTransientState();
    }

    private final List<FeatureSetting> rows = new ArrayList<>();
    final List<FeatureSetting> floatingEditors;
    private final Map<FeatureSetting, Integer> columns = new IdentityHashMap<>();
    private final InspectorPreview preview;
    private final AnimationPreview animationPreview;
    private HitboxEditor.Selector hitboxSelector;

    String groupSummary() {
        return hitboxSelector == null ? null : hitboxSelector.summary();
    }
    final FeatureMetadata meta;
    final boolean settings;
    // Row widgets already leave four more units on the label side than on the control side.
    // Offset the row within its card so both visible margins are ten units.
    private static final int LEFT_INSET = 6, RIGHT_INSET = 10;
    private static final int INSETS = LEFT_INSET + RIGHT_INSET;
    private static final int PAD = 5;
    private int leftEnd, rightEnd, origin, band;
    private int[] columnBottom = new int[1];
    private boolean expandPairs;
    private int previewEnd, groupGap;
    private boolean paired;

    /** Keep the header scannable at small menu widths. Full descriptions remain available on hover. */
    static String summary(String id, String fallback) {
        return switch (id) {
            case "pulsar" -> "Review fights, aim and reach in the dashboard.";
            case "animations" -> "Change hand, item and player animations.";
            case "saturation_bar" -> "See saturation above your hunger bar.";
            case "cps" -> "Show clicks per second.";
            case "item_scale" -> "Resize and position items in each hand.";
            case "zoom" -> "Hold the zoom key to get a closer look without a spyglass.";
            case "full_bright" -> "Brighten caves, underwater areas and night scenes.";
            case "visual_effects" -> "Adjust world motion blur and saturation.";
            case "overlays" -> "Adjust fire, shields, fog, weather and skies.";
            case "player_health" -> "Show health above players and mobs or on your HUD.";
            case "free_look" -> "Look around without changing your direction of travel.";
            case "block_overlay" -> "Choose the outline and fill of the block you target.";
            case "toggle_sprint_sneak" -> "Press once to sprint or sneak, then press again to stop.";
            case "alerts" -> "Get warnings for low durability and expiring effects.";
            case "crosshair" -> "Choose a shape or draw your own crosshair.";
            case "better_hitreg" -> "Adjust when you see and hear hit feedback.";
            case "hit_color" -> "Change the flash when an entity takes damage.";
            case "glint_color" -> "Change the shimmer on enchanted items and armor.";
            case "info_module" -> "Choose which stats and coordinates appear on your HUD.";
            case "armor_hud" -> "Track armor and held item durability.";
            case "inventory_hud" -> "Check inventory slots without opening your inventory.";
            case "potion_hud" -> "Show active effects and their remaining time.";
            case "nametags" -> "Style names, display player details and manage Aurora logos.";
            case "streamer_mode" -> "Hide identifying details on your screen.";
            case "ping" -> "Show latency on your HUD or in the player list.";
            case "totem_pop" -> "Count how many Totems of Undying have activated.";
            case "waypoints" -> "Mark places in the world and find them again.";
            case "container_preview" -> "Hover over a shulker box or ender chest to see inside.";
            case "item_physics" -> "Make dropped items lie flat where they land.";
            case "particles" -> "Find a particle to hide it or change its size.";
            case "held_item_seams" -> "Hide gaps between the faces of held items.";
            case "keystrokes" -> "Show key presses and mouse clicks as you play.";
            case "minimap" -> "Show nearby terrain, waypoints and entities on your HUD.";
            case "scoreboard" -> "Move, resize and restyle the scoreboard.";
            case "vanilla_hud" -> "Move, resize or hide Minecraft HUD elements.";
            case "chat" -> "Customize chat messages, search and history.";
            case "media_controls" -> "Control playback and show the current track.";
            case "memory" -> "Save recent play, record from now, edit clips and export.";
            default -> fallback;
        };
    }

    InspectorPage(FeatureMetadata feature) {
        settings = false;
        AnimationPreview animPrev = null;
        switch (feature.id) {
            case "animations" -> {
                preview = null;
                int perspective = 0;
                for (var row : feature.settings) {
                    if (row instanceof SectionHeaderSetting header) {
                        perspective = switch (header.label) {
                            case "First person" -> 1;
                            case "Third person" -> 2;
                            default -> 0;
                        };
                        if (header.label.equals("Eating & Item Use")) columns.put(header, 0);
                    }
                    rows.add(row);
                    if (perspective != 0) columns.put(row, perspective);
                    if (!(row instanceof SectionHeaderSetting) || !row.label.equals("Eating & Item Use")) continue;
                    if (com.aurora.client.health.MixinHealth.stoodDown("ThirdPersonPoseMixin")) {
                        rows.add(new StatusRow("Player poses", () -> "Managed by Not Enough Animations"));
                    } else if (com.aurora.client.health.MixinHealth.failed("ThirdPersonPoseMixin")
                            || com.aurora.client.health.MixinHealth.failed("AvatarMotionStateMixin")
                            || com.aurora.client.health.MixinHealth.failed("AvatarMotionMixin")) {
                        rows.add(new StatusRow("Player preview", () -> "Pose support failed to load"));
                    } else {
                        var model = new AnimationPreview();
                        animPrev = model;
                        rows.add(model);
                        rows.add(model.selector());
                    }
                }
            }
            case "toggle_sprint_sneak" -> {
                preview = InspectorPreview.forFeature(feature.id);
                int side = 0;
                for (var row : feature.settings) {
                    if (row instanceof KeybindSetting) {
                        // Keep key capture and reset on the native row, including when columns stack.
                        side++;
                        column(side, side == 1 ? "Sprint" : "Sneak", List.of(row));
                    } else {
                        if (row instanceof SectionHeaderSetting) {
                            if (row.label.equals("Sprint & Sneak Keys")) continue;
                            if (row.label.equals("Appearance")) rows.add(preview);
                            columns.put(row, 0);
                        }
                        rows.add(row);
                    }
                }
            }
            case "hitbox" -> {
                preview = InspectorPreview.forFeature(feature.id);
                boolean inserted = false;
                for (var row : feature.settings) {
                    if (row instanceof HitboxEditor.Selector selector) {
                        hitboxSelector = selector;
                        preview.hitboxSelection(selector::selection);
                    }
                    if (!inserted && row instanceof SectionHeaderSetting) {
                        rows.add(preview);
                        inserted = true;
                    }
                    rows.add(row);
                }
                pairSections();
            }
            case "crosshair" -> {
                preview = new InspectorPreview(InspectorPreview.Mode.CROSSHAIR);
                rows.add(preview);
                rows.add(preview.sightSelector());
                // One crosshair at a time: its switch and style, its card, its canvas. What both
                // share stays put beside it. Paired rows stay whole so their popup and drag owners do too.
                var normal = new ArrayList<FeatureSetting>();
                var reach = new ArrayList<FeatureSetting>();
                var shared = new ArrayList<FeatureSetting>();
                var canvases = new ArrayList<FeatureSetting>();
                var card = shared;
                for (var row : feature.settings) {
                    if (row instanceof CrosshairPreviewSetting) continue;
                    if (row instanceof SectionHeaderSetting) {
                        card = switch (row.label) {
                            case "Normal crosshair" -> normal;
                            case "Reach Indicator" -> reach;
                            default -> shared;
                        };
                        continue;
                    }
                    if (card != shared) editsSight(row, card == reach);
                    if (row instanceof PixelCanvasSetting canvas) {
                        canvases.add(new SectionHeaderSetting(canvas));
                        canvases.add(canvas.toolSelector());
                        canvases.add(canvas);
                    } else if (card != shared && (row instanceof SegmentedSetting<?> || row instanceof BooleanSetting)) rows.add(row);
                    else card.add(row);
                }
                if (!normal.isEmpty()) editsSight(column(1, "Normal crosshair", normal), false);
                if (!reach.isEmpty()) editsSight(column(1, "Reach Indicator", reach), true);
                if (!shared.isEmpty()) column(2, "Both crosshairs", shared);
                rows.addAll(canvases);
            }
            case "zoom" -> {
                preview = new InspectorPreview(InspectorPreview.Mode.ZOOM);
                rows.add(preview);
                for (var row : feature.settings) if (row instanceof KeybindSetting) rows.add(row);
                column(1, "Magnification", feature.settings.stream()
                        .filter(row -> !(row instanceof KeybindSetting)).toList());
                column(2, "Zoom Tips", List.of(
                        new Hint("mouse", "Scroll to adjust magnification.", "Scroll to zoom in or out."),
                        new Hint("center_focus_strong", "Aiming slows as you zoom in.", "Zoom slows your aim."),
                        new Hint("keyboard_return", "Release the key to reset the view.", "Release to reset the view.")));
            }
            default -> {
                preview = InspectorPreview.forFeature(feature.id);
                if (preview != null && switch (feature.id) {
                    case "armor_hud", "inventory_hud", "potion_hud" -> true;
                    default -> false;
                }) {
                    for (var row : feature.settings) {
                        if (row instanceof SectionHeaderSetting && row.label.equals("Appearance")) rows.add(preview);
                        rows.add(row);
                    }
                } else {
                    if (preview != null) rows.add(preview);
                    rows.addAll(feature.settings);
                }
                switch (feature.id) {
                    case "player_health", "nametags", "streamer_mode", "ping", "totem_pop", "keystrokes", "world_map",
                            "info_module" -> pairSections();
                }
            }
        }
        this.animationPreview = animPrev;
        this.floatingEditors = collectFloatingEditors(rows);
        meta = new FeatureMetadata(feature.id, feature.displayName, feature.description,
                feature.getEnabled, feature.setEnabled, rows).subtitle(feature.subtitle).resetWith(feature::reset)
                .noSettingsToggle(feature.noSettingsToggle || feature.id.startsWith("particle."));
    }

    private static List<FeatureSetting> collectFloatingEditors(List<FeatureSetting> allRows) {
        List<FeatureSetting> found = null;
        for (int i = 0, n = allRows.size(); i < n; i++) {
            FeatureSetting row = allRows.get(i);
            // Dynamic compound rows (such as ParticleConfigSetting) add their ColorSetting editors only
            // after expansion, so always retain them as floating-editor candidates.
            boolean hasFloating = row instanceof com.aurora.client.screen.setting.ParticleConfigSetting;
            if (!hasFloating) {
                for (FeatureSetting part : row.rowParts()) {
                    if (part instanceof com.aurora.client.screen.setting.EnumSetting<?>
                            || part instanceof com.aurora.client.screen.setting.ColorSetting) {
                        hasFloating = true;
                        break;
                    }
                }
            }
            if (hasFloating) {
                if (found == null) found = new ArrayList<>(4);
                found.add(row);
            }
        }
        return found == null ? List.of() : List.copyOf(found);
    }

    /** Pair adjacent sections in reading order. An odd final section spans both columns. */
    private void pairSections() {
        int count = 0;
        for (var row : rows) if (row instanceof SectionHeaderSetting) count++;
        int section = 0;
        for (var row : rows) {
            if (row instanceof SectionHeaderSetting) section++;
            if (section > 0 && section <= count - count % 2) columns.put(row, section);
        }
        columnBottom = new int[Math.max(1, count / 2)];
    }

    InspectorPage(SettingsPages.Page page) {
        settings = true;
        animationPreview = null;
        preview = page.label().equals("Appearance") ? new InspectorPreview(InspectorPreview.Mode.THEME) : null;
        if (preview != null) {
            rows.add(preview);
            var theme = new ArrayList<FeatureSetting>();
            var display = new ArrayList<FeatureSetting>();
            for (var entry : page.entries()) {
                if (entry.id.equals("theme")) {
                    for (var row : entry.settings) {
                        if (row instanceof SectionHeaderSetting) continue;
                        if (row instanceof ThemeSliderSetting) display.add(row);
                        else theme.add(row);
                    }
                }
                if (entry.id.equals("settings_page.menu_scale")) {
                    for (var row : entry.settings) {
                        if (row instanceof SegmentedSetting<?>) rows.add(row);
                        else display.add(row);
                    }
                }
            }
            column(1, "Theme", theme);
            column(2, "Display", display);
        }
        for (var entry : page.entries()) {
            if (preview != null && (entry.id.equals("theme") || entry.id.equals("settings_page.menu_scale"))) continue;
            String heading = entry.id.equals("server_list") ? "Multiplayer lists" : entry.displayName;
            rows.add(new SectionHeaderSetting(heading).description(entry.pageSummary));
            if (!entry.noSettingsToggle && !entry.pageGroup) {
                rows.add(new BooleanSetting("Enabled", entry::isEnabled, entry::setEnabled));
            }
            rows.addAll(entry.settings);
        }
        switch (page.label()) {
            case "Keybinds", "World & HUD", "Performance" -> {
                pairSections();
                expandPairs = !page.label().equals("World & HUD");
            }
        }
        String summary = switch (page.label()) {
            case "General" -> "Set up Aurora, find features and adjust menu preferences.";
            case "Appearance" -> "Adjust the menu size, colors, text and glass.";
            case "World & HUD" -> "Adjust world visuals, HUD alignment and the player list.";
            case "Keybinds" -> "Choose a shortcut to rebind it. Escape clears a binding.";
            case "Performance" -> "Tune input, rendering and background work.";
            case "Diagnostics" -> "Measure performance, compare tests and check compatibility.";
            case "Tools" -> "Manage screenshots, resource packs and profile sharing.";
            default -> "";
        };
        this.floatingEditors = collectFloatingEditors(rows);
        meta = new FeatureMetadata("settings/" + page.label(), page.label(), summary, () -> true, v -> {}, rows);
    }

    /** A passive icon and caption with a shorter alternative for large text. */
    private static final class Hint extends FeatureSetting {
        private final String icon, compact;
        private long style = Long.MIN_VALUE;
        private int room;
        private net.minecraft.network.chat.Component text;

        Hint(String icon, String label, String compact) {
            super(label);
            this.icon = IconCatalog.glyph(icon);
            this.compact = compact;
        }

        @Override public int baseHeight() { return 24; }
        @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int w) { return false; }

        @Override public void render(GuiGraphicsExtractor g, int x, int y, int w, int mx, int my) {
            var font = Minecraft.getInstance().font;
            long key = compactMeasurementKey();
            if (style != key || room != w) {
                room = w;
                style = key;
                String message = AuroraFontRenderer.captionWidth(font, label) <= w - 36 ? label : compact;
                text = AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, message, w - 36));
            }
            int muted = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
            MaterialIconRenderer.drawIcon(g, font, icon, x + 18, y + 12, 12, muted);
            g.text(font, text, x + 28, AuroraFontRenderer.captionTextY(font, y, 24), muted, false);
        }
    }

    private final Map<FeatureSetting, InspectorPreview.Sight> sights = new IdentityHashMap<>();

    /** Shows a row only while the crosshair it belongs to is the one being edited. */
    private void editsSight(FeatureSetting row, boolean reach) {
        var owner = reach ? InspectorPreview.Sight.REACH : InspectorPreview.Sight.NORMAL;
        var scene = preview;
        sights.put(row, owner);
        row.hostShows(() -> scene.sight() == owner);
    }

    /** Search can land on either crosshair's setting, so bring that crosshair up first. */
    void prepareReveal(FeatureSetting row) {
        var owner = sights.get(row);
        if (owner != null) preview.sight(owner);
    }

    private SectionHeaderSetting column(int side, String name, List<FeatureSetting> children) {
        var header = new SectionHeaderSetting(name);
        rows.add(header);
        columns.put(header, side);
        for (var child : children) {
            rows.add(child);
            columns.put(child, side);
        }
        return header;
    }

    void expandColumns() {
        for (var row : columns.keySet()) {
            if (row instanceof SectionHeaderSetting header && (columns.get(row) <= 2 || expandPairs))
                header.expandByDefault();
        }
    }

    /**
     * Pre-binds sections, measures compact row layouts, and materializes controls/reset actions
     * during idle title-screen warmup so switching to this page skips first-open layout work.
     * Caller must enter compact + unified warmup scopes so measurement keys match the live inspector.
     */
    void prepare(int detailBodyWidth, int previewHeight, net.minecraft.client.gui.Font font) {
        if (font == null || detailBodyWidth <= 0) return;
        var settings = meta.settings;
        SectionHeaderSetting.bind(settings, meta.id);
        expandColumns();
        resize(detailBodyWidth, previewHeight);
        SectionHeaderSetting.markLeading(settings);
        int track = fullWidthSliders() ? 260 : FeatureSetting.pageTrackWidth(settings);
        long measureKey = FeatureSetting.compactMeasurementKey() * 2 + 1L;
        for (int i = 0, n = settings.size(); i < n; i++) {
            FeatureSetting setting = settings.get(i);
            if (!setting.isVisible()) continue;
            setting.pageTrack(track);
            setting.measureCompact(contentWidth(setting, detailBodyWidth) + 16, font, true, measureKey);
            setting.controlsWithReset();
        }
    }

    private int lastResizeWidth = -1, lastResizeHeight = -1;
    private long lastResizeMetrics = Long.MIN_VALUE;

    void resize(int width, int height) {
        var client = net.minecraft.client.Minecraft.getInstance();
        var font = client == null ? null : client.font;
        long metrics = font == null ? 0L : AuroraFontRenderer.metricsKey();
        if (width == lastResizeWidth && height == lastResizeHeight && metrics == lastResizeMetrics) return;
        lastResizeWidth = width;
        lastResizeHeight = height;
        lastResizeMetrics = metrics;
        int minimum = font == null ? 200 : Math.max(200, font.width("Background opacity") + 110);
        paired = SplitLayout.columnWidth(width) - INSETS >= minimum;
        if (preview != null) preview.resize(height);
    }

    boolean fullWidthSliders() {
        return preview != null && !paired;
    }

    private int side(FeatureSetting row) {
        if (!paired) return 0;
        int position = columns.getOrDefault(row, 0);
        return position == 0 ? 0 : 1 + (position - 1) % 2;
    }

    int width(FeatureSetting row, int width) {
        return side(row) == 0 ? width : SplitLayout.columnWidth(width);
    }

    int contentWidth(FeatureSetting row, int width) {
        return width(row, width) - (row == preview ? 0 : INSETS);
    }

    private boolean standalone(FeatureSetting row) {
        // Give leading rows (including a lone setting) the same inset surface as Style.
        // Pinned lists own their scrolling body and draw their own rows.
        return row != preview && row.section() == null && !(row instanceof SectionHeaderSetting)
                && row.fixedHeaderHeight() == 0;
    }

    void paintGroups(GuiGraphicsExtractor g, ScreenLayout layout, double scroll) {
        for (int i = 0; i < layout.size(); i++) {
            var header = layout.at(i);
            var row = (FeatureSetting) header.key();
            if (!(row instanceof SectionHeaderSetting) && !standalone(row)) continue;
            var last = header;
            while (i + 1 < layout.size()) {
                var next = (FeatureSetting) layout.at(i + 1).key();
                if (row instanceof SectionHeaderSetting ? next.section() != row : !standalone(next)) break;
                last = layout.at(++i);
            }
            int y = (int) header.y(scroll);
            int bottom = (int) (last.y(scroll) + last.height());
            boolean open = row instanceof SectionHeaderSetting section && section.expanded();
            if (open && side(row) != 0)
                bottom = Math.max(bottom, (int) (columnBottom[(columns.get(row) - 1) / 2] - scroll));
            // Don't paint a sliver of empty border when the heading is still below the fold.
            if (bottom + PAD < layout.viewport().y || y >= layout.viewport().yEnd() - 3) continue;
            int h = Math.min(bottom - y + 2 * PAD, layout.viewport().height + 12);
            // Keep the cached surface size stable when a group spans multiple viewports.
            int top = Math.max(y - PAD, Math.min(bottom + PAD - h, layout.viewport().y - 6));
            int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
            MaterialSurface.cached(g, header.x() - LEFT_INSET, top, header.width() + INSETS, h, MaterialSurface.CARD_RADIUS,
                    ThemeManager.withAlpha(ink, 0x10), ThemeManager.withAlpha(ink, 0x14), 0, false);
            if (open && last != header) {
                int rule = y + (int) header.height() + 1;
                g.fill((int) header.x() + 4, rule, (int) (header.x() + header.width()), rule + 1,
                        ThemeManager.withAlpha(ink, 0x18));
            }
        }
    }

    void begin(int top, int groupGap) {
        this.groupGap = groupGap;
        origin = leftEnd = rightEnd = top;
        java.util.Arrays.fill(columnBottom, top);
        band = 0;
        previewEnd = -1;
    }

    int place(ScreenLayout layout, FeatureSetting row, String id, int x, int width, int h, int gap) {
        int side = side(row);
        if (side != 0) {
            int next = (columns.get(row) - 1) / 2;
            if (next != band) {
                band = next;
                leftEnd = rightEnd = Math.max(leftEnd, rightEnd);
            }
        }
        int w = width(row, width);
        int y = switch (side) {
            case 1 -> leftEnd;
            case 2 -> rightEnd;
            default -> Math.max(leftEnd, rightEnd);
        };
        boolean header = row instanceof SectionHeaderSetting;
        if (row == preview && y != origin && hitboxSelector != null) {
            y += PAD + groupGap - gap;
        } else if (row.fixedHeaderHeight() > 0 && y != origin) {
            // The search bar is pinned above the viewport. Leave room for the
            // preceding standalone card's lower inset before the first result.
            y += PAD + groupGap - gap;
        } else if (header || standalone(row) && (layout.size() == 0
                || !standalone((FeatureSetting) layout.at(layout.size() - 1).key()))) {
            // A preview ends at its own edge. Groups also extend PAD below their last row.
            int previousPad = y == previewEnd ? 0 : PAD;
            y += y == origin ? PAD : previousPad + PAD + groupGap - gap;
        }
        int left = side == 2 ? x + width - w : x;
        int end = layout.stack(row, id, left + (row == preview ? 0 : LEFT_INSET), y, contentWidth(row, width), h, gap, true);
        if (row == preview) previewEnd = end;
        if (side != 0) columnBottom[band] = Math.max(columnBottom[band], y + h);
        if (side != 2) leftEnd = end;
        if (side != 1) rightEnd = end;
        return Math.max(leftEnd, rightEnd) + PAD;
    }
}
