package com.aurora.client.config;

import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.memory.MemoryBuffer;
import com.aurora.client.memory.MemoryRecordKind;
import com.aurora.client.modrinth.PackReplacements;
import com.aurora.client.pulsar.ClipOffers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

/** Opt-in. Measures caller latency separately from draining the two disk queues. */
@EnabledIfEnvironmentVariable(named = "AURORA_SETTINGS_BENCHMARK", matches = "1")
class SettingsWorkloadBenchmark {
    private final ProfileManager profiles = ProfileManager.getInstance();

    @Test void settingsDuringPlay(@TempDir Path dir) throws Exception {
        ConfigDirectory.set(dir);
        AuroraConfig.load();
        profiles.load();
        var config = AuroraConfig.get();
        var points = new ArrayList<AuroraConfig.Waypoint>();
        config.waypointsByWorld.put("server", points);
        for (int i = 0; i < 64; i++)
            config.moduleLayouts.put("hud-" + i, new AuroraConfig.ModuleLayout());
        for (int count : new int[]{0, 100, 1000}) {
            while (points.size() < count) {
                int i = points.size();
                points.add(new AuroraConfig.Waypoint("Point " + i, i, 64, -i, "minecraft:overworld", -1));
            }
            measure(count, "config", AuroraConfig::save);
            measure(count, "paired", profiles::saveCurrentWithConfig);
        }
        try (var compressor = Executors.newSingleThreadExecutor()) {
            var buffer = new MemoryBuffer(compressor);
            var packet = new byte[2048];
            new Random(42).nextBytes(packet);
            // Hold a fight clip while the rolling buffer continues recording.
            for (long t = 0; t < 60_000; t += 50) {
                if (t % 30_000 == 0) {
                    buffer.beginKeyframe(t);
                    buffer.append(MemoryRecordKind.STATE, t, packet);
                    buffer.endKeyframe(t);
                }
                buffer.append(MemoryRecordKind.PACKET, t, packet);
            }
            var offers = new ClipOffers<MemoryBuffer.Clip>(ignored -> {});
            offers.add("fight", buffer.clip(30_000), "Duel", buffer.lastTimeMs());
            measure(points.size(), "recording-burst", () -> {
                for (int i = 0; i < 10; i++) {
                    buffer.append(MemoryRecordKind.PACKET, buffer.lastTimeMs() + 50, packet);
                    config.crosshairSize = i + 1;
                    AuroraConfig.save();
                }
                buffer.flush();
            });
            assertTrue(offers.available("fight").clip().segmentCount() > 0);
        }
        assertTrue(Files.size(dir.resolve("profiles/default.json")) > 0);
        AuroraConfig.load();
        assertEquals(10, AuroraConfig.get().crosshairSize);
        assertEquals(1000, AuroraConfig.get().waypointsByWorld.get("server").size());
        profiles.load();
        serverSwitches(dir);
        drain();
        ConfigDirectory.set(Files.createDirectory(dir.resolve("reset")));
        AuroraConfig.load();
        profiles.load();
        drain();
    }

    /** Exercises the selection step before a pack reload, without a renderer or network. */
    private void serverSwitches(Path dir) throws Exception {
        Files.writeString(dir.resolve("replacements.json"), "{\"file/old.zip\":\"file/new.zip\"}");
        var replacements = PackReplacements.load(dir);
        var available = new java.util.HashSet<String>();
        available.add("file/new.zip");
        for (int i = 0; i < 200; i++) available.add("file/" + i + ".zip");
        class Packs implements ProfileManager.PackBridge {
            List<String> active = List.of("file/old.zip", "file/20.zip");
            public List<String> capture() { return active; }
            public void select(List<String> packs) { active = replacements.resolve(packs, available); }
        }
        var bridge = new Packs();
        profiles.setPackBridge(bridge);
        AuroraConfig.get().profilesOwnPacks = true;
        try {
            assertTrue(profiles.create("Arena"));
            assertTrue(profiles.setServers("Arena", List.of("arena.example.org")));
            bridge.active = List.of("file/0.zip");
            measurePreparedSwitches();
            measure(1000, "server-roundtrip", () -> {
                assertEquals("Arena", profiles.onServerJoin("arena.example.org"));
                assertEquals("file/new.zip", bridge.active.getFirst());
                assertEquals("default", profiles.onServerDisconnect());
                assertEquals(List.of("file/0.zip"), bridge.active);
            });
        } finally {
            profiles.setPackBridge(null);
        }
    }

    private void measurePreparedSwitches() throws Exception {
        var queue = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        long[] client = new long[41], elapsed = new long[41];
        for (int i = -12; i < client.length; i++) {
            drain();
            long start = System.nanoTime(), clientTime = 0;
            for (String server : new String[]{"arena.example.org", null}) {
                long submitted = System.nanoTime();
                var result = profiles.serverChanged(server, queue::add);
                clientTime += System.nanoTime() - submitted;
                var commit = queue.poll(5, java.util.concurrent.TimeUnit.SECONDS);
                assertNotNull(commit);
                long ready = System.nanoTime();
                commit.run();
                clientTime += System.nanoTime() - ready;
                assertTrue(result.join());
            }
            if (i >= 0) {
                elapsed[i] = System.nanoTime() - start;
                client[i] = clientTime;
            }
        }
        Arrays.sort(client);
        Arrays.sort(elapsed);
        System.out.printf("[settings] async roundtrip client p50=%.3fms p95=%.3fms elapsed p50=%.3fms p95=%.3fms%n",
                client[20] / 1e6, client[38] / 1e6, elapsed[20] / 1e6, elapsed[38] / 1e6);
    }

    private void measure(int points, String scenario, Runnable work) {
        long[] samples = new long[41];
        drain();
        for (int i = -12; i < samples.length; i++) {
            long start = System.nanoTime();
            work.run();
            if (i >= 0) samples[i] = System.nanoTime() - start;
            drain();
        }
        Arrays.sort(samples);
        System.out.printf("[settings] %s points=%d p50=%.3fms p95=%.3fms%n",
                scenario, points, samples[20] / 1e6, samples[38] / 1e6);
    }

    private void drain() {
        assertTrue(AuroraConfig.flushPending(10_000));
        assertTrue(profiles.flushPending(10_000));
    }
}
