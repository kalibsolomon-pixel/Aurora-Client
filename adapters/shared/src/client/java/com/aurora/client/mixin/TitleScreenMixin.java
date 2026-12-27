package com.aurora.client.mixin;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.FeatureHealth;
import com.aurora.client.screen.AuroraScreen;
import com.aurora.client.screen.AuroraTitleScreen;
import com.aurora.client.screen.MenuShortcuts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Use Aurora's title or keep Minecraft's menu stack, mod buttons and credits intact. */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {

    protected TitleScreenMixin(Component title) { super(title); }

    @Inject(method = "init", at = @At("HEAD"), cancellable = true)
    private void aurora$redirect(CallbackInfo ci) {
        if (!AuroraConfig.get().customTitleScreen) return;

        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        NativeUi.setScreen(client, new AuroraTitleScreen());
        ci.cancel();
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void aurora$addShortcuts(CallbackInfo ci) {
        if (AuroraConfig.get().customTitleScreen) return;

        // The band above the logo stays free even at the smallest GUI scale.
        int gap = 4;
        int w = Math.min(96, (width - 4 * gap) / 3);
        int right = width - gap - w;
        addRenderableWidget(MenuShortcuts.vanillaButton(right - 2 * (w + gap), gap, w,
                Component.translatable("aurora.button.aurora_settings"),
                () -> NativeUi.setScreen(minecraft, AuroraScreen.openMenu())));
        addRenderableWidget(MenuShortcuts.vanillaButton(right - w - gap, gap, w,
                Component.translatable("options.fullscreen"), () -> MenuShortcuts.toggleFullscreen(minecraft)));
        var style = MenuShortcuts.vanillaButton(right, gap, w, Component.translatable("aurora.title.aurora_menus"),
                () -> MenuShortcuts.setAuroraMenus(minecraft, true));
        String issue = FeatureHealth.noteFor("custom_title");
        style.active = issue == null;
        style.setTooltip(Tooltip.create(issue == null ? Component.translatable("aurora.title.use_aurora_menus")
                : Component.literal(issue)));
        addRenderableWidget(style);
    }
}
