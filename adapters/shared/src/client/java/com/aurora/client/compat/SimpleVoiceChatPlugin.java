package com.aurora.client.compat;

import com.aurora.client.AuroraClient;
import com.aurora.client.memory.MemoryVoiceChat;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lets Memory record what Simple Voice Chat plays (ADR 0012). Only that mod
 * loads this class, through the {@code voicechat} entrypoint, so Aurora runs
 * without it. It listens and never sends, mutes or changes any sound.
 */
public final class SimpleVoiceChatPlugin implements VoicechatPlugin {
    private static final AtomicBoolean REPORTED = new AtomicBoolean();

    @Override public String getPluginId() { return "aurora"; }

    @Override public void registerEvents(EventRegistration events) {
        MemoryVoiceChat.markAvailable();
        events.registerEvent(ClientReceiveSoundEvent.EntitySound.class, e -> listen(() ->
                MemoryVoiceChat.hear(e.getEntityId(), e.getRawAudio(), e.getDistance(), volume(e, e.getEntityId()))));
        events.registerEvent(ClientReceiveSoundEvent.LocationalSound.class, e -> listen(() ->
                MemoryVoiceChat.hear(e.getId(), e.getRawAudio(), e.getPosition().getX(), e.getPosition().getY(),
                        e.getPosition().getZ(), e.getDistance(), volume(e, e.getId()))));
        events.registerEvent(ClientReceiveSoundEvent.StaticSound.class, e -> listen(() ->
                MemoryVoiceChat.hear(e.getId(), e.getRawAudio(), 0, volume(e, e.getId()))));
        events.registerEvent(ClientSoundEvent.class, e -> listen(() -> MemoryVoiceChat.speak(e.getRawAudio())));
    }

    /** The volume the player gave this person. Versions of the mod without that accessor play at full volume. */
    private static double volume(ClientReceiveSoundEvent event, UUID who) {
        try {
            return event.getVoicechat().getVolumeConfig().getVolume(who);
        } catch (LinkageError | RuntimeException e) {
            return 1;
        }
    }

    /** A fault in Memory must never cost the player their voice chat. */
    private static void listen(Runnable body) {
        try {
            body.run();
        } catch (LinkageError | RuntimeException e) {
            if (REPORTED.compareAndSet(false, true)) AuroraClient.LOGGER.warn("Memory could not record voice chat", e);
        }
    }
}
