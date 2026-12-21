package com.aurora.client.util;

import com.aurora.client.SourceTree;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.NametagMigrator;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import javax.imageio.ImageIO;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerModelPart;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AuroraLogoTest {
    @Test void badgeFiltersKeepTheSameAdvanceAndUseNarrowerEdgesAtLargerSizes() throws Exception {
        var sheet = ImageIO.read(getClass().getResource("/assets/aurora/textures/font/nametag_logo.png"));
        int width = sheet.getWidth() / 4;
        int previousEdges = Integer.MAX_VALUE;
        for (int tier = 0; tier < 4; tier++) {
            var mark = PlayerNameLogo.prefix(Component.empty(), 12 << tier);
            assertEquals(0xe000 + tier, mark.getString().codePointAt(0));
            int ink = 0, edges = 0;
            for (int y = 0; y < sheet.getHeight(); y++) {
                for (int x = 0; x < width; x++) {
                    int alpha = sheet.getRGB(tier * width + x, y) >>> 24;
                    if (alpha == 0) continue;
                    ink = Math.max(ink, x + 1);
                    if (alpha < 255) edges++;
                }
            }
            assertEquals(9, Math.round(9f * ink / sheet.getHeight()) + 1);
            assertTrue(edges > 0 && edges < previousEdges);
            previousEdges = edges;
        }
    }

    @Test void tabAndWorldNamesKeepTheirFormattingAndNeverShareMutableSuffixes() {
        var name = Component.literal("[VIP] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal("Example").withStyle(ChatFormatting.ITALIC));
        var tab = PlayerNameLogo.prefix(name, 27);
        var world = PlayerNameLogo.prefix(name, 48).append("  42ms");
        assertEquals("\ue001 [VIP] Example", tab.getString());
        assertEquals("\ue002 [VIP] Example  42ms", world.getString());
        assertEquals("[VIP] Example", name.getString());
        assertSame(name, tab.getSiblings().getLast());
        assertTrue(tab.getStyle().isEmpty());
        assertNotEquals(name.getStyle().getFont(), tab.getSiblings().getFirst().getStyle().getFont());
    }

    @Test void loginBrandPreservesLoaderAndOtherModsAndRespectsOptOut() {
        assertEquals("fabric,aurora", AuroraLogo.loginBrand("fabric", true));
        assertEquals("other,fabric,aurora", AuroraLogo.loginBrand("other,fabric", true));
        assertEquals("auroraplus,aurora", AuroraLogo.loginBrand("auroraplus", true));
        for (String original : new String[]{"fabric", "other,fabric", "vanilla", ""}) {
            assertSame(original, AuroraLogo.loginBrand(original, false));
        }
        for (String original : new String[]{"aurora", "fabric,aurora", "other, Aurora ,fabric", ""}) {
            assertSame(original, AuroraLogo.loginBrand(original, true));
        }
    }

    @Test void echoDistinguishesUninitializedMetadataFromAnUnmarkedAvatar() {
        assertEquals(AuroraLogo.Echo.UNKNOWN, AuroraLogo.echo((byte) 0));
        assertEquals(AuroraLogo.Echo.ABSENT, AuroraLogo.echo((byte) 127));
        assertEquals(AuroraLogo.Echo.PRESENT, AuroraLogo.echo((byte) 128));
        assertEquals(AuroraLogo.Echo.PRESENT, AuroraLogo.echo((byte) 255));
    }

    @Test void everySkinCombinationRoundTripsIndependentlyOfTheBadge() {
        int mask = 0;
        for (var part : PlayerModelPart.values()) mask |= part.getMask();
        assertEquals(0x7f, mask);
        for (int parts = 0; parts <= mask; parts++) {
            assertFalse(AuroraLogo.shared((byte) parts));
            assertEquals(parts, AuroraLogo.share(parts, false));
            int shared = AuroraLogo.share(parts, true);
            assertEquals(parts, shared & mask);
            assertTrue(AuroraLogo.shared((byte) shared));
        }
    }

    @Test void disablingDecorationsPreservesStylePrivacyAndSharing() {
        var config = new AuroraConfig();
        config.nametagStyleScale = 1.5;
        config.streamerModeEnabled = true;
        config.shareAuroraLogo = false;
        config.nametagsEnabled = false;
        assertFalse(config.showAuroraLogo());
        assertEquals(1.0, config.effectiveNametagScale());
        config.nametagsEnabled = true;
        assertTrue(config.showAuroraLogo());
        assertEquals(1.5, config.effectiveNametagScale());
        assertTrue(config.streamerModeEnabled);
        assertFalse(config.shareAuroraLogo);
    }

    @Test void freshAndUpgradedInstallsShowAndShareUnlessTurnedOff() throws Exception {
        var defaults = new AuroraConfig();
        assertTrue(defaults.nametagAuroraLogo && defaults.shareAuroraLogo);
        var release = JsonParser.parseString(Files.readString(SourceTree.resolve(
                "src/client/resources/assets/aurora/defaults/3.2.0.json"))).getAsJsonObject();
        var old = JsonParser.parseString("{}").getAsJsonObject();
        NametagMigrator.migrateConfig(old.asMap());
        for (String field : new String[]{"shareAuroraLogo", "nametagAuroraLogo", "nametagsEnabled"}) {
            assertTrue(release.get(field).getAsBoolean());
            assertTrue(old.get(field).getAsBoolean());
            old.addProperty(field, false);
            NametagMigrator.migrateConfig(old.asMap());
            assertFalse(old.get(field).getAsBoolean());
        }
    }
}
