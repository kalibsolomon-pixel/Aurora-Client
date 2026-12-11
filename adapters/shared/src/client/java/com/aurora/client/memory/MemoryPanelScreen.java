package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.MemoryFeature;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Memory from the pause menu: start, pause or stop a recording, save a clip
 * of the last few minutes, add a marker, or open the library.
 */
public final class MemoryPanelScreen extends Screen implements ThemedScreen {
    private static final int GAP = 6;
    private final Screen parent;
    private int x, y, w, h;

    public MemoryPanelScreen(Screen parent) {
        super(Component.literal("Memory"));
        this.parent = parent;
    }

    /** A Memory icon in the pause menu's top-left corner while Memory is on (vanilla toasts use the top right). */
    public static void register() {
        net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof net.minecraft.client.gui.screens.PauseScreen) || !AuroraConfig.get().memoryEnabled) return;
            int size = 20;
            net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen).add(
                    com.aurora.client.ui.component.IconButton.glyph(8, 8, size, Component.literal("Memory"),
                            () -> com.aurora.client.screen.IconCatalog.glyph("video_library"),
                            () -> NativeUi.setScreen(client, new MemoryPanelScreen(screen))));
        });
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override
    protected void init() {
        var frame = UiDensity.window(width, height);
        w = frame.width(); h = frame.height(); x = frame.x(); y = frame.y();
        // Buttons are boxes: they sit on the frame edge, where the header's Done ends; the title and
        // status text keep the title column (polish sweep 2026-12-11).
        int edge = UiDensity.FRAME_EDGE;
        int inner = w - 2 * edge;
        int bh = UiDensity.HEADER_BUTTON_H;
        int top = y + UiDensity.HEADER + 8 + 2 * 11 + 10;
        boolean recording = MemoryRecording.active();
        boolean enabled = AuroraConfig.get().memoryEnabled;

        int half = (inner - GAP) / 2;
        ButtonWidget record = addRenderableWidget(ButtonWidget.semantic(x + edge, top, half, bh,
                Component.literal(recording ? "Stop Recording" : "Start Recording"),
                recording ? "Stops the recording and saves it." : "Records from now until you stop, written to disk as you play.",
                () -> { MemoryRecording.toggle(minecraft); rebuildWidgets(); })
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
        record.active = enabled;
        ButtonWidget pause = addRenderableWidget(ButtonWidget.semantic(x + edge + half + GAP, top, inner - half - GAP, bh,
                Component.literal(MemoryRecording.paused() ? "Resume Recording" : "Pause Recording"),
                "Pauses the recording; playback skips the paused stretch.",
                () -> { MemoryRecording.togglePause(); rebuildWidgets(); }));
        pause.active = recording;

        int third = (inner - 2 * GAP) / 3;
        int row2 = top + bh + GAP;
        ButtonWidget clip = addRenderableWidget(ButtonWidget.semantic(x + edge, row2, third, bh,
                Component.literal("Save Clip"), "Saves the last Clip Length of play as a clip.",
                () -> MemoryFeature.saveClip(minecraft)));
        clip.active = enabled;
        ButtonWidget marker = addRenderableWidget(ButtonWidget.semantic(x + edge + third + GAP, row2, third, bh,
                Component.literal("Add Marker"), "Marks this moment, so you can find it on the timeline.",
                MemoryFeature::addMarker));
        marker.active = enabled;
        addRenderableWidget(ButtonWidget.semantic(x + edge + 2 * (third + GAP), row2, inner - 2 * (third + GAP), bh,
                Component.literal("Library"), "Browse, watch, rename and delete your clips and recordings.",
                () -> NativeUi.setScreen(minecraft, new MemoryLibraryScreen(this))));

        // Done sits in the header and carries the accent, as on every Aurora window.
        addRenderableWidget(ButtonWidget.semantic(x + w - UiDensity.FRAME_EDGE - UiDensity.HEADER_BUTTON_W,
                y + UiDensity.headerTop(bh), UiDensity.HEADER_BUTTON_W, bh,
                Component.literal("Done"), "Back to the game menu.", this::onClose)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
    }

    @Override
    public void tick() {
        super.tick();
        // Kicked or disconnected while the panel was open.
        if (minecraft != null && minecraft.level == null) onClose();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = AuroraTheme.RADIUS;
        int edge = UiDensity.TITLE_X;
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);
        g.text(font, AuroraFontRenderer.role(title.getString(), AuroraFontRenderer.Role.TITLE), x + edge,
                AuroraFontRenderer.roleTextY(font, y + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                ThemeManager.color(ThemeToken.ON_SURFACE), false);
        int lineY = y + UiDensity.HEADER + 8;
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        g.text(font, status(), x + edge, lineY, ThemeManager.color(ThemeToken.ON_SURFACE), false);
        // The clip length is a caption (§4.1) under the recording state.
        g.text(font, AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, clipStatus(), w - 2 * edge)),
                x + edge, AuroraFontRenderer.captionY(font, lineY + 11, -1), secondary, false);
        super.extractRenderState(g, mx, my, delta);
    }

    private static String status() {
        if (!AuroraConfig.get().memoryEnabled) return "Memory is off. Turn it on in Aurora's settings.";
        if (MemoryRecording.paused()) return "Recording paused at " + MemoryNotices.duration(MemoryRecording.elapsedMs());
        if (MemoryRecording.active()) return "Recording · " + MemoryNotices.duration(MemoryRecording.elapsedMs());
        return "Not recording";
    }

    private static String clipStatus() {
        if (!AuroraConfig.get().memoryEnabled) return "";
        if (MemoryRecorder.waitingForNextSession()) return "Clips start with the next world you join.";
        return "Save Clip keeps the last " + MemoryNotices.duration(AuroraConfig.get().memoryLengthSeconds * 1000L) + ".";
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }

    @Override public boolean isPauseScreen() { return true; }
}
