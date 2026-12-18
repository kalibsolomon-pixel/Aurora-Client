package com.aurora.client.screen;

import com.aurora.client.config.TitleBackdrop;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TitleScenesTest {
    @Test void everySessionChoiceHasACompleteSquareCube() throws Exception {
        assertEquals(List.of("polar_ocean", "frozen_inlet", "cherry_grove", "violet_mesa",
            "starlit_shore", "alpine_ridge", "rose_savanna", "coral_dunes"), BrowserTheme.AURORA_SCENES);
        assertTrue(BrowserTheme.AURORA_SCENES.contains(BrowserTheme.SESSION_SCENE));
        for (String scene : BrowserTheme.AURORA_SCENES) {
            for (int face = 0; face < 6; face++) {
                String path = "/assets/aurora/panoramas/" + scene + "/" + face + ".jpg";
                try (var input = getClass().getResourceAsStream(path)) {
                    assertNotNull(input, path);
                    var image = ImageIO.read(input);
                    assertEquals(1152, image.getWidth(), path);
                    assertEquals(1152, image.getHeight(), path);
                }
            }
        }
    }

    @Test void previewChoicesShowDifferentAuroraHorizons() throws Exception {
        var horizons = new java.util.HashSet<Integer>();
        for (String scene : List.of("polar_ocean", "cherry_grove", "violet_mesa")) {
            String path = "/assets/aurora/textures/preview/" + scene + ".png";
            try (var input = getClass().getResourceAsStream(path)) {
                assertNotNull(input, path);
                var image = ImageIO.read(input);
                assertEquals(1152, image.getWidth(), path);
                assertEquals(576, image.getHeight(), path);
                assertTrue(horizons.add(java.util.Arrays.hashCode(image.getRGB(0, 288, 1152, 1, null, 0, 1152))), path);
            }
        }
    }

    @Test void oldChoicesSurviveConfigLoadAndProfileApplication() {
        for (boolean pack : new boolean[]{false, true}) {
            var json = "{\"customTitlePanorama\":" + pack + "}";
            var expected = pack ? "RESOURCE_PACK" : "GRADIENT";
            var fields = JsonParser.parseString(json).getAsJsonObject().asMap();
            TitleBackdrop.migrate(fields);
            assertEquals(expected, fields.get("customTitleBackdrop").getAsString());
            assertEquals(fields, JsonParser.parseString(TitleBackdrop.migrateConfig(json)).getAsJsonObject().asMap());
        }
        var explicit = "{\"customTitleBackdrop\":\"ROTATION\",\"customTitlePanorama\":false}";
        assertEquals("{\"customTitleBackdrop\":\"ROTATION\"}", TitleBackdrop.migrateConfig(explicit));
        assertEquals("{}", TitleBackdrop.migrateConfig("{}"));
    }
}
