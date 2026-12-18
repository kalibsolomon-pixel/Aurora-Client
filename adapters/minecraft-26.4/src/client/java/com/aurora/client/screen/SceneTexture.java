package com.aurora.client.screen;

import net.minecraft.client.renderer.texture.CubemapTextureProvider;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

/** The texture manager borrows the cube on each reload. Aurora owns its lifetime. */
final class SceneTexture {
    private SceneTexture() {}

    static Runnable upload(TextureManager manager, Identifier id, TextureContents contents) {
        try (contents) {
            var cube = new CubemapTextureProvider().createTexture(contents, id);
            try {
                manager.registerProvider(id, new ExternalTextureProvider(cube));
            } catch (RuntimeException | Error e) {
                cube.close();
                throw e;
            }
            return () -> {
                manager.release(id);
                cube.close();
            };
        }
    }
}
