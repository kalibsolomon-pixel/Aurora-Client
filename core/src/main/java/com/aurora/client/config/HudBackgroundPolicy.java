package com.aurora.client.config;

import java.lang.reflect.Modifier;
import java.util.Set;

/**
 * Only Armor HUD and Potion HUD support vanilla backgrounds. Fold older
 * selections elsewhere to Solid on config load and every profile apply.
 */
public final class HudBackgroundPolicy {

    private HudBackgroundPolicy() {}

    /** Fields where a vanilla resource actually backs the module. */
    private static final Set<String> VANILLA_ALLOWED = Set.of(
            "armorHudBgMode",   // Armor HUD draws the hotbar-sprite strip
            "potionBgMode");    // Potion HUD draws vanilla status-effect slots

    public static void normalize(AuroraConfig cfg) {
        if (cfg == null) return;
        for (var field : AuroraConfig.class.getFields()) {
            int mod = field.getModifiers();
            if (Modifier.isStatic(mod) || Modifier.isFinal(mod)) continue;
            if (field.getType() != AuroraConfig.HudBackground.class) continue;
            if (VANILLA_ALLOWED.contains(field.getName())) continue;
            try {
                if (field.get(cfg) == AuroraConfig.HudBackground.VANILLA) {
                    field.set(cfg, AuroraConfig.HudBackground.SOLID);
                }
            } catch (IllegalAccessException ignored) {
                // Public fields on our own class cannot fail; keep the pass total.
            }
        }
    }
}
