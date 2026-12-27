package com.aurora.client.screen;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.health.FeatureHealth;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

/** Actions shared by the two title screens and native buttons for Minecraft menus. */
public final class MenuShortcuts {
    private MenuShortcuts() {}

    public static void setAuroraMenus(Minecraft client, boolean enabled) {
        if (enabled && FeatureHealth.blockedGates().contains("customTitleScreen")) return;
        AuroraConfig.get().customTitleScreen = enabled;
        ProfileManager.getInstance().saveEdits();
        // Go through the normal title redirect, with no previous menu on the back stack.
        NativeUi.setScreen(client, new TitleScreen());
    }

    public static void toggleFullscreen(Minecraft client) {
        var option = client.options.fullscreen();
        option.set(!option.get());
        client.options.save();
    }

    /** Fit once during init. Keep the full action available on hover and keyboard focus. */
    public static Button vanillaButton(int x, int y, int width, Component label, Runnable action) {
        return vanillaButton(x, y, width, label, label.getString(), action);
    }

    public static Button vanillaButton(int x, int y, int width, Component label, String compact, Runnable action) {
        var font = Minecraft.getInstance().font;
        boolean fits = font.width(label) <= width - 8;
        var caption = fits ? label : Component.literal(AuroraFontRenderer.ellipsize(font, compact, width - 8, 0));
        var builder = Button.builder(caption, button -> action.run()).bounds(x, y, width, 20);
        if (!fits) builder.tooltip(Tooltip.create(label));
        return builder.build();
    }
}
