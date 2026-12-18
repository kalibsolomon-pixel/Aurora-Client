package com.aurora.client.screen;

import com.aurora.client.ui.util.UiLayerCache;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.CubemapTextureProvider;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** One selection per title visit. Resizing or reinitializing the same screen keeps its selection. */
final class TitleScenes {
    static final List<String> ORDER = List.of("polar_ocean", "frozen_inlet", "cherry_grove", "violet_mesa",
            "starlit_shore", "alpine_ridge", "rose_savanna", "coral_dunes");
    private static int current = -1;
    private final TextureManager manager;
    private final SceneTexture texture;
    private CompletableFuture<TextureContents> pending;
    private boolean uploaded;

    TitleScenes(TextureManager manager, boolean advance) {
        this.manager = manager;
        if (advance || current < 0) current = (current + 1) % ORDER.size();
        texture = new SceneTexture(ORDER.get(current));
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                return texture.decode();
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
    }

    /** Until decoding finishes, show the existing gradient. Never wait on the render thread. */
    boolean ready() {
        if (pending != null && pending.isDone()) {
            try {
                texture.prepared = pending.join();
                manager.registerProvider(texture.resourceId(), texture);
                manager.getTexture(texture.resourceId());
                uploaded = true;
            } catch (RuntimeException e) {
                if (texture.prepared != null) texture.prepared.close();
                LoggerFactory.getLogger(TitleScenes.class).warn("Could not display {}", texture.resourceId(), e);
            } finally {
                pending = null;
            }
        }
        return uploaded;
    }

    boolean uploaded() { return uploaded; }

    Identifier textureOr(Identifier fallback) {
        return uploaded ? texture.resourceId() : fallback;
    }

    void dispose() {
        if (pending != null) pending.thenAccept(TextureContents::close);
        if (uploaded) {
            Identifier id = texture.resourceId();
            UiLayerCache.retireResource(() -> manager.release(id));
        }
    }

    /** Match Minecraft's cube layer order and vertical flip, keeping JPEG compression on disk. */
    private static final class SceneTexture extends CubemapTextureProvider {
        private static final int[] FACES = {1, 3, 5, 4, 0, 2};
        private static final int SIZE = 1152;

        private final Identifier id;
        private TextureContents prepared;

        Identifier resourceId() { return id; }

        SceneTexture(String scene) {
            id = Identifier.fromNamespaceAndPath("aurora", "panoramas/" + scene);
        }

        @Override public TextureContents prepareState(ResourceManager resources, Identifier id) throws IOException {
            TextureContents result = prepared;
            prepared = null;
            return result == null ? decode() : result;
        }

        private TextureContents decode() throws IOException {
            NativeImage pixels = new NativeImage(SIZE, SIZE * FACES.length, false);
            try {
                int[] line = new int[SIZE];
                for (int layer = 0; layer < FACES.length; layer++) {
                    String path = "/assets/aurora/" + resourceId().getPath() + "/" + FACES[layer] + ".jpg";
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
}
