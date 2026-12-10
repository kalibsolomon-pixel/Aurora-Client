package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.screen.FeatureIcons;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.screen.ManagerListScreen;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassEditBox;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.render.blur.BlurPanelRenderer;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Memory's library (ADR 0012): every clip and recording, newest first, with
 * its kind, length, markers, date, size and server. Click a name to rename
 * it; Watch plays it (asking first inside a world); Delete asks once more on
 * the same button before removing the file.
 */
public final class MemoryLibraryScreen extends ManagerListScreen<MemoryClips.Entry> {
    private static final int ROW_H = 34;
    private static final int ROW_INSET = 10;
    private static final int GAP = 6;
    private static final int BTN_WATCH_W = 54;
    private static final int BTN_DELETE_W = 58;
    private static final long CONFIRM_MS = 3_000;
    private static final Component SURE = Component.literal("Sure?");
    private static final Component DELETE = Component.literal("Delete");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH);

    private final Map<MemoryClips.Entry, Button> watchButtons = new HashMap<>();
    private final Map<MemoryClips.Entry, Button> deleteButtons = new HashMap<>();
    private final Map<MemoryClips.Entry, SemanticActionControl> watchControls = new HashMap<>();
    private final Map<MemoryClips.Entry, SemanticActionControl> deleteControls = new HashMap<>();
    private volatile List<MemoryClips.Entry> rows = List.of();
    private boolean loaded;
    private Path confirmingDelete;
    private long confirmUntil;

    public MemoryLibraryScreen(Screen parent) {
        super(Component.literal("Memories"), parent);
        reload();
    }

    private void reload() {
        CompletableFuture.supplyAsync(MemoryClips::list, MemoryRecorder.WORKER).thenAcceptAsync(list -> {
            rows = list;
            loaded = true;
            nameFitCache.clear();
        }, net.minecraft.client.Minecraft.getInstance());
    }

    private int nameWidth() { return Math.max(48, listWidth() - 2 * ROW_INSET - BTN_WATCH_W - BTN_DELETE_W - 2 * GAP); }
    private int watchDx() { return ROW_INSET + nameWidth() + GAP; }
    private int deleteDx() { return watchDx() + BTN_WATCH_W + GAP; }

    @Override protected int listWidth() { return frameListWidth(); }
    @Override protected int rowHeight() { return ROW_H; }
    @Override protected int rowGap() { return 6; }
    @Override protected int nameColumnWidth() { return nameWidth(); }
    @Override protected int editorFieldX(int listX) { return listX + ROW_INSET; }
    @Override protected String rowLayoutId(MemoryClips.Entry row) { return "memory/" + row.file().getFileName(); }
    @Override protected List<MemoryClips.Entry> currentRows() { return rows; }
    @Override protected String headerTitle() { return "Memories"; }

    @Override protected Component emptyMessage() {
        return Component.literal(loaded ? "No clips or recordings yet" : "Loading…");
    }

    @Override protected com.aurora.client.ui.component.ListStateView.Spec emptyStateSpec() {
        if (!loaded) return com.aurora.client.ui.component.ListStateView.loading("clips");
        return com.aurora.client.ui.component.ListStateView.empty(FeatureIcons.get("memory"), "No clips or recordings yet",
                "Bind Save Clip or Record in Memory's settings");
    }

    @Override protected ButtonWidget createToolbarActionBtn() {
        return ButtonWidget.semantic(16, 16, 160, 22, Component.literal("Folder"),
                "Opens the folder your clips and recordings are in.", () -> {
                    Path folder = MemoryClips.directory();
                    try { java.nio.file.Files.createDirectories(folder); } catch (java.io.IOException ignored) { }
                    NativeUi.openPath(folder);
                }).glassBackground(true).theming(Button.Theming.OUTLINED).icon(IconCatalog.glyph("folder_open"));
    }

    // ---- Rows ----

    @Override
    protected void reconcileRowCaches(List<MemoryClips.Entry> all) {
        Set<MemoryClips.Entry> live = new HashSet<>(all);
        boolean changed = watchButtons.keySet().retainAll(live);
        changed |= deleteButtons.keySet().retainAll(live);
        drop(watchControls, live);
        drop(deleteControls, live);
        if (changed) nameFitCache.clear();
    }

    private void drop(Map<MemoryClips.Entry, SemanticActionControl> controls, Set<MemoryClips.Entry> live) {
        for (var it = controls.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (!live.contains(entry.getKey())) {
                unregisterSemanticControl(entry.getValue());
                it.remove();
            }
        }
    }

    @Override
    protected void paintRowGlassPass(GuiGraphicsExtractor ctx, int x, int y, int w, MemoryClips.Entry row) {
        paintTemplatedRowSurface(ctx, x, y,
                () -> {
                    paintRowShadow(ctx, x, y, w);
                    rowGlassDrawn.put(row, MaterialSurface.unified()
                            ? GlassSurface.card(ctx, x, y, w, ROW_H, AuroraTheme.RADIUS_SMALL)
                            : GlassSurface.control(ctx, x, y, w, ROW_H, AuroraTheme.RADIUS_SMALL, BlurPanelRenderer.Priority.ROW));
                },
                () -> {
                    int bh = com.aurora.client.ui.util.UiDensity.FIELD_H;
                    int by = y + (ROW_H - bh) / 2;
                    boolean visible = y + ROW_H > listClipTop() && y < listClipBottom();
                    Button watch = watchButton(row);
                    watch.layout(x + watchDx(), by, BTN_WATCH_W, bh);
                    watchControl(row).setBounds(x + watchDx(), by, BTN_WATCH_W, bh);
                    watchControl(row).setAvailable(visible);
                    watch.renderGlassPass(ctx, x + watchDx(), by, BTN_WATCH_W, bh);
                    Button delete = deleteButton(row);
                    delete.layout(x + deleteDx(), by, BTN_DELETE_W, bh);
                    deleteControl(row).setBounds(x + deleteDx(), by, BTN_DELETE_W, bh);
                    deleteControl(row).setAvailable(visible);
                    delete.renderGlassPass(ctx, x + deleteDx(), by, BTN_DELETE_W, bh);
                },
                () -> rowGlassDrawn.getOrDefault(row, false));
    }

    @Override
    protected void paintRow(GuiGraphicsExtractor ctx, int x, int y, int w, MemoryClips.Entry row, int index, int mouseX, int mouseY) {
        if (MaterialSurface.unified() || !rowGlassDrawn.getOrDefault(row, false)) paintFlatRow(ctx, x, y, w);
        if (!editing(row)) {
            ctx.text(font, fitName(row.name()), x + ROW_INSET, y + 6, ThemeManager.color(ThemeToken.ON_BACKGROUND), false);
        }
        String details = fitDetails(details(row), nameWidth());
        boolean otherVersion = row.meta().protocolVersion() != SharedConstants.getCurrentVersion().protocolVersion();
        ctx.text(font, details, x + ROW_INSET, y + 19, otherVersion
                ? ThemeManager.color(ThemeToken.SEMANTIC_WARNING)
                : ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND), 0x88), false);

        int bh = com.aurora.client.ui.util.UiDensity.FIELD_H;
        int by = y + (ROW_H - bh) / 2;
        Button watch = watchButton(row);
        watch.layout(x + watchDx(), by, BTN_WATCH_W, bh);
        sync(watchControl(row), x + watchDx(), BTN_WATCH_W, y, mouseX, mouseY);
        watch.focused(watchControl(row).isFocused());
        watch.render(ctx, x + watchDx(), by, BTN_WATCH_W, bh, mouseX, mouseY);
        Button delete = deleteButton(row);
        delete.label(confirming(row) ? SURE : DELETE);
        delete.layout(x + deleteDx(), by, BTN_DELETE_W, bh);
        sync(deleteControl(row), x + deleteDx(), BTN_DELETE_W, y, mouseX, mouseY);
        delete.focused(deleteControl(row).isFocused());
        delete.render(ctx, x + deleteDx(), by, BTN_DELETE_W, bh, mouseX, mouseY);
    }

    private static final String SEPARATOR = " · ";

    /** Whole details from the left while they fit; never a cut word (overflow rule), a bounded ellipsis at worst. */
    private String fitDetails(String all, int width) {
        String fitted = nameFitCache.get("details:" + width + ":" + all);
        if (fitted != null) return fitted;
        String[] parts = all.split(java.util.regex.Pattern.quote(SEPARATOR));
        StringBuilder b = new StringBuilder();
        for (String part : parts) {
            String next = b.isEmpty() ? part : b + SEPARATOR + part;
            if (font.width(next) > width) break;
            b.setLength(0);
            b.append(next);
        }
        fitted = b.isEmpty() ? com.aurora.client.ui.util.AuroraFontRenderer.ellipsize(font, parts[0], width, 1) : b.toString();
        nameFitCache.put("details:" + width + ":" + all, fitted);
        return fitted;
    }

    /** {@code Recording · 4:12 · 2 markers · Dec 10, 14:32 · 48 MB · server}, or the version a clip needs. */
    private static String details(MemoryClips.Entry row) {
        MemoryClipFile.Meta meta = row.meta();
        StringBuilder b = new StringBuilder(MemoryClipFile.KIND_RECORDING.equals(meta.kind()) ? "Recording" : "Clip");
        if (meta.part() > 1) b.append(" part ").append(meta.part());
        b.append(SEPARATOR).append(MemoryNotices.duration(meta.durationMs()));
        int markers = meta.markers().size();
        if (markers > 0) b.append(SEPARATOR).append(markers).append(markers == 1 ? " marker" : " markers");
        // A clip from another version says so early, so it survives fitting.
        if (meta.protocolVersion() != SharedConstants.getCurrentVersion().protocolVersion()) {
            b.append(SEPARATOR).append("needs Minecraft ").append(meta.minecraftVersion());
        }
        b.append(SEPARATOR).append(WHEN.format(meta.recordedAt().atZone(ZoneId.systemDefault())));
        b.append(SEPARATOR).append(Math.max(1, Math.round(row.bytes() / 1_048_576.0))).append(" MB");
        if (meta.server() != null) b.append(SEPARATOR).append(meta.server());
        else if (!meta.multiplayer()) b.append(SEPARATOR).append("Singleplayer");
        return b.toString();
    }

    private void sync(SemanticActionControl control, int bx, int bw, int rowY, int mouseX, int mouseY) {
        int bh = com.aurora.client.ui.util.UiDensity.FIELD_H;
        int by = rowY + (ROW_H - bh) / 2;
        control.setBounds(bx, by, bw, bh);
        control.setAvailable(rowY + ROW_H > listClipTop() && rowY < listClipBottom());
        control.updatePointer(mouseX, mouseY);
        if (mouseY >= listClipTop() && mouseY < listClipBottom()) {
            com.aurora.client.screen.setting.FeatureSetting.hoverTooltip(control, control.action().accessibleName().getString(),
                    bx, by, bw, bh, mouseX, mouseY);
        }
    }

    @Override
    protected void prepareRowFocus(MemoryClips.Entry row, int x, int y, int width) {
        int bh = com.aurora.client.ui.util.UiDensity.FIELD_H;
        int by = y + (ROW_H - bh) / 2;
        locateRowFocus(watchControl(row), x + watchDx(), by, BTN_WATCH_W, bh);
        locateRowFocus(deleteControl(row), x + deleteDx(), by, BTN_DELETE_W, bh);
    }

    private boolean confirming(MemoryClips.Entry row) {
        return row.file().equals(confirmingDelete) && System.currentTimeMillis() < confirmUntil;
    }

    private Button watchButton(MemoryClips.Entry row) {
        return watchButtons.computeIfAbsent(row, k -> {
            Button b = new Button("Watch", () -> {}).glassBackground(true).priority(BlurPanelRenderer.Priority.DETAIL);
            SemanticActionControl control = new SemanticActionControl(SemanticAction.button(
                    Component.literal("Watch " + k.name()),
                    () -> Component.literal("Plays this clip with a timeline and a free camera."),
                    Component::empty,
                    () -> true,
                    () -> {
                        commitEditors();
                        MemoryViewer.watch(minecraft, this, k.file());
                    }),
                    MinecraftSemanticFeedback.INSTANCE, b::triggerPressAnimation, SemanticActionControl.PointerRouting.MANUAL);
            watchControls.put(k, control);
            registerSemanticControl(control);
            return b;
        });
    }

    private SemanticActionControl watchControl(MemoryClips.Entry row) {
        watchButton(row);
        return watchControls.get(row);
    }

    private Button deleteButton(MemoryClips.Entry row) {
        return deleteButtons.computeIfAbsent(row, k -> {
            Button b = new Button("Delete", () -> {}).destructive(true);
            SemanticActionControl control = new SemanticActionControl(SemanticAction.button(
                    Component.literal("Delete " + k.name()),
                    () -> Component.literal("Deletes this file. Press again within three seconds to confirm."),
                    Component::empty,
                    () -> true,
                    () -> {
                        commitEditors();
                        if (!confirming(k)) {
                            confirmingDelete = k.file();
                            confirmUntil = System.currentTimeMillis() + CONFIRM_MS;
                            return;
                        }
                        confirmingDelete = null;
                        if (editing(k)) cancelEdit();
                        if (MemoryClips.delete(k.file())) flash("Deleted " + k.name());
                        reload();
                    }),
                    MinecraftSemanticFeedback.INSTANCE, b::triggerPressAnimation, SemanticActionControl.PointerRouting.MANUAL);
            deleteControls.put(k, control);
            registerSemanticControl(control);
            return b;
        });
    }

    private SemanticActionControl deleteControl(MemoryClips.Entry row) {
        deleteButton(row);
        return deleteControls.get(row);
    }

    // ---- Input and rename ----

    @Override
    protected boolean editorClickFirst(MouseButtonEvent event, boolean doubleClick) {
        EditBox editor = layoutRenameField();
        return editor != null && editor.mouseClicked(event, doubleClick);
    }

    @Override
    protected boolean rowClicked(double mouseX, double mouseY, com.aurora.client.ui.layout.ScreenLayout.Box box, MemoryClips.Entry row) {
        int left = com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
        SemanticActionControl watch = watchControls.get(row);
        if (watch != null && watch.activateFromPointer(mouseX, mouseY, left)) {
            setFocused(watch);
            return true;
        }
        SemanticActionControl delete = deleteControls.get(row);
        if (delete != null && delete.activateFromPointer(mouseX, mouseY, left)) return true;
        int nameLeft = editorFieldX((int) box.x());
        if (mouseX >= nameLeft && mouseX < nameLeft + nameWidth()) {
            startEditing(row, row.name());
            return true;
        }
        return false;
    }

    @Override
    protected String renameProblem(MemoryClips.Entry row, String candidate) {
        if (candidate.matches(".*[\\\\/:*?\"<>|].*") || candidate.startsWith(".") || candidate.endsWith(".")) {
            return "Names can't use \\ / : * ? \" < > | or start or end with a dot";
        }
        for (MemoryClips.Entry other : rows) {
            if (other != row && other.name().equalsIgnoreCase(candidate)) return "Another clip has that name";
        }
        return null;
    }

    @Override
    protected void applyRename(MemoryClips.Entry row, String newValue) {
        if (MemoryClips.rename(row.file(), newValue) != null) reload();
    }

    @Override protected void commitEditors() { commitEdit(); }

    @Override
    protected void paintEditorGlassPass(GuiGraphicsExtractor ctx, List<MemoryClips.Entry> rows, int listX) {
        if (layoutRenameField() == null || !renameEditorVisible()) return;
        if (nameField instanceof GlassEditBox glassField) glassField.aurora$renderGlassPass(ctx);
    }

    @Override
    protected void paintTail(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta, List<MemoryClips.Entry> rows, int listX) {
        renderToast(ctx);
        EditBox editor = layoutRenameField();
        if (editor != null && renameEditorVisible()) renderEditorClipped(ctx, editor, listX, mouseX, mouseY, delta);
    }
}
