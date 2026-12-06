package com.aurora.client.mixin;

import com.aurora.client.screen.ServerListPingOverlay;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces vanilla's ping bars icon with a numerical ping value; logic lives in {@link ServerListPingOverlay}. */
@Mixin(ServerSelectionList.OnlineServerEntry.class)
public abstract class MultiplayerServerListWidgetMixin {

    @Shadow @Final private ServerData serverData;
    @Shadow private Identifier statusIcon;

    @Unique private final ServerListPingOverlay.State aurora$ping = new ServerListPingOverlay.State();

    @WrapWithCondition(method = "extractContent", require = 0, at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
    private boolean aurora$hidePingBars(GuiGraphicsExtractor ctx, RenderPipeline pipeline, Identifier sprite, int x, int y, int w, int h) {
        return !ServerListPingOverlay.isPingBars(sprite);
    }

    @ModifyVariable(method = "extractContent", at = @At("STORE"), name = "statusX", require = 0)
    private int aurora$makeRoomForLabel(int statusX) {
        return ServerListPingOverlay.adjustStatusX(statusX, aurora$ping, serverData, statusIcon);
    }

    @Inject(method = "extractContent", at = @At("TAIL"), require = 0)
    private void aurora$replacePingIcon(GuiGraphicsExtractor ctx, int mouseX, int mouseY, boolean hovered, float tickDelta, CallbackInfo ci) {
        ServerListPingOverlay.draw(ctx, (ServerSelectionList.Entry) (Object) this, aurora$ping, statusIcon);
    }
}
