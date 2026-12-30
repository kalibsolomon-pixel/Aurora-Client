package com.aurora.client.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HitboxSettingsTest {
    @Test void fillsFollowVisibilityReachAndSnapshots() {
        var groups = new HitboxSettings();
        var group = groups.players;
        assertFalse(groups.hasFill());
        group.normal.fill = true;
        group.normal.fillColor = 0x40112233;
        group.normal.reachColor = 0x80445566;
        assertTrue(groups.hasFill());
        assertEquals(group.normal.fillColor, group.resolve(false).fillArgb(true));
        group.normal.changeInReach = true;
        var saved = groups.snapshotCopy();
        group.normal.fill = false;
        assertFalse(groups.hasFill());
        assertEquals(0x40112233, saved.players.resolve(false).fillArgb(false));
        assertEquals(0x80445566, saved.players.resolve(false).fillArgb(true));
        assertEquals(0, saved.players.resolve(true).fillArgb(true));
        group.targeted.fill = true;
        assertTrue(groups.hasFill());
        group.target = HitboxSettings.Target.HIDDEN;
        assertFalse(groups.hasFill());
        var old = new com.google.gson.Gson().fromJson("{\"players\":{\"normal\":{\"width\":3}}}", HitboxSettings.class);
        assertFalse(old.hasFill());
        assertEquals(3, old.players.normal.width);
    }

    @Test void reachUsesNearestPointAndIncludesBoundary() {
        assertTrue(HitboxSettings.withinReach(4, 1, 0, 0, 0, 0, 1, 2, 1, 9));
        assertFalse(HitboxSettings.withinReach(4.01, 1, 0, 0, 0, 0, 1, 2, 1, 9));
        assertFalse(HitboxSettings.withinReach(-2, 4, -2, 0, 0, 0, 1, 2, 1, 9));
        assertTrue(HitboxSettings.withinReach(0.5, 1, 0.5, 0, 0, 0, 1, 2, 1, 0));
    }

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
