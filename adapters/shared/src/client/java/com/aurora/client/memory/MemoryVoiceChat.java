package com.aurora.client.memory;

import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records what the player hears over voice chat into Memory's buffer
 * (ADR 0012), at the loudness and from the side they heard it. Nothing here
 * depends on a voice chat mod: {@code compat.SimpleVoiceChatPlugin} hands the
 * sound over from that mod's own threads. Off until the player turns it on.
 */
public final class MemoryVoiceChat {
    /** Forget a speaker this long after their last word. */
    private static final long IDLE_MS = 10_000;

    private static final class Speaker {
        final MemoryVoice.Encoder encoder;
        volatile long lastMs = System.currentTimeMillis();
        /** Where they stand, kept by the client thread; null while unknown. */
        volatile Vec3 position;

        Speaker(UUID id) { encoder = new MemoryVoice.Encoder(MemoryVoice.Source.VOICE_CHAT, id); }
    }

    private record Ear(Vec3 position, float yaw) {}

    private static final Map<UUID, Speaker> SPEAKERS = new ConcurrentHashMap<>();
    private static final MemoryVoice.Encoder OWN = new MemoryVoice.Encoder(MemoryVoice.Source.MICROPHONE, null);
    private static volatile Ear ear;
    /** A voice chat mod is there to listen to. */
    private static volatile boolean available;

    private MemoryVoiceChat() {}

    public static void markAvailable() { available = true; }

    public static boolean available() { return available; }

    private static boolean recording() { return AuroraConfig.get().memoryVoiceChat && MemoryRecorder.playing(); }

    /** Each client tick: the voice threads may not look entities up themselves. */
    static void tick(Minecraft mc) {
        if (SPEAKERS.isEmpty()) return;
        Entity camera = mc.getCameraEntity();
        if (!recording() || mc.level == null || camera == null) {
            SPEAKERS.clear();
            return;
        }
        ear = new Ear(camera.getEyePosition(), camera.getYRot());
        long now = System.currentTimeMillis();
        SPEAKERS.entrySet().removeIf(e -> now - e.getValue().lastMs > IDLE_MS);
        for (var player : mc.level.players()) {
            Speaker speaker = SPEAKERS.get(player.getUUID());
            if (speaker != null) speaker.position = player.getEyePosition();
        }
    }

    /** Someone the player hears. {@code distance} is how far their voice carries, or 0 for a voice without a place. */
    public static void hear(UUID who, short[] pcm, double distance, double volume) {
        if (who == null) return;
        hear(who, pcm, distance, volume, null);
    }

    /** As above, from a fixed place. */
    public static void hear(UUID who, short[] pcm, double x, double y, double z, double distance, double volume) {
        if (who == null) return;
        hear(who, pcm, distance, volume, new Vec3(x, y, z));
    }

    private static void hear(UUID who, short[] pcm, double distance, double volume, Vec3 place) {
        if (pcm == null || pcm.length == 0 || pcm.length > MemoryVoice.MAX_SAMPLES || volume <= 0 || !recording()) return;
        Speaker speaker = SPEAKERS.computeIfAbsent(who, Speaker::new);
        speaker.lastMs = System.currentTimeMillis();
        Vec3 from = place != null ? place : speaker.position;
        Ear at = ear;
        float gain = 1, pan = 0;
        if (from != null && at != null && distance > 0) {
            Vec3 way = from.subtract(at.position());
            gain = MemoryVoice.heardGain(way.length(), distance);
            pan = MemoryVoice.heardPan(way.x, way.y, way.z, at.yaw());
        }
        gain *= (float) volume;
        if (gain <= 0) return;
        synchronized (speaker) {
            MemoryRecorder.voice(speaker.encoder.encode(pcm, 0, pcm.length, gain, pan));
        }
    }

    /** The player's own voice as it was sent. Memory's own microphone recording already has it when that is on. */
    public static void speak(short[] pcm) {
        if (pcm == null || pcm.length == 0 || pcm.length > MemoryVoice.MAX_SAMPLES || !recording()
                || AuroraConfig.get().memoryMicrophone) return;
        synchronized (OWN) {
            MemoryRecorder.voice(OWN.encode(pcm, 0, pcm.length, 1, 0));
        }
    }
}
