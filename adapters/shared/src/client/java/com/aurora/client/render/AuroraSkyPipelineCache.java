package com.aurora.client.render;

import com.aurora.client.AuroraClient;
import com.aurora.client.ui.util.ShaderLoad;
import java.util.Arrays;
import java.util.function.BiFunction;

/** One render-thread lookup per sky pipeline, quality tier and shader reload.
 * Some Vulkan backends compile on every precompile call, even for an existing pipeline. */
public final class AuroraSkyPipelineCache<P> {
    private static final int QUALITY_COUNT = 3;
    private final BiFunction<P, Integer, P> compile;
    private final String label;
    private final String fallback;
    private P original;
    @SuppressWarnings("unchecked")
    private final P[] selected = (P[]) new Object[QUALITY_COUNT];
    private final boolean[] resolved = new boolean[QUALITY_COUNT];

    public AuroraSkyPipelineCache(BiFunction<P, Integer, P> compile) {
        this(compile, "Aurora Sky", "using the regular sky");
    }

    public AuroraSkyPipelineCache(BiFunction<P, Integer, P> compile, String label, String fallback) {
        this.compile = compile;
        this.label = label;
        this.fallback = fallback;
    }

    public void invalidate() {
        original = null;
        Arrays.fill(selected, null);
        Arrays.fill(resolved, false);
    }

    public boolean isFailed(int quality) {
        int slot = Math.clamp(quality, 0, QUALITY_COUNT - 1);
        return original != null && resolved[slot] && selected[slot] == original;
    }

    public P select(P base, int quality) {
        int slot = Math.clamp(quality, 0, QUALITY_COUNT - 1);
        if (base != original) {
            if (!ShaderLoad.settled()) return base;
            original = base;
            Arrays.fill(selected, null);
            Arrays.fill(resolved, false);
        }
        if (resolved[slot]) return selected[slot];
        resolved[slot] = true;
        selected[slot] = base;
        try {
            P sky = compile.apply(base, slot);
            if (sky != null) selected[slot] = sky;
            else AuroraClient.LOGGER.warn("{} (quality {}) unavailable, {} until shaders reload", label, slot, fallback);
        } catch (RuntimeException | LinkageError failure) {
            AuroraClient.LOGGER.warn("Could not compile {} (quality {}), {} until shaders reload", label, slot, fallback, failure);
        }
        return selected[slot];
    }
}
