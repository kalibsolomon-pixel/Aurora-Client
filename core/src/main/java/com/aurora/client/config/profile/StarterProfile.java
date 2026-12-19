package com.aurora.client.config.profile;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.HudBackground;
import com.aurora.client.config.AuroraConfig.ModuleLayout;
import com.aurora.client.hud.HudAnchor;

/** Repeatable starting points. Only the player's editable copies are persisted. */
public enum StarterProfile {
    PVP("PvP"), SMP("SMP"), MINIMAL("Minimal");

    private final String label;

    StarterProfile(String label) { this.label = label; }

    public String label() { return label; }

    AuroraConfig settings() {
        AuroraConfig cfg = new AuroraConfig();
        cfg.keystrokesEnabled = false;
        cfg.toggleSprintSneakHudEnabled = false;
        cfg.saturationBarEnabled = true;
        cfg.hitboxEnabled = this != SMP;
        cfg.crosshairEnabled = this == PVP;

        cfg.infoEnabled = this != SMP;
        cfg.showFps = this == PVP;
        cfg.infoShowPing = this == PVP;
        cfg.showCoords = this == MINIMAL;
        cfg.infoBgMode = this == PVP ? HudBackground.SOLID : HudBackground.NONE;

        cfg.armorHudEnabled = this != MINIMAL;
        cfg.potionHudEnabled = this != MINIMAL;
        cfg.armorHudBgMode = cfg.potionBgMode = this == PVP ? HudBackground.SOLID : HudBackground.VANILLA;
        cfg.armorAlertEnabled = this == SMP;
        cfg.armorAlertHudEnabled = this == SMP;

        cfg.minimapEnabled = this == SMP;
        cfg.minimapShowCoords = false;
        cfg.worldMapEnabled = this != PVP;
        cfg.waypointsEnabled = this == SMP;
        cfg.deathWaypointEnabled = this != PVP;

        // Keep armor clear of the centered hotbar as GUI width changes.
        if (this == PVP) {
            cfg.moduleLayouts.put("armor", new ModuleLayout(HudAnchor.TOP_LEFT, 4, 34, true, 1f));
        } else if (this == SMP) {
            cfg.minimapSize = 96;
            cfg.moduleLayouts.put("minimap", new ModuleLayout(HudAnchor.TOP_LEFT, 6, 6, true, 1f));
            int armorY = cfg.minimapSize + 14;
            cfg.moduleLayouts.put("armor", new ModuleLayout(HudAnchor.TOP_LEFT, 6, armorY, true, 1f));
            cfg.moduleLayouts.put("armor_alert", new ModuleLayout(HudAnchor.TOP_LEFT, 6, armorY + 39, true, 1f));
        }
        return cfg;
    }
}
