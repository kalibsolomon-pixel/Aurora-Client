package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The players in the clip (ADR 0012), like Replay Mod's player overview and
 * Flashback's player list: watch through one's eyes, follow one, or hide one.
 * The recorder comes first. A compact strip at the bottom like the controls,
 * so the clip stays in view; it pages when more players are in range than fit.
 */
public final class MemoryPlayersScreen extends Screen implements ThemedScreen {
    private static final int MAX_WIDTH = 360;
    private static final int PAD = 6;
    private static final int GAP = 4;
    private static final int ROW_H = 16;
    private static final int ROWS = 5;
    private static final int TITLE_H = 9;
    private static final int ACTION_W = 52;

    private final Screen parent;
    private int page;
    private List<Integer> shown = List.of();
    private final List<Row> rows = new ArrayList<>();
    private int x, y, w, h;

    private record Row(int id, String name, int top) {}

    public MemoryPlayersScreen(Screen parent) {
        super(Component.literal("Players"));
        this.parent = parent;
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override public boolean isPauseScreen() { return false; }

    /** The players to list now: the recorder first, then by name; the viewer's own camera never. */
    private List<Player> players() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (minecraft == null || minecraft.level == null || s == null) return List.of();
        List<Player> out = new ArrayList<>();
        for (Player p : minecraft.level.players()) {
            if (p.getId() != MemoryViewer.CAMERA_ID && p != minecraft.player) out.add(p);
        }
        out.sort(Comparator.comparing((Player p) -> p.getId() != s.recordedPlayerId)
                .thenComparing(p -> p.getName().getString(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    @Override
    protected void init() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) {
            onClose();
            return;
        }
        List<Player> all = players();
        int pages = Math.max(1, (all.size() + ROWS - 1) / ROWS);
        page = Math.max(0, Math.min(page, pages - 1));
        List<Player> visible = all.subList(page * ROWS, Math.min(all.size(), (page + 1) * ROWS));
        shown = all.stream().map(Player::getId).toList();

        int listed = Math.max(1, visible.size());
        w = Math.min(MAX_WIDTH, width - 12);
        h = PAD + TITLE_H + GAP + listed * (ROW_H + GAP) + ROW_H + PAD;
        x = (width - w) / 2;
        y = height - h - 4;
        int inner = w - 2 * PAD;

        rows.clear();
        int top = y + PAD + TITLE_H + GAP;
        for (Player p : visible) {
            int id = p.getId();
            boolean recorder = id == s.recordedPlayerId;
            int target = recorder ? Integer.MIN_VALUE : id;
            rows.add(new Row(id, p.getName().getString() + (recorder ? MemoryText.SEPARATOR + "Recorder" : ""), top));
            boolean hidden = s.edits.hiddenEntities.contains(id);
            int bx = x + w - PAD - 3 * ACTION_W - 2 * GAP;
            addRenderableWidget(button(bx, top, "Watch", "Watches through their eyes (Their View).",
                    () -> watch(s, target, MemoryCamera.Mode.THEIR_VIEW), s.mode == MemoryCamera.Mode.THEIR_VIEW && s.targetId == target));
            addRenderableWidget(button(bx + ACTION_W + GAP, top, "Follow", "Follows behind and above them.",
                    () -> watch(s, target, MemoryCamera.Mode.FOLLOW), s.mode == MemoryCamera.Mode.FOLLOW && s.targetId == target));
            addRenderableWidget(button(bx + 2 * (ACTION_W + GAP), top, hidden ? "Show" : "Hide",
                    hidden ? "Shows them again." : "Hides them in the clip and in exports; kept with the clip.",
                    () -> toggleHidden(s, id), false));
            top += ROW_H + GAP;
        }
        int bottom = y + h - PAD - ROW_H;
        int third = (inner - 2 * GAP) / 3;
        ButtonWidget previous = ButtonWidget.semantic(x + PAD, bottom, third, ROW_H, Component.literal("‹ Previous"),
                "The previous page of players.", () -> { page--; rebuildWidgets(); });
        previous.active = page > 0;
        addRenderableWidget(previous);
        ButtonWidget next = ButtonWidget.semantic(x + PAD + third + GAP, bottom, third, ROW_H, Component.literal("Next ›"),
                "The next page of players.", () -> { page++; rebuildWidgets(); });
        next.active = page < pages - 1;
        addRenderableWidget(next);
        addRenderableWidget(ButtonWidget.semantic(x + PAD + 2 * (third + GAP), bottom, inner - 2 * (third + GAP), ROW_H,
                Component.literal("Back"), "Back to the controls.", this::onClose));
    }

    private ButtonWidget button(int bx, int top, String label, String description, Runnable action, boolean selected) {
        ButtonWidget b = ButtonWidget.semantic(bx, top, ACTION_W, ROW_H, Component.literal(label), description, () -> {
            action.run();
            rebuildWidgets();
        });
        if (selected) b.glassStyle(Button.GlassStyle.STAINED).primary(true);
        return b;
    }

    private void watch(MemoryViewer.Session s, int target, MemoryCamera.Mode mode) {
        s.targetId = target;
        MemoryCamera.set(minecraft, s, mode);
    }

    private static void toggleHidden(MemoryViewer.Session s, int id) {
        boolean wasHidden = s.edits.hiddenEntities.remove((Integer) id);
        if (!wasHidden) s.edits.hiddenEntities.add(id);
        MemoryViewer.editsChanged(s, wasHidden ? "Player shown" : "Player hidden");
    }

    @Override
    public void tick() {
        // Players come and go as the clip plays: relist when the set changes.
        List<Integer> now = players().stream().map(Player::getId).toList();
        if (!now.equals(shown)) rebuildWidgets();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        // The clip stays visible behind the list.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (MemoryViewer.session() == null) {
            onClose();
            return;
        }
        int radius = AuroraTheme.RADIUS;
        GlassSurface.beginGlassPass();
        GlassSurface.container(g, x, y, w, h, radius);
        GlassSurface.overlayDimLayer(g, x, y, w, h, radius, 0);
        MaterialSurface.parent(g, x, y, w, h, radius, MaterialSurface.frameInset(radius));

        int text = ThemeManager.color(ThemeToken.ON_SURFACE);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        String title = shown.isEmpty() ? "Players" : "Players" + MemoryText.SEPARATOR + shown.size() + " in range";
        g.text(font, MemoryText.fitParts(font, title, w - 2 * PAD), x + PAD, y + PAD, text, false);
        int nameW = w - 2 * PAD - 3 * ACTION_W - 3 * GAP;
        if (rows.isEmpty()) {
            g.text(font, MemoryText.fitParts(font, "No other players are in range here", w - 2 * PAD),
                    x + PAD, y + PAD + TITLE_H + GAP + (ROW_H - 8) / 2, secondary, false);
        }
        for (Row r : rows) {
            g.text(font, MemoryText.fitParts(font, r.name(), nameW), x + PAD, r.top() + (ROW_H - 8) / 2, text, false);
        }
        super.extractRenderState(g, mouseX, mouseY, delta);
    }

    /** The panel's height plus its gap to the bottom edge, so toasts sit above it. */
    int reservedHeight(int screenH) {
        return Math.max(0, screenH - y);
    }

    @Override
    public void onClose() {
        NativeUi.setScreen(minecraft, MemoryViewer.watching() ? parent : null);
    }
}
