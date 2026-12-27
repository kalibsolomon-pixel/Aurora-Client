package com.aurora.client.compat;

import net.fabricmc.loader.api.FabricLoader;

/** Startup capabilities, available before either mod constructs its client services. */
public final class EphemeraOwnership {
    private static final boolean ENGINE = advertised("engine_ownership");
    private static final boolean WORLD_VISUALS = advertised("world_visual_ownership");
    // Older Ephemera releases advertise engine ownership even on the OpenGL-only
    // ports which omit the GUI index. Check the installed jar without loading its classes.
    private static final boolean GUI_LAYERING = advertised("gui_layering")
            || FabricLoader.getInstance().getModContainer("ephemera")
                    .flatMap(mod -> mod.findPath("com/ephemera/render/gui/GuiLayerIndex.class"))
                    .isPresent();

    private EphemeraOwnership() {}

    public static boolean has(String capability) {
        return switch (capability) {
            case "engine_ownership" -> ENGINE;
            case "world_visual_ownership" -> WORLD_VISUALS;
            case "gui_layering" -> GUI_LAYERING;
            default -> false;
        };
    }

    public static boolean ownsWorldVisuals() {
        return WORLD_VISUALS;
    }

    private static boolean advertised(String capability) {
        return FabricLoader.getInstance().getModContainer("ephemera")
                .map(mod -> mod.getMetadata().getCustomValue("ephemera:" + capability))
                .map(value -> switch (value.getType()) {
                    case BOOLEAN -> value.getAsBoolean();
                    case STRING -> "true".equals(value.getAsString());
                    default -> false;
                })
                .orElse(false);
    }
}
