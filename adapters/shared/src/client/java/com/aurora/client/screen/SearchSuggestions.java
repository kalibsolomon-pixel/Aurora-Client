package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ScrollbarChrome;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.ui.util.OverlayLayout;
import com.aurora.client.ui.util.SplitLayout;
import com.aurora.client.ui.util.WordWrap;
import com.aurora.client.util.SmoothScroll;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Anchored picker shared by global search and the list filter. Only visible results paint. */
final class SearchSuggestions {
    record Choice(String title, String trail, String kind, String icon, Runnable select) {}
    private record Line(Choice choice, List<String> title, List<Component> path, Component tag, int top, int height) {}
    private final List<Line> lines = new ArrayList<>();
    private final SmoothScroll scroll = new SmoothScroll(18).boundedMotion();
    private AbstractWidget origin;
    private int x, y, width, height, max, selected, tagWidth;
    private int pitch, caption;
    private Font font;

    boolean open() { return origin != null; }
    void close() { origin = null; scroll.endThumbDrag(); lines.clear(); }
    int selection() { return selected; }
    double offset() { return scroll.current(); }
    void restore(int index, double position) {
        if (lines.isEmpty()) return;
        selected = Math.clamp(index, 0, lines.size() - 1);
        scroll.set(Math.clamp(position, 0, max));
    }

    boolean drag(double mouseY) {
        if (!scroll.isDragging()) return false;
        scroll.dragThumb(mouseY, y + 5, height - 10, max, 18, false);
        return true;
    }

    void release() { scroll.endThumbDrag(); }

    void show(AbstractWidget anchor, SplitLayout layout, Font face, List<Choice> choices) {
        origin = anchor;
        font = face;
        lines.clear();
        selected = 0;
        scroll.set(0);
        pitch = AuroraFontRenderer.linePitch(font);
        caption = AuroraFontRenderer.captionPitch(font);
        var frame = layout.frame();
        int edge = frame.x() + frame.width() - 8;
        int limit = Math.min(426, frame.width() - 16);
        tagWidth = 0;
        int longest = 0;
        for (var choice : choices) {
            tagWidth = Math.max(tagWidth, AuroraFontRenderer.captionWidth(font, choice.kind));
            longest = Math.max(longest, Math.max(font.width(choice.title),
                    AuroraFontRenderer.captionWidth(font, choice.trail)));
        }
        width = Math.min(limit, Math.max(choices.isEmpty() ? 190 : 234, longest + tagWidth + 62));
        x = Math.clamp(anchor.getX(), frame.x() + 8, edge - width);
        int room = width - tagWidth - 57;
        int extent = 0;
        for (Choice choice : choices) {
            var title = WordWrap.lines(choice.title, room, 2, font::width);
            var trail = WordWrap.lines(choice.trail, room, 3, s -> AuroraFontRenderer.captionWidth(font, s))
                    .stream().map(AuroraFontRenderer::caption).toList();
            int h = Math.max(26, 12 + title.size() * pitch + trail.size() * caption);
            lines.add(new Line(choice, title, trail, AuroraFontRenderer.caption(choice.kind), extent, h));
            extent += h;
        }
        int below = anchor.getBottom() + 4, above = anchor.getY() - 4;
        int available = Math.max(frame.y() + frame.height() - 8 - below, above - frame.y() - 8);
        int preferred = lines.size() > 6 ? lines.get(6).top : Math.max(28, extent);
        height = Math.min(available, preferred + 8);
        y = OverlayLayout.popupTop(below, above, height, frame.y() + 8, frame.y() + frame.height() - 8);
        max = Math.max(0, extent - height + 8);
    }

    private void choose(int index) {
        selected = index;
        Runnable action = lines.get(index).choice.select;
        close();
        action.run();
    }

    boolean key(int key) {
        if (!open()) return false;
        if (key == InputConstants.KEY_ESCAPE) { close(); return true; }
        if (key == InputConstants.KEY_TAB) { close(); return false; }
        if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER || key == InputConstants.KEY_SPACE
                && !(origin instanceof net.minecraft.client.gui.components.EditBox)) {
            if (!lines.isEmpty()) choose(selected);
            return true;
        }
        int step = switch (key) {
            case InputConstants.KEY_DOWN -> 1;
            case InputConstants.KEY_UP -> -1;
            case InputConstants.KEY_PAGEDOWN -> 5;
            case InputConstants.KEY_PAGEUP -> -5;
            default -> 0;
        };
        if (step == 0) return false;
        if (!lines.isEmpty()) {
            selected = Math.clamp(selected + step, 0, lines.size() - 1);
            var row = lines.get(selected);
            scroll.retarget(OverlayLayout.scrollToReveal(scroll.target(), max, row.top,
                    row.top + row.height, 0, height - 8, 0), max);
        }
        return true;
    }

    boolean wheel(double dy) {
        if (!open()) return false;
        scroll.wheel(dy, 34, max);
        return true;
    }

    boolean click(double mx, double my, int button) {
        if (!open()) return false;
        if (mx < x || mx >= x + width || my < y || my >= y + height) {
            boolean over = origin.isMouseOver(mx, my);
            if (over && origin instanceof net.minecraft.client.gui.components.EditBox) return false;
            close();
            return true;
        }
        if (button == 0) {
            if (max > 0 && mx >= x + width - 9) {
                int track = height - 10;
                double grab = my - scroll.thumbY(y + 5, track, max, 18);
                double size = scroll.thumbHeight(track, max, 18);
                scroll.beginThumbDrag(grab >= 0 && grab <= size ? grab : size / 2);
                drag(my);
                return true;
            }
            double at = my - y - 4 + scroll.current();
            for (int i = 0; i < lines.size(); i++) {
                var row = lines.get(i);
                if (at >= row.top && at < row.top + row.height) {
                    choose(i);
                    break;
                }
            }
        }
        return true;
    }

    void draw(GuiGraphicsExtractor g, int mx, int my) {
        if (!open()) return;
        int fg = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int muted = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        int accent = MaterialSurface.inspectorInk();
        int offset = (int) scroll.reducedMotion(AuroraConfig.get().reducedMotion).advance(max);
        MaterialSurface.tooltipFace(g, x, y, width, height, 8, MaterialSurface.windowCornerClearance(8, 2, 2), 1f);
        if (lines.isEmpty()) g.text(font, "No matches", x + 12, y + 12, muted, false);
        MenuScaleContext.enableScissor(g, x, y + 4, x + width, y + height - 4);
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            int top = y + 4 + line.top - offset;
            if (top >= y + height - 4) break;
            if (top + line.height <= y + 4) continue;
            boolean hover = mx >= x && mx < x + width && my >= top && my < top + line.height;
            if (i == selected) MaterialSurface.cached(g, x + 4, top, width - 10, line.height, 6,
                    MaterialSurface.inspectorSelection(), MaterialSurface.inspectorSelectionBorder(), 0, false);
            int cy = top + line.height / 2;
            MaterialIconRenderer.drawIcon(g, font, line.choice.icon, x + 18, cy, 16, accent);
            int ty = top + (line.height - line.title.size() * pitch - line.path.size() * caption) / 2;
            for (var title : line.title) {
                g.text(font, title, x + 33, ty, hover ? accent : fg, false);
                ty += pitch;
            }
            for (var path : line.path) {
                g.text(font, path, x + 33, ty, muted, false);
                ty += caption;
            }
            g.text(font, line.tag, x + width - tagWidth - 14, cy - caption / 2, accent, false);
        }
        g.disableScissor();
        if (max > 0) {
            var thumb = ScrollbarChrome.thumb(scroll, y + 5, height - 10, max, 18, MenuScaleContext.activeScale());
            ScrollbarChrome.draw(g, x + width - 6, thumb, scroll.isDragging(), ThemeToken.ON_BACKGROUND);
        }
    }
}
