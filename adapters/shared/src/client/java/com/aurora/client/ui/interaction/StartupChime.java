package com.aurora.client.ui.interaction;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.AlertManager;
import com.aurora.client.screen.AuroraTitleScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;

/** The title can initialize behind the initial reload overlay, before sounds are available. */
public final class StartupChime {
    private boolean settled;

    public void tick(Minecraft client) {
        if (settled) return;
        if (client.level != null) {
            settled = true; // Quick Play bypassed the menu.
            return;
        }
        if (!client.isGameLoadFinished() || NativeUi.overlay(client) != null) return;
        var screen = NativeUi.screen(client);
        if (screen instanceof TitleScreen || screen instanceof AuroraTitleScreen) {
            settled = true;
            AuroraConfig cfg = AuroraConfig.get();
            if (cfg.startupChime) AlertManager.playSound(cfg.startupChimeSound);
        }
    }
}
