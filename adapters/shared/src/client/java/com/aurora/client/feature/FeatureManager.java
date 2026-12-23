package com.aurora.client.feature;

import com.aurora.client.diagnostics.Timed;
import com.aurora.client.diagnostics.FeatureSample;
import com.aurora.client.AuroraClient;
import com.aurora.client.diagnostics.CallbackFailures;
import com.aurora.client.feature.impl.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ordered client tick handlers. FeatureCatalog owns the player-facing inventory. */
public class FeatureManager {
    private final CallbackFailures failures = new CallbackFailures();
    private final Map<String, Feature> features = new LinkedHashMap<>();

    private List<Feature> ordered;
    private Feature[] orderedArray = new Feature[0];

    public void registerAll() {
        register(new ZoomFeature());
        register(new FullBrightFeature());
        register(new ReachTrackerFeature());
        register(new HudEditorFeature());
        register(new ProfileHotkeyFeature());
        register(new FreeLookFeature());
        register(new ToggleSprintFeature());
        register(new ArmorAlertFeature());
        register(new HitboxFeature());
        register(new PlaytimeFeature());
        register(new TotemPopFeature());
        register(new WaypointFeature());
        register(new MinimapFeature());
        register(new WorldMapFeature());
        register(new ThemeFeature());
        register(new StatusAlertFeature());
        register(new MediaControlsFeature());
        register(new MemoryFeature());
        for (Feature f : all()) {
            try {
                f.onRegister();
            } catch (Exception e) {
                AuroraClient.LOGGER.error("Feature {} failed to register", f.id(), e);
            }
        }

        ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(client -> {
            Feature[] handlers = orderedArray;
            if (ordered == null) {
                all();
                handlers = orderedArray;
            }
            boolean measuring = FeatureSample.sampling();
            if (measuring) {
                FeatureSample.begin(handlers.length, client.level != null);
                measuring = FeatureSample.sampling() && !client.isPaused()
                        && com.aurora.client.adapter.NativeUi.screen(client) == null;
            }
            for (int i = 0; i < handlers.length; i++) {
                Feature f = handlers[i];
                long start = measuring ? System.nanoTime() : 0;
                try {
                    f.onTick(client);
                } catch (Exception e) {
                    String suffix = failures.report(f.id(), e, System.nanoTime());
                    if (suffix != null) AuroraClient.LOGGER.error("Feature {} crashed on tick{}", f.id(), suffix, e);
                }
                if (measuring) FeatureSample.record(i, f.id(), System.nanoTime() - start);
            }
            if (measuring) FeatureSample.end();
        }));
    }

    public void register(Feature f) {
        features.put(f.id(), f);
        ordered = null;
    }

    @SuppressWarnings("unchecked")
    public <T extends Feature> T get(String id) {
        return (T) features.get(id);
    }

    /** Immutable dispatch order. Registrations during a tick take effect on the next tick. */
    public List<Feature> all() {
        if (ordered == null) {
            ordered = List.copyOf(features.values());
            orderedArray = ordered.toArray(new Feature[0]);
        }
        return ordered;
    }
}


