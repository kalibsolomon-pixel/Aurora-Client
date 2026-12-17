package com.aurora.client.ui.util;

import net.minecraft.client.gui.font.providers.FreeTypeUtil;
import net.minecraft.resources.Identifier;
import org.lwjgl.CLongBuffer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FT_MM_Var;
import org.lwjgl.util.freetype.FT_Var_Axis;
import org.lwjgl.util.freetype.FreeType;

/**
 * Maps Aurora's per-weight virtual TTF paths (e.g. {@code aurora:inter-bold.ttf}) to
 * bundled single-axis variable fonts ({@code aurora:inter-variable.ttf}) and configures
 * FreeType's {@code wght} design coordinate at face-open time. Eliminates 4x weight
 * duplication across variable families while preserving exact raster and SDF output.
 */
public final class VariableFontAxis {
    private VariableFontAxis() {}

    /** OpenType {@code 'wght'} tag in big-endian 32-bit unsigned integer form. */
    private static final long TAG_WGHT = ('w' << 24) | ('g' << 16) | ('h' << 8) | 't';

    private static final String[] VARIABLE_STEMS = {
            "inter-", "jetbrains-mono-", "roboto-", "dm-sans-", "public-sans-", "figtree-", "nunito-"
    };

    private static final String[] WEIGHT_NAMES = { "regular", "medium", "semibold", "bold" };
    private static final int[] WEIGHT_VALUES = { 400, 500, 600, 700 };

    /**
     * Rewrites a font resource path (with or without {@code font/} prefix) for a variable
     * family to its bundled {@code *-variable[-italic].ttf} file. Static families and
     * non-Aurora identifiers are returned unchanged.
     */
    public static Identifier resolveResource(Identifier id) {
        if (id == null || !"aurora".equals(id.getNamespace())) return id;
        String path = id.getPath();
        String prefix = "";
        String file = path;
        if (path.startsWith("font/")) {
            prefix = "font/";
            file = path.substring(5);
        }
        if (!file.endsWith(".ttf")) return id;
        for (String stem : VARIABLE_STEMS) {
            if (!file.startsWith(stem)) continue;
            String rest = file.substring(stem.length(), file.length() - 4);
            boolean italic = rest.endsWith("-italic");
            String weightPart = italic ? rest.substring(0, rest.length() - 7) : rest;
            if (parseWeight(weightPart) > 0) {
                return Identifier.fromNamespaceAndPath("aurora",
                        prefix + stem + "variable" + (italic ? "-italic" : "") + ".ttf");
            }
        }
        return id;
    }

    /** Returns the target OpenType {@code wght} (400..700) encoded by {@code id}, or 0 if static/default. */
    public static int weightFor(Identifier id) {
        if (id == null || !"aurora".equals(id.getNamespace())) return 0;
        String file = id.getPath();
        if (file.startsWith("font/")) file = file.substring(5);
        if (!file.endsWith(".ttf")) return 0;
        for (String stem : VARIABLE_STEMS) {
            if (!file.startsWith(stem)) continue;
            String rest = file.substring(stem.length(), file.length() - 4);
            if (rest.endsWith("-italic")) rest = rest.substring(0, rest.length() - 7);
            return parseWeight(rest);
        }
        return 0;
    }

    private static int parseWeight(String name) {
        for (int i = 0; i < WEIGHT_NAMES.length; i++) {
            if (WEIGHT_NAMES[i].equals(name)) return WEIGHT_VALUES[i];
        }
        return 0;
    }

    /**
     * Applies {@code weight} (400..700) to {@code face}'s {@code wght} variation axis.
     * Caller must hold {@link FreeTypeUtil#LIBRARY_LOCK}. No-op when {@code weight <= 0}
     * or the face has no variation axes.
     */
    public static void applyWeight(FT_Face face, int weight) {
        if (face == null || weight <= 0) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer mmPtr = stack.mallocPointer(1);
            if (FreeType.FT_Get_MM_Var(face, mmPtr) != 0) return;
            long mmAddr = mmPtr.get(0);
            if (mmAddr == 0L) return;
            FT_MM_Var mmVar = FT_MM_Var.create(mmAddr);
            try {
                int numAxes = mmVar.num_axis();
                if (numAxes <= 0) return;
                FT_Var_Axis.Buffer axes = mmVar.axis();
                CLongBuffer coords = stack.mallocCLong(numAxes);
                boolean found = false;
                long targetFixed = ((long) weight) << 16;
                for (int i = 0; i < numAxes; i++) {
                    FT_Var_Axis axis = axes.get(i);
                    long val = axis.def();
                    if ((axis.tag() & 0xFFFFFFFFL) == TAG_WGHT) {
                        val = Math.max(axis.minimum(), Math.min(axis.maximum(), targetFixed));
                        found = true;
                    }
                    coords.put(i, val);
                }
                if (found) {
                    FreeTypeUtil.checkError(FreeType.FT_Set_Var_Design_Coordinates(face, coords),
                            "Setting variable font weight " + weight);
                }
            } finally {
                FreeType.FT_Done_MM_Var(FreeTypeUtil.getLibrary(), mmVar);
            }
        }
    }
}
