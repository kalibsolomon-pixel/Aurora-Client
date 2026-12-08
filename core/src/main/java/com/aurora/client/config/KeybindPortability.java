package com.aurora.client.config;

import com.aurora.client.util.KeyCombo;

/** Adapter coverage for saved SDL 3 scancodes, independent of local hardware and layout. */
public final class KeybindPortability {
    public enum Support {
        UNBOUND(null), PORTABLE(null),
        SDL_ONLY("Unavailable on Minecraft 26.1.2 and 26.2 (GLFW)."),
        GLFW_ONLY("Unavailable on Minecraft 26.3 (SDL)."),
        UNSUPPORTED("Unavailable on Minecraft 26.1.2, 26.2 and 26.3.");

        private final String warning;

        Support(String warning) { this.warning = warning; }

        public String warning() { return warning; }
    }

    private KeybindPortability() {}

    public static Support check(int binding) {
        if (binding == KeyCombo.UNBOUND) return Support.UNBOUND;
        int scan = KeyCombo.key(binding);
        boolean sdl = sdlKey(scan);
        // Both GLFW adapters use the same forward and reverse translation tables.
        int glfwCode = KeyboardCodes.toGlfw(scan);
        boolean glfw = glfwCode >= 0 && KeybindMigrator.fromGlfw(glfwCode) == scan;
        if (glfw) return sdl ? Support.PORTABLE : Support.GLFW_ONLY;
        return sdl ? Support.SDL_ONLY : Support.UNSUPPORTED;
    }

    private static boolean sdlKey(int scan) {
        // SDL 3 named scancodes on 26.3: letters through volume, international and language
        // keys, extended keypad, modifiers, and media/system keys. Exclude reserved gaps,
        // UNKNOWN (0), and SDL's dynamic/reserved range (400 and above).
        return (scan >= 4 && scan <= 129) || (scan >= 133 && scan <= 164)
                || (scan >= 176 && scan <= 221) || (scan >= 224 && scan <= 231)
                || (scan >= 257 && scan <= 290);
    }
}
