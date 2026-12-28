package com.aurora.client.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HitboxSettingsTest {
    @Test void targetStylesRespectGroupVisibility() {
        var groups = new HitboxSettings();
        for (var type : HitboxSettings.Type.values()) {
            var group = groups.group(type);
            assertSame(group.normal, group.resolve(false));
            assertSame(group.targeted, group.resolve(true));
            assertNotSame(group.normal, group.targeted);
            group.target = HitboxSettings.Target.NORMAL;
            assertSame(group.normal, group.resolve(true));
            group.target = HitboxSettings.Target.HIDDEN;
            assertNull(group.resolve(true));
            assertSame(group.normal, group.resolve(false));
            group.target = HitboxSettings.Target.CUSTOM;
            group.showNormal = false;
            assertNull(group.resolve(false));
            assertSame(group.targeted, group.resolve(true));
            group.showNormal = true;
            group.enabled = false;
            assertNull(group.resolve(false));
            assertNull(group.resolve(true));
        }
    }

    @Test void defaultsKeepTheReleasedColorsAndProjectileOverride() {
        var groups = new AuroraConfig().hitboxGroups;
        assertEquals(-2783, groups.players.normal.color);
        assertEquals(-6291456, groups.players.targeted.color);
        assertEquals(-256, groups.projectiles.normal.color);
        assertEquals(-256, groups.projectiles.targeted.color);
        groups.projectiles.targeted.color = 123;
        assertEquals(123, groups.projectiles.resolve(true).color);
        assertEquals(-256, groups.projectiles.resolve(false).color);
    }
}
