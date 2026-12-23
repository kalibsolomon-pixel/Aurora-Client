package com.aurora.client.adapter;

import com.aurora.client.port.InputPort;
import com.aurora.client.port.WorldPort;
import com.aurora.client.util.AuroraKey;
import com.aurora.client.util.FrameClock;
import com.aurora.client.util.WorldScope;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLTimer;

/** Minecraft 26.3 bindings. No native type crosses into the core. */
public final class NativePorts {
    private static long keyStateAddr;
    private static int keyStateLen;

    private NativePorts() {}

    /** Refreshes SDL's internal keyboard-state array address once per frame (0 allocs per poll). */
    public static void refreshInput() {
        long ptr = org.lwjgl.sdl.SDLKeyboard.nSDL_GetKeyboardState(0L);
        if (ptr == 0L) {
            keyStateAddr = 0L;
            keyStateLen = 0;
            return;
        }
        if (ptr != keyStateAddr || keyStateLen <= 0) {
            java.nio.ByteBuffer bb = org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyboardState();
            if (bb != null) {
                keyStateAddr = org.lwjgl.system.MemoryUtil.memAddress(bb);
                keyStateLen = bb.limit();
            } else {
                keyStateAddr = 0L;
                keyStateLen = 0;
            }
        }
    }

    public static void install() {
        FrameClock.install(() -> SDLTimer.SDL_GetTicksNS() * 1.0e-9);
        AuroraKey.install(new InputPort() {
            public boolean isDown(int scancode) {
                if (scancode <= org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_UNKNOWN
                        || scancode >= org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_COUNT) return false;
                long addr = keyStateAddr;
                if (addr != 0L && scancode < keyStateLen) {
                    return org.lwjgl.system.MemoryUtil.memGetByte(addr + scancode) != 0;
                }
                Minecraft mc = Minecraft.getInstance();
                if (mc == null || mc.getWindow() == null) return false;
                refreshInput();
                addr = keyStateAddr;
                if (addr != 0L && scancode < keyStateLen) {
                    return org.lwjgl.system.MemoryUtil.memGetByte(addr + scancode) != 0;
                }
                try { return InputConstants.isKeyDown(scancode); }
                catch (Exception e) { return false; }
            }
            public boolean suppressed() {
                Minecraft mc = Minecraft.getInstance();
                return mc != null && mc.gui.screen() != null;
            }
        });
        WorldScope.install(new WorldPort() {
            public boolean loaded() { return Minecraft.getInstance().level != null; }
            public String singleplayerName() {
                Minecraft mc = Minecraft.getInstance();
                return mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null
                        ? mc.getSingleplayerServer().getWorldData().getLevelName() : null;
            }
            public String serverAddress() {
                var server = Minecraft.getInstance().getCurrentServer();
                return server == null ? null : server.ip;
            }
        });
    }
}
