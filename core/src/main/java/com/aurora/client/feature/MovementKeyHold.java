package com.aurora.client.feature;

/** One virtual hold of a vanilla sprint or sneak mapping. */
public final class MovementKeyHold {
    public enum Step { IDLE, PRESS, RELEASE }

    private boolean suppliedPress;

    public Step tick(boolean requested, boolean down, boolean toggleMode, boolean screenOpen) {
        // Minecraft temporarily releases bindings in screens and can restore them on close.
        // Wait until then to decide whether there is still a press to undo.
        if (screenOpen) return Step.IDLE;
        if (requested) {
            if (down) return Step.IDLE;
            suppliedPress = true;
            return Step.PRESS;
        }
        if (!suppliedPress) return Step.IDLE;
        suppliedPress = false;
        if (!down) return Step.IDLE;
        // Toggle mappings ignore releases. One more press switches them off.
        return toggleMode ? Step.PRESS : Step.RELEASE;
    }
}
