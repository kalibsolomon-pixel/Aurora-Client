package com.aurora.client.config;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DisplayMigratorTest {
    @Test void keepsOldEffectsAndCombinesBothTotemMultipliersOnce() {
        var data = JsonParser.parseString("""
                {"noFogEnabled":true,"motionBlurStrength":0.3,"totemTweaksEnabled":true,
                 "totemParticleScale":35,"particleScale":{"minecraft:totem_of_undying":0.5}}
                """).getAsJsonObject();
        DisplayMigrator.migrate(data.asMap());
        assertTrue(data.get("overlaysEnabled").getAsBoolean());
        assertTrue(data.get("visualEffectsEnabled").getAsBoolean());
        data.addProperty("overlaysEnabled", false);
        DisplayMigrator.migrate(data.asMap());
        assertFalse(data.get("overlaysEnabled").getAsBoolean());
        assertTrue(data.get("noFogEnabled").getAsBoolean());
        assertEquals(.175, data.getAsJsonObject("particleScale").get("minecraft:totem_of_undying").getAsDouble(), .00001);
    }

    @Test void fireAloneActivatesOnlyOverlays() {
        var data = JsonParser.parseString("{\"fireOverlayOpacity\":0.35}").getAsJsonObject();
        DisplayMigrator.migrate(data.asMap());
        assertTrue(data.get("overlaysEnabled").getAsBoolean());
        assertFalse(data.get("visualEffectsEnabled").getAsBoolean());
    }
}
