package com.aurora.client.config;

import com.aurora.client.SourceTree;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Text options: fonts at every weight, the Inter Italic migration and the HUD shadow (2026-11-12). */
class TextOptionsTest {
    private static final Logger LOG = LoggerFactory.getLogger("TextOptionsTest");
    private static final Path FONTS = Path.of("adapters/shared/src/client/resources/assets/aurora/font");

    @Test void everyFamilyHasEveryWeightAndItsItalics() throws Exception {
        for (AuroraConfig.FontType font : AuroraConfig.FontType.choices()) {
            assertNotNull(font.fileStem());
            String provider = font.fileStem().replace('-', '_');
            for (AuroraConfig.TextWeight weight : AuroraConfig.TextWeight.values()) {
                for (boolean italic : new boolean[]{false, true}) {
                    for (String ui : new String[]{"", "_ui", "_7", "_10", "_title", "_12", "_13"}) {
                        String id = provider + "_" + weight.suffix() + (italic ? "_italic" : "") + ui;
                        Path json = FONTS.resolve(id + ".json");
                        assertTrue(Files.exists(json), id);
                        String file = JsonParser.parseString(Files.readString(json)).getAsJsonObject()
                                .getAsJsonArray("providers").get(0).getAsJsonObject().get("file").getAsString();
                        String resolved = com.aurora.client.ui.util.VariableFontAxis.resolveResource(
                                net.minecraft.resources.Identifier.parse(file)).getPath();
                        assertTrue(Files.exists(FONTS.resolve(resolved)), id + " -> " + file + " (resolved: " + resolved + ")");
                    }
                }
            }
        }
        String renderer = SourceTree.read("ui/util/AuroraFontRenderer.java");
        assertTrue(renderer.contains("family + \"_\" + weight.suffix() + (realItalic ? \"_italic\" : \"\") + sizeSuffix"),
                "the renderer resolves the same ids tools/build_fonts.py writes");
        assertFalse(Files.exists(FONTS.resolve("inter-frozen-medium.ttf")), "the single-weight files are gone");
    }

    @Test void retiredFontsResolveToTheSameSelectableFamilyInProfilesAndConfig() {
        for (String old : new String[]{"OSWALD", "QUICKSAND", "SANSSERIF"}) {
            var json = "{\"activeFont\":\"" + old + "\",\"textItalic\":true}";
            var migrated = JsonParser.parseString(TextStyleMigrator.migrateConfigJson(json, LOG)).getAsJsonObject();
            Map<String, JsonElement> fields = new HashMap<>(Map.of("activeFont", new JsonPrimitive(old)));
            TextStyleMigrator.migrateProfileFields(fields, LOG);
            assertEquals(migrated.get("activeFont"), fields.get("activeFont"));
            assertTrue(java.util.List.of(AuroraConfig.FontType.choices()).contains(
                    AuroraConfig.FontType.valueOf(fields.get("activeFont").getAsString())));
            assertTrue(migrated.get("textItalic").getAsBoolean());
        }
    }

    @Test void interItalicBecomesInterWithItalicOn() {
        String json = "{\"activeFont\":\"INTER_ITALIC\",\"zoomLevel\":4.0}";
        var migrated = JsonParser.parseString(TextStyleMigrator.migrateConfigJson(json, LOG)).getAsJsonObject();
        assertEquals("INTER", migrated.get("activeFont").getAsString());
        assertTrue(migrated.get("textItalic").getAsBoolean());
        assertEquals(4.0, migrated.get("zoomLevel").getAsDouble(), "everything else is kept");

        String current = "{\"activeFont\":\"ROBOTO\",\"textItalic\":false}";
        assertEquals(current, TextStyleMigrator.migrateConfigJson(current, LOG), "a current config is left untouched");

        Map<String, JsonElement> fields = new HashMap<>(Map.of("activeFont", new JsonPrimitive("INTER_ITALIC")));
        TextStyleMigrator.migrateProfileFields(fields, LOG);
        assertEquals("INTER", fields.get("activeFont").getAsString());
        assertTrue(fields.get("textItalic").getAsBoolean());
    }

    @Test void defaultsKeepTodaysLook() {
        AuroraConfig fresh = new AuroraConfig();
        assertEquals(AuroraConfig.TextWeight.MEDIUM, fresh.textWeight, "Medium is what every family shipped before");
        assertFalse(fresh.textItalic);
        assertFalse(fresh.textUnderline);
        assertEquals(AuroraConfig.TextCase.NORMAL, fresh.textCase);
        // HUD text gained the Normal drop shadow as its factory default (owner decision 2026-11-14).
        assertEquals(AuroraConfig.TextShadow.NORMAL, fresh.textHudShadow);
        assertTrue(fresh.searchInstant);
        assertEquals(2, fresh.searchTypoTolerance);
        assertFalse(java.util.Arrays.asList(AuroraConfig.FontType.choices()).contains(AuroraConfig.FontType.INTER_ITALIC),
                "the picker no longer offers Inter Italic");
    }

    @Test void captionStepSitsOneSizeBelowBodyAcrossAllTextSizes() throws Exception {
        for (AuroraConfig.TextSize size : AuroraConfig.TextSize.values()) {
            assertEquals(size.bodyPx() - 1, size.captionPx(), size + " caption is one unit below body");
            assertTrue(size.captionPx() * 1.5f >= 10f, size + " caption stays at least 10 device px at smallest Menu size");
            Path sample = FONTS.resolve("inter_medium" + size.captionSuffix() + ".json");
            assertTrue(Files.exists(sample), "provider exists for " + size + " caption: " + sample);
            double providerSize = JsonParser.parseString(Files.readString(sample)).getAsJsonObject()
                    .getAsJsonArray("providers").get(0).getAsJsonObject().get("size").getAsDouble();
            assertEquals(size.captionPx(), providerSize, 0.01, "provider raster size matches " + size + ".captionPx()");
        }
        assertEquals(7, AuroraConfig.TextSize.DEFAULT.captionPx());
        assertEquals("_7", AuroraConfig.TextSize.DEFAULT.captionSuffix());
        assertEquals(8, AuroraConfig.TextSize.LARGE.captionPx());
        assertEquals("_ui", AuroraConfig.TextSize.LARGE.captionSuffix());
        assertEquals(9, AuroraConfig.TextSize.LARGEST.captionPx());
        assertEquals("", AuroraConfig.TextSize.LARGEST.captionSuffix());
    }

    @Test void auroraFontsRasterizeAtTheScreensPixelSize() throws Exception {
        String mixin = SourceTree.read("mixin/TrueTypeProviderDefinitionMixin.java");
        assertTrue(mixin.contains("\"aurora\".equals(self.location().getNamespace()) ? AuroraFontQuality.oversample() : oversample"),
                "only Aurora's providers change, and they take the GUI scale");
        String quality = SourceTree.read("ui/util/AuroraFontQuality.java");
        assertTrue(quality.contains("if (changed) set.reload(next, options);"), "a scale change swaps providers in place");
        assertTrue(quality.contains("swap.getKey().close();"), "replaced providers are closed");
        // Providers load in parallel; one shared scale missed those rasterized before the window
        // had its GUI scale (blocky headings and titles, 2026-11-18). Each keeps its own.
        assertTrue(quality.contains("SCALES.put(provider, scale != null ? scale : rasterScale);"),
                "each provider records the scale it was rasterized at");
        assertTrue(quality.contains("if (!anyStale(scale)) {"),
                "a provider left at another scale is re-rasterized even when the last load matched");
        // The scan of every provider runs after a registration, not every frame (2026-11-20 profile:
        // 1.3% of render-thread samples).
        assertTrue(quality.contains("REGISTRATIONS.incrementAndGet();")
                        && quality.contains("if (registered == checkedRegistrations && scale == checkedScale) return;"),
                "providers are re-checked after each registration");
        assertTrue(SourceTree.read("ui/component/GlassSurface.java").contains("com.aurora.client.ui.util.AuroraFontQuality.beginFrame();"),
                "the swap runs at the frame boundary (glass rule 10)");
        for (String v : new String[]{"26.1", "26.2", "26.3"}) {
            String json = Files.readString(Path.of("adapters/minecraft-" + v + "/src/client/resources/aurora.mixins.json"));
            for (String m : new String[]{"TrueTypeProviderDefinitionMixin", "FontManagerAccessor", "FontSetAccessor", "MinecraftFontManagerAccessor"}) {
                assertTrue(json.contains("\"" + m + "\""), v + " lists " + m);
            }
        }
    }

    @Test void armorDurabilityUsesTheHudShadowWithoutANumberBackground() {
        String armor = SourceTree.read("hud/module/ArmorModule.java");
        String readout = armor.substring(armor.indexOf("private void drawFitted("),
                armor.indexOf("private static void drawDurabilityBar("));
        assertTrue(readout.contains("HudTextPainter.draw("));
        assertFalse(readout.contains("ctx.fill("), "durability numbers have no separate background");
    }

    @Test void hudTextGoesThroughThePainter() throws Exception {
        for (Path root : new Path[]{SourceTree.SHARED, SourceTree.CLIENT}) {
            try (var files = Files.walk(root.resolve("com/aurora/client/hud"))) {
                for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                    if (file.getFileName().toString().equals("HudTextPainter.java")) continue;
                    String src = Files.readString(file);
                    assertFalse(src.contains("ctx.text("), file + " draws HUD text without the shadow option");
                }
            }
        }
    }
}
