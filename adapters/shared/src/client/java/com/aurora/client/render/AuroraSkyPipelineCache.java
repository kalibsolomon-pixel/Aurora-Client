package com.aurora.client.render;

import com.aurora.client.AuroraClient;
import com.aurora.client.ui.util.ShaderLoad;
import java.util.function.Function;

/** One render-thread lookup per sky pipeline and shader reload. Some Vulkan
 * backends compile on every precompile call, even for an existing pipeline. */
public final class AuroraSkyPipelineCache<P> {
    private final Function<P, P> compile;
    private P original, selected;

    public AuroraSkyPipelineCache(Function<P, P> compile) {
        this.compile = compile;
    }

    public void invalidate() {
        original = selected = null;
    }

    public P select(P base) {
        if (base == original) return selected;
        if (!ShaderLoad.settled()) return base;
        original = base;
        selected = base;
        try {
            P sky = compile.apply(base);
            if (sky != null) selected = sky;
            else AuroraClient.LOGGER.warn("Aurora Sky unavailable, using the regular sky until shaders reload");
        } catch (RuntimeException | LinkageError failure) {
            AuroraClient.LOGGER.warn("Could not compile Aurora Sky, using the regular sky until shaders reload", failure);
        }
        return selected;
    }
}
