package com.aurora.client.media;

import com.aurora.client.AuroraClient;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The Now Playing HUD's cover art: one {@value SystemMediaBridge#COVER_SIZE}-pixel
 * texture, created on first use and re-uploaded in place when a new cover
 * arrives, so a track change allocates nothing on the GPU and no texture is ever
 * destroyed mid-frame. PNG decoding runs off the render thread to avoid
 * track-change frame hitches.
 */
public final class MediaCoverTexture {
    private static final Identifier ID = Identifier.fromNamespaceAndPath(AuroraClient.MOD_ID, "media/now_playing_cover");
    private static final int SIZE = SystemMediaBridge.COVER_SIZE;

    private record Decoded(long serial, String trackKey, NativeImage image) {}

    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Aurora-Media-Cover-Decode");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final AtomicReference<Decoded> READY = new AtomicReference<>();

    private static DynamicTexture texture;
    private static long requestedSerial = -1;
    private static long uploadedSerial = -1;
    private static String uploadedKey;
    private static boolean broken;

    private MediaCoverTexture() {}

    /**
     * The cover texture for {@code state}'s track, requesting an off-thread
     * PNG decode for newly arrived covers and uploading once decoded; null
     * while decoding or when the track has none (or the texture failed).
     */
    public static Identifier forTrack(MediaTrackState state) {
        if (broken || !state.active()) return null;
        drainDecoded();
        SystemMediaBridge.Cover cover = SystemMediaBridge.currentCover();
        if (cover == null || !cover.trackKey().equals(state.trackKey())) return null;
        if (cover.serial() != requestedSerial && cover.serial() != uploadedSerial) {
            requestDecode(cover);
        }
        return cover.trackKey().equals(uploadedKey) ? ID : null;
    }

    private static void requestDecode(SystemMediaBridge.Cover cover) {
        final long serial = cover.serial();
        final String key = cover.trackKey();
        final byte[] png = cover.png();
        requestedSerial = serial;
        DECODER.execute(() -> {
            NativeImage image = null;
            try {
                image = NativeImage.read(png);
                if (image.getWidth() != SIZE || image.getHeight() != SIZE) {
                    image.close();
                    return;
                }
                Decoded prev = READY.getAndSet(new Decoded(serial, key, image));
                if (prev != null) prev.image().close();
            } catch (Throwable t) {
                if (image != null) {
                    try { image.close(); } catch (Throwable ignored) {}
                }
                AuroraClient.LOGGER.debug("[Media] cover art decode failed: {}", t.toString());
            }
        });
    }

    private static void drainDecoded() {
        Decoded ready = READY.getAndSet(null);
        if (ready == null) return;
        try (NativeImage image = ready.image()) {
            uploadedSerial = ready.serial();
            if (texture == null) {
                texture = new DynamicTexture(() -> "aurora_now_playing_cover", SIZE, SIZE, false);
                Minecraft.getInstance().getTextureManager().register(ID, texture);
            }
            texture.getPixels().copyFrom(image);
            texture.upload();
            uploadedKey = ready.trackKey();
        } catch (Throwable t) {
            // One bad cover just shows none; a failing texture turns covers off for the session.
            if (texture == null) broken = true;
            AuroraClient.LOGGER.debug("[Media] cover art not shown: {}", t.toString());
        }
    }
}
