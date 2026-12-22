package com.aurora.client.adapter;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientWorldEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.TooltipComponentCallback;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;

import java.util.function.Consumer;

/** Fabric event and key binding names differ across the 26.1 boundary. */
public final class NativeFabric {
    private NativeFabric() {}

    public interface BeforeBlockOutline {
        boolean beforeBlockOutline(NativeWorld context, BlockOutlineRenderState outline);
    }

    public static void beforeBlockOutline(BeforeBlockOutline body) {
        WorldRenderEvents.BEFORE_BLOCK_OUTLINE.register((ctx, outline) ->
                body.beforeBlockOutline(NativeWorld.outline(ctx), outline));
    }

    public static void endLevelTick(Consumer<ClientLevel> body) {
        ClientTickEvents.END_WORLD_TICK.register(body::accept);
    }

    public static void afterLevelChange(Consumer<Minecraft> body) {
        ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register((client, level) -> body.accept(client));
    }

    public static void tooltip(TooltipComponentCallback body) {
        TooltipComponentCallback.EVENT.register(body);
    }

    public static void addWidget(net.minecraft.client.gui.screens.Screen screen,
                                 net.minecraft.client.gui.components.AbstractWidget widget) {
        net.fabricmc.fabric.api.client.screen.v1.Screens.getButtons(screen).add(widget);
    }

    public static void registerKeyMapping(KeyMapping mapping) {
        KeyBindingHelper.registerKeyBinding(mapping);
    }

    public static InputConstants.Key getBoundKeyOf(KeyMapping mapping) {
        return KeyBindingHelper.getBoundKeyOf(mapping);
    }
}
