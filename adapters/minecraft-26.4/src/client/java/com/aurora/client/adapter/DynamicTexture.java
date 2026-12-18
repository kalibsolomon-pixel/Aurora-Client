package com.aurora.client.adapter;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import java.util.function.Supplier;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import com.mojang.blaze3d.systems.RenderSystem;

/** An image owned by Aurora. Release the registration before closing the backing pixels. */
public final class DynamicTexture implements AutoCloseable {
    private final NativeImage image;
    private TextureResources resources;

    public DynamicTexture(Supplier<String> label, int width, int height, boolean clear) {
        this(label, new NativeImage(width, height, clear));
    }

    public DynamicTexture(Supplier<String> label, NativeImage image) {
        this.image = image;
        resources = TextureResources.from2dImage(label, image);
    }

    public void register(TextureManager manager, Identifier id) {
        manager.registerProvider(id, new ExternalTextureProvider(resources));
    }

    public NativeImage getPixels() { return image; }

    public void upload() {
        image.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), resources.texture());
    }

    @Override public void close() {
        if (resources == null) return;
        resources.close();
        resources = null;
        image.close();
    }
}
