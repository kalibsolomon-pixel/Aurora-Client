package com.aurora.client.util;

import net.minecraft.world.entity.player.PlayerModelPart;

/** Vanilla relays all eight bits of skin customization. The top bit is a cosmetic hint only. */
public final class AuroraLogo {
    private static final int FLAG = 0x80;
    private static final boolean AVAILABLE = available();

    private AuroraLogo() {}

    /** Keep the loader and other mods' brand tokens. Do not disclose an Aurora version. */
    public static String loginBrand(String original, boolean share) {
        if (!share || original == null || original.isBlank()) return original;
        for (String token : original.split(",")) {
            if (token.strip().equalsIgnoreCase("aurora")) return original;
        }
        return original + ",aurora";
    }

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

    /** Snapshot only. Zero is also vanilla's initial value before any metadata arrives. */
    public enum Echo { UNKNOWN, PRESENT, ABSENT }

    public static Echo echo(byte parts) {
        if (!AVAILABLE || parts == 0) return Echo.UNKNOWN;
        return shared(parts) ? Echo.PRESENT : Echo.ABSENT;
    }
}
