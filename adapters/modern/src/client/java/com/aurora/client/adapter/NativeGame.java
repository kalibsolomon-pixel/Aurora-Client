package com.aurora.client.adapter;

import net.minecraft.client.Camera;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.objects.PlayerSprite;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;

/** Client accessors that changed when Minecraft moved to the 26.x API. */
public final class NativeGame {
    private NativeGame() {}

    public static final int LINE_STRIDE = 24;

    public static java.lang.reflect.Field bufferField(String name) throws NoSuchFieldException {
        return com.mojang.blaze3d.vertex.BufferBuilder.class.getDeclaredField(name);
    }

    public static int chunkX(ChunkPos pos) { return pos.x(); }
    public static int chunkZ(ChunkPos pos) { return pos.z(); }
    public static long dayTime(ClientLevel level) { return level.getDefaultClockTime(); }
    public static boolean componentsBound(Holder.Reference<Item> holder) { return holder.areComponentsBound(); }
    public static double attackRange(Player player) {
        return player.getAttackRangeWith(player.getMainHandItem()).effectiveMaxRange(player);
    }

    public static int tint(BlockColors colors, BlockState state, ClientLevel level, BlockPos pos) {
        var source = colors.getTintSource(state, 0);
        return source == null ? -1 : source.colorInWorld(state, level, pos);
    }

    public static boolean tinted(BakedQuad quad) { return quad.materialInfo().isTinted(); }
    public static TextureAtlasSprite sprite(BakedQuad quad) { return quad.materialInfo().sprite(); }
    public static Frustum frustum(Camera camera) { return camera.getCullFrustum(); }
    public static Component playerHead(PlayerSprite sprite) { return Component.object(sprite, Component.empty()); }
    public static boolean restrictions(Screen screen) {
        return screen instanceof net.minecraft.client.gui.screens.multiplayer.RestrictionsScreen;
    }
}
