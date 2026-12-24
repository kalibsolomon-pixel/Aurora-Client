package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.FeatureDetailScreen;
import com.aurora.client.screen.FeatureRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Live recorder readings shared by the inspector and pause menu. */
public final class MemoryStatus {
    private MemoryStatus() {}

    /** Refresh immediately on a session or switch change, otherwise at the panel's quarter-second cadence. */
    public static long revision() {
        var cfg = AuroraConfig.get();
        long switches = (cfg.memoryEnabled ? 1 : 0) | (cfg.memoryMicrophone ? 2 : 0) | (cfg.memoryVoiceChat ? 4 : 0);
        return (System.nanoTime() / 250_000_000L * 31 + MemoryRecorder.sessionGeneration()) * 8 + switches;
    }

    public static String recent() {
        return recent(MemoryRecorder.BUFFER.preview(AuroraConfig.get().memoryLengthSeconds * 1000L));
    }

    static String recent(MemoryBuffer.Preview preview) {
        return MemoryCaptureStatus.recent(AuroraConfig.get().memoryEnabled, MemoryRecorder.waitingForNextSession(), preview);
    }

    public static String recording() {
        if (MemoryRecording.checking()) return "Checking storage";
        if (MemoryRecording.preparing()) {
            return (MemoryCapture.waitingForFrame() ? "Finishing previous frame " : "Preparing ")
                    + MemoryCapture.preparationPercent() + "%"
                    + (Minecraft.getInstance().isPaused() ? MemoryText.SEPARATOR + "Return to the game to continue" : "");
        }
        if (MemoryRecording.active()) return (MemoryRecording.paused() ? "Paused" : "Recording")
                + MemoryText.SEPARATOR + MemoryNotices.elapsed(MemoryRecording.elapsedMs());
        if (!AuroraConfig.get().memoryEnabled) return "Off";
        if (MemoryRecorder.waitingForNextSession()) return AuroraConfig.get().memoryAutoRecord ? "Starts next join" : "Off";
        return MemoryRecorder.playing() ? "Ready to start" : "Preparing";
    }

    public static String voice() {
        var cfg = AuroraConfig.get();
        return MemoryCaptureStatus.voice(cfg.memoryMicrophone, MemoryMicrophone.open(), MemoryMicrophone.problem() != null,
                cfg.memoryVoiceChat, MemoryVoiceChat.available());
    }

    public static String fightHint() {
        var cfg = AuroraConfig.get();
        if (!cfg.pulsarEnabled) return "Enable Pulsar in Overview to capture new fights.";
        if (!cfg.pulsarSettings.tracking) return "Enable Automatic capture or record a manual session.";
        if (!cfg.pulsarSettings.memoryPrompt) return "Enable Offer to save fights in Memory under Pulsar > Capture.";
        if (!cfg.memoryEnabled) return "Turn on Memory before joining a world.";
        if (MemoryRecorder.waitingForNextSession()) return "Join a world to start buffering footage.";
        var preview = MemoryRecorder.BUFFER.preview(cfg.memoryLengthSeconds * 1000L);
        if (!preview.ready() || preview.durationMs() == 0) return "Return to the game to buffer footage.";
        return "After a player fight with a hit, use Save in chat or Save clip in History.";
    }

    static boolean needsKeys() {
        var cfg = AuroraConfig.get();
        return cfg.memoryClipKey < 0 || cfg.memoryRecordKey < 0;
    }

    public static void setup(Screen parent) {
        var feature = FeatureRegistry.modules().stream().filter(f -> f.id.equals("memory")).findFirst().orElseThrow();
        var screen = new FeatureDetailScreen(parent, feature);
        if (needsKeys()) {
            String label = AuroraConfig.get().memoryClipKey < 0 ? "Save Clip Key" : "Record Key";
            feature.settings.stream().filter(row -> row.label.equals(label)).findFirst().ifPresent(screen::reveal);
        }
        NativeUi.setScreen(Minecraft.getInstance(), screen);
    }
}
