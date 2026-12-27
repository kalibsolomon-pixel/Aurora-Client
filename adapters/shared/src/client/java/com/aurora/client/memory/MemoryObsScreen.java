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
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

/** Controls the local OBS program output. No passwords in widgets, narration, logs or profiles. */
final class MemoryObsScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int PAD = 12, BUTTON_H = 20;
    private final Screen parent;
    private final MemoryMenu menu = new MemoryMenu();
    private MemoryRows rows;
    private int x, y, w, h;
    private ObsClient.Phase phase;
    private ObsClient controlsFor;
    private String problem;
    private int savedPort;
    private final ObsConnection connection = MemoryObs.connection;

    MemoryObsScreen(Screen parent) {
        super(Component.literal("Memory / OBS Studio"));
        this.parent = parent;
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override public void tick() {
        super.tick();
        if (phase != connection.phase() || savedPort != connection.savedPort()
                || (phase == ObsClient.Phase.READY && controlsFor != connection.client())) rebuildWidgets();
    }

    @Override protected void init() {
        menu.close();
        w = Math.min(348, width - 8);
        x = (width - w) / 2;
        phase = connection.phase();
        savedPort = connection.savedPort();
        rows = new MemoryRows(font, menu, x + PAD, w - 2 * PAD + MemoryRows.SCROLLBAR, this::addRenderableWidget);
        controlsFor = connection.client();
        if (phase == ObsClient.Phase.READY) controls(controlsFor);
        else if (phase == ObsClient.Phase.CONNECTING) {
            rows.link("Local connection", "Cancel the connection attempt.", () -> "Cancel", MemoryObs::disconnect, () -> true);
        } else setup();

        if (savedPort != 0) {
            rows.link("Auto-connect on port " + savedPort, "Remove the password from your system password store and stop automatic connections.",
                    () -> "Forget", () -> { problem = null; connection.forget(); }, () -> !connection.updating());
        }
        var cfg = AuroraConfig.get();
        rows.toggle("Start OBS with Minecraft", "Launch OBS minimized next time you start Minecraft. Recording stays manual.",
                () -> cfg.memoryStartObs, () -> { cfg.memoryStartObs = !cfg.memoryStartObs; AuroraConfig.save(); });
        rows.toggle("Start Replay Buffer on connect",
                "On each new connection, start buffering the live scene and audio. Enable Replay Buffer in OBS Settings > Output first.",
                () -> cfg.memoryObsStartReplayBuffer, () -> {
                    cfg.memoryObsStartReplayBuffer = !cfg.memoryObsStartReplayBuffer;
                    AuroraConfig.save();
                });
        int head = PAD + font.lineHeight + 8, foot = 10 + BUTTON_H + PAD;
        int body = Math.min(rows.fullHeight(), height - 8 - head - foot);
        h = head + body + foot;
        y = (height - h) / 2;
        rows.place(y + head, body, 0);
        addRenderableWidget(ButtonWidget.semantic(x + PAD, y + h - PAD - BUTTON_H, 62, BUTTON_H,
                Component.literal("Videos"), "Watch OBS recordings and Memory exports in Minecraft.",
                () -> NativeUi.setScreen(minecraft, new MemoryVideosScreen(this))));
        addRenderableWidget(ButtonWidget.semantic(x + w - PAD - 60, y + h - PAD - BUTTON_H, 60, BUTTON_H,
                Component.literal("Done"), "Keep the current connection.", this::onClose)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
    }

    private void setup() {
        rows.link(savedPort == 0 ? "1. OBS Studio 28+" : "OBS Studio", "Open a standard OBS installation in the system tray.",
                () -> "Launch OBS", () -> { problem = null; MemoryObs.launch(); }, () -> true);
        if (savedPort != 0) {
            rows.link("Saved port " + savedPort, "Use the saved password. To change it, choose Forget first.",
                    () -> "Reconnect", () -> { problem = null; connection.reconnect(); }, () -> !connection.updating());
        } else {
            rows.heading("2. Tools > WebSocket Server Settings > Enable.");
            rows.heading("3. Copy the password from Show Connect Info.");
        }
        var port = new EditBox(font, 0, 0, 56, MemoryRows.ROW, Component.literal("WebSocket port"));
        port.setMaxLength(5);
        port.setValue(MemoryObs.port);
        port.setResponder(text -> MemoryObs.port = text);
        rows.fields("WebSocket port", "", port);
        if (savedPort == 0) {
            rows.link("Auto-connect", "Save the clipboard password in your system password store after OBS accepts it. Connect when Minecraft starts.",
                    () -> "Paste & remember", () -> connect(minecraft.keyboardHandler.getClipboard(), true), () -> !connection.updating());
        }
        rows.link("Connect once", "Use the clipboard password for this session only.",
                () -> "Paste password", () -> connect(minecraft.keyboardHandler.getClipboard(), false), () -> !connection.updating());
        rows.link("Without password", "Only for OBS servers already running without a password. Authentication is recommended.",
                () -> "Connect", () -> connect("", false), () -> !connection.updating());
        rows.heading("Check the scene and audio in OBS before recording.");
        if (MemoryObs.target != MemoryObs.Target.REPLAY) {
            rows.link("Memory keys", "Stop trying OBS and use the replay controls again.",
                    () -> "Reset to Replay", () -> { MemoryObs.disconnect(); rebuildWidgets(); }, () -> true);
        }
    }

    private void connect(String password, boolean remember) {
        int port;
        try { port = Integer.parseInt(MemoryObs.port); }
        catch (NumberFormatException error) { port = 0; }
        if (port < 1 || port > 65535) { problem = "Use port 1 to 65535"; return; }
        if ((remember && password.isEmpty()) || password.length() > 1024 || password.contains("\n") || password.contains("\r")) {
            problem = "Copy only the OBS password";
            return;
        }
        problem = null;
        connection.paste(port, password, remember);
        rebuildWidgets();
    }

    private void controls(ObsClient obs) {
        rows.heading("OBS records the live scene and its audio mix.");
        rows.link("Recording", "Start or stop recording the current OBS output.",
                () -> obs.stopping() ? "Finishing..." : obs.recording().active() ? "Stop and save" : "Start recording",
                () -> obs.record(!obs.recording().active()), () -> !obs.stopping());
        rows.link("Pause recording", "Pause or resume an active OBS recording.",
                () -> obs.recording().paused() ? "Resume" : "Pause",
                () -> obs.pause(!obs.recording().paused()), () -> obs.recording().active() && !obs.stopping());
        rows.toggle("Replay Buffer", "Set the video length and enable Replay Buffer in OBS Settings > Output first.",
                obs::buffering, () -> obs.buffer(!obs.buffering()));
        rows.link("Video clip", "Save the last seconds of video using the OBS buffer length.",
                () -> "Save clip", obs::save, obs::buffering);
        if (!AuroraConfig.get().streamerModeEnabled) {
            rows.choice("Live scene", "Changes the program scene, including on a live stream.", obs::scene, () -> {
                var items = new ArrayList<MemoryMenu.Item>();
                for (String scene : obs.scenes()) items.add(new MemoryMenu.Item(scene,
                        scene.equals(obs.scene()), () -> obs.select(scene)));
                return items;
            });
        }
        rows.link("OBS Mic/Aux", "Changes the primary OBS microphone for recording and streaming. Memory voice tracks are separate.",
                () -> obs.muted() == null ? "Unavailable" : obs.muted() ? "Unmute" : "Mute",
                obs::mute, () -> obs.muted() != null);
        rows.heading("Memory keys for this session");
        rows.choice("Clip, record, pause", "Choose which outputs your keys control. Replay capture requires Memory to be enabled.",
                () -> MemoryObs.target.label, () -> {
                    var items = new ArrayList<MemoryMenu.Item>();
                    for (var target : MemoryObs.Target.values()) items.add(new MemoryMenu.Item(target.label,
                            target == MemoryObs.target, () -> MemoryObs.target = target));
                    return items;
                });
        rows.link("OBS folder", "Open the local recording folder in your file manager.",
                () -> "Open folder", () -> folder(obs.directory()), () -> !obs.directory().isBlank());
        rows.link("Connection", "Disconnect for this session and return keys to Replay. OBS keeps recording until stopped.",
                () -> "Disconnect", MemoryObs::disconnect, () -> true);
    }

    private void folder(String directory) {
        CompletableFuture.supplyAsync(() -> {
            Path path = Path.of(directory);
            return path.isAbsolute() && !directory.replace('\\', '/').startsWith("//")
                    && Files.isDirectory(path) ? path : null;
        }, MemoryRecorder.IO_WORKER).whenCompleteAsync((path, error) -> {
            if (NativeUi.screen(minecraft) != this) return;
            if (path == null) MemoryNotices.record("OBS folder unavailable");
            else NativeUi.openPath(path);
        }, minecraft);
    }

    private String status() {
        if (problem != null) return problem;
        if (!MemoryObs.online()) return connection.status();
        var obs = connection.client();
        var rec = obs.recording();
        if (!rec.active()) return connection.status();
        if (obs.stopping()) return "Finishing recording...";
        return (rec.paused() ? "Paused " : "Recording ") + MemoryNotices.elapsed(rec.elapsedMs());
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);
        g.text(font, title, x + PAD, y + PAD, MaterialSurface.color(ThemeToken.ON_SURFACE), false);
        rows.render(g);
        g.text(font, AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, status(), w - 2 * PAD - 138)),
                x + PAD + 70, AuroraFontRenderer.captionTextY(font, y + h - PAD - BUTTON_H, BUTTON_H),
                MaterialSurface.color(ThemeToken.ON_SURFACE), false);
        int mx = menu.isOpen() ? -1 : mouseX, my = menu.isOpen() ? -1 : mouseY;
        super.extractRenderState(g, mx, my, delta);
        TooltipPresenter.draw(g, 0, 0, width, height);
        menu.render(g, font, mouseX, mouseY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        return menu.mouseScrolled(vertical) || vertical != 0 && rows.contains(mouseX, mouseY) && rows.scroll(vertical)
                || super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return menu.mouseClicked(event.x(), event.y()) || super.mouseClicked(event, doubleClick);
    }

    @Override public boolean keyPressed(KeyEvent event) { return menu.keyPressed(event) || super.keyPressed(event); }
}
