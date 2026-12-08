package com.aurora.client.diagnostics;

import com.aurora.client.feature.FeatureCatalog;
import com.aurora.client.health.CrashQuarantine;
import com.aurora.client.health.MixinHealth;

import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** A completed local benchmark with only the data needed to compare runs. */
public record DiagnosticsSnapshot(String minecraft, String backend, String aurora, String workload,
                                  Metrics metrics, Map<String, Health> mixins, Map<String, Health> features) {
    public enum Health { APPLIED, STOOD_DOWN, FAILED, QUARANTINED }

    public record Metrics(double frameMeanMs, double frameP95Ms, double cpuMeanMs, double cpuP95Ms,
                          double fillsPerFrame) {
        public Metrics {
            requireMeasurement(frameMeanMs);
            requireMeasurement(frameP95Ms);
            requireMeasurement(cpuMeanMs);
            requireMeasurement(cpuP95Ms);
            requireMeasurement(fillsPerFrame);
        }

        private static void requireMeasurement(double value) {
            if (!Double.isFinite(value) || value < 0) throw new IllegalArgumentException("Invalid measurement");
        }
    }

    public DiagnosticsSnapshot {
        Objects.requireNonNull(minecraft);
        Objects.requireNonNull(backend);
        Objects.requireNonNull(aurora);
        Objects.requireNonNull(workload);
        Objects.requireNonNull(metrics);
        mixins = Map.copyOf(mixins);
        features = Map.copyOf(features);
    }

    public static DiagnosticsSnapshot capture(DiagnosticsText.Environment env, FrameBenchmark.Stats stats) {
        Map<String, Health> mixins = new TreeMap<>();
        Map<String, Health> features = new TreeMap<>();
        for (var feature : FeatureCatalog.features()) features.put(feature.id(), Health.APPLIED);
        for (var binding : FeatureCatalog.mixins()) {
            String name = binding.mixin();
            Health health;
            if (MixinHealth.failed(name)) health = Health.FAILED;
            else if (MixinHealth.stoodDown(name)) health = Health.STOOD_DOWN;
            else if (MixinHealth.applied(name)) health = Health.APPLIED;
            else {
                // Before the audit has resolved a hook, its status is unknown.
                for (String id : binding.features()) {
                    if (features.get(id) == Health.APPLIED) features.remove(id);
                }
                continue;
            }
            mixins.put(name, health);
            if (health != Health.APPLIED) {
                for (String id : binding.features()) {
                    features.merge(id, health, (a, b) -> a == Health.FAILED ? a : b);
                }
            }
        }
        for (String id : CrashQuarantine.quarantinedFeatures()) features.put(id, Health.QUARANTINED);
        return new DiagnosticsSnapshot(env.minecraftVersion(), env.renderBackend(), env.auroraVersion(), env.measuredOn(),
                new Metrics(1000.0 / stats.averageFps(), stats.p95Ms(), stats.auroraMeanMs(), stats.auroraP95Ms(),
                        stats.fillsPerFrame()), mixins, features);
    }
}
