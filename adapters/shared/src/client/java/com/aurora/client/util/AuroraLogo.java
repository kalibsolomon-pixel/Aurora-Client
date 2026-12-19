package com.aurora.client.util;

import net.minecraft.world.entity.player.PlayerModelPart;

/** Vanilla relays all eight bits of skin customization. The top bit is a cosmetic hint only. */
public final class AuroraLogo {
    private static final int FLAG = 0x80;
    private static final boolean AVAILABLE = available();

    private AuroraLogo() {}

    private static boolean available() {
        for (var part : PlayerModelPart.values()) {
            if ((part.getMask() & FLAG) != 0) return false;
        }
        return true;
    }

    public static int share(int parts, boolean enabled) {
        return enabled && AVAILABLE ? parts | FLAG : parts;
    }

    public static boolean shared(byte parts) {
        return AVAILABLE && (parts & FLAG) != 0;
    }
}
