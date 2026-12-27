package com.aurora.client.diagnostics;

import com.aurora.client.alerts.EffectExpiry;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.feature.impl.ParticleControlFeature;
import com.aurora.client.hud.WorldLineRenderer;
import com.aurora.client.util.AuroraHealthSnapshots;
import com.aurora.client.util.ItemPhysicsSmoothing;
import com.aurora.client.util.KeyCombo;
import com.aurora.client.worldmap.WaypointQuery;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies byte-exact parity, invalidation, and edge-case semantics for background performance optimizations.
 */
class BackgroundPerfParityTest {

    @Test
    void drawEntityHitboxIsByteExactAgainstSeparateCalls() throws Exception {
        Vec3 cam = new Vec3(12345.67, 68.42, -9876.54);
        Matrix4f[] poses = {
                new Matrix4f(),
                new Matrix4f().translate(.125f, -.25f, .375f).rotateY(.42f).rotateX(-.27f)
        };
        for (Matrix4f pose : poses) {
            for (boolean sdf : new boolean[]{false, true}) {
                for (boolean eye : new boolean[]{false, true}) {
                    for (boolean look : new boolean[]{false, true}) {
                        byte[] expected = recordLines(b -> {
                            WorldLineRenderer.drawBoxOutline(b, pose, cam,
                                    12346.1, 67.2, -9875.4, 12346.7, 69.0, -9874.8, 0xFF55CCFF, 2f, sdf);
                            if (eye) {
                                WorldLineRenderer.drawHorizontalRect(b, pose, cam,
                                        12346.1, 12346.7, 68.82, -9875.4, -9874.8, 0xFF55CCFF, 2f, sdf);
                            }
                            if (look) {
                                WorldLineRenderer.drawLine(b, pose, cam,
                                        12346.4, 68.82, -9875.1, 12348.2, 68.42, -9874.5, 0xFF55CCFF, 2f, sdf);
                            }
                        });
                        byte[] actual = recordLines(b -> WorldLineRenderer.drawEntityHitbox(b, pose, cam,
                                12346.1, 67.2, -9875.4, 12346.7, 69.0, -9874.8,
                                eye, 68.82,
                                look, 12346.4, 68.82, -9875.1, 12348.2, 68.42, -9874.5,
                                0xFF55CCFF, 2f, sdf));
                        assertArrayEquals(expected, actual,
                                "byte mismatch for sdf=" + sdf + " eye=" + eye + " look=" + look + " identity=" + ((pose.properties() & org.joml.Matrix4fc.PROPERTY_IDENTITY) != 0));
                    }
                }
            }
        }
    }

    @Test
    void healthSnapshotCaptureReusesImmutableInstanceUntilAFieldChanges() {
        EntityRenderState state = new EntityRenderState();
        UUID id = new UUID(10L, 20L);
        AuroraHealthSnapshots.capture(state, 20f, 20f, 0f, id, false, false);
        AuroraHealthSnapshots.Snapshot first = AuroraHealthSnapshots.get(state);
        assertNotNull(first);

        AuroraHealthSnapshots.capture(state, 20f, 20f, 0f, id, false, false);
        assertSame(first, AuroraHealthSnapshots.get(state), "identical health state must reuse cached snapshot");

        AuroraHealthSnapshots.capture(state, 18.5f, 20f, 0f, id, false, false);
        AuroraHealthSnapshots.Snapshot damaged = AuroraHealthSnapshots.get(state);
        assertNotSame(first, damaged);
        assertEquals(18.5f, damaged.health);

        AuroraHealthSnapshots.capture(state, 18.5f, 20f, 0f, id, true, false);
        AuroraHealthSnapshots.Snapshot hurt = AuroraHealthSnapshots.get(state);
        assertNotSame(damaged, hurt);
        assertTrue(hurt.hurt);
        assertFalse(hurt.frozen);

        AuroraHealthSnapshots.capture(state, 18.5f, 20f, 0f, id, true, true);
        AuroraHealthSnapshots.Snapshot frozen = AuroraHealthSnapshots.get(state);
        assertNotSame(hurt, frozen);
        assertTrue(frozen.frozen);

        AuroraHealthSnapshots.clear(state);
        assertNull(AuroraHealthSnapshots.get(state), "clear must drop prior snapshot for reused pooled render states");
        assertFalse(AuroraHealthSnapshots.hasEntries(), "clearing last snapshot must reset hasEntries fast-path latch");
        assertDoesNotThrow(com.aurora.client.compat.EphemeraBridge::notifyInputConsumed,
                "notifyInputConsumed must be a safe no-op when Ephemera is absent");
    }

    @Test
    void itemPhysicsSmoothingSingletonPathsPreserveTransitions() {
        // First sight on ground starts settled: advance(hasPrevious, prevGroundT, prevSettled, grounded, dt).
        ItemPhysicsSmoothing.Step firstGround = ItemPhysicsSmoothing.advance(false, 0f, false, true, 16_000_000L);
        assertTrue(firstGround.settled());
        assertEquals(1f, firstGround.groundT());

        // Steady resting on ground returns settled singleton.
        ItemPhysicsSmoothing.Step steadyGround = ItemPhysicsSmoothing.advance(true, 1f, true, true, 16_000_000L);
        assertSame(firstGround, steadyGround);

        // Steady airborne returns airborne singleton.
        ItemPhysicsSmoothing.Step airborne1 = ItemPhysicsSmoothing.advance(true, 0f, false, false, 16_000_000L);
        ItemPhysicsSmoothing.Step airborne2 = ItemPhysicsSmoothing.advance(false, 0f, false, false, 16_000_000L);
        assertSame(airborne1, airborne2);
        assertEquals(0f, airborne1.groundT());
        assertFalse(airborne1.settled());

        // Falling off a broken block keeps the sticky settle latch via singleton.
        ItemPhysicsSmoothing.Step fallingSettled1 = ItemPhysicsSmoothing.advance(true, 1f, true, false, 16_000_000L);
        ItemPhysicsSmoothing.Step fallingSettled2 = ItemPhysicsSmoothing.advance(true, 0f, true, false, 16_000_000L);
        assertSame(fallingSettled1, fallingSettled2);
        assertEquals(0f, fallingSettled1.groundT());
        assertTrue(fallingSettled1.settled());

        // Landing from air eases smoothly instead of snapping.
        ItemPhysicsSmoothing.Step landing = ItemPhysicsSmoothing.advance(true, 0f, false, true, 20_000_000L);
        assertTrue(landing.groundT() > 0f && landing.groundT() < 1f);
        assertFalse(landing.settled());
    }

    @Test
    void keyComboDeferralAnyActiveTracksFullLifecycle() {
        KeyCombo.Deferral.reset();
        KeyCombo.Registry.begin();
        KeyCombo.Registry.add(KeyCombo.of(20, KeyCombo.CTRL));
        KeyCombo.Registry.commit();
        KeyCombo.Deferral.setEnabled(true);
        try {
            assertFalse(KeyCombo.Deferral.anyActive());
            int lctrl = KeyCombo.MODIFIER_KEYS[0];
            assertTrue(KeyCombo.Deferral.press(lctrl, 1000L));
            assertTrue(KeyCombo.Deferral.anyActive());
            assertTrue(KeyCombo.Deferral.waiting(lctrl));

            // Quick release taps and stays active through the tap tick.
            assertTrue(KeyCombo.Deferral.release(lctrl, true));
            assertTrue(KeyCombo.Deferral.anyActive());
            assertTrue(KeyCombo.Deferral.tapped(lctrl));

            // endTick clears the tap and returns to idle.
            KeyCombo.Deferral.endTick();
            assertFalse(KeyCombo.Deferral.anyActive());
            assertFalse(KeyCombo.Deferral.tapped(lctrl));

            // Hold past HOLD_MS promotes to held.
            assertTrue(KeyCombo.Deferral.press(lctrl, 2000L));
            assertEquals(0, KeyCombo.Deferral.promoteDue(2050L));
            assertNotEquals(0, KeyCombo.Deferral.promoteDue(2000L + KeyCombo.Deferral.HOLD_MS));
            assertTrue(KeyCombo.Deferral.held(lctrl));
            assertFalse(KeyCombo.Deferral.release(lctrl, true));
            assertFalse(KeyCombo.Deferral.anyActive());
        } finally {
            KeyCombo.Deferral.reset();
            KeyCombo.Registry.begin();
            KeyCombo.Registry.commit();
        }
    }

    @Test
    void profileManagerVolatileHotkeyCacheReflectsMutationsImmediately(@TempDir Path dir) {
        ConfigDirectory.set(dir);
        AuroraConfig.load();
        ProfileManager pm = ProfileManager.getInstance();
        pm.load();

        assertTrue(pm.hotkeys().isEmpty());
        String created = "PerfHotkeyTest";
        assertTrue(pm.create(created));
        assertTrue(pm.setHotkey(created, 42));
        assertEquals(42, pm.hotkey(created));
        assertEquals(1, pm.hotkeys().size());

        // Clearing updates cache immediately.
        assertTrue(pm.setHotkey(created, -1));
        assertEquals(-1, pm.hotkey(created));
        assertTrue(pm.hotkeys().isEmpty());

        // Setting then deleting updates cache immediately.
        assertTrue(pm.setHotkey(created, 43));
        assertEquals(43, pm.hotkey(created));
        assertTrue(pm.delete(created));
        assertTrue(pm.hotkeys().isEmpty());
        pm.flushPending(5000);
        AuroraConfig.flushPending(5000);
    }

    @Test
    void waypointQueryHeapsortAndSingleLimitMatchOrdering() {
        List<AuroraConfig.Waypoint> points = new ArrayList<>();
        for (int i = 50; i >= 1; i--) {
            AuroraConfig.Waypoint w = new AuroraConfig.Waypoint("W" + i, i * 10, 64, 0, "minecraft:overworld", -1);
            w.id = String.format("id-%03d", i);
            points.add(w);
        }
        // >24 matches within limit exercises the non-heapified heapsort branch.
        List<AuroraConfig.Waypoint> all50 = WaypointQuery.select(points, "minecraft:overworld", Set.of(), "id-040", 0, 0, 1000, 64);
        assertEquals(50, all50.size());
        assertEquals("id-040", all50.get(0).id);
        assertEquals("id-001", all50.get(1).id);
        assertEquals("id-050", all50.get(49).id);

        // limit = 1 fast path respects pinning and closest tie-breaking.
        List<AuroraConfig.Waypoint> pinnedOnly = WaypointQuery.select(points, "minecraft:overworld", Set.of(), "id-040", 0, 0, 1000, 1);
        assertEquals(List.of("id-040"), pinnedOnly.stream().map(w -> w.id).toList());
        List<AuroraConfig.Waypoint> nearestOnly = WaypointQuery.select(points, "minecraft:overworld", Set.of(), null, 0, 0, 1000, 1);
        assertEquals(List.of("id-001"), nearestOnly.stream().map(w -> w.id).toList());

        // Hidden empty-string group filters default-group waypoints cleanly.
        assertTrue(WaypointQuery.select(points, "minecraft:overworld", Set.of(""), null, 0, 0, 1000, 64).isEmpty());
    }

    @Test
    void particleControlFastPathAndOverrides(@TempDir Path dir) {
        ConfigDirectory.set(dir);
        AuroraConfig.load();
        AuroraConfig cfg = AuroraConfig.get();
        cfg.particleControlsEnabled = true;
        cfg.particleVisibility.clear();
        cfg.particleScale.clear();
        cfg.particleColor.clear();
        assertTrue(ParticleControlFeature.isVisible("minecraft:crit"));
        assertEquals(1.0f, ParticleControlFeature.getScale("minecraft:crit"));
        assertEquals(0, ParticleControlFeature.getColor("minecraft:crit"));

        cfg.particleVisibility.put("minecraft:crit", false);
        cfg.particleScale.put("minecraft:crit", 0.5f);
        cfg.particleColor.put("minecraft:crit", 0xFF112233);
        assertFalse(ParticleControlFeature.isVisible("minecraft:crit"));
        assertEquals(0.5f, ParticleControlFeature.getScale("minecraft:crit"));
        assertEquals(0xFF112233, ParticleControlFeature.getColor("minecraft:crit"));
        AuroraConfig.flushPending(5000);
    }

    @Test
    void keybindCatalogActivePredicateMatchesIsActiveAcrossAllEntries() throws Exception {
        AuroraConfig cfg = new AuroraConfig();
        for (var entry : com.aurora.client.config.KeybindCatalog.ALL) {
            var pred = com.aurora.client.config.KeybindCatalog.activePredicate(entry.translationKey());
            assertNotNull(pred, "missing activePredicate for " + entry.translationKey());
            assertEquals(com.aurora.client.config.KeybindCatalog.isActive(entry.translationKey(), cfg), pred.test(cfg),
                    "default mismatch for " + entry.translationKey());
        }
        // Flip every boolean feature toggle in AuroraConfig and verify exact agreement.
        for (var f : AuroraConfig.class.getFields()) {
            if (f.getType() == boolean.class) {
                f.setBoolean(cfg, !f.getBoolean(cfg));
            }
        }
        for (var entry : com.aurora.client.config.KeybindCatalog.ALL) {
            var pred = com.aurora.client.config.KeybindCatalog.activePredicate(entry.translationKey());
            assertEquals(com.aurora.client.config.KeybindCatalog.isActive(entry.translationKey(), cfg), pred.test(cfg),
                    "flipped mismatch for " + entry.translationKey());
        }
        assertTrue(com.aurora.client.config.KeybindCatalog.activePredicate("key.aurora.nonexistent").test(cfg));
        assertTrue(com.aurora.client.config.KeybindCatalog.activePredicate(null).test(cfg));
    }

    @Test
    void playtimeFeatureBuffersAndFlushesPerWorldDeltasWithoutLoss(@TempDir Path dir) {
        ConfigDirectory.set(dir);
        AuroraConfig.load();
        AuroraConfig cfg = AuroraConfig.get();
        cfg.playtimePerWorld.clear();
        com.aurora.client.feature.impl.PlaytimeFeature.flushPending();
        try {
            // Sub-second deltas buffer without mutating the map yet, while pendingMsFor reports exact total.
            com.aurora.client.feature.impl.PlaytimeFeature.recordWorldDelta("sp:worldA", 250L);
            com.aurora.client.feature.impl.PlaytimeFeature.recordWorldDelta("sp:worldA", 400L);
            assertEquals(650L, com.aurora.client.feature.impl.PlaytimeFeature.pendingMsFor("sp:worldA"));
            assertEquals(0L, com.aurora.client.feature.impl.PlaytimeFeature.pendingMsFor("sp:worldB"));
            assertEquals(0L, cfg.playtimePerWorld.getOrDefault("sp:worldA", 0L));

            // Crossing 1 second auto-flushes into the config map and clears the pending buffer.
            com.aurora.client.feature.impl.PlaytimeFeature.recordWorldDelta("sp:worldA", 400L);
            assertEquals(0L, com.aurora.client.feature.impl.PlaytimeFeature.pendingMsFor("sp:worldA"));
            assertEquals(1050L, cfg.playtimePerWorld.getOrDefault("sp:worldA", 0L));

            // Switching scope flushes the prior scope before accumulating into the new scope.
            com.aurora.client.feature.impl.PlaytimeFeature.recordWorldDelta("sp:worldA", 300L);
            com.aurora.client.feature.impl.PlaytimeFeature.recordWorldDelta("sp:worldB", 200L);
            assertEquals(1350L, cfg.playtimePerWorld.getOrDefault("sp:worldA", 0L));
            assertEquals(200L, com.aurora.client.feature.impl.PlaytimeFeature.pendingMsFor("sp:worldB"));
            com.aurora.client.feature.impl.PlaytimeFeature.flushPending();
            assertEquals(200L, cfg.playtimePerWorld.getOrDefault("sp:worldB", 0L));
            assertEquals(0L, com.aurora.client.feature.impl.PlaytimeFeature.pendingMsFor("sp:worldB"));
        } finally {
            com.aurora.client.feature.impl.PlaytimeFeature.flushPending();
            AuroraConfig.flushPending(5000);
        }
    }

    @Test
    void vanillaKeyCombosMappingVersionAdvancesOnNotification() {
        int before = com.aurora.client.util.VanillaKeyCombos.mappingVersion();
        com.aurora.client.util.VanillaKeyCombos.noteMappingChanged();
        assertEquals(before + 1, com.aurora.client.util.VanillaKeyCombos.mappingVersion());
    }

    @Test
    void effectExpiryIdleAndActiveTransitions() {
        EffectExpiry expiry = new EffectExpiry();
        assertTrue(expiry.finishTick().isEmpty());
        assertTrue(expiry.observe("minecraft:speed", "effect.minecraft.speed", 100, 10));
        var rows = expiry.finishTick();
        assertEquals(1, rows.size());
        assertEquals(5, rows.get(0).secondsLeft());
        // No observations next tick removes it and allows re-alerting.
        assertTrue(expiry.finishTick().isEmpty());
        assertTrue(expiry.observe("minecraft:speed", "effect.minecraft.speed", 80, 10));
        expiry.clear();
        assertTrue(expiry.finishTick().isEmpty());
    }

    private static byte[] recordLines(java.util.function.Consumer<BufferBuilder> draw) throws Exception {
        try (var storage = new ByteBufferBuilder(65536)) {
            var ctor = BufferBuilder.class.getConstructors()[0];
            Object topology = Arrays.stream(ctor.getParameterTypes()[1].getEnumConstants())
                    .filter(v -> ((Enum<?>) v).name().equals("LINES")).findFirst().orElseThrow();
            BufferBuilder builder = (BufferBuilder) ctor.newInstance(
                    storage, topology, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH);
            draw.accept(builder);
            try (MeshData mesh = builder.buildOrThrow()) {
                ByteBuffer buf = mesh.vertexBuffer().duplicate();
                byte[] out = new byte[buf.remaining()];
                buf.get(out);
                return out;
            }
        }
    }
}
