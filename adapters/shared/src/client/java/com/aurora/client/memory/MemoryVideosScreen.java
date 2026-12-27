package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.TooltipPresenter;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** The recording directory stays local. A pasted folder is forgotten when this browser closes. */
final class MemoryVideosScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int PAD = 12, GAP = 5, ROW = 22;
    private final Screen parent;
    private List<MemoryVideos.Entry> files = List.of();
    private int x, y, w, h, page, perPage, request;
    private String problem, directory;
    private boolean loaded, busy;

    MemoryVideosScreen(Screen parent) {
        super(Component.literal("Memory videos"));
        this.parent = parent;
        directory = obsDirectory();
    }

    private static String obsDirectory() {
        return MemoryObs.connection.client() == null ? "" : MemoryObs.connection.client().directory();
    }

    @Override public boolean parentGlassOnly() { return true; }

    private ButtonWidget button(int left, int top, int width, String label, String hint, Runnable action) {
        return addRenderableWidget(ButtonWidget.semantic(left, top, width, ROW, Component.literal(label), hint, action));
    }

    @Override protected void init() {
        if (!loaded && !busy) scan(directory);
        w = Math.min(480, width - 8);
        int capacity = Math.clamp((height - 8 - 2 * PAD - 3 * (ROW + GAP)) / (ROW + GAP), 1, 10);
        perPage = Math.min(capacity, Math.max(2, files.size()));
        h = 2 * PAD + (perPage + 3) * (ROW + GAP) - GAP;
        x = (width - w) / 2;
        y = (height - h) / 2;
        int left = x + PAD, inner = w - 2 * PAD, top = y + PAD;
        button(left + inner - 54, top, 54, "Done", "Return to OBS controls.", this::onClose)
                .primary(true).glassStyle(Button.GlassStyle.STAINED);
        top += ROW + GAP;
        int third = (inner - 2 * GAP) / 3;
        var obs = button(left, top, third, "OBS", "Load the recording directory reported by OBS.",
                () -> scan(obsDirectory()));
        obs.active = !obsDirectory().isBlank();
        var exports = button(left + third + GAP, top, third, "Exports", "Browse Memory video exports.", () -> scan(""));
        if (directory.isEmpty()) exports.primary(true).glassStyle(Button.GlassStyle.STAINED);
        else if (directory.equals(obsDirectory())) obs.primary(true).glassStyle(Button.GlassStyle.STAINED);
        button(left + 2 * (third + GAP), top, inner - 2 * (third + GAP), "Paste folder",
                "Copy a local folder path to browse recordings even when OBS is closed.", this::paste);
        int pages = Math.max(1, (files.size() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        for (int i = page * perPage; i < Math.min(files.size(), (page + 1) * perPage); i++) {
            var entry = files.get(i);
            String name = AuroraConfig.get().streamerModeEnabled ? "Video " + (i + 1) : entry.path().getFileName().toString();
            top += ROW + GAP;
            button(left, top, inner, name, "Play in Memory  /  " + MemoryLibrary.formatSize(entry.size()),
                    () -> play(entry.path())).active = !busy;
        }
        int bottom = y + h - PAD - ROW;
        button(left, bottom, 60, "Back", "Previous page.", () -> { page--; rebuildWidgets(); }).active = page > 0;
        button(left + inner - 60, bottom, 60, "Next", "Next page.", () -> { page++; rebuildWidgets(); }).active = page + 1 < pages;
    }

    private void paste() {
        String path = minecraft.keyboardHandler.getClipboard().strip();
        if (path.startsWith("\"") && path.endsWith("\"") && path.length() > 1) path = path.substring(1, path.length() - 1);
        if (!path.isBlank()) scan(path);
        else MemoryNotices.record("Copy a local folder path first");
    }

    private void scan(String folder) {
        int current = ++request;
        directory = folder;
        busy = true;
        problem = null;
        files = List.of();
        page = 0;
        boolean refresh = loaded;
        loaded = true;
        if (refresh) rebuildWidgets();
        CompletableFuture.supplyAsync(() -> {
            try {
                return MemoryVideos.scan(folder.isEmpty() ? MemoryExport.directory() : Path.of(folder));
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, MemoryRecorder.IO_WORKER).whenCompleteAsync((list, failure) -> {
            if (current != request || NativeUi.screen(minecraft) != this) return;
            busy = false;
            if (list != null) files = list;
            else problem = folder.isEmpty() ? "No exports yet" : "Choose an accessible local folder";
            rebuildWidgets();
        }, minecraft);
    }

    private void play(Path file) {
        if (busy) return;
        int current = ++request;
        busy = true;
        CompletableFuture.supplyAsync(MemoryFfmpeg::find, MemoryRecorder.IO_WORKER).whenCompleteAsync((found, failure) -> {
            if (current != request || NativeUi.screen(minecraft) != this) return;
            busy = false;
            if (failure != null) MemoryNotices.record("Could not check FFmpeg");
            else if (found == null) MemoryFfmpeg.openConsent(minecraft, this, () -> {
                if (NativeUi.screen(minecraft) == this && request == current) play(file);
            });
            else NativeUi.setScreen(minecraft, new MemoryVideoScreen(this, found.executable(), file));
        }, minecraft);
    }

    @Override public void removed() {
        super.removed();
        if (busy) { request++; busy = false; loaded = false; }
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);
        int ink = MaterialSurface.color(ThemeToken.ON_SURFACE);
        g.text(font, title, x + PAD, AuroraFontRenderer.textY(font, y + PAD, ROW), ink, false);
        if (files.isEmpty()) {
            String prompt = busy ? "Loading videos..." : problem == null ? "No videos in this folder" : problem;
            centered(g, prompt, y + h / 2 + GAP / 2, w - 2 * PAD, ink);
        }
        String source = directory.isEmpty() ? "Exports" : directory.equals(obsDirectory()) ? "OBS" : "Folder";
        centered(g, source + "  " + (page + 1) + " / " + Math.max(1, (files.size() + perPage - 1) / perPage),
                y + h - PAD - ROW, w - 2 * PAD - 128, ink);
        super.extractRenderState(g, mx, my, delta);
        TooltipPresenter.draw(g, 0, 0, width, height);
    }

    private void centered(GuiGraphicsExtractor g, String text, int top, int room, int ink) {
        String fitted = AuroraFontRenderer.ellipsize(font, text, room, 1);
        g.text(font, fitted, x + (w - font.width(fitted)) / 2, AuroraFontRenderer.textY(font, top, ROW), ink, false);
    }
}
