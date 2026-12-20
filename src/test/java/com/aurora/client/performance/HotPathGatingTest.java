package com.aurora.client.performance;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the 2026-12-10 hot-path pass: Better Hitreg is dormant
 * while off and holds no stale entity, the playtime tracker does not serialize
 * the config every minute when its row is hidden, and Item Physics keeps its
 * frame snapshot on the render state instead of a shared map.
 */
class HotPathGatingTest {
    private static final String GATE = "if (!Settings.masterEnabled()) return";

    @Test
    void betterHitregMixinsAreDormantWhileOff() throws IOException {
        String attack = SourceTree.read("mixin/hitreg/AttackMixin.java");
        assertTrue(attack.contains(GATE + ";"), "AttackMixin must return while Better Hitreg is off");
        String network = SourceTree.read("mixin/hitreg/NetworkMixin.java");
        assertTrue(network.contains(GATE + " damageSource;"), "NetworkMixin must pass the damage source through while off");
        String server = SourceTree.read("mixin/hitreg/ServerMixin.java");
        assertTrue(server.split(java.util.regex.Pattern.quote(GATE + ";"), -1).length - 1 == 3,
                "each ServerMixin packet hook must return while Better Hitreg is off");
    }

    @Test
    void betterHitregReleasesItsTargetWhileOffOrBetweenWorlds() throws IOException {
        String wiring = SourceTree.read("hitreg/BetterHitreg.java");
        assertTrue(wiring.contains("Timed.startTick(mc -> {\n            if (Settings.masterEnabled()) tick();\n            else release();"));
        String hitreg = SourceTree.read("hitreg/Hitreg.java");
        assertTrue(hitreg.contains("if (client.player == null || client.level == null) {\n            release();"));
        assertTrue(hitreg.contains("target.isRemoved() || target.level() != client.level)) target = null;"));
        String release = hitreg.substring(hitreg.indexOf("public static void release()"));
        assertTrue(release.contains("target = null;"));
        assertTrue(release.contains("HitTracker.clear();"));
        assertTrue(release.contains("PacketProcessor.clearDelayedSounds();"));
    }

    @Test
    void playtimeAutosaveOnlyRunsWhileTheRowIsShown() throws IOException {
        String playtime = SourceTree.read("feature/impl/PlaytimeFeature.java");
        assertTrue(playtime.contains("if (cfg.infoShowPlaytime\n                && now - Math.max(lastAutoSaveMs, AuroraConfig.lastSaveMs()) >= AUTOSAVE_INTERVAL_MS) {"));
        assertTrue(playtime.contains("if (lastCountedMs > AuroraConfig.lastSaveMs()) {"),
                "the session must still be saved when leaving a world");
        String config = SourceTree.read("config/AuroraConfig.java");
        assertTrue(config.contains("WRITER.submitLazy(configPath(), snapshot::json);\n        lastSaveMs = System.currentTimeMillis();"));
    }

    @Test
    void itemPhysicsSnapshotRidesOnTheRenderState() throws IOException {
        String snaps = SourceTree.read("util/AuroraItemPhysicsSnapshots.java");
        assertFalse(snaps.contains("Map<ItemEntityRenderState"), "no per-frame insert into a render-state-keyed map");
        assertTrue(snaps.contains("state instanceof ItemPhysicsStateAccess access"));
        String mixin = SourceTree.read("mixin/ItemEntityRenderStateMixin.java");
        assertTrue(mixin.contains("implements ItemPhysicsStateAccess"));
    }
}
