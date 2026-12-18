package com.aurora.client;

import com.aurora.client.config.KeybindMigrator;

/** Distinguish a native input event from the portable persisted key in assertions. */
public final class TestKeyboard {
    private TestKeyboard() {}

    public static boolean sdl() {
        return SourceTree.ADAPTER.endsWith("26.3") || SourceTree.ADAPTER.endsWith("26.4");
    }

    public static net.minecraft.client.input.KeyEvent event(int key, int scan, int mods) {
        return com.aurora.client.adapter.NativeGui.keyEvent(key, scan, mods);
    }

    public static int stored(int nativeKey) {
        return sdl() ? nativeKey : KeybindMigrator.fromGlfw(nativeKey);
    }
    public static int nativeKey(int storedKey) {
        return sdl() ? storedKey : com.aurora.client.config.KeyboardCodes.toGlfw(storedKey);
    }
}
