package com.aurora.client.config;

import com.aurora.client.config.profile.PortableProfile;
import com.aurora.client.config.profile.Profile;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InfoHudTest {
    @Test void presetsRespectLayoutAndReturnToCustomAfterEdits() {
        var c = AuroraConfig.defaults();
        assertEquals(InfoHud.Preset.DEFAULT, InfoHud.Preset.current(c));
        c.infoSplit = c.infoPanelStyles = true;
        c.infoWorldColor = 123;
        c.infoWorldOrder = 4312;
        for (var p : InfoHud.Preset.values()) {
            if (p == InfoHud.Preset.CUSTOM) continue;
            p.apply(c);
            assertEquals(p, InfoHud.Preset.current(c));
            assertTrue(c.infoSplit && c.infoPanelStyles);
            assertEquals(123, InfoHud.Group.WORLD.color(c));
            assertEquals(4312, c.infoWorldOrder);
        }
        c.showFps = false;
        assertEquals(InfoHud.Preset.CUSTOM, InfoHud.Preset.current(c));
    }

    @Test void orderingSkipsHiddenRowsAndMovesGraphWithLabel() {
        var c = new AuroraConfig();
        assertEquals(312456, InfoHud.first(c.infoPerformanceOrder, 3));
        c.infoPerformanceOrder = 312456;
        c.infoCompact = true;
        var sample = new InfoHud.Lines(c);
        var lines = new ArrayList<String>();
        sample.add(InfoHud.Row.FPS, "FPS: 120");
        sample.add(InfoHud.Row.GRAPH, "Frame time");
        sample.add(InfoHud.Row.MEMORY, "Mem: 33%");
        sample.flush(lines);
        assertEquals(List.of("FT", "FPS 120", "RAM 33%"), lines);
        assertEquals(0, sample.graphIndex);
        assertFalse(InfoHud.validOrder(1123, 4));
        assertTrue(InfoHud.validOrder(4321, 4));
    }

    @Test void clipboardRestoresLegacySwitchesButKeepsUnrelatedPreferences() {
        var copy = new Profile();
        copy.fields.put("overlaysEnabled", new JsonPrimitive(false));
        copy.fields.put("visualEffectsEnabled", new JsonPrimitive(false));
        PortableProfile.overlay("Aurora-1:{\"noFogEnabled\":true,\"motionBlurStrength\":0.4,\"totemTweaksEnabled\":true,\"totemParticleScale\":35}", copy);
        assertTrue(copy.fields.get("overlaysEnabled").getAsBoolean());
        assertTrue(copy.fields.get("visualEffectsEnabled").getAsBoolean());
        assertEquals(.35, copy.fields.get("particleScale").getAsJsonObject().get("minecraft:totem_of_undying").getAsDouble());
        PortableProfile.overlay("Aurora-1:{\"showCoords\":true}", copy);
        assertTrue(copy.fields.get("overlaysEnabled").getAsBoolean());
        PortableProfile.overlay("Aurora-1:{\"overlaysEnabled\":false,\"noFogEnabled\":true}", copy);
        assertFalse(copy.fields.get("overlaysEnabled").getAsBoolean());
        var roundTrip = new Profile();
        PortableProfile.overlay(PortableProfile.encode(copy, PortableProfile.Section.ALL), roundTrip);
        assertEquals(copy.fields.get("particleScale"), roundTrip.fields.get("particleScale"));
    }

    @Test void layoutSharesIncludeSplitAndRetiredFavoritesResolveOnce() {
        var from = new Profile();
        from.fields.put("moduleLayouts", new JsonObject());
        from.fields.put("infoSplit", new JsonPrimitive(true));
        var to = new Profile();
        PortableProfile.overlay(PortableProfile.encode(from, PortableProfile.Section.HUD), to, PortableProfile.Section.HUD);
        assertTrue(to.fields.get("infoSplit").getAsBoolean());
        assertEquals(List.of("overlays", "cps"), DisplayMigrator.destinations(List.of("pack_tweaks", "cps", "no_fog")));
    }
}
