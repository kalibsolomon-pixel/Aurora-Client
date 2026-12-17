package com.aurora.client.adapter;

import com.aurora.client.screen.WindowModes.Bounds;
import com.mojang.blaze3d.platform.Window;
import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLVideo.*;

public final class NativeWindow {
    private NativeWindow() {}

    public static Bounds bounds(Window window) {
        long handle = window.handle();
        boolean maximized = (SDL_GetWindowFlags(handle) & SDL_WINDOW_MAXIMIZED) != 0;
        if (maximized) {
            SDL_RestoreWindow(handle);
            SDL_SyncWindow(handle);
        }
        try (var stack = MemoryStack.stackPush()) {
            var x = stack.mallocInt(1);
            var y = stack.mallocInt(1);
            var w = stack.mallocInt(1);
            var h = stack.mallocInt(1);
            if (!SDL_GetWindowPosition(handle, x, y) || !SDL_GetWindowSize(handle, w, h)) return null;
            return new Bounds(x.get(0), y.get(0), w.get(0), h.get(0), maximized);
        }
    }

    public static Bounds display(Window window, boolean workArea) {
        try (var stack = MemoryStack.stackPush()) {
            int display = SDL_GetDisplayForWindow(window.handle());
            var rect = SDL_Rect.malloc(stack);
            if (!(workArea ? SDL_GetDisplayUsableBounds(display, rect) : SDL_GetDisplayBounds(display, rect))) return null;
            return new Bounds(rect.x(), rect.y(), rect.w(), rect.h(), false);
        }
    }

    public static void apply(Window window, Bounds b, boolean decorated) {
        long handle = window.handle();
        SDL_SetWindowBordered(handle, decorated);
        SDL_SetWindowPosition(handle, b.x(), b.y());
        SDL_SetWindowSize(handle, b.width(), b.height());
        if (b.maximized()) SDL_MaximizeWindow(handle);
    }
}
