package com.aurora.client.screen;

import com.aurora.client.screen.setting.BooleanSetting;
import com.aurora.client.screen.setting.CrosshairPreviewSetting;
import com.aurora.client.screen.setting.FeatureSetting;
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
    private int leftEnd, rightEnd;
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
                rows.add(new SectionHeaderSetting("Controls"));
                rows.addAll(feature.settings);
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
                if (entry.id.equals("settings_page.menu_scale")) display.addAll(entry.settings);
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
        meta = new FeatureMetadata("settings/" + page.label(), page.label(), "", () -> true, v -> {}, rows);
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
        paired = width >= 410;
        if (preview != null) preview.resize(height);
    }

    private int side(FeatureSetting row) {
        return paired ? columns.getOrDefault(row, 0) : 0;
    }

    int width(FeatureSetting row, int width) {
        return side(row) == 0 ? width : SplitLayout.columnWidth(width);
    }

    void paintGroups(GuiGraphicsExtractor g, ScreenLayout layout, double scroll) {
        for (int i = 0; i < layout.size(); i++) {
            var header = layout.at(i);
            if (!(header.key() instanceof SectionHeaderSetting)) continue;
            var last = header;
            while (i + 1 < layout.size() && !(layout.at(i + 1).key() instanceof SectionHeaderSetting))
                last = layout.at(++i);
            int y = (int) header.y(scroll);
            int bottom = (int) (last.y(scroll) + last.height());
            if (bottom < layout.viewport().y || y >= layout.viewport().yEnd()) continue;
            int h = Math.min(bottom - y + 6, layout.viewport().height + 12);
            // Keep the cached surface size stable when a group spans multiple viewports.
            int top = Math.max(y - 3, Math.min(bottom + 3 - h, layout.viewport().y - 6));
            MaterialSurface.cached(g, header.x() - 6, top, header.width() + 12, h, 7,
                    ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND), 0x10), 0, 0, false);
        }
    }

    void begin(int top) {
        leftEnd = rightEnd = top;
    }

    int place(ScreenLayout layout, FeatureSetting row, String id, int x, int width, int h, int gap) {
        int side = side(row);
        int w = width(row, width);
        int y = switch (side) {
            case 1 -> leftEnd;
            case 2 -> rightEnd;
            default -> Math.max(leftEnd, rightEnd);
        };
        if (row instanceof SectionHeaderSetting) y += 7;
        int end = layout.stack(row, id, (side == 2 ? x + width - w : x) + 6, y, w - 12, h, gap, true);
        if (side != 2) leftEnd = end;
        if (side != 1) rightEnd = end;
        return Math.max(leftEnd, rightEnd);
    }
}
