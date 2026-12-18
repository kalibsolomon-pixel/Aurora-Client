package com.aurora.client.screen;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.CubeMapTexture;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

/** Take ownership of the uploaded cube as a plain texture so pack reloads leave it alone. */
final class SceneTexture extends AbstractTexture {
    private SceneTexture(CubeMapTexture cube) {
        texture = cube.getTexture();
        textureView = cube.getTextureView();
        sampler = cube.getSampler();
    }

    static Runnable upload(TextureManager manager, Identifier id, TextureContents contents) {
        var cube = new CubeMapTexture(id);
        try {
            cube.apply(contents); // Consumes the image.
            manager.register(id, new SceneTexture(cube));
        } catch (RuntimeException | Error e) {
            cube.close();
            throw e;
        }
        return () -> manager.release(id);
    }
}
