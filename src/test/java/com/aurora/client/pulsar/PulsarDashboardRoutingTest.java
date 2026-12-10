package com.aurora.client.pulsar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.phenomena.gui.ui.Layout;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Pulsar's dashboard is its feature detail screen: the card opens it with no intermediate page. */
class PulsarDashboardRoutingTest {
    private static final Path SCREEN = Path.of("adapters/shared/src/client/java/com/aurora/client/screen");

    @Test
    void featureCardOpensTheDashboard() throws Exception {
        String detail = Files.readString(SCREEN.resolve("FeatureDetailScreen.java"));
        assertTrue(detail.contains("if (\"pulsar\".equals(meta.id)) return new dev.phenomena.gui.screens.PhenomenaScreen(parent);"));
        String registry = Files.readString(SCREEN.resolve("FeatureRegistry.java"));
        assertFalse(registry.contains("mappingAction(\"Open Pulsar\""), "no navigation row to a second screen");
    }

    @Test
    void searchHitsOpenTheMatchingSettingsSection() throws Exception {
        String main = Files.readString(SCREEN.resolve("AuroraScreen.java"));
        assertTrue(main.contains("dashboard.showSetting(resultVia.get(m.id))"));
    }

    @Test
    void tabsShrinkInProportionWhenTheRowIsShort() {
        var tabs = Layout.fitted(10, 0, 100, 16, new int[] {60, 30, 90}, 2);
        assertEquals(110, tabs.getLast().right(), "the row never exceeds its width");
        assertTrue(tabs.get(2).w() > tabs.get(0).w() && tabs.get(0).w() > tabs.get(1).w(), "longer labels keep more room");
        var roomy = Layout.fitted(0, 0, 300, 16, new int[] {60, 30, 90}, 2);
        assertEquals(60 + (300 - 4 - 180) / 3, roomy.getFirst().w(), "spare room is shared equally");
    }
}
