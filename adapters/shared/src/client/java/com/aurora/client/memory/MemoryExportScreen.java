package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.MemorySettings;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.TooltipPresenter;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Everything about an export in one window (ADR 0012): what to render and how
 * on the left, how it sounds and what is queued on the right, and what it
 * comes to along the bottom. Choices are kept in the config as they are made;
 * the ones the container, this computer or the clip can't do say so.
 */
public final class MemoryExportScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int PAD = 10, BUTTON_H = 18, COLUMN_GAP = 10;
    private static final int[] BITRATES = {10_000, 20_000, 40_000, 80_000};

    private final MemoryViewerScreen parent;
    private final MemoryViewer.Session session;
    private final MemoryMenu menu = new MemoryMenu();
    private final List<MemoryRows> columns = new ArrayList<>();
    private final int[] scroll = new int[2];
    private int x, y, w, h;
    /** The range as typed; one undo step when it is used, not one per digit. */
    private long in, out;
    private boolean probing;
    private String probeError;
    /** The boxes holding something that isn't a number in range. */
    private final java.util.Set<EditBox> wrong = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private ButtonWidget start, queue;
    private String summary = "", detail = "", visuals = "", sound = "";
    private boolean encoding;
    private EditBox rangeStart, rangeEnd;

    public MemoryExportScreen(MemoryViewerScreen parent) {
        super(Component.literal("Export Video"));
        this.parent = parent;
        session = MemoryViewer.session();
        if (session != null) {
            in = session.edits.inMs;
            out = session.edits.outMs;
        }
    }

    @Override public boolean parentGlassOnly() { return true; }
    @Override public boolean isPauseScreen() { return false; }

    private Runnable save(Runnable change) {
        return () -> {
            change.run();
            AuroraConfig.save();
            rebuildWidgets();
        };
    }

    /** What FFmpeg on this computer can write, or null until it has been asked. */
    private MemoryFfmpegPlan.ProbeResult probe() {
        var found = MemoryFfmpeg.find();
        if (found == null) return null;
        var probe = MemoryFfmpeg.cachedProbe(found);
        if (probe == null && !probing && probeError == null) {
            probing = true;
            MemoryFfmpeg.probeAsync(found, minecraft, ignored -> probed(null), this::probed);
        }
        return probe;
    }

    private void probed(String error) {
        probing = false;
        probeError = error;
        if (minecraft != null && NativeUi.screen(minecraft) == this && !(getFocused() instanceof EditBox)) rebuildWidgets();
        else summarize();
    }

    @Override
    protected void init() {
        if (session == null || MemoryViewer.session() != session) {
            onClose();
            return;
        }
        menu.close();
        wrong.clear();
        for (int i = 0; i < columns.size(); i++) scroll[i] = columns.get(i).first();
        columns.clear();
        w = Math.min(430, width - 8);
        boolean two = w >= 340;
        x = (width - w) / 2;
        int inner = w - 2 * PAD;
        int column = two ? (inner - COLUMN_GAP) / 2 : inner;
        var video = new MemoryRows(font, menu, x + PAD, column + 3, this::addRenderableWidget);
        columns.add(video);
        var cfg = AuroraConfig.get();
        var settings = MemorySettings.export(cfg);
        var probe = probe();
        video(video, cfg, settings, probe);
        var audio = video;
        if (two) {
            audio = new MemoryRows(font, menu, x + PAD + column + COLUMN_GAP, column + 3, this::addRenderableWidget);
            columns.add(audio);
        }
        audio(audio, cfg, settings);
        queued(audio);
        int head = PAD + font.lineHeight + 4, foot = 4 * AuroraFontRenderer.captionLineHeight(font) + 14 + BUTTON_H + PAD;
        int full = 0;
        for (MemoryRows rows : columns) full = Math.max(full, rows.fullHeight());
        int body = Math.min(full, height - 8 - head - foot);
        h = head + body + foot;
        y = (height - h) / 2;
        int bottom = y + h - PAD - BUTTON_H;
        for (int i = 0; i < columns.size(); i++) columns.get(i).place(y + head, body, scroll[i]);

        boolean roomy = inner >= font.width("Start Export") + font.width("Add to Queue") + 96 + 4 * (Button.ICON_EM + Button.ICON_GAP);
        int icon = 10 + 2 * (Button.ICON_EM + Button.ICON_GAP);
        int startW = font.width("Start Export") + (roomy ? icon : 20), queueW = font.width("Add to Queue") + (roomy ? icon : 20);
        if (startW + queueW + 76 > inner) startW = queueW = (inner - 76) / 2;
        int right = x + w - PAD - startW;
        start = addRenderableWidget(button("Start Export", "Renders the video now. Recording pauses are skipped. Esc cancels.", right, bottom, startW, () -> {
            applyRange();
            MemoryExport.start(minecraft);
        }).glassStyle(Button.GlassStyle.STAINED).primary(true));
        if (roomy) start.icon(IconCatalog.glyph("movie"));
        right -= 4 + queueW;
        queue = addRenderableWidget(button("Add to Queue", "Keeps this export for later, with the clip's range, camera and edits as they are now.", right, bottom, queueW, () -> {
            applyRange();
            session.queue.add(MemorySettings.export(AuroraConfig.get()));
            rebuildWidgets();
        }));
        if (roomy) queue.icon(IconCatalog.glyph("playlist_add"));
        addRenderableWidget(button("Review visuals", "Inspect the playhead and change subjects, nametags or chat. Streamer Mode can leave identifying details.",
                x + PAD + 48, bottom, 20, () -> {
                    applyRange();
                    NativeUi.setScreen(minecraft, MemoryViewerScreen.onTab("visuals"));
                }).iconOnly(IconCatalog.glyph("visibility")));
        addRenderableWidget(button("Back", "Back to the editor.", x + PAD, bottom, 20, this::onClose).iconOnly(IconCatalog.glyph("arrow_back")));
        addRenderableWidget(button("Exports Folder", "Opens the folder with your saved videos and pictures.", x + PAD + 24, bottom, 20,
                () -> MemoryClips.openFolder(this, MemoryExport.directory(), () -> MemoryNotices.record("Couldn’t open the exports folder")))
                .iconOnly(IconCatalog.glyph("folder_open")));
        summarize();
    }

    private static ButtonWidget button(String label, String tip, int bx, int by, int bw, Runnable action) {
        var b = ButtonWidget.semantic(bx, by, bw, BUTTON_H, Component.literal(label), null, action);
        b.tooltip(Component.literal(tip));
        return b;
    }

    private static MemoryMenu.Item item(String label, boolean checked, Runnable action) { return new MemoryMenu.Item(label, checked, action); }

    // ---- Video ----

    private void video(MemoryRows rows, AuroraConfig cfg, MemoryExportSettings set, MemoryFfmpegPlan.ProbeResult probe) {
        var format = set.format();
        rows.heading("Video");
        rows.choice("Format", "The kind of file. MP4 plays nearly anywhere; MOV and MKV suit editing.", () -> format.label, () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            for (var f : MemoryExportPlan.Format.values()) items.add(new MemoryMenu.Item(f.label, f == format,
                    probe == null || !f.needsFfmpeg() || !probe.codecsFor(f).isEmpty(), save(() -> cfg.memoryExportFormat = f)));
            return items;
        });
        rows.choice("Resolution", "The video's size and shape. Window uses the game window's.", () -> set.resolution().label, () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            for (var r : MemoryExportPlan.Resolution.values()) items.add(item(r.label, r == set.resolution(), save(() -> cfg.memoryExportResolution = r)));
            return items;
        });
        if (set.resolution() == MemoryExportPlan.Resolution.CUSTOM) rows.fields("Size", "×",
                number("Width", Integer.toString(set.width()), 1, MemoryExportSettings.MIN_SIZE, MemoryExportSettings.MAX_SIZE, v -> cfg.memoryExportWidth = v),
                number("Height", Integer.toString(set.height()), 1, MemoryExportSettings.MIN_SIZE, MemoryExportSettings.MAX_SIZE, v -> cfg.memoryExportHeight = v));
        boolean custom = cfg.memoryExportCustomFps > 0;
        rows.choice("Frame Rate", format == MemoryExportPlan.Format.GIF ? "A GIF is saved at " + MemoryExportPlan.GIF_MAX_FPS + " fps at most."
                : "Frames in each second of video.", () -> custom ? "Custom" : set.fps() + " fps", () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            for (var r : MemoryExportPlan.FrameRate.values()) items.add(item(r.label, !custom && r.fps == set.fps(), save(() -> MemorySettings.frameRate(cfg, r.fps))));
            items.add(item("Custom", custom, save(() -> cfg.memoryExportCustomFps = set.fps())));
            return items;
        });
        if (custom) rows.fields("Fps", "", number("Frames per second", Integer.toString(set.fps()), 1, MemoryExportSettings.MIN_FPS,
                MemoryExportSettings.MAX_FPS, v -> cfg.memoryExportCustomFps = v));
        var chosen = probe == null ? null : probe.choose(format, set.codec(), set.encoder());
        var codec = codec(set, chosen);
        boolean rate = set.kbps() > 0 && codec != MemoryVideoCodec.PRORES;
        if (format.hasQuality()) {
            rows.choice("Quality", "Best to Small let the footage decide the size. Bitrate holds one rate, for upload limits.",
                    () -> rate ? "Bitrate" : set.quality().label, () -> {
                        var items = new ArrayList<MemoryMenu.Item>();
                        for (var q : MemoryExportPlan.Quality.values()) items.add(item(q.label, !rate && q == set.quality(), save(() -> {
                            cfg.memoryExportQuality = q;
                            cfg.memoryExportBitrate = 0;
                        })));
                        if (codec != MemoryVideoCodec.PRORES) for (int kbps : BITRATES)
                            items.add(item(kbps / 1000 + " Mbps", set.kbps() == kbps, save(() -> cfg.memoryExportBitrate = kbps)));
                        return items;
                    });
        }
        rangeStart = rangeEnd = null;
        if (session.reel.range() != null) {
            rows.link("Range", "The scenes chosen on the Edit page, in time order. Remove them there to type a range.",
                    () -> session.reel.count() + (session.reel.count() == 1 ? " scene" : " scenes"), () -> {}, () -> false);
        } else {
            rows.fields("Range", "–", rangeStart = time("Start", in, true), rangeEnd = time("End", out, false));
        }
        if (set.resolution().isWindow()) {
            rows.toggle("Interface", "Include recorded interface layers selected in Visuals. Turns off Smooth Edges.",
                    set::hud, save(() -> cfg.memoryExportHud = !cfg.memoryExportHud));
        } else {
            rows.link("Interface off", "Recorded interface needs Window resolution. Switch to Window to configure it.",
                    () -> "Use Window", save(() -> cfg.memoryExportResolution = MemoryExportPlan.Resolution.WINDOW), () -> true);
        }
        if (!format.needsFfmpeg()) return;
        if (MemoryFfmpeg.find() == null) {
            rows.buttons(button("Get FFmpeg", "Review source, size and destination before downloading.", 0, 0, 40,
                            () -> MemoryFfmpeg.openConsent(minecraft, this, null)),
                    button("PNG Frames", "Export pictures without FFmpeg.", 0, 0, 40,
                            save(() -> cfg.memoryExportFormat = MemoryExportPlan.Format.PNG)));
        }
        rows.link("Encoding", "Codec, hardware encoder, bitrate, motion blur and smoothing.",
                () -> encoding ? "Collapse" : "Expand", () -> { encoding = !encoding; rebuildWidgets(); }, () -> true);
        if (!encoding) return;
        if (format.hasQuality()) {
            rows.choice("Codec", "How the picture is compressed. H.264 plays nearly anywhere; H.265 and AV1 make smaller files.", () -> codec.label, () -> {
                var items = new ArrayList<MemoryMenu.Item>();
                for (var c : format.codecs) items.add(new MemoryMenu.Item(c.label, c == codec,
                        probe == null || !probe.encodersFor(c).isEmpty(), save(() -> {
                            cfg.memoryExportCodec = c;
                            cfg.memoryExportEncoder = "";
                        })));
                return items;
            });
            boolean automatic = chosen == null || !chosen.ffmpegName.equals(set.encoder());
            rows.choice("Encoder", "What does the compressing. Graphics cards are faster; the CPU is usually finer at the same size. Only the ones this computer can run are listed.",
                    () -> automatic ? "Automatic" + (chosen == null ? "" : " (" + chosen.label + ")") : chosen.label, () -> {
                        var items = new ArrayList<MemoryMenu.Item>();
                        items.add(item("Automatic", automatic, save(() -> cfg.memoryExportEncoder = "")));
                        if (probe != null) for (var e : probe.encodersFor(codec))
                            items.add(item(e.label, e == chosen && !automatic, save(() -> cfg.memoryExportEncoder = e.ffmpegName)));
                        return items;
                    });
            if (rate) rows.fields("Mbps", "", number("Bitrate in Mbps", decimal(set.kbps()), 1000, MemoryExportSettings.MIN_KBPS,
                    MemoryExportSettings.MAX_KBPS, v -> cfg.memoryExportBitrate = v));
        }
        rows.choice("Motion Blur", "Blends several rendered frames into each one, like a camera shutter. 8 frames take 8 times as long.",
                () -> blurLabel(set.blur()), () -> {
                    var items = new ArrayList<MemoryMenu.Item>();
                    for (int b : MemoryExportSettings.BLURS) items.add(new MemoryMenu.Item(blurLabel(b), b == set.blur(),
                            b == 1 || set.fps() * b <= MemoryExportSettings.MAX_CAPTURE_FPS, save(() -> cfg.memoryExportBlur = b)));
                    return items;
                });
        rows.toggle("Smooth Edges", "Render at twice the size and average down. Turn off Interface first.",
                set::smooth, save(() -> cfg.memoryExportSmooth = !cfg.memoryExportSmooth), () -> !set.hud());
    }

    private static MemoryVideoCodec codec(MemoryExportSettings set, MemoryFfmpegPlan.VideoEncoder chosen) {
        var codecs = set.format().codecs;
        return chosen != null ? chosen.codec : codecs.isEmpty() || codecs.contains(set.codec()) ? set.codec() : codecs.getFirst();
    }

    private static String blurLabel(int frames) { return frames == 1 ? "Off" : frames + " frames"; }

    private static String decimal(int kbps) {
        return kbps % 1000 == 0 ? Integer.toString(kbps / 1000) : java.math.BigDecimal.valueOf(kbps, 3).stripTrailingZeros().toPlainString();
    }

    // ---- Audio ----

    private void audio(MemoryRows rows, AuroraConfig cfg, MemoryExportSettings set) {
        rows.heading("Audio");
        if (!set.format().carriesAudio()) {
            rows.link("Silent GIF", "Use MP4 to include sound.", () -> "Use MP4",
                    save(() -> cfg.memoryExportFormat = MemoryExportPlan.Format.MP4), () -> true);
            return;
        }
        rows.toggle("Game Sounds", "Minecraft's sounds and music.", () -> cfg.memoryExportAudio, save(() -> cfg.memoryExportAudio = !cfg.memoryExportAudio));
        if (set.gameAudio()) rows.slider("Volume", "How loud the game is in the video, against the voices.",
                MemoryRows.slider(() -> cfg.memoryExportGameVolume, v -> cfg.memoryExportGameVolume = (int) v, 0, 200, 5),
                () -> cfg.memoryExportGameVolume + "%", () -> { AuroraConfig.save(); summarize(); });
        boolean mic = session.voice.has(MemoryVoice.Source.MICROPHONE), chat = session.voice.has(MemoryVoice.Source.VOICE_CHAT);
        rows.toggle("Microphone", mic ? "Your recorded microphone. Voices are silent outside 0.5× to 2× speed." : "This clip has no microphone recording. Turn it on in Memory's settings before recording.",
                () -> mic && cfg.memoryExportMicrophone, save(() -> cfg.memoryExportMicrophone = !cfg.memoryExportMicrophone), () -> mic);
        rows.toggle("Voice Chat", chat ? "Voices from Simple Voice Chat may include yours. Check permission before sharing." : "This clip has no voice chat. Turn it on in Memory's settings before recording. It needs the Simple Voice Chat mod.",
                () -> chat && cfg.memoryExportVoiceChat, save(() -> cfg.memoryExportVoiceChat = !cfg.memoryExportVoiceChat), () -> chat);
        if (mic && set.microphone()) rows.slider("Mic volume", "Also changes the volume in Edit.",
                MemoryRows.slider(() -> session.edits.microphoneVolume, v -> session.edits.microphoneVolume = (int) v,
                        0, MemoryEdits.MAX_VOLUME, 5), () -> session.edits.microphoneVolume + "%",
                () -> { MemoryViewer.editsChanged(session, "Mic volume changed"); summarize(); });
        if (chat && set.voiceChat()) rows.slider("Chat volume", "Also changes the volume in Edit.",
                MemoryRows.slider(() -> session.edits.voiceVolume, v -> session.edits.voiceVolume = (int) v,
                        0, MemoryEdits.MAX_VOLUME, 5), () -> session.edits.voiceVolume + "%",
                () -> { MemoryViewer.editsChanged(session, "Chat volume changed"); summarize(); });
        var format = set.format();
        var codec = format.audioCodec(set.audioCodec());
        if (format.audioCodecs.size() > 1) rows.choice("Codec", "How the sound is compressed. FLAC and PCM keep all of it.", () -> codec.label, () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            for (var c : format.audioCodecs) items.add(item(c.label, c == codec, save(() -> cfg.memoryExportAudioCodec = c)));
            return items;
        });
        if (codec.hasBitrate()) rows.choice("Bitrate", "More keeps more of the sound. 192 is fine for most videos.", () -> set.audioKbps() + " kbps", () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            for (int kbps : MemoryExportSettings.AUDIO_KBPS) items.add(item(kbps + " kbps", kbps == set.audioKbps(), save(() -> cfg.memoryExportAudioBitrate = kbps)));
            return items;
        });
        rows.toggle(format == MemoryExportPlan.Format.PNG ? "Separate WAVs" : "Separate Tracks", format == MemoryExportPlan.Format.PNG ? "Also saves the game, your voice and voice chat as a WAV file each."
                        : "Adds the game, your voice and voice chat as a track each after the mix, for a video editor.",
                () -> cfg.memoryExportSeparateTracks, save(() -> cfg.memoryExportSeparateTracks = !cfg.memoryExportSeparateTracks));
    }

    private void queued(MemoryRows rows) {
        var items = session.queue.items();
        if (items.isEmpty()) return;
        rows.heading("Queue");
        for (int i = 0; i < items.size(); i++) {
            int index = i;
            var item = items.get(i);
            var set = item.settings();
            var window = minecraft.getWindow();
            var size = set.output(window.getWidth(), window.getHeight(), com.aurora.client.adapter.MemoryExportPreview.maxTextureSize());
            String job = MemoryOutputSummary.video(set, size);
            String tracks = item.sound();
            rows.link((i + 1) + ". " + set.format().label, job + " · " + tracks + " · " + item.visuals(),
                    item::range, () -> menu.open(font, List.of(
                            new MemoryMenu.Item(job, false, false, () -> {}),
                            new MemoryMenu.Item(tracks, false, false, () -> {}),
                            new MemoryMenu.Item("Remove job " + (index + 1), () -> { session.queue.remove(index); rebuildWidgets(); })),
                            rows.x, y + PAD, rows.w, BUTTON_H, width, height), () -> true);
        }
        var go = button("Start Queue", "Renders every queued export, one after another, then puts the clip back as it is now.", 0, 0, 40, () -> {
            applyRange();
            session.queue.start(minecraft);
        });
        go.glassStyle(Button.GlassStyle.STAINED).primary(true);
        rows.buttons(go);
    }

    // ---- Boxes ----

    private EditBox box(String name, String value) {
        var box = new EditBox(font, 0, 0, 40, MemoryRows.ROW, Component.literal(name));
        box.setMaxLength(9);
        box.setValue(value);
        return box;
    }

    private void judge(EditBox box, boolean valid) {
        if (valid) wrong.remove(box);
        else wrong.add(box);
        box.setTextColor(MaterialSurface.color(valid ? ThemeToken.ON_SURFACE : ThemeToken.STATUS_ERROR));
        summarize();
    }

    /** A number shown divided by {@code unit}. */
    private EditBox number(String name, String value, int unit, int min, int max, IntConsumer set) {
        var box = box(name, value);
        box.setResponder(text -> {
            double parsed;
            try { parsed = Double.parseDouble(text.strip()) * unit; }
            catch (NumberFormatException e) { parsed = -1; }
            boolean valid = parsed >= min && parsed <= max;
            if (valid) {
                set.accept((int) Math.round(parsed));
                AuroraConfig.save();
            }
            judge(box, valid);
        });
        return box;
    }

    private EditBox time(String name, long recorded, boolean first) {
        var line = session.timeline;
        long shown = recorded >= 0 ? recorded : first ? line.startMs() : line.endMs();
        var box = box(name, MemoryTimelineView.inputTime(shown - line.startMs()));
        box.setResponder(text -> {
            long offset = MemoryTimelineView.parseTime(text);
            boolean valid = offset >= 0 && offset <= line.durationMs();
            if (valid) {
                if (first) in = offset == 0 ? -1 : line.startMs() + offset;
                else out = offset == line.durationMs() ? -1 : line.startMs() + offset;
            }
            judge(box, valid);
        });
        return box;
    }

    private MemoryTimeline.Range range() {
        if (session.reel.range() != null) return session.reel.range();
        if (in >= 0 && out >= 0 && out <= in) return null;
        return session.timeline.range(in, out);
    }

    private void applyRange() {
        if (MemoryViewer.session() != session || range() == null || in == session.edits.inMs && out == session.edits.outMs) return;
        session.edits.inMs = in;
        session.edits.outMs = out;
        MemoryViewer.editsChanged(session, "Range set");
    }

    // ---- What it comes to ----

    private void summarize() {
        var set = MemorySettings.export(AuroraConfig.get());
        var range = range();
        boolean ready = wrong.isEmpty() && range != null && !session.loading;
        if (rangeStart != null) {
            for (EditBox box : List.of(rangeStart, rangeEnd)) box.setTextColor(MaterialSurface.color(
                    range == null || wrong.contains(box) ? ThemeToken.STATUS_ERROR : ThemeToken.ON_SURFACE));
        }
        visuals = MemoryOutputSummary.visuals(set, session.edits);
        sound = MemoryOutputSummary.sound(set, session.edits, session.voice.has(MemoryVoice.Source.MICROPHONE),
                session.voice.has(MemoryVoice.Source.VOICE_CHAT));
        if (!wrong.isEmpty()) {
            summary = "Check " + wrong.iterator().next().getMessage().getString();
            detail = "Some of these are too large, too small or not a number.";
        } else if (range == null) {
            summary = "No footage in this range";
            detail = "The end must come after the start and include recorded footage.";
        } else {
            var plan = new MemoryExportPlan(range.inMs(), range.outMs(), set.fps(), session.playback.selectedSpeed(),
                    session.outputGaps(), session.edits.active(MemoryTrack.SPEED), set.blur());
            var window = minecraft.getWindow();
            var size = set.output(window.getWidth(), window.getHeight(), com.aurora.client.adapter.MemoryExportPreview.maxTextureSize());
            String source = session.file.getFileName().toString();
            source = MemoryLibrary.displayName(source.substring(0, source.length() - MemoryClipFile.EXTENSION.length()),
                    com.aurora.client.util.StreamerMode.hideOtherNames());
            summary = MemoryOutputSummary.video(set, size) + MemoryText.SEPARATOR
                    + MemoryTimelineView.formatPrecise(plan.videoMs()) + MemoryText.SEPARATOR + source;
            long bytes = set.estimateBytes(plan.videoMs());
            String frames = plan.frameCount() + " frames to render";
            if (set.format().needsFfmpeg() && MemoryFfmpeg.find() == null) detail = "Needs FFmpeg. Starting offers to download it.";
            else if (set.format().needsFfmpeg() && probeError != null) detail = probeError;
            else if (probing) detail = "Checking which encoders this computer can run…";
            else detail = bytes < 0 ? frames : "About " + MemoryFfmpegPlan.formatMegabytes(bytes) + MemoryText.SEPARATOR + frames;
        }
        if (set.format() == MemoryExportPlan.Format.GIF) sound = "Silent GIF · Maximum " + MemoryExportPlan.GIF_MAX_WIDTH
                + " px wide · " + MemoryExportPlan.GIF_MAX_FPS + " fps";
        if (!set.resolution().isWindow()) visuals += " · Requires Window for interface";
        if (start != null) {
            start.active = queue.active = ready;
            start.tooltip(Component.literal(summary + "\n" + detail + "\n" + visuals + "\n" + sound));
            queue.tooltip(Component.literal("Queue this snapshot · " + summary + "\n" + visuals + "\n" + sound));
        }
        if (queue != null && session.queue.items().size() >= MemoryExportQueue.MAX) queue.active = false;
        int room = w - 2 * PAD;
        summary = AuroraFontRenderer.ellipsizeCaption(font, summary, room);
        sound = AuroraFontRenderer.ellipsizeCaption(font, sound, room);
        visuals = AuroraFontRenderer.ellipsizeCaption(font, visuals, room);
        detail = AuroraFontRenderer.ellipsizeCaption(font, detail, room);
    }

    @Override
    public void tick() {
        super.tick();
        if (MemoryViewer.session() != session) onClose();
    }

    @Override
    public void onClose() {
        applyRange();
        NativeUi.setScreen(minecraft, MemoryViewer.session() == session && session != null ? parent : null);
    }

    // ---- Drawing and input ----

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        // The clip stays visible around the window.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.beginGlassPass();
        GlassSurface.container(g, x, y, w, h, radius);
        GlassSurface.overlayDimLayer(g, x, y, w, h, radius, 0);
        MaterialSurface.parent(g, x, y, w, h, radius, MaterialSurface.frameInset(radius));
        g.text(font, title, x + PAD, y + PAD, MaterialSurface.color(ThemeToken.ON_SURFACE), false);
        for (MemoryRows rows : columns) rows.render(g);
        int captionH = AuroraFontRenderer.captionLineHeight(font) + 1, line = y + h - PAD - BUTTON_H - 4 * captionH - 4;
        g.text(font, AuroraFontRenderer.caption(summary), x + PAD, line,
                MaterialSurface.color(!wrong.isEmpty() || range() == null ? ThemeToken.STATUS_ERROR : ThemeToken.ON_SURFACE), false);
        g.text(font, AuroraFontRenderer.caption(detail), x + PAD, line + captionH,
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        g.text(font, AuroraFontRenderer.caption(visuals), x + PAD, line + 2 * captionH,
                MaterialSurface.color(ThemeToken.ON_SURFACE), false);
        g.text(font, AuroraFontRenderer.caption(sound), x + PAD, line + 3 * captionH,
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        int mx = menu.isOpen() ? -1 : mouseX, my = menu.isOpen() ? -1 : mouseY;
        super.extractRenderState(g, mx, my, delta);
        TooltipPresenter.draw(g, 0, 0, width, height);
        menu.render(g, font, mouseX, mouseY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (menu.mouseScrolled(vertical)) return true;
        for (MemoryRows rows : columns) if (vertical != 0 && rows.contains(mouseX, mouseY) && rows.scroll(vertical)) return true;
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return menu.mouseClicked(event.x(), event.y()) || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (menu.keyPressed(event)) return true;
        if (event.key() == InputConstants.KEY_PAGEDOWN || event.key() == InputConstants.KEY_PAGEUP) {
            for (MemoryRows rows : columns) rows.page(event.key() == InputConstants.KEY_PAGEDOWN ? 1 : -1);
            return true;
        }
        return super.keyPressed(event);
    }
}
