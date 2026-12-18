package com.aurora.client.ui.text;

import com.aurora.client.adapter.NativeKeyboard;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.KeyEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise each selected native adapter against its actual Minecraft KeyEvent implementation. */
class EditShortcutTest {
    private static boolean sdl() {
        return com.aurora.client.TestKeyboard.sdl();
    }

    @Test void recognizesUndoAndRedoInTheNativeKeyRepresentation() {
        var z = com.aurora.client.TestKeyboard.event(InputConstants.KEY_Z, sdl() ? 'z' : 0, 0);
        var y = com.aurora.client.TestKeyboard.event(InputConstants.KEY_Y, sdl() ? 'y' : 0, 0);
        assertTrue(NativeKeyboard.isUndoKey(z));
        assertFalse(NativeKeyboard.isRedoKey(z));
        assertTrue(NativeKeyboard.isRedoKey(y));
        assertFalse(NativeKeyboard.isUndoKey(y));
    }

    @Test void sdlUsesLogicalShortcutRatherThanPhysicalScancode() {
        var swapped = com.aurora.client.TestKeyboard.event(InputConstants.KEY_Y, 'z', 0);
        assertEquals(sdl(), NativeKeyboard.isUndoKey(swapped));
        assertEquals(!sdl(), NativeKeyboard.isRedoKey(swapped));
    }

    @Test void unrelatedKeysAreNotEditingHistoryShortcuts() {
        var a = com.aurora.client.TestKeyboard.event(InputConstants.KEY_A, sdl() ? 'a' : 0, 0);
        assertFalse(NativeKeyboard.isUndoKey(a));
        assertFalse(NativeKeyboard.isRedoKey(a));
    }
}
