package com.aurora.client.feature;

import com.aurora.client.SourceTree;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileFieldSet;
import com.aurora.client.feature.SprintToggleMemory.Step;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sprint toggle memory: a toggled sprint survives restarts, respawns and server switches. */
class SprintToggleMemoryTest {

    private final SprintToggleMemory memory = new SprintToggleMemory();

    /** A tick in a world, alive, no screen, Toggle mode, nothing else holding the key. */
    private Step play(Object player, boolean keyDown, boolean remembered) {
        return memory.tick(player, true, false, true, false, keyDown, remembered);
    }

    @Test void turningTheToggleOnAndOffIsRemembered() {
        Object player = new Object();
        assertEquals(Step.IDLE, play(player, false, false));
        assertEquals(Step.REMEMBER_ON, play(player, true, false));
        assertEquals(Step.IDLE, play(player, true, true));
        assertEquals(Step.REMEMBER_OFF, play(player, false, true));
    }

    @Test void aRememberedToggleIsPressedBackOnForANewSessionOrPlayer() {
        // Restart: the key starts up, the config remembers it on.
        assertEquals(Step.RESTORE, play(new Object(), false, true));
        // A respawn or server switch makes a new player; immediate respawn left the key up.
        Object before = new Object();
        assertEquals(Step.IDLE, play(before, true, true));
        assertEquals(Step.RESTORE, play(new Object(), false, true));
    }

    @Test void theRestoreNeverFlipsAToggleVanillaAlreadyGaveBack() {
        // Vanilla's own screen-close restore already turned it on: pressing would turn it off.
        assertEquals(Step.IDLE, play(new Object(), true, true));
        assertEquals(Step.IDLE, play(new Object(), false, false));
    }

    @Test void theRestoreWaitsForTheLoadingScreenAndTheRespawnedPlayer() {
        Object player = new Object();
        assertEquals(Step.IDLE, memory.tick(player, true, true, true, false, false, true), "screen open");
        assertEquals(Step.RESTORE, play(player, false, true), "first tick with the screen closed");
        assertEquals(Step.IDLE, play(player, true, true));
    }

    @Test void releasedKeysAreNotTakenForTheToggleTurningOff() {
        Object player = new Object();
        assertEquals(Step.IDLE, play(player, true, true));
        // Screens release every key; a dying player's toggles are reset by LocalPlayer.respawn.
        assertEquals(Step.IDLE, memory.tick(player, true, true, true, false, false, true));
        assertEquals(Step.IDLE, memory.tick(player, false, false, true, false, false, true));
        // Between worlds there is no player; the next one is restored.
        assertEquals(Step.IDLE, memory.tick(null, false, false, true, false, false, true));
        assertEquals(Step.RESTORE, play(player, false, true), "the same object after a gap is a new session");
    }

    @Test void holdModeAndAurorasOwnToggleLeaveTheMemoryAlone() {
        Object player = new Object();
        assertEquals(Step.IDLE, memory.tick(player, true, false, false, false, true, false), "hold mode");
        assertEquals(Step.IDLE, memory.tick(player, true, false, false, false, false, true), "hold mode");
        Object other = new Object();
        assertEquals(Step.IDLE, memory.tick(other, true, false, true, true, true, false), "Aurora holds the key");
        assertEquals(Step.IDLE, memory.tick(other, true, false, true, true, false, true), "Aurora holds the key");
    }

    @Test void theRememberedStateIsMachineStateOutsideProfilesAndReleaseDefaults() throws Exception {
        for (String field : new String[]{"sprintToggledAurora", "sprintToggledVanilla"}) {
            assertEquals(boolean.class, AuroraConfig.class.getField(field).getType(), field);
            assertFalse(ProfileFieldSet.isProfileScoped(field), field + " must not be saved into or reset by a profile");
            assertFalse(AuroraConfig.class.getField(field).getBoolean(new AuroraConfig()), field + " starts off");
        }
        String defaults = Files.readString(SourceTree.resolve(
                SourceTree.ADAPTER + "/src/client/resources/assets/aurora/defaults/3.2.0.json"));
        assertFalse(defaults.contains("sprintToggled"), "runtime state is not a portable default");
    }

    @Test void theFeatureWiresTheMemoryAndNeverFlipsVanillasToggleEachTick() {
        String source = SourceTree.read("feature/impl/ToggleSprintFeature.java");
        assertTrue(source.contains("vanillaSprint.tick(player, player != null && !player.isDeadOrDying(),\n"
                + "                NativeUi.screen(client) != null, client.options.toggleSprint().get(),"), source);
        // MovementKeyHoldTest exercises the actual transitions. Both keys must use that logic.
        assertTrue(source.contains("update(sprintHold, client.options.keySprint, sprintToggled, client.options.toggleSprint().get(), screenOpen)"));
        assertTrue(source.contains("update(sneakHold, client.options.keyShift, sneakToggled, client.options.toggleCrouch().get(), screenOpen)"));
        assertTrue(source.contains("hold.tick(requested, key.isDown(), toggleMode, screenOpen)"));
        assertTrue(source.contains("case PRESS -> key.setDown(true)"));
        assertTrue(source.contains("if (!AuroraKey.isKeyDown(VanillaKeyCombos.storedKey(key))) key.setDown(false)"));
        assertTrue(source.contains("cfg.sprintToggledAurora = sprintToggled;\n            AuroraConfig.save();"));
        assertTrue(source.contains("sprintToggled = cfg.sprintToggledAurora;"));
    }
}
