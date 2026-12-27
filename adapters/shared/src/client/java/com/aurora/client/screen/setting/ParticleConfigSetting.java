package com.aurora.client.screen.setting;

import com.aurora.client.search.SearchMatcher;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Pinned search and filters. One expanded particle owns all nested editor controls. */
public class ParticleConfigSetting extends SearchListSetting<ParticleRowSetting> {
    private static final String[] FILTERS = {"All", "Changed", "Hidden"};
    private final List<SemanticActionControl> controls = new ArrayList<>();
    private final Button[] buttons = new Button[FILTERS.length];
    private int filter, contentWidth;
    private ParticleRowSetting expanded;
    private List<FeatureSetting> parts = List.of(this);

    public ParticleConfigSetting(List<ParticleRowSetting> rows) {
        super("Particle Search", rows, "Search particles or Totem of Undying");
        for (var row : rows) row.attach(this);
        for (int i = 0; i < buttons.length; i++) {
            int index = i;
            Button button = buttons[i] = new Button(FILTERS[i], () -> {});
            controls.add(new SemanticActionControl(SemanticAction.button(
                    Component.literal(FILTERS[i] + " particles"), null,
                    () -> Component.literal(filter == index ? "Selected" : ""), () -> true,
                    () -> chooseFilter(index)), MinecraftSemanticFeedback.INSTANCE,
                    button::triggerPressAnimation, SemanticActionControl.PointerRouting.MANUAL));
        }
        chooseFilter(0);
    }

    private void chooseFilter(int index) {
        filter = index;
        for (int i = 0; i < buttons.length; i++) buttons[i].label(Component.literal(
                (i == filter ? "✓ " : "") + FILTERS[i]));
        invalidateFilter();
    }

    void changed() {
        if (filter != 0) invalidateFilter();
    }

    public void showTotem() {
        chooseFilter(0);
        searchField.setValue("Totem of Undying");
        for (var row : allRows) {
            if (row.particleId().equals("minecraft:totem_of_undying") && expanded != row) toggle(row);
        }
    }

    void toggle(ParticleRowSetting row) {
        clearFocus();
        if (expanded != null) expanded.expand(false);
        expanded = expanded == row ? null : row;
        if (expanded == null) parts = List.of(this);
        else {
            expanded.expand(true);
            var children = new ArrayList<FeatureSetting>();
            children.add(this);
            children.addAll(expanded.editors());
            parts = List.copyOf(children);
            if (contentWidth > 0) measureCompactChildren(contentWidth);
        }
        invalidateFilter();
    }

    @Override public List<FeatureSetting> rowParts() { return parts; }

    @Override public boolean controlVisible(SemanticActionControl control) {
        if (expanded != null) for (var part : expanded.editors())
            if (!part.controlVisible(control)) return false;
        return true;
    }

    @Override public boolean resetKeyPressed(Object focused, net.minecraft.client.input.KeyEvent event) {
        if (expanded != null) for (var part : expanded.editors())
            if (part.resetKeyPressed(focused, event)) return true;
        return false;
    }

    @Override protected void measureCompactChildren(int width) {
        contentWidth = width;
        if (expanded != null) for (var part : expanded.editors()) part.measureCompact(width);
    }

    @Override protected void measureCompactChildren(int width, net.minecraft.client.gui.Font font, boolean inspector, long key) {
        contentWidth = width;
        if (expanded != null) for (var part : expanded.editors()) part.measureCompact(width, font, inspector, key);
    }

    @Override public void onDetailScreenClose() {
        if (expanded != null) toggle(expanded);
        chooseFilter(0);
        super.onDetailScreenClose();
    }

    @Override protected String emptyStateThings() { return "particles"; }

    @Override protected boolean matches(ParticleRowSetting row, SearchMatcher.Query query) {
        if (filter == 1 && !row.modified() || filter == 2 && row.visible()) return false;
        return SearchMatcher.matches(query, row.label, row.particleId(),
                row.particleId().equals("minecraft:totem_of_undying") ? "Totem of Undying" : "");
    }

    @Override public int fixedHeaderHeight() { return SEARCH_H + 24; }
    @Override public List<SemanticActionControl> fixedHeaderControls() { return controls; }

    @Override public void renderFixedHeader(GuiGraphicsExtractor g, int x, int y, int width, int mx, int my) {
        super.renderFixedHeader(g, x, y, width, mx, my);
        int w = (width - 32) / 3;
        for (int i = 0; i < controls.size(); i++) {
            int left = x + 12 + i * (w + 4), top = y + SEARCH_H;
            var control = controls.get(i);
            control.setBounds(left, top, w, 20);
            control.updatePointer(mx, my);
            buttons[i].layout(left, top, w, 20);
            buttons[i].focused(control.isFocused()).render(g, left, top, w, 20, mx, my);
        }
    }

    @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int width) {
        if (expanded != null && expanded.editingColor()) return expanded.clickColor(mx, my, button, x, width);
        for (var control : controls) if (control.activateFromPointer(mx, my, button)) return true;
        return super.mouseClicked(mx, my, button, x, y, width);
    }
}
