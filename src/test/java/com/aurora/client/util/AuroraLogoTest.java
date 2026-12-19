package com.aurora.client.util;

import com.aurora.client.SourceTree;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.NametagMigrator;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import net.minecraft.world.entity.player.PlayerModelPart;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AuroraLogoTest {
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

    @Test void freshAndUpgradedInstallsShowAndShareUnlessTurnedOff() throws Exception {
        var defaults = new AuroraConfig();
        assertTrue(defaults.nametagAuroraLogo && defaults.shareAuroraLogo);
        var release = JsonParser.parseString(Files.readString(SourceTree.resolve(
                "src/client/resources/assets/aurora/defaults/3.2.0.json"))).getAsJsonObject();
        var old = JsonParser.parseString("{}").getAsJsonObject();
        NametagMigrator.migrateConfig(old.asMap());
        for (String field : new String[]{"shareAuroraLogo", "nametagAuroraLogo"}) {
            assertTrue(release.get(field).getAsBoolean());
            assertTrue(old.get(field).getAsBoolean());
            old.addProperty(field, false);
            NametagMigrator.migrateConfig(old.asMap());
            assertFalse(old.get(field).getAsBoolean());
        }
    }
}
