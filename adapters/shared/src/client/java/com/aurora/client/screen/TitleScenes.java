package com.aurora.client.screen;

import com.aurora.client.ui.util.UiLayerCache;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** The native texture for the current session's panorama. */
final class TitleScenes {
    private static final int[] FACES = {1, 3, 5, 4, 0, 2};
    private static final int SIZE = 1152;
    private final TextureManager manager;
    private final Identifier id;
    private CompletableFuture<TextureContents> pending;
    private Runnable release;

    TitleScenes(TextureManager manager, String scene) {
        this.manager = manager;
        id = Identifier.fromNamespaceAndPath("aurora", "panoramas/" + scene);
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                return decode(id);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
    }

    /** Until decoding finishes, show the existing gradient. Never wait on the render thread. */
    boolean ready() {
        if (pending != null && pending.isDone()) {
            try {
                // Bundled JPEGs never consult the pack stack. Upload them once per menu visit.
                release = SceneTexture.upload(manager, id, pending.join());
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(TitleScenes.class).warn("Could not display {}", id, e);
            } finally {
                pending = null;
            }
        }
        return uploaded();
    }

    boolean uploaded() { return release != null; }

    Identifier textureOr(Identifier fallback) {
        return uploaded() ? id : fallback;
    }

    void dispose() {
        UiLayerCache.retireResource(this::close);
    }

    void close() {
        if (pending != null) pending.thenAccept(TextureContents::close);
        if (release != null) release.run();
        pending = null;
        release = null;
    }

    /** Match Minecraft's cube layer order and vertical flip, keeping JPEG compression on disk. */
    private static TextureContents decode(Identifier id) throws IOException {
        NativeImage pixels = new NativeImage(SIZE, SIZE * FACES.length, false);
        try {
            int[] line = new int[SIZE];
            for (int layer = 0; layer < FACES.length; layer++) {
                String path = "/assets/aurora/" + id.getPath() + "/" + FACES[layer] + ".jpg";
                try (var input = TitleScenes.class.getResourceAsStream(path)) {
                    if (input == null) throw new IOException("Missing " + path);
                    var image = ImageIO.read(new MemoryCacheImageInputStream(input));
                    if (image == null || image.getWidth() != SIZE || image.getHeight() != SIZE)
                        throw new IOException("Invalid title image " + path);
                    for (int y = 0; y < SIZE; y++) {
                        image.getRGB(0, y, SIZE, 1, line, 0, SIZE);
                        int dest = (layer + 1) * SIZE - y - 1;
                        for (int x = 0; x < SIZE; x++) pixels.setPixel(x, dest, line[x]);
                    }
                }
            }
            return new TextureContents(pixels, new TextureMetadataSection(true, false, MipmapStrategy.MEAN, 0));
        } catch (Throwable error) {
            pixels.close();
            throw error;
        }
    }
}
