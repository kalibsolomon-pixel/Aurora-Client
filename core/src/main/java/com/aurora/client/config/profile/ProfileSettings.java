package com.aurora.client.config.profile;

import com.aurora.client.config.AuroraConfig;

import java.util.function.Consumer;
import java.util.function.Predicate;

/** These switches decide what a profile owns, so they must stay global. */
public record ProfileSettings(String field, String label, Predicate<AuroraConfig> read, Consumer<AuroraConfig> flip) {
    public boolean enabled(AuroraConfig config) { return read.test(config); }
    public void toggle(AuroraConfig config) { flip.accept(config); }

    public static final ProfileSettings CONTROLS = new ProfileSettings("profilesOwnControls", "Separate controls",
            cfg -> cfg.profilesOwnControls, cfg -> cfg.profilesOwnControls = !cfg.profilesOwnControls);
    public static final ProfileSettings PACKS = new ProfileSettings("profilesOwnPacks", "Separate packs",
            cfg -> cfg.profilesOwnPacks, cfg -> cfg.profilesOwnPacks = !cfg.profilesOwnPacks);
}
