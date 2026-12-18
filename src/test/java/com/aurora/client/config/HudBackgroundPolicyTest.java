package com.aurora.client.config;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HudBackgroundPolicyTest {
    private static final Set<String> VANILLA_FIELDS = Set.of("armorHudBgMode", "potionBgMode");

    @Test
    void onlyArmorAndPotionOfferTheFullDropdown() {
        String registry = SourceTree.read("screen/FeatureRegistry.java");
        var fullDropdowns = Pattern.compile("AuroraConfig\\.HudBackground\\.class,\\s*\\(\\) -> cfg\\.(\\w+)")
                .matcher(registry).results().map(match -> match.group(1)).collect(Collectors.toSet());
        assertEquals(VANILLA_FIELDS, fullDropdowns);
    }

    @Test
    void defaultsAndLegacyValuesRespectThePolicyForEveryBackground() throws IllegalAccessException {
        AuroraConfig defaults = AuroraConfig.defaults();
        AuroraConfig legacy = new AuroraConfig();
        for (var field : AuroraConfig.class.getFields()) {
            if (field.getType() == AuroraConfig.HudBackground.class) {
                field.set(legacy, AuroraConfig.HudBackground.VANILLA);
            }
        }
        HudBackgroundPolicy.normalize(legacy);
        for (var field : AuroraConfig.class.getFields()) {
            if (field.getType() != AuroraConfig.HudBackground.class) continue;
            boolean vanilla = VANILLA_FIELDS.contains(field.getName());
            assertEquals(vanilla, field.get(defaults) == AuroraConfig.HudBackground.VANILLA, field.getName());
            assertEquals(vanilla ? AuroraConfig.HudBackground.VANILLA : AuroraConfig.HudBackground.SOLID,
                    field.get(legacy), field.getName());
        }
    }

    @Test
    void nonVanillaValuesAreUntouched() {
        AuroraConfig cfg = new AuroraConfig();
        cfg.infoBgMode = AuroraConfig.HudBackground.NONE;
        cfg.armorHudBgMode = AuroraConfig.HudBackground.SOLID;
        cfg.potionBgMode = AuroraConfig.HudBackground.NONE;
        HudBackgroundPolicy.normalize(cfg);
        assertEquals(AuroraConfig.HudBackground.NONE, cfg.infoBgMode);
        assertEquals(AuroraConfig.HudBackground.SOLID, cfg.armorHudBgMode);
        assertEquals(AuroraConfig.HudBackground.NONE, cfg.potionBgMode);
    }

    @Test
    void idempotent() {
        AuroraConfig cfg = new AuroraConfig();
        cfg.infoBgMode = AuroraConfig.HudBackground.VANILLA;
        cfg.armorHudBgMode = AuroraConfig.HudBackground.VANILLA;
        HudBackgroundPolicy.normalize(cfg);
        HudBackgroundPolicy.normalize(cfg);
        HudBackgroundPolicy.normalize(cfg);
        assertEquals(AuroraConfig.HudBackground.SOLID, cfg.infoBgMode);
        assertEquals(AuroraConfig.HudBackground.VANILLA, cfg.armorHudBgMode);
    }

    @Test
    void nullConfigIsSafe() {
        HudBackgroundPolicy.normalize(null);
    }
}
