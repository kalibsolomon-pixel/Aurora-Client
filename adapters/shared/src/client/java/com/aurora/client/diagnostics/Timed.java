package com.aurora.client.diagnostics;

import com.aurora.client.adapter.NativeWorld;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import com.aurora.client.adapter.NativeFabric;

/**
 * Wraps an Aurora callback so its time counts toward {@link AuroraCost}
 * (ADR 0005). Use at registration: {@code HudElementRegistry.addLast(id, Timed.hud(r::render))}.
 * The wrapper is built once, so a timed callback allocates nothing per call.
 */
public final class Timed {
    private Timed() {}

    /** Deferred GPU work is submitted after GUI extraction and needs its own CPU bracket. */
    public static void glass(Runnable body) {
        long t = AuroraCost.begin();
        try { body.run(); } finally { AuroraCost.end(t); }
    }

    private static void finish(long start, FeatureSample.Stage stage) {
        long elapsed = AuroraCost.end(start);
        if (start != 0 && FeatureSample.sampling()) FeatureSample.record(stage, elapsed);
    }

    public static HudElement hud(com.aurora.client.adapter.NativeGui.Hud body) {
        return com.aurora.client.adapter.NativeGui.hud((graphics, delta) -> {
            // A Memory export recording the interface keeps Aurora's own HUD out of the video.
            if (com.aurora.client.memory.MemoryExport.interfaceExport()) return;
            long t = AuroraCost.begin();
            try { body.extractRenderState(graphics, delta); } finally { finish(t, FeatureSample.Stage.HUD); }
        });
    }

    public static Consumer<NativeWorld> world(Consumer<NativeWorld> body) {
        return ctx -> {
            long t = AuroraCost.begin();
            try { body.accept(ctx); } finally { finish(t, FeatureSample.Stage.WORLD); }
        };
    }

    public static NativeFabric.BeforeBlockOutline beforeBlockOutline(NativeFabric.BeforeBlockOutline body) {
        return (ctx, outline) -> {
            long t = AuroraCost.begin();
            try { return body.beforeBlockOutline(ctx, outline); } finally { finish(t, FeatureSample.Stage.WORLD); }
        };
    }

    public static ClientTickEvents.StartTick startTick(ClientTickEvents.StartTick body) {
        return client -> {
            long t = AuroraCost.begin();
            try { body.onStartTick(client); } finally { AuroraCost.end(t); }
        };
    }

    public static ClientTickEvents.EndTick endTick(ClientTickEvents.EndTick body) {
        return client -> {
            long t = AuroraCost.begin();
            try { body.onEndTick(client); } finally { AuroraCost.end(t); }
        };
    }

    public static Consumer<net.minecraft.client.multiplayer.ClientLevel> endLevelTick(Consumer<net.minecraft.client.multiplayer.ClientLevel> body) {
        return level -> {
            long t = AuroraCost.begin();
            try { body.accept(level); } finally { AuroraCost.end(t); }
        };
    }
}
