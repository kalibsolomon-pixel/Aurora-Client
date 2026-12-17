package com.aurora.client.screen;

import com.aurora.client.adapter.NativeWindow;
import net.minecraft.client.Minecraft;

/** Session-only window actions. Retain the original geometry when switching between the two sizes. */
public final class WindowModes {
    private WindowModes() {}
    public record Bounds(int x, int y, int width, int height, boolean maximized) {}
    private static Bounds restore;

    public static void borderless(boolean workArea) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.fullscreen().get()) return;
        var window = mc.getWindow();
        Bounds target = NativeWindow.display(window, workArea);
        if (target == null || target.width <= 0 || target.height <= 0) return;
        if (restore == null) restore = NativeWindow.bounds(window);
        if (restore != null) NativeWindow.apply(window, target, false);
    }

    public static void windowed() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.fullscreen().get()) {
            mc.options.fullscreen().set(false);
            mc.options.save();
        } else restore();
    }

    public static void restore() {
        if (restore == null) return;
        Bounds bounds = restore;
        restore = null;
        NativeWindow.apply(Minecraft.getInstance().getWindow(), bounds, true);
    }

    public static boolean active() { return restore != null; }
}
