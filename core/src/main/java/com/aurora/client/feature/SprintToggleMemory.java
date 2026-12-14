package com.aurora.client.feature;

/**
 * Keeps vanilla's Sprint: Toggle state across worlds, servers, respawns and restarts.
 *
 * <p>With Sprint set to Toggle in Controls, Minecraft keeps "sprint is on" only as the
 * down state of the sprint key mapping ({@code ToggleKeyMapping}). Opening a screen
 * releases it and closing one in a world gives it back, which carries it through the
 * loading screens of a world or server switch, but it is lost on a restart (the state is
 * never saved) and on a respawn without a death screen: {@code LocalPlayer.respawn} calls
 * {@code KeyMapping.resetToggleKeys}, and with immediate respawn (common on PvP servers)
 * no screen is open to give it back. A sprint key bound to a mouse button is never given
 * back after a screen at all, so a server switch loses it too.
 *
 * <p>This is the pure half: each client tick the adapter reports what it sees, and the
 * memory answers whether to press the sprint key once (to turn the toggle back on) or to
 * record a new remembered state. It only reads the key while the player is alive, in a
 * world, with no screen open, which are the only moments vanilla's toggle state is
 * meaningful: screens release every key and give it back on close, and the respawn
 * reset happens while the old player is dead.
 */
public final class SprintToggleMemory {

    /** What the adapter should do after a tick. */
    public enum Step {
        /** Nothing to do. */
        IDLE,
        /** Press the sprint key once: the remembered toggle is on and the live one is off. */
        RESTORE,
        /** The player turned the toggle on: remember it. */
        REMEMBER_ON,
        /** The player turned the toggle off: remember it. */
        REMEMBER_OFF
    }

    /** The player the last restore check ran for, by identity; a new one gets a fresh check. */
    private Object checkedPlayer;

    /**
     * One client tick.
     *
     * @param player        the local player, or {@code null} between worlds
     * @param alive         whether that player is alive (a dead player's keys are being reset)
     * @param screenOpen    whether any screen is open (screens release every key)
     * @param toggleMode    whether vanilla's Sprint option is Toggle
     * @param overridden    whether something else is holding the sprint key this tick
     *                      (Aurora's own Sprint & Sneak toggle), so its state is not the player's
     * @param keyDown       the sprint mapping's down state, which in Toggle mode is the toggle
     * @param remembered    the remembered toggle state
     */
    public Step tick(Object player, boolean alive, boolean screenOpen, boolean toggleMode,
                     boolean overridden, boolean keyDown, boolean remembered) {
        if (player == null) {
            checkedPlayer = null;
            return Step.IDLE;
        }
        if (!alive || screenOpen) {
            // Closing a screen only restores keyboard toggle keys in vanilla; a mouse-bound
            // sprint toggle stays released unless we re-arm the restore check on return.
            checkedPlayer = null;
            return Step.IDLE;
        }
        boolean fresh = player != checkedPlayer;
        checkedPlayer = player;
        if (!toggleMode || overridden) return Step.IDLE;
        if (fresh) return remembered && !keyDown ? Step.RESTORE : Step.IDLE;
        if (keyDown == remembered) return Step.IDLE;
        return keyDown ? Step.REMEMBER_ON : Step.REMEMBER_OFF;
    }
}
