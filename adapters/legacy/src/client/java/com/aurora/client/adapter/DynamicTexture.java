package com.aurora.client.adapter;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import java.util.function.Supplier;

/** An image owned by Aurora. Release the registration before closing the backing pixels. */
public final class DynamicTexture implements AutoCloseable {
    private final net.minecraft.client.renderer.texture.DynamicTexture texture;

    public DynamicTexture(Supplier<String> label, int width, int height, boolean clear) {
        this(label, new NativeImage(width, height, clear));
    }

    public DynamicTexture(Supplier<String> label, NativeImage image) {
        texture = new net.minecraft.client.renderer.texture.DynamicTexture(label, image);
    }

    public void register(TextureManager manager, Identifier id) {
        manager.register(id, texture);
    }

    public NativeImage getPixels() { return texture.getPixels(); }

    public void upload() {
        texture.upload();
    }

    @Override public void close() {
        if (texture.getPixels() != null) texture.close();
    }
}
