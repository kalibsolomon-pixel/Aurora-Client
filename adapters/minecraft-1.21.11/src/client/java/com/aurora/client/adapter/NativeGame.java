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

    // No padding byte between the three signed normal bytes and the line width.
    public static final int LINE_STRIDE = 23;

    public static java.lang.reflect.Field bufferField(String name) throws NoSuchFieldException {
        Class<?> builder = com.mojang.blaze3d.vertex.BufferBuilder.class;
        try {
            return builder.getDeclaredField(name);
        } catch (NoSuchFieldException missing) {
            // Reflection strings are not remapped by Loom. Use Fabric intermediary names in production.
            return builder.getDeclaredField(switch (name) {
                case "buffer" -> "field_52071";
                case "vertexPointer" -> "field_52072";
                case "vertices" -> "field_1554";
                case "format" -> "field_1565";
                case "mode" -> "field_52073";
                case "vertexSize" -> "field_52074";
                case "elementsToFill" -> "field_52077";
                case "building" -> "field_1556";
                default -> throw missing;
            });
        }
    }

    public static int chunkX(ChunkPos pos) { return pos.x; }
    public static int chunkZ(ChunkPos pos) { return pos.z; }
    public static long dayTime(ClientLevel level) { return level.getDayTime(); }
    public static boolean componentsBound(Holder.Reference<Item> holder) { return holder.isBound(); }
    public static double attackRange(Player player) {
        return player.entityInteractionRange();
    }

    public static int tint(BlockColors colors, BlockState state, ClientLevel level, BlockPos pos) {
        return colors.getColor(state, level, pos, 0);
    }

    public static boolean tinted(BakedQuad quad) { return quad.isTinted(); }
    public static TextureAtlasSprite sprite(BakedQuad quad) { return quad.sprite(); }
    public static Frustum frustum(Camera camera) { return net.minecraft.client.Minecraft.getInstance().levelRenderer.getCapturedFrustum(); }
    public static Component playerHead(PlayerSprite sprite) { return Component.object(sprite); }
    public static boolean restrictions(Screen screen) {
        return false;
    }
}
