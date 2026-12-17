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
import com.aurora.client.ui.util.SplitLayout;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Composes the inspector using the registry's actual rows, including their reset and capture owners. */
final class InspectorPage {
    private final List<FeatureSetting> rows = new ArrayList<>();
    private final Map<FeatureSetting, Integer> columns = new IdentityHashMap<>();
    private final InspectorPreview preview;
    final FeatureMetadata meta;
    final boolean settings;
    // Row widgets already leave four more units on the label side than on the control side.
    // Offset the row within its card so both visible margins are ten units.
    private static final int LEFT_INSET = 6, RIGHT_INSET = 10;
    private static final int INSETS = LEFT_INSET + RIGHT_INSET;
    private static final int PAD = 5;
    private int leftEnd, rightEnd, columnBottom, origin;
    private int previewEnd;
    private boolean paired;

    InspectorPage(FeatureMetadata feature) {
        settings = false;
        switch (feature.id) {
            case "crosshair" -> {
                preview = new InspectorPreview(InspectorPreview.Mode.CROSSHAIR);
                rows.add(preview);
                // Preserve the registry's paired rows as units so their popup and drag owners stay intact.
                var appearance = new ArrayList<FeatureSetting>();
                var dimensions = new ArrayList<FeatureSetting>();
                var tail = new ArrayList<FeatureSetting>();
                boolean indicators = false;
                for (var row : feature.settings) {
                    if (row instanceof CrosshairPreviewSetting) continue;
                    if (row instanceof SectionHeaderSetting && row.label.equals("Crosshair")) continue;
                    if (row instanceof SectionHeaderSetting) indicators = true;
                    if (indicators) tail.add(row);
                    else if (row instanceof SegmentedSetting<?> || row instanceof PixelCanvasSetting) rows.add(row);
                    else if (row.rowParts().getFirst() instanceof SliderSetting) dimensions.add(row);
                    else appearance.add(row);
                }
                column(1, "Dimensions", dimensions);
                column(2, "Appearance", appearance);
                rows.addAll(tail);
            }
            case "zoom" -> {
                preview = new InspectorPreview(InspectorPreview.Mode.ZOOM);
                rows.add(preview);
                for (var row : feature.settings) if (row instanceof KeybindSetting) rows.add(row);
                rows.add(new SectionHeaderSetting("Magnification"));
                for (var row : feature.settings) if (!(row instanceof KeybindSetting)) rows.add(row);
            }
            default -> {
                preview = null;
                rows.addAll(feature.settings);
            }
        }
        meta = new FeatureMetadata(feature.id, feature.displayName, feature.description,
                feature.getEnabled, feature.setEnabled, rows).subtitle(feature.subtitle).resetWith(feature::reset);
    }

    InspectorPage(SettingsPages.Page page) {
        settings = true;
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
            rows.add(new SectionHeaderSetting(entry.displayName));
            if (!entry.noSettingsToggle && !entry.pageGroup) {
                rows.add(new BooleanSetting("Enabled", entry::isEnabled, entry::setEnabled));
            }
            rows.addAll(entry.settings);
        }
        String summary = switch (page.label()) {
            case "General" -> "Customize keyboard shortcuts, search and sound.";
            case "Appearance" -> "Adjust the menu size, colors, text and glass.";
            case "World & HUD" -> "Choose how the world, player list and nametags look.";
            case "Performance" -> "Fine-tune input, the debug screen and map updates.";
            case "Tools" -> "Manage screenshots, resource packs and diagnostics.";
            default -> "";
        };
        meta = new FeatureMetadata("settings/" + page.label(), page.label(), summary, () -> true, v -> {}, rows);
    }

    private void column(int side, String name, List<FeatureSetting> children) {
        var header = new SectionHeaderSetting(name);
        rows.add(header);
        columns.put(header, side);
        for (var child : children) {
            rows.add(child);
            columns.put(child, side);
        }
    }

    void expandColumns() {
        for (var row : columns.keySet()) {
            if (row instanceof SectionHeaderSetting header) header.expandByDefault();
        }
    }

    void resize(int width, int height) {
        paired = SplitLayout.columnWidth(width) - INSETS >= 200;
        if (preview != null) preview.resize(height);
    }

    private int side(FeatureSetting row) {
        return paired ? columns.getOrDefault(row, 0) : 0;
    }

    int width(FeatureSetting row, int width) {
        return side(row) == 0 ? width : SplitLayout.columnWidth(width);
    }

    int contentWidth(FeatureSetting row, int width) {
        return width(row, width) - (row == preview ? 0 : INSETS);
    }

    private boolean selectorRow(FeatureSetting row) {
        return preview != null && (row instanceof SegmentedSetting<?> || row instanceof KeybindSetting)
                && row.section() == null;
    }

    void paintGroups(GuiGraphicsExtractor g, ScreenLayout layout, double scroll) {
        for (int i = 0; i < layout.size(); i++) {
            var header = layout.at(i);
            var row = (FeatureSetting) header.key();
            if (!(row instanceof SectionHeaderSetting) && !selectorRow(row)) continue;
            var last = header;
            while (i + 1 < layout.size() && !(layout.at(i + 1).key() instanceof SectionHeaderSetting))
                last = layout.at(++i);
            int y = (int) header.y(scroll);
            int bottom = (int) (last.y(scroll) + last.height());
            boolean open = row instanceof SectionHeaderSetting section && section.expanded();
            if (open && side(row) != 0) bottom = Math.max(bottom, (int) (columnBottom - scroll));
            if (bottom + PAD < layout.viewport().y || y - PAD >= layout.viewport().yEnd()) continue;
            int h = Math.min(bottom - y + 2 * PAD, layout.viewport().height + 12);
            // Keep the cached surface size stable when a group spans multiple viewports.
            int top = Math.max(y - PAD, Math.min(bottom + PAD - h, layout.viewport().y - 6));
            int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
            MaterialSurface.cached(g, header.x() - LEFT_INSET, top, header.width() + INSETS, h, 7,
                    ThemeManager.withAlpha(ink, 0x10), ThemeManager.withAlpha(ink, 0x14), 0, false);
            if ((open || selectorRow(row)) && last != header) {
                int rule = y + (int) header.height() + 1;
                g.fill((int) header.x() + 4, rule, (int) (header.x() + header.width()), rule + 1,
                        ThemeManager.withAlpha(ink, 0x18));
            }
        }
    }

    void begin(int top) {
        origin = leftEnd = rightEnd = columnBottom = top;
        previewEnd = -1;
    }

    int place(ScreenLayout layout, FeatureSetting row, String id, int x, int width, int h, int gap) {
        int side = side(row);
        int w = width(row, width);
        int y = switch (side) {
            case 1 -> leftEnd;
            case 2 -> rightEnd;
            default -> Math.max(leftEnd, rightEnd);
        };
        boolean header = row instanceof SectionHeaderSetting;
        if (header || selectorRow(row)) {
            // A preview ends at its own edge. Groups also extend PAD below their last row.
            int previousPad = y == previewEnd ? 0 : PAD;
            y += y == origin ? PAD : previousPad + PAD + SplitLayout.GAP - gap;
        }
        int left = side == 2 ? x + width - w : x;
        int end = layout.stack(row, id, left + (row == preview ? 0 : LEFT_INSET), y, contentWidth(row, width), h, gap, true);
        if (row == preview) previewEnd = end;
        if (side != 0) columnBottom = Math.max(columnBottom, y + h);
        if (side != 2) leftEnd = end;
        if (side != 1) rightEnd = end;
        return Math.max(leftEnd, rightEnd) + PAD;
    }
}
