package com.aurora.client.adapter;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;

/** Version-owned GUI and world-render access; shared code keeps one behavior implementation. */
public final class NativeUi {
    private NativeUi() {}

    /** Share Minecraft's panorama angle across title, browser and vanilla screens. */
    public static void titlePanorama(Minecraft minecraft, net.minecraft.client.gui.GuiGraphicsExtractor graphics,
                                     int width, int height, boolean spin) {
        var renderer = minecraft.gameRenderer;
        var options = renderer.gameRenderState().optionsRenderState;
        // Pause just this extraction without overriding vanilla's own holdSpin/startSpin state.
        double speed = options.panoramaSpeed;
        if (!spin) options.panoramaSpeed = 0;
        try {
            renderer.panorama().extractRenderState(graphics, width, height);
        } finally {
            if (!spin) options.panoramaSpeed = speed;
        }
    }

    public static boolean swinging(net.minecraft.client.renderer.entity.state.AvatarRenderState player) {
        return player.swingAnimation > 0;
    }

    public static Screen screen(Minecraft client) { return client.gui.screen(); }
    public static void setScreen(Minecraft client, Screen screen) { client.gui.setScreen(screen); }
    public static net.minecraft.client.gui.screens.Overlay overlay(Minecraft client) { return client.gui.overlay(); }
    public static void setOverlay(Minecraft client, net.minecraft.client.gui.screens.Overlay overlay) { client.gui.setOverlay(overlay); }
    /** Minecraft's options screen over {@code parent} (26.1 and 26.2 take an in-game flag; 26.4 does not). */
    public static Screen optionsScreen(Minecraft client, Screen parent) { return new net.minecraft.client.gui.screens.options.OptionsScreen(parent, client.options); }
    public static RenderTarget mainTarget(Minecraft client) { return client.gameRenderer.mainRenderTarget(); }
    /** Opens a folder or file in the system's file manager (26.3 moved it to Blaze3D). */
    public static void openPath(java.nio.file.Path path) { com.mojang.blaze3d.Blaze3D.openPath(path); }
    public static net.minecraft.client.gui.components.ChatComponent chat(Minecraft client) { return client.gui.hud.getChat(); }
    public static boolean isHudHidden(Minecraft client) { return client.gui.hud.isHidden(); }
    public static Camera mainCamera(Minecraft client) { return client.gameRenderer.mainCamera(); }
    public static boolean deferredBlockOverlay() { return true; }

    public static String gpuBackend() {
        return RenderSystem.getDevice().getDeviceInfo().backendName();
    }

    public static String gpuRenderer() {
        return RenderSystem.getDevice().getDeviceInfo().name();
    }

    public static String gpuInfo() {
        var info = RenderSystem.getDevice().getDeviceInfo();
        return info.name() + " (" + info.driverInfo() + ")";
    }

    public static void addSystemToast(Minecraft mc, Component title, Component message) {
        SystemToast.add(mc.gui.toastManager(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION, title, message);
    }

    public static List<BakedQuad> layerQuads(ItemStackRenderState.LayerRenderState layer) {
        if (!(layer instanceof com.aurora.client.mixin.ItemLayerQuadsAccessor accessor)) return null;
        return accessor.aurora$quads().all();
    }

    public static int invulnerableTime(Entity entity) { return entity.getInvulnerableTime(); }
    public static void setInvulnerableTime(LivingEntity entity, int ticks) { entity.setInvulnerableTime(ticks); }

    public static void submitModelPart(SubmitNodeCollector collector, ModelPart part, PoseStack poseStack,
                                       RenderType type, int packedLight, int packedOverlay,
                                       TextureAtlasSprite sprite, int color, int seed) {
        collector.submitModelPart(part, poseStack, type, packedLight, packedOverlay, sprite, color, seed);
    }

    public static void submitNameTag(SubmitNodeCollector collector, PoseStack matrices, Vec3 offset,
                                     Component label, boolean seeThrough, int lightCoords,
                                     double distanceToCameraSq, CameraRenderState camera) {
        collector.submitNameTag(matrices, offset, 0, label, seeThrough, lightCoords, camera);
    }

    public static void registerWorldOverlay(Consumer<NativeWorld> body) {
        // Vertex uploads must run outside the main render pass.
        NativeWorld overlay = new NativeWorld(new PoseStack());
        LevelRenderEvents.AFTER_RENDER_PASS.register(ctx -> body.accept(overlay));
    }

    /** Reads {@code pack.png} bytes from a resource pack, or null when absent. */
    public static byte[] readPackIconPng(net.minecraft.server.packs.repository.Pack pack) {
        try (var res = pack.openMetadata()) {
            var supplier = res.getRootResource("pack.png");
            if (supplier == null) return null;
            try (var in = supplier.get()) { return in.readAllBytes(); }
        } catch (Exception ignored) { return null; }
    }
}
