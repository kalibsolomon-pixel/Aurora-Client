package com.aurora.client.feature.impl;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.Feature;
import com.aurora.client.memory.MemoryBuffer;
import com.aurora.client.memory.MemoryCapture;
import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryNotices;
import com.aurora.client.memory.MemoryRecorder;
import com.aurora.client.memory.MemoryRecording;
import com.aurora.client.memory.MemoryRecordingHud;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.util.AuroraKeybinds;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;

/**
 * Memory (ADR 0012): keeps the last few minutes of play in memory while it is
 * on, and saves them as a clip when its key is pressed. The viewer
 * ({@link MemoryViewer}) plays clips whether or not recording is on.
 */
public class MemoryFeature implements Feature {
    private static final int TRIM_INTERVAL_TICKS = 20;

    private boolean wasEnabled;
    private boolean warnedAboutMemory;
    private int trimCountdown;

    @Override public String id() { return "memory"; }

    @Override
    public void onRegister() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            MemoryRecorder.onDisconnect();
            MemoryViewer.onDisconnect();
        });
        MemoryViewer.register();
        MemoryRecordingHud.register();
        com.aurora.client.memory.MemoryPanelScreen.register();
        MemoryRecording.recoverUnfinished();
    }

    @Override
    public void onTick(Minecraft client) {
        AuroraConfig cfg = AuroraConfig.get();
        if (MemoryRecorder.awaitingProfile()) return;
        if (!cfg.memoryEnabled) {
            if (wasEnabled) {
                MemoryRecording.onSessionEnd();
                MemoryRecorder.stop();
                warnedAboutMemory = false;
                trimCountdown = 0;
            }
            wasEnabled = false;
            return;
        }
        wasEnabled = true;

        long lengthMs = cfg.memoryLengthSeconds * 1000L;
        if (--trimCountdown <= 0) {
            trimCountdown = TRIM_INTERVAL_TICKS;
            int dropped = MemoryRecorder.trim(lengthMs, cfg.memoryBufferMb * (1L << 20));
            if (dropped > 0 && !warnedAboutMemory) {
                warnedAboutMemory = true;
                MemoryNotices.record("Memory reached its RAM Limit; clips may be shorter");
            }
        }
        MemoryCapture.tick(client);

        if (AuroraKeybinds.consumePress("key.aurora.memory_clip")) save(client, lengthMs);
        if (AuroraKeybinds.consumePress("key.aurora.memory_record")) MemoryRecording.toggle(client);
        if (AuroraKeybinds.consumePress("key.aurora.memory_pause")) MemoryRecording.togglePause();
        if (AuroraKeybinds.consumePress("key.aurora.memory_marker")) addMarker();
    }

    /** The Marker key and button. */
    public static void addMarker() {
        if (!MemoryRecorder.marker("Marker")) MemoryNotices.record("Join a world to add markers");
        else if (MemoryRecording.paused() || MemoryRecording.preparing()) MemoryNotices.record("Marker added to clip buffer only");
        else MemoryNotices.record("Marker added");
    }

    /** The Save Clip key and button. */
    public static void saveClip(Minecraft client) {
        save(client, AuroraConfig.get().memoryLengthSeconds * 1000L);
    }

    private static void save(Minecraft client, long lengthMs) {
        if (MemoryRecorder.waitingForNextSession()) {
            MemoryNotices.record("Memory starts recording when you next join a world");
            return;
        }
        MemoryBuffer.Clip clip = MemoryRecorder.clip(lengthMs);
        if (clip == null) {
            MemoryNotices.record("Nothing to clip yet");
            return;
        }
        AuroraClient.LOGGER.debug("Memory clip requested: {} ms", clip.durationMs());
        MemoryClips.save(client, clip);
    }
}
