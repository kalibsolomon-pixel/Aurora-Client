package com.aurora.client.config;

import com.aurora.client.config.profile.PortableProfile;
import com.aurora.client.config.profile.Profile;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DisplayMigratorTest {
    @Test void oldShieldSettingsNeverOptIntoTrackingOtherPlayers() {
        var copy = new Profile();
        copy.fields.put("shieldStatusShowOthers", new com.google.gson.JsonPrimitive(true));
        PortableProfile.overlay("Aurora-1:{\"shieldStatusEnabled\":true}", copy);
        assertFalse(copy.fields.get("shieldStatusShowOthers").getAsBoolean());
        assertTrue(copy.fields.get("shieldStatusEnabled").getAsBoolean());
        copy.fields.put("shieldStatusShowOthers", new com.google.gson.JsonPrimitive(true));
        DisplayMigrator.migrate(copy.fields);
        assertTrue(copy.fields.get("shieldStatusShowOthers").getAsBoolean());
    }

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

    @Test void existingAuroraNightKeepsItsAllDayScheduleWithoutOverwritingNewChoices() {
        var data = new com.google.gson.JsonObject();
        data.addProperty("customSkyMode", "VANILLA");
        DisplayMigrator.migrate(data.asMap());
        assertFalse(data.has("customSkyNightOnly"));
        data.addProperty("customSkyMode", "AURORA_NIGHT");
        DisplayMigrator.migrate(data.asMap());
        assertFalse(data.get("customSkyNightOnly").getAsBoolean());
        data.addProperty("customSkyNightOnly", true);
        DisplayMigrator.migrate(data.asMap());
        assertTrue(data.get("customSkyNightOnly").getAsBoolean());
        assertFalse(data.get("overlaysEnabled").getAsBoolean());
    }

    @Test void importingAnOldSkyOverridesTheDestinationScheduleAndBoundsSliders() {
        var copy = new Profile();
        copy.fields.put("customSkyNightOnly", new com.google.gson.JsonPrimitive(true));
        PortableProfile.overlay("Aurora-1:{\"customSkyMode\":\"AURORA_NIGHT\"}", copy);
        assertFalse(copy.fields.get("customSkyNightOnly").getAsBoolean());
        for (String key : java.util.List.of("customSkyBrightness", "customSkySpeed")) {
            assertThrows(IllegalArgumentException.class,
                    () -> PortableProfile.overlay("Aurora-1:{\"" + key + "\":2.5}", copy));
        }
    }

    @Test void fireAloneActivatesOnlyOverlays() {
        var data = JsonParser.parseString("{\"fireOverlayOpacity\":0.35}").getAsJsonObject();
        DisplayMigrator.migrate(data.asMap());
        assertTrue(data.get("overlaysEnabled").getAsBoolean());
        assertFalse(data.get("visualEffectsEnabled").getAsBoolean());
    }
}
