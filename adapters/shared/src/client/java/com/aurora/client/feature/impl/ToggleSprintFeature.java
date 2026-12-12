package com.aurora.client.feature.impl;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.Feature;
import com.aurora.client.feature.MovementKeyHold;
import com.aurora.client.feature.SprintToggleMemory;
import com.aurora.client.util.AuroraKey;
import com.aurora.client.util.VanillaKeyCombos;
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
    private final MovementKeyHold sprintHold = new MovementKeyHold();
    private final MovementKeyHold sneakHold = new MovementKeyHold();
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
        } else {
            readToggles(cfg);
        }

        boolean screenOpen = NativeUi.screen(client) != null;
        update(sprintHold, client.options.keySprint, sprintToggled, client.options.toggleSprint().get(), screenOpen);
        update(sneakHold, client.options.keyShift, sneakToggled, client.options.toggleCrouch().get(), screenOpen);
    }

    private void readToggles(AuroraConfig cfg) {
        if (!sprintRestored) {
            sprintToggled = cfg.sprintToggledAurora;
            sprintRestored = true;
        }

        // Toggle on key-down edge (not while held).
        if (sprintEdge.justPressed(cfg.toggleSprintKey)) {
            sprintToggled = !sprintToggled;
            cfg.sprintToggledAurora = sprintToggled;
            AuroraConfig.save();
        }
        if (sneakEdge.justPressed(cfg.toggleSneakKey)) {
            sneakToggled = !sneakToggled;
        }
    }

    private static void update(MovementKeyHold hold, KeyMapping key, boolean requested,
                               boolean toggleMode, boolean screenOpen) {
        switch (hold.tick(requested, key.isDown(), toggleMode, screenOpen)) {
            case PRESS -> key.setDown(true);
            case RELEASE -> {
                // The player may have started holding the vanilla key during our virtual hold.
                if (!AuroraKey.isKeyDown(VanillaKeyCombos.storedKey(key))) key.setDown(false);
            }
            case IDLE -> { }
        }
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
