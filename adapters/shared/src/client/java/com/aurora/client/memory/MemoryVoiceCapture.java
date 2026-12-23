package com.aurora.client.memory;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.Minecraft;

/** Speech each tick: recording follows Memory's settings and session, playback the clip being watched (ADR 0012). */
public final class MemoryVoiceCapture {
    private MemoryVoiceCapture() {}

    public static void tick(Minecraft mc, AuroraConfig cfg) {
        // Off keeps every device and thread closed, so the usual case costs two reads.
        if (cfg.memoryMicrophone || MemoryMicrophone.open() || MemoryMicrophone.problem() != null)
            MemoryMicrophone.tick(cfg.memoryMicrophone && (cfg.memoryEnabled && MemoryRecorder.playing() || MemoryVoiceScreen.listening(mc)));
        MemoryVoiceChat.tick(mc);
        MemoryVoicePlayer.tick(mc);
    }
}
