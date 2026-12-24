package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.MemorySettings;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.TooltipPresenter;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;

/**
 * What Memory hears (ADR 0012): the microphone, its device and how loud speech
 * must be, against a live level, and Simple Voice Chat. With the microphone on
 * it stays open while this window is, so the level can be checked before
 * recording; nothing heard here is kept unless Memory is recording anyway.
 */
public final class MemoryVoiceScreen extends NativeGui.ScreenBase implements ThemedScreen {
    private static final int PAD = 10, BUTTON_H = 18, METER_H = 4;
    /** The quietest level shown: the sensitivity's own lowest setting. */
    private static final int FLOOR = MemorySettings.MICROPHONE_THRESHOLD.min();

    private final Screen parent;
    private final MemoryMenu menu = new MemoryMenu();
    private MemoryRows rows;
    private int x, y, w, h, meterY;
    private double shownLevel = FLOOR;

    public MemoryVoiceScreen(Screen parent) {
        super(Component.literal("Voice & Privacy"));
        this.parent = parent;
    }

    /** Whether the microphone should be open for the level meter. */
    static boolean listening(net.minecraft.client.Minecraft mc) {
        return NativeUi.screen(mc) instanceof MemoryVoiceScreen;
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override
    protected void init() {
        menu.close();
        var cfg = AuroraConfig.get();
        int captionH = AuroraFontRenderer.captionLineHeight(font);
        w = Math.min(300, width - 8);
        x = (width - w) / 2;
        int first = rows == null ? 0 : rows.first();
        rows = new MemoryRows(font, menu, x + PAD, w - 2 * PAD + 3, this::addRenderableWidget);
        rows.heading("Microphone · Device and level test");
        rows.toggle("Record Microphone", "Opens your microphone here and while capturing play. Choose which tracks to include separately at export.",
                () -> cfg.memoryMicrophone, () -> { cfg.memoryMicrophone = !cfg.memoryMicrophone; AuroraConfig.save(); });
        rows.choice("Device", "The microphone to record.", () -> cfg.memoryMicrophoneDevice.isEmpty() ? "System Default" : name(cfg.memoryMicrophoneDevice), () -> {
            var items = new ArrayList<MemoryMenu.Item>();
            items.add(new MemoryMenu.Item("System Default", cfg.memoryMicrophoneDevice.isEmpty(), () -> device(cfg, "")));
            for (String device : MemoryMicrophone.devices())
                items.add(new MemoryMenu.Item(name(device), device.equals(cfg.memoryMicrophoneDevice), () -> device(cfg, device)));
            return items;
        });
        var threshold = MemorySettings.MICROPHONE_THRESHOLD;
        rows.slider("Sensitivity", "Sound quieter than this isn't recorded, which leaves out breathing and keys. Lower picks up more.",
                MemoryRows.slider(() -> cfg.memoryMicrophoneThreshold, v -> cfg.memoryMicrophoneThreshold = (int) v,
                        threshold.min(), threshold.max(), threshold.step()),
                () -> "−" + -cfg.memoryMicrophoneThreshold + " dB", AuroraConfig::save);
        boolean mod = MemoryVoiceChat.available();
        rows.heading(mod ? "Simple Voice Chat · Tell participants first" : "Requires Simple Voice Chat");
        rows.toggle("Record Voice Chat", mod ? "Records the players you hear in Simple Voice Chat, and you if Record Microphone is off. Tell them you're recording."
                        : "Needs the Simple Voice Chat mod.",
                () -> cfg.memoryVoiceChat, () -> { cfg.memoryVoiceChat = !cfg.memoryVoiceChat; AuroraConfig.save(); }, () -> mod);
        int head = PAD + font.lineHeight + 4, foot = 10 + METER_H + 4 + captionH + 8 + BUTTON_H + PAD;
        int body = Math.min(rows.fullHeight(), height - 8 - head - foot);
        h = head + body + foot;
        y = (height - h) / 2;
        int bottom = y + h - PAD - BUTTON_H;
        meterY = y + head + body + 10;
        rows.place(y + head, body, first);
        var done = ButtonWidget.semantic(x + w - PAD - 60, bottom, 60, BUTTON_H, Component.literal("Done"), null, this::onClose);
        addRenderableWidget(done.glassStyle(Button.GlassStyle.STAINED).primary(true));
    }

    private static void device(AuroraConfig cfg, String device) {
        cfg.memoryMicrophoneDevice = device;
        AuroraConfig.save();
    }

    /** OpenAL puts its own name before every device. */
    private static String name(String device) {
        String prefix = "OpenAL Soft on ";
        return device.startsWith(prefix) ? device.substring(prefix.length()) : device;
    }

    @Override public void onClose() { NativeUi.setScreen(minecraft, parent); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);
        g.text(font, title, x + PAD, y + PAD, MaterialSurface.color(ThemeToken.ON_SURFACE), false);
        rows.render(g);
        meter(g);
        int mx = menu.isOpen() ? -1 : mouseX, my = menu.isOpen() ? -1 : mouseY;
        super.extractRenderState(g, mx, my, delta);
        TooltipPresenter.draw(g, 0, 0, width, height);
        menu.render(g, font, mouseX, mouseY);
    }

    private void meter(GuiGraphicsExtractor g) {
        var cfg = AuroraConfig.get();
        int left = x + PAD, wide = w - 2 * PAD;
        boolean open = MemoryMicrophone.open(), heard = MemoryMicrophone.heard();
        // Falls slower than it rises, so a syllable can be read.
        double now = Math.clamp(MemoryMicrophone.level(), FLOOR, 0);
        shownLevel = Math.max(now, shownLevel - 1.5);
        float level = (float) ((shownLevel - FLOOR) / -FLOOR), mark = (cfg.memoryMicrophoneThreshold - FLOOR) / (float) -FLOOR;
        RenderUtil.drawRoundedRectAA(g, left, meterY, wide, METER_H, METER_H / 2f, MaterialSurface.color(ThemeToken.SURFACE_VARIANT));
        if (open && level > 0) RenderUtil.drawRoundedRectAA(g, left, meterY, Math.max(METER_H, wide * level), METER_H, METER_H / 2f,
                MaterialSurface.color(heard ? ThemeToken.STATUS_SUCCESS : ThemeToken.ON_BACKGROUND_MUTED));
        g.fill(left + Math.round(wide * mark), meterY - 2, left + Math.round(wide * mark) + 1, meterY + METER_H + 2,
                MaterialSurface.color(ThemeToken.ON_SURFACE));
        String problem = MemoryMicrophone.problem();
        String text = !cfg.memoryMicrophone ? "The microphone is closed." : problem != null ? problem
                : !open ? "Opening the microphone…" : heard ? "Loud enough to record." : "Speak to check the level.";
        g.text(font, AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, text, wide)), left, meterY + METER_H + 4,
                MaterialSurface.color(problem != null && cfg.memoryMicrophone ? ThemeToken.STATUS_WARNING : ThemeToken.ON_BACKGROUND_SECONDARY), false);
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
