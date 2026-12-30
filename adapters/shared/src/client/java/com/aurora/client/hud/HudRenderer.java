package com.aurora.client.hud;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.hud.module.HudModuleManager;
import com.aurora.client.screen.HudEditorScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.DeltaTracker;

/**
 * Top-level HUD layer. Delegates to HudModuleManager for draggable modules,
 * CrosshairRenderer for the custom crosshair, and SaturationBarRenderer for
 * the hunger saturation overlay.
 */
public class HudRenderer {
    private final CrosshairRenderer crosshair = new CrosshairRenderer();

    public void render(GuiGraphicsExtractor ctx, DeltaTracker tickCounter) {
        boolean wasDrawingHud = com.aurora.client.ui.util.AuroraFontRenderer.isDrawingHud();
        com.aurora.client.ui.util.AuroraFontRenderer.setDrawingHud(true);
        try {
            HudModuleManager mgr = AuroraClient.modules();
            // The editor draws these once, after applying the current pointer position.
            if (mgr != null && !(NativeUi.screen(Minecraft.getInstance()) instanceof HudEditorScreen)) {
                mgr.renderAll(ctx);
            }
            crosshair.render(ctx);
        } finally {
            com.aurora.client.ui.util.AuroraFontRenderer.setDrawingHud(wasDrawingHud);
        }
    }
}
