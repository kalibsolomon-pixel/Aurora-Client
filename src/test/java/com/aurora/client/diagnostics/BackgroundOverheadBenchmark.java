package com.aurora.client.diagnostics;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.feature.impl.ParticleControlFeature;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.hud.WorldLineRenderer;
import com.aurora.client.screen.BrowserTheme;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.FontHook;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.MenuScale;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.ui.util.NativeShapeRenderer;
import com.aurora.client.ui.util.TextFit;
import com.aurora.client.util.AuroraHealthSnapshots;
import com.aurora.client.util.ItemPhysicsSmoothing;
import com.aurora.client.util.KeyCombo;
import com.aurora.client.util.RecentSoundLog;
import com.aurora.client.worldmap.WaypointQuery;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Opt-in headless microbenchmark for Aurora's background per-frame, per-tick, and per-call hot paths.
 * Run with: AURORA_BACKGROUND_BENCHMARK=1 ./gradlew :test --tests '*BackgroundOverheadBenchmark' --rerun --info
 */
@EnabledIfEnvironmentVariable(named = "AURORA_BACKGROUND_BENCHMARK", matches = "1")
class BackgroundOverheadBenchmark {
    private static final int WARMUP = 4000;
    private static final int SAMPLES = 2000;
    private static final int BATCH = 64;

    private static volatile long sink;

    @Test
    void measureBackgroundPaths(@TempDir Path dir) throws Exception {
        ConfigDirectory.set(dir);
        AuroraConfig.load();
        ProfileManager.getInstance().load();
        AuroraConfig cfg = AuroraConfig.get();

        // 1. MixinHealth stoodDown + failed hot lookup (called per FontHook.lookup)
        bench("mixinhealth-stooddown-check", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                if (MixinHealth.stoodDown("SdfFontManagerMixin") || MixinHealth.failed("SdfFontManagerMixin")) acc++;
            }
            sink ^= acc;
        });

        // 2. AuroraFontRenderer.getActiveStyle + styleKey under ALL_TEXT (HUD pass)
        cfg.textRendererMode = AuroraConfig.TextRendererMode.ALL_TEXT;
        cfg.activeFont = AuroraConfig.FontType.FIRA_SANS;
        AuroraFontRenderer.setDrawingHud(true);
        try {
            bench("font-active-style-alltext-hud", () -> {
                long acc = 0;
                for (int i = 0; i < BATCH; i++) {
                    Style s = AuroraFontRenderer.getActiveStyle();
                    if (s != null) acc++;
                }
                sink ^= acc;
            });

            bench("font-stylekey-alltext-hud", () -> {
                long acc = 0;
                for (int i = 0; i < BATCH; i++) {
                    acc += AuroraFontRenderer.styleKey();
                }
                sink ^= acc;
            });

            // 3. FontHook.modifySequence + accept traversal (repeated HUD/chat component sequences)
            FormattedCharSequence[] hudSeqs = new FormattedCharSequence[16];
            for (int i = 0; i < hudSeqs.length; i++) {
                hudSeqs[i] = Component.literal("FPS: " + (120 + i) + " | Ping: 24ms").getVisualOrderText();
            }
            long[] localAcc = new long[1];
            FormattedCharSink noopSink = (idx, st, cp) -> {
                localAcc[0] ^= cp;
                return true;
            };
            AuroraFontRenderer.beginTextFrame();
            bench("fonthook-modify-sequence-repeat", () -> {
                long acc = 0;
                for (int i = 0; i < BATCH; i++) {
                    FormattedCharSequence seq = FontHook.modifySequence(hudSeqs[i & 15]);
                    if (seq != null) acc++;
                }
                sink ^= acc;
            });

            bench("fonthook-custom-seq-traverse", () -> {
                localAcc[0] = 0;
                for (int i = 0; i < BATCH; i++) {
                    FormattedCharSequence seq = FontHook.modifySequence(hudSeqs[i & 15]);
                    seq.accept(noopSink);
                }
                sink ^= localAcc[0];
            });
        } finally {
            AuroraFontRenderer.setDrawingHud(false);
        }

        // 4. AuroraFontRenderer.getActiveStyle under AURORA_ONLY (gameplay, no window scope)
        cfg.textRendererMode = AuroraConfig.TextRendererMode.AURORA_ONLY;
        bench("font-active-style-auroraonly-world", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                if (AuroraFontRenderer.getActiveStyle() != null) acc++;
            }
            sink ^= acc;
        });
        cfg.textRendererMode = AuroraConfig.TextRendererMode.ALL_TEXT;

        // 5. TextFit.Memo cache hits (per-frame ellipsize)
        TextFit.Memo memo = new TextFit.Memo(1024);
        String[] labels = new String[32];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = "Resource Pack Entry #" + i + " — Faithful 32x";
            memo.fit(labels[i], 96, 1, 42, s -> s.length() * 6);
        }
        bench("textfit-memo-hit", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                String out = memo.fit(labels[i & 31], 96, 1, 42, s -> s.length() * 6);
                acc += out.length();
            }
            sink ^= acc;
        });

        // 6. Per-frame MenuScale resolution (headless resolveCurrent + spaceFor)
        bench("menuscale-resolve-steady", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                MenuScale.Space sp = MenuScale.resolve(2560, 1440, 3, 0f, false);
                acc += sp.auroraWidth();
            }
            sink ^= acc;
        });
        bench("menuscale-context-resolve-null", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                MenuScale.Space sp = MenuScaleContext.resolveCurrent();
                acc += sp.auroraWidth();
            }
            sink ^= acc;
        });

        // 7. Frame-head idle hooks during gameplay
        bench("framehead-browsertheme-null", () -> {
            for (int i = 0; i < BATCH; i++) {
                BrowserTheme.beginFrame(null);
            }
        });
        bench("framehead-materialicon-idle", () -> {
            for (int i = 0; i < BATCH; i++) {
                MaterialIconRenderer.beginFrame();
            }
        });

        // 8. Item physics per-item-per-frame smoothing (settled resting items + airborne items)
        bench("itemphysics-advance-settled", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                ItemPhysicsSmoothing.Step step = ItemPhysicsSmoothing.advance(true, 1f, true, true, 8_000_000L);
                if (step.settled()) acc++;
            }
            sink ^= acc;
        });
        bench("itemphysics-advance-airborne", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                ItemPhysicsSmoothing.Step step = ItemPhysicsSmoothing.advance(true, 0f, false, false, 8_000_000L);
                if (step.settled()) acc++;
            }
            sink ^= acc;
        });

        // 9. Health snapshots capture + lookup (per visible living entity per frame)
        EntityRenderState[] states = new EntityRenderState[BATCH];
        UUID[] uuids = new UUID[BATCH];
        for (int i = 0; i < BATCH; i++) {
            states[i] = new EntityRenderState();
            uuids[i] = new UUID(i, i * 31L);
        }
        bench("health-snapshot-capture-steady", () -> {
            float acc = 0;
            for (int i = 0; i < BATCH; i++) {
                AuroraHealthSnapshots.capture(states[i], 20f, 20f, 0f, uuids[i], false, false);
                AuroraHealthSnapshots.Snapshot got = AuroraHealthSnapshots.get(states[i]);
                if (got != null) acc += got.health;
            }
            sink ^= Float.floatToIntBits(acc);
        });

        // 10. Per-tick WaypointQuery.select (64 waypoints)
        List<AuroraConfig.Waypoint> waypoints = new ArrayList<>(64);
        for (int i = 0; i < 64; i++) {
            AuroraConfig.Waypoint w = new AuroraConfig.Waypoint("WP " + i, i * 25, 64, -i * 19, "minecraft:overworld", 0xFF55AAFF);
            w.id = "wp-" + i;
            waypoints.add(w);
        }
        Set<String> hidden = Set.of("archive");
        bench("tick-waypoint-query-64", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                List<AuroraConfig.Waypoint> res = WaypointQuery.select(waypoints, "minecraft:overworld", hidden, "wp-3", 120.5, -90.25, 2000.0, 24);
                acc += res.size();
            }
            sink ^= acc;
        });

        // 11. Per-tick ProfileManager.hotkeys() read
        bench("tick-profile-hotkeys-read", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                acc += ProfileManager.getInstance().hotkeys().size();
            }
            sink ^= acc;
        });

        // 12. Per-tick KeyCombo.Deferral idle check
        KeyCombo.Deferral.setEnabled(true);
        KeyCombo.Registry.begin();
        KeyCombo.Registry.commit();
        bench("tick-keycombo-deferral-idle", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                KeyCombo.Deferral.endTick();
                acc += KeyCombo.Deferral.promoteDue(System.currentTimeMillis());
            }
            sink ^= acc;
        });

        // 13. Particle spawn gate (default empty maps vs configured)
        cfg.particleControlsEnabled = true;
        cfg.particleVisibility.clear();
        cfg.particleScale.clear();
        cfg.particleColor.clear();
        bench("particle-control-empty-maps", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                if (ParticleControlFeature.isVisible("minecraft:crit")
                        && ParticleControlFeature.getScale("minecraft:crit") == 1.0f
                        && ParticleControlFeature.getColor("minecraft:crit") == 0) {
                    acc++;
                }
            }
            sink ^= acc;
        });

        // 14. Sound volume log repeated head
        RecentSoundLog.record("minecraft:block.stone.step");
        bench("sound-recent-log-repeat", () -> {
            for (int i = 0; i < BATCH; i++) {
                RecentSoundLog.record("minecraft:block.stone.step");
            }
        });

        // 15. Combined entity hitbox (box + eye rect + look line, identity & rotated)
        Vec3 cam = new Vec3(12345.67, 68.42, -9876.54);
        Matrix4f identity = new Matrix4f();
        Matrix4f rotated = new Matrix4f().translate(.125f, -.25f, .375f).rotateY(.42f).rotateX(-.27f);
        benchHitboxEntity("hitbox-full-identity-sdf", identity, cam, true, false);
        benchHitboxEntity("hitbox-full-rotated-sdf", rotated, cam, true, false);
        benchHitboxEntity("hitbox-unified-identity-sdf", identity, cam, true, true);
        benchHitboxEntity("hitbox-unified-rotated-sdf", rotated, cam, true, true);

        // 16. NativeShapeRenderer bounds (vanilla ScreenRectangle.transformMaxBounds+intersection vs primitive fast path)
        Matrix3x2f guiPose = new Matrix3x2f().translate(120.5f, 48.25f).scale(1.25f, 1.25f);
        ScreenRectangle scissorVisible = new ScreenRectangle(0, 0, 800, 600);
        ScreenRectangle scissorClipped = new ScreenRectangle(900, 0, 200, 200);
        bench("shape-bounds-vanilla-visible", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                Matrix3x2f copy = new Matrix3x2f(guiPose);
                ScreenRectangle b = new ScreenRectangle(10, 20 + i, 180, 26).transformMaxBounds(copy).intersection(scissorVisible);
                if (b != null) acc += b.width();
            }
            sink ^= acc;
        });
        bench("shape-bounds-fast-visible", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                ScreenRectangle b = NativeShapeRenderer.transformedBounds(
                        guiPose.m00(), guiPose.m01(), guiPose.m10(), guiPose.m11(), guiPose.m20(), guiPose.m21(),
                        10, 20 + i, 190, 46 + i, scissorVisible);
                if (b != null) acc += b.width();
            }
            sink ^= acc;
        });
        bench("shape-bounds-vanilla-clipped", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                Matrix3x2f copy = new Matrix3x2f(guiPose);
                ScreenRectangle b = new ScreenRectangle(10, 20 + i, 180, 26).transformMaxBounds(copy).intersection(scissorClipped);
                if (b != null) acc += b.width();
            }
            sink ^= acc;
        });
        bench("shape-bounds-fast-clipped", () -> {
            long acc = 0;
            for (int i = 0; i < BATCH; i++) {
                ScreenRectangle b = NativeShapeRenderer.transformedBounds(
                        guiPose.m00(), guiPose.m01(), guiPose.m10(), guiPose.m11(), guiPose.m20(), guiPose.m21(),
                        10, 20 + i, 190, 46 + i, scissorClipped);
                if (b != null) acc += b.width();
            }
            sink ^= acc;
        });
        ProfileManager.getInstance().flushPending(5000);
        AuroraConfig.flushPending(5000);
    }

    private static BufferBuilder lineBuilder(ByteBufferBuilder storage) throws ReflectiveOperationException {
        var ctor = BufferBuilder.class.getConstructors()[0];
        Object topology = Arrays.stream(ctor.getParameterTypes()[1].getEnumConstants())
                .filter(v -> ((Enum<?>) v).name().equals("LINES")).findFirst().orElseThrow();
        return (BufferBuilder) ctor.newInstance(storage, topology, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH);
    }

    private static void benchHitboxEntity(String name, Matrix4f pose, Vec3 cam, boolean sdf, boolean unified) throws Exception {
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        long[] times = new long[SAMPLES];
        long allocated = 0;
        try (var storage = new ByteBufferBuilder(BATCH * 8192)) {
            for (int sample = -WARMUP; sample < SAMPLES; sample++) {
                BufferBuilder line = lineBuilder(storage);
                long before = bean.getThreadAllocatedBytes(thread);
                long start = System.nanoTime();
                for (int i = 0; i < BATCH; i++) {
                    double x = 12345.0 + (i & 7), y = 67.0, z = -9874.0 + (i >> 3);
                    int color = 0xFF55CCFF + i;
                    if (unified) {
                        WorldLineRenderer.drawEntityHitbox(line, pose, cam,
                                x, y, z, x + .6, y + 1.8, z + .6,
                                true, y + 1.62,
                                true, x + .3, y + 1.62, z + .3, x + 2.3, y + 1.62, z + .3,
                                color, 2f, sdf);
                    } else {
                        WorldLineRenderer.drawBoxOutline(line, pose, cam, x, y, z, x + .6, y + 1.8, z + .6, color, 2f, sdf);
                        WorldLineRenderer.drawHorizontalRect(line, pose, cam, x, x + .6, y + 1.62, z, z + .6, color, 2f, sdf);
                        WorldLineRenderer.drawLine(line, pose, cam, x + .3, y + 1.62, z + .3, x + 2.3, y + 1.62, z + .3, color, 2f, sdf);
                    }
                }
                long elapsed = System.nanoTime() - start;
                if (sample >= 0) {
                    times[sample] = elapsed;
                    allocated += bean.getThreadAllocatedBytes(thread) - before;
                }
                try (var mesh = line.buildOrThrow()) {
                    sink ^= mesh.drawState().vertexCount();
                }
            }
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "bg %-34s p50 %7.1f ns  p95 %7.1f ns  %6.1f B/op%n",
                name, (double) times[SAMPLES / 2] / BATCH, (double) times[SAMPLES * 95 / 100] / BATCH,
                (double) allocated / (BATCH * SAMPLES));
    }

    private static void bench(String name, Runnable action) {
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        long[] times = new long[SAMPLES];
        long allocated = 0;
        for (int sample = -WARMUP; sample < SAMPLES; sample++) {
            long before = bean.getThreadAllocatedBytes(thread);
            long start = System.nanoTime();
            action.run();
            long elapsed = System.nanoTime() - start;
            if (sample >= 0) {
                times[sample] = elapsed;
                allocated += bean.getThreadAllocatedBytes(thread) - before;
            }
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "bg %-34s p50 %7.1f ns  p95 %7.1f ns  %6.1f B/op%n",
                name, (double) times[SAMPLES / 2] / BATCH, (double) times[SAMPLES * 95 / 100] / BATCH,
                (double) allocated / (BATCH * SAMPLES));
    }
}
