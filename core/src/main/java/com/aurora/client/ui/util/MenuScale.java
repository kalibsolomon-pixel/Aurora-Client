package com.aurora.client.ui.util;

/**
 * Pure scale resolution and coordinate conversion for Aurora's windowed screens (ADR 0011).
 *
 * <p>Aurora windows lay out in <em>Aurora units</em> where one unit is {@code menuScale} device
 * pixels, independent of Minecraft's GUI scale. The HUD, HUD editor, title screen, world map,
 * resource pack manager and vanilla screens remain in Minecraft's GUI units.
 */
public final class MenuScale {
    private MenuScale() {}

    /** Configured value meaning Automatic sizing (screen height / 540, snapped to quarters). */
    public static final float AUTO = 0f;
    /** Minimum and maximum Menu size for SDF / shader-drawn windows. */
    public static final float MIN = 1.5f;
    public static final float MAX = 6.0f;
    public static final float STEP = 0.25f;
    /** Auto target height divisor: 2.0 at 1080p, 2.75 at 1440p, 4.0 at 2160p. */
    public static final float AUTO_DIVISOR = 540.0f;

    /** Minimum Aurora-unit footprint the full un-shrunk window plus margins requires. */
    public static final int FIT_WIDTH = UiDensity.WINDOW_WIDTH + 2 * UiDensity.WINDOW_MARGIN;
    public static final int FIT_HEIGHT = UiDensity.WINDOW_HEIGHT + 2 * UiDensity.WINDOW_MARGIN;

    /**
     * Resolved coordinate space for one windowed Aurora host at a given framebuffer and GUI scale.
     *
     * @param menuScale    device pixels per Aurora unit
     * @param guiScale     device pixels per Minecraft GUI unit (at least 1)
     * @param factor       uniform pose scale {@code k = menuScale / guiScale}
     * @param auroraWidth  screen width in Aurora units (ceiled so full-screen dims cover the right edge)
     * @param auroraHeight screen height in Aurora units (ceiled so full-screen dims cover the bottom edge)
     * @param guiWidth     screen width in Minecraft GUI units
     * @param guiHeight    screen height in Minecraft GUI units
     */
    public record Space(
            float menuScale,
            int guiScale,
            float factor,
            int auroraWidth,
            int auroraHeight,
            int guiWidth,
            int guiHeight
    ) {
        /** Converts a Minecraft GUI coordinate or drag delta into Aurora units. */
        public double toAurora(double guiCoord) {
            return guiCoord / factor;
        }

        /** Converts a Minecraft GUI integer coordinate into Aurora units. */
        public int toAuroraInt(int guiCoord) {
            return (int) Math.floor(guiCoord / (double) factor);
        }

        /** Converts an Aurora-unit coordinate into Minecraft GUI units. */
        public double toGui(double auroraCoord) {
            return auroraCoord * factor;
        }

        /** Converts an Aurora-unit coordinate into device pixels. */
        public int toDevice(float auroraCoord) {
            return Math.round(auroraCoord * menuScale);
        }

        /** Integer cache key for quarter-step scales (e.g. 2.75 -> 11). */
        public int scaleKey() {
            return MenuScale.scaleKey(menuScale);
        }

        /** True when Aurora units and Minecraft GUI units are identical (no pose scaling needed). */
        public boolean isIdentity() {
            return Math.abs(factor - 1.0f) < 1e-4f;
        }
    }

    /** Integer cache key encoding a scale in quarter-step units. */
    public static int scaleKey(float scale) {
        return Math.max(1, Math.round(scale * 4f));
    }

    /** Rounds {@code value} to the nearest quarter step. */
    public static float snapQuarter(float value) {
        if (!Float.isFinite(value)) return AUTO;
        return Math.round(value * 4f) / 4f;
    }

    /** Floors {@code value} to the largest quarter step not exceeding {@code value}. */
    public static float floorQuarter(float value) {
        if (!Float.isFinite(value)) return MIN;
        return (float) (Math.floor(value * 4.0 + 1e-6) / 4.0);
    }

    /** Normalizes a persisted or slider-supplied Menu size: {@code <= 0} is Auto; otherwise quarter-snapped in [MIN, MAX]. */
    public static float sanitize(float configured) {
        if (!Float.isFinite(configured) || configured <= 0f) return AUTO;
        float snapped = snapQuarter(configured);
        return Math.max(MIN, Math.min(MAX, snapped));
    }

    /** Formats a configured Menu size for UI readouts ("Auto" or e.g. "2×", "2.75×"). */
    public static String formatConfigured(float configured) {
        float clean = sanitize(configured);
        if (clean <= 0f) return "Auto";
        return formatScale(clean);
    }

    /** Formats a resolved scale factor concisely ("2×", "2.5×", "2.75×"). */
    public static String formatScale(float scale) {
        int quarters = Math.round(scale * 4f);
        int whole = quarters / 4;
        int rem = quarters % 4;
        return switch (rem) {
            case 0 -> whole + "×";
            case 2 -> whole + ".5×";
            case 1 -> whole + ".25×";
            default -> whole + ".75×";
        };
    }

    /**
     * Resolves the active Menu size and coordinate space for a window of {@code fbWidth × fbHeight}
     * device pixels at Minecraft's {@code guiScale}.
     *
     * <ol>
     *   <li>Starts from Auto ({@code fbHeight / 540} rounded to quarters, clamped to [1.5, 6]) or
     *       the player's chosen quarter step in [1.5, 6].</li>
     *   <li><b>Fit before reflow:</b> if the full 460×308 window plus margins does not fit, drops
     *       to the largest quarter step that fits, never below 1.5.</li>
     *   <li><b>Whole numbers for bitmap text:</b> when {@code bitmapText} is true (vanilla font,
     *       Text Renderer Off, or SDF session fallback), floors to a whole number, at least 1.</li>
     * </ol>
     */
    public static Space resolve(int fbWidth, int fbHeight, int guiScale, float configuredScale, boolean bitmapText) {
        int safeGui = Math.max(1, guiScale);
        int safeFbW = Math.max(1, fbWidth);
        int safeFbH = Math.max(1, fbHeight);
        int guiW = Math.max(1, (int) Math.ceil(safeFbW / (double) safeGui));
        int guiH = Math.max(1, (int) Math.ceil(safeFbH / (double) safeGui));

        float clean = sanitize(configuredScale);
        float target = clean <= 0f
                ? Math.max(MIN, Math.min(MAX, snapQuarter(safeFbH / AUTO_DIVISOR)))
                : clean;

        // Fit before reflow: lower the scale before UiDensity shrinks the window.
        float maxFit = Math.min(safeFbW / (float) FIT_WIDTH, safeFbH / (float) FIT_HEIGHT);
        float resolved = target;
        if (maxFit + 1e-4f < target) {
            resolved = Math.max(MIN, Math.min(target, floorQuarter(maxFit)));
        }

        // Whole numbers for bitmap text so nearest-sampled glyphs keep even pixels.
        if (bitmapText) {
            resolved = Math.max(1.0f, (float) Math.floor(resolved + 1e-4f));
        }

        float factor = resolved / safeGui;
        int auroraW = Math.max(1, (int) Math.ceil(safeFbW / (double) resolved));
        int auroraH = Math.max(1, (int) Math.ceil(safeFbH / (double) resolved));
        return new Space(resolved, safeGui, factor, auroraW, auroraH, guiW, guiH);
    }

    /** Identity fallback space ({@code k = 1}) used when menu-scale mixins are unavailable. */
    public static Space identity(int fbWidth, int fbHeight, int guiScale) {
        int safeGui = Math.max(1, guiScale);
        int safeFbW = Math.max(1, fbWidth);
        int safeFbH = Math.max(1, fbHeight);
        int guiW = Math.max(1, (int) Math.ceil(safeFbW / (double) safeGui));
        int guiH = Math.max(1, (int) Math.ceil(safeFbH / (double) safeGui));
        return new Space(safeGui, safeGui, 1.0f, guiW, guiH, guiW, guiH);
    }
}
