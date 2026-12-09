package com.aurora.client.feature.impl;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.Feature;
import com.aurora.client.feature.SprintToggleMemory;
import com.aurora.client.util.AuroraKey;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Toggle-sprint and toggle-sneak. Pressing the bound key flips a persistent
 * state; while that state is on, we force the corresponding input every
 * tick by holding the vanilla sprint/sneak keybind down programmatically.
 *
 * <p>The sprint toggle is remembered: Aurora's own in {@code sprintToggledAurora},
 * vanilla's Sprint: Toggle in {@code sprintToggledVanilla} through
 * {@link SprintToggleMemory}, so neither is lost to a restart, a respawn or a
 * server switch. Vanilla's half runs whether or not this feature is on.
 */
public class ToggleSprintFeature implements Feature {
    public static final String ID = "toggle_sprint_sneak";

    private static volatile boolean sprintToggled = false;
    private static volatile boolean sneakToggled  = false;
    /** Whether {@link #sprintToggled} has been read back from the config since the feature turned on. */
    private static boolean sprintRestored = false;

    private final AuroraKey.EdgeDetector sprintEdge = new AuroraKey.EdgeDetector();
    private final AuroraKey.EdgeDetector sneakEdge  = new AuroraKey.EdgeDetector();
    private final SprintToggleMemory vanillaSprint = new SprintToggleMemory();

    @Override public String id() { return ID; }

    public static boolean isSprintToggled() { return sprintToggled; }
    public static boolean isSneakToggled()  { return sneakToggled; }

    @Override
    public void onTick(Minecraft client) {
        if (client == null || client.options == null) return;
        AuroraConfig cfg = AuroraConfig.get();
        tickToggles(client, cfg);
        rememberVanillaSprint(client, cfg);
    }

    private void tickToggles(Minecraft client, AuroraConfig cfg) {
        if (client.player == null) return;
        if (!cfg.toggleSprintSneakEnabled) {
            sprintToggled = false;
            sneakToggled = false;
            sprintRestored = false;
            return;
        }
        if (!sprintRestored) {
            sprintToggled = cfg.sprintToggledAurora;
            sprintRestored = true;
        }

        // Toggle on key-down edge (not while held).
        if (sprintEdge.justPressed(cfg.toggleSprintKey)) {
            sprintToggled = !sprintToggled;
            cfg.sprintToggledAurora = sprintToggled;
            AuroraConfig.save();
            if (!sprintToggled) releaseSprintKey(client);
        }
        if (sneakEdge.justPressed(cfg.toggleSneakKey)) {
            sneakToggled = !sneakToggled;
        }

        // While toggled on, virtually hold the vanilla keybind. Only press it when it is up:
        // with vanilla's Sprint: Toggle on, every setDown(true) flips the toggle.
        KeyMapping sprint = client.options.keySprint;
        if (sprintToggled && !sprint.isDown()) {
            sprint.setDown(true);
        }
        if (sneakToggled) {
            client.options.keyShift.setDown(true);
        }
    }

    /** Lets go of the sprint key Aurora was holding, so turning the toggle off stops sprinting. */
    private static void releaseSprintKey(Minecraft client) {
        KeyMapping sprint = client.options.keySprint;
        if (!sprint.isDown()) return;
        // In Toggle mode setDown(false) is ignored and a press (true) turns the toggle off.
        sprint.setDown(client.options.toggleSprint().get());
    }

    private void rememberVanillaSprint(Minecraft client, AuroraConfig cfg) {
        var player = client.player;
        KeyMapping sprint = client.options.keySprint;
        boolean auroraHolds = cfg.toggleSprintSneakEnabled && sprintToggled;
        switch (vanillaSprint.tick(player, player != null && !player.isDeadOrDying(),
                NativeUi.screen(client) != null, client.options.toggleSprint().get(),
                auroraHolds, sprint.isDown(), cfg.sprintToggledVanilla)) {
            case RESTORE -> sprint.setDown(true); // a press: turns the toggle back on
            case REMEMBER_ON -> remember(cfg, true);
            case REMEMBER_OFF -> remember(cfg, false);
            case IDLE -> { }
        }
    }

    private static void remember(AuroraConfig cfg, boolean on) {
        cfg.sprintToggledVanilla = on;
        AuroraConfig.save();
    }
}
