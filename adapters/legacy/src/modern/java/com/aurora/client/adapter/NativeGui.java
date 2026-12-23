package com.aurora.client.adapter;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.DeltaTracker;
import com.aurora.client.memory.MemoryExport;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.client.multiplayer.CommonListenerCookie;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.server.ServerLinks;
import net.minecraft.world.flag.FeatureFlags;
import java.util.HashMap;

/** Host signatures for Aurora's screen, widget and formatted text implementations. */
public final class NativeGui {
    private NativeGui() {}

    public static net.minecraft.client.input.KeyEvent keyEvent(int key, int scan, int mods) {
        return new net.minecraft.client.input.KeyEvent(key, scan, mods);
    }

    public abstract static class ScreenBase extends Screen {
        protected ScreenBase(Component title) {
            super(title);
        }
    }

    public abstract static class WidgetBase extends AbstractWidget {
        protected WidgetBase(int x, int y, int w, int h, Component label) {
            super(x, y, w, h, label);
        }
    }

    public abstract static class SemanticBase extends WidgetBase {
        protected SemanticBase(int x, int y, int w, int h, Component label) {
            super(x, y, w, h, label);
        }
    }

    public abstract static class ButtonBase extends AbstractButton {
        protected ButtonBase(int x, int y, int w, int h, Component label) {
            super(x, y, w, h, label);
        }
    }

    public abstract static class SliderBase extends AbstractSliderButton {
        protected SliderBase(int x, int y, int w, int h, Component label, double value) {
            super(x, y, w, h, label, value);
        }
    }

    public static boolean visible(AbstractWidget widget) {
        return widget.visible;
    }

    public static void visible(AbstractWidget widget, boolean visible) {
        widget.visible = visible;
    }

    public static void render(AbstractWidget widget, GuiGraphicsExtractor g, int x, int y, float delta) {
        widget.extractRenderState(g, x, y, delta);
    }

    public interface Text extends FormattedText {
    }

    public static <T> Optional<T> visit(FormattedText text, FormattedText.ContentConsumer<T> consumer) {
        return text.visit(consumer);
    }

    public static <T> Optional<T> visit(FormattedText text, FormattedText.StyledContentConsumer<T> consumer, Style style) {
        return text.visit(consumer, style);
    }

    @FunctionalInterface
    public interface Hud {
        void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta);
    }

    public static HudElement hud(Hud body) {
        return body::extractRenderState;
    }

    public static HudElement exportCrosshair(HudElement crosshair) {
        return (g, delta) -> {
            if (!MemoryExport.interfaceExport()) crosshair.extractRenderState(g, delta);
        };
    }

    /** Draws {@code element} except while {@code hidden} says otherwise. */
    public static HudElement hideable(HudElement element, java.util.function.BooleanSupplier hidden) {
        return (g, delta) -> {
            if (!hidden.getAsBoolean()) element.extractRenderState(g, delta);
        };
    }

    public interface ScreenOverlay {
        void draw(Screen screen, GuiGraphicsExtractor g, int mouseX, int mouseY, float delta);
    }

    public static void afterExtract(Screen screen, ScreenOverlay overlay) {
        ScreenEvents.afterExtract(screen).register(overlay::draw);
    }

    public static boolean leftPressed() {
        return net.minecraft.client.Minecraft.getInstance().mouseHandler.isLeftPressed();
    }

    public static CommonListenerCookie viewerCookie(GameProfile camera) {
        return new CommonListenerCookie(new LevelLoadTracker(), camera, MemoryNative.noTelemetry(),
                ClientRegistryLayer.createRegistryAccess().compositeAccess(), FeatureFlags.DEFAULT_FLAGS, null, null,
                new TitleScreen(), new HashMap<>(), null, java.util.Map.of(), ServerLinks.EMPTY, new HashMap<>(), true);
    }

    public static void panorama(com.aurora.client.mixin.ScreenPanoramaAccessor panorama, GuiGraphicsExtractor g, float delta) {
        panorama.aurora$invokeRenderPanorama(g, delta);
    }

    public static net.minecraft.client.resources.sounds.SimpleSoundInstance alert(net.minecraft.sounds.SoundEvent event) {
        return net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(event, 1.0f);
    }

    public static void addText(GuiGraphicsExtractor g, net.minecraft.client.renderer.state.gui.GuiTextRenderState state) {
        g.guiRenderState.addText(state);
    }
}
