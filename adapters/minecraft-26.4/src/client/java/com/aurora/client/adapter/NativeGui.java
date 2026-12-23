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
        return new net.minecraft.client.input.KeyEvent(key, scan, mods, false);
    }

    public abstract static class ScreenBase extends Screen {
        protected ScreenBase(Component title) {
            super(title);
        }

        @Override public void extractRenderState(GuiGraphicsExtractor g) {
            extractRenderState(g, g.mouseX(), g.mouseY(), g.partialTicks());
        }

        public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
            super.extractRenderState(g);
        }

        @Override public void extractBackground(GuiGraphicsExtractor g) {
            extractBackground(g, g.mouseX(), g.mouseY(), g.partialTicks());
        }

        public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {
            super.extractBackground(g);
        }
    }

    public abstract static class WidgetBase extends AbstractWidget {
        protected WidgetBase(int x, int y, int w, int h, Component label) {
            super(x, y, w, h, label);
        }

        @Override protected void extractWidgetRenderState(GuiGraphicsExtractor g) {
            extractWidgetRenderState(g, g.mouseX(), g.mouseY(), g.partialTicks());
        }

        protected abstract void extractWidgetRenderState(GuiGraphicsExtractor g, int x, int y, float delta);
    }

    public abstract static class SemanticBase extends WidgetBase {
        protected SemanticBase(int x, int y, int w, int h, Component label) {
            super(x, y, w, h, label);
        }

        public abstract NarrationPriority narrationPriority();

        @Override public NarrationPriority narrationPriority(net.minecraft.client.gui.narration.NarrationTrigger trigger) {
            return narrationPriority();
        }
    }

    public abstract static class ButtonBase extends AbstractButton {
        protected ButtonBase(int x, int y, int w, int h, Component label) {
            super(x, y, w, h, label);
        }

        @Override protected void extractContents(GuiGraphicsExtractor g) {
            extractContents(g, g.mouseX(), g.mouseY(), g.partialTicks());
        }

        protected abstract void extractContents(GuiGraphicsExtractor g, int x, int y, float delta);
    }

    public abstract static class SliderBase extends AbstractSliderButton {
        protected SliderBase(int x, int y, int w, int h, Component label, double value) {
            super(x, y, w, h, label, value);
        }

        @Override public void extractWidgetRenderState(GuiGraphicsExtractor g) {
            extractWidgetRenderState(g, g.mouseX(), g.mouseY(), g.partialTicks());
        }

        public abstract void extractWidgetRenderState(GuiGraphicsExtractor g, int x, int y, float delta);
    }

    public static boolean visible(AbstractWidget widget) {
        return widget.isVisible();
    }

    public static void visible(AbstractWidget widget, boolean visible) {
        widget.setVisible(visible);
    }

    public static void render(AbstractWidget widget, GuiGraphicsExtractor g, int x, int y, float delta) {
        widget.extractRenderState(g);
    }

    public interface Text extends FormattedText {

        <T> Optional<T> visit(ContentConsumer<T> consumer);
        <T> Optional<T> visit(StyledContentConsumer<T> consumer, Style style);

        @Override default <T> Optional<T> visitUnbounded(ContentConsumer<T> consumer) {
            return visit(consumer);
        }

        @Override default <T> Optional<T> visitUnbounded(StyledContentConsumer<T> consumer, Style style) {
            return visit(consumer, style);
        }
    }

    public static <T> Optional<T> visit(FormattedText text, FormattedText.ContentConsumer<T> consumer) {
        return text.visitUnbounded(consumer);
    }

    public static <T> Optional<T> visit(FormattedText text, FormattedText.StyledContentConsumer<T> consumer, Style style) {
        return text.visitUnbounded(consumer, style);
    }

    @FunctionalInterface
    public interface Hud {
        void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta);
    }

    public static HudElement hud(Hud body) {
        return g -> body.extractRenderState(g, g.deltaTracker());
    }

    public static HudElement exportCrosshair(HudElement crosshair) {
        return g -> {
            if (!MemoryExport.interfaceExport()) crosshair.extractRenderState(g);
        };
    }

    /** Draws {@code element} except while {@code hidden} says otherwise. */
    public static HudElement hideable(HudElement element, java.util.function.BooleanSupplier hidden) {
        return g -> {
            if (!hidden.getAsBoolean()) element.extractRenderState(g);
        };
    }

    public interface ScreenOverlay {
        void draw(Screen screen, GuiGraphicsExtractor g, int mouseX, int mouseY, float delta);
    }

    public static void afterExtract(Screen screen, ScreenOverlay overlay) {
        ScreenEvents.afterExtract(screen).register((s, g) -> overlay.draw(s, g, g.mouseX(), g.mouseY(), g.partialTicks()));
    }

    public static boolean leftPressed() {
        return (org.lwjgl.sdl.SDLMouse.SDL_GetMouseState((java.nio.FloatBuffer) null, null) & 1) != 0;
    }

    public static CommonListenerCookie viewerCookie(GameProfile camera) {
        return new CommonListenerCookie(new LevelLoadTracker(), camera, MemoryNative.noTelemetry(),
                ClientRegistryLayer.createRegistryAccess().compositeAccess(), FeatureFlags.DEFAULT_FLAGS, null, null,
                new TitleScreen(), new HashMap<>(), null, java.util.Map.of(), ServerLinks.EMPTY, new HashMap<>(), true, net.minecraft.commands.SuggestionBox.EMPTY);
    }

    public static void panorama(com.aurora.client.mixin.ScreenPanoramaAccessor panorama, GuiGraphicsExtractor g, float delta) {
        panorama.aurora$invokeRenderPanorama(g);
    }

    public static net.minecraft.client.resources.sounds.SimpleSoundInstance alert(net.minecraft.sounds.SoundEvent event) {
        return net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.core.Holder.direct(event), 1.0f, 0.25f);
    }

    public static void addText(GuiGraphicsExtractor g, net.minecraft.client.renderer.state.gui.GuiTextRenderState state) {
        g.guiRenderState.addText(state);
    }
}
