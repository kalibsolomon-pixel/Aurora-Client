package com.aurora.client.compat;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ObjectShare;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Zero-compile-coupling Fabric {@link ObjectShare} bridge to Ephemera.
 *
 * <p>When Ephemera is absent, {@link #MOD_LOADED} is constant {@code false} and every fast-write
 * check folds away with zero runtime overhead. When Ephemera is loaded, Fabric's
 * {@link ObjectShare#whenAvailable} registers its published {@link MethodHandle} fast writers
 * ({@code ephemera:fast_write}) and live performance controls ({@code ephemera:settings})
 * regardless of mod initialization order.
 */
public final class EphemeraBridge {
    private static final String SHARE_FAST_WRITE = "ephemera:fast_write";
    private static final String SHARE_FRAME_PACER = "ephemera:frame_pacer";
    private static final String SHARE_SETTINGS = "ephemera:settings";

    private static final boolean MOD_LOADED = detectLoaded();

    private static final MethodType SDF_GLYPH_TYPE = MethodType.methodType(
            boolean.class,
            VertexConsumer.class, Matrix4fc.class, int.class,
            float.class, float.class,
            float.class, float.class, float.class, float.class,
            float.class, float.class,
            int.class, int.class,
            boolean.class, boolean.class,
            float.class, float.class, float.class, float.class);
    private static final MethodType SDF_BOX_TYPE = MethodType.methodType(
            boolean.class,
            VertexConsumer.class, Matrix4f.class, Vec3.class,
            double.class, double.class, double.class,
            double.class, double.class, double.class,
            float.class, float.class, float.class, float.class, float.class);
    private static final MethodType LINE_TYPE = MethodType.methodType(
            boolean.class,
            VertexConsumer.class, Matrix4f.class, Vec3.class,
            double.class, double.class, double.class,
            double.class, double.class, double.class,
            float.class, float.class, float.class, float.class,
            float.class, boolean.class);

    private static final MethodHandle FALSE_SDF_GLYPH = constantFalse(SDF_GLYPH_TYPE);
    private static final MethodHandle FALSE_SDF_BOX = constantFalse(SDF_BOX_TYPE);
    private static final MethodHandle FALSE_LINE = constantFalse(LINE_TYPE);

    // Static final MutableCallSite invokers let HotSpot C2 speculate and inline the target
    // MethodHandle directly at every glyph and line write instead of dispatching through a volatile field.
    private static final MutableCallSite SDF_GLYPH_SITE = new MutableCallSite(FALSE_SDF_GLYPH);
    private static final MutableCallSite SDF_BOX_SITE = new MutableCallSite(FALSE_SDF_BOX);
    private static final MutableCallSite LINE_SITE = new MutableCallSite(FALSE_LINE);
    private static final MethodHandle SDF_GLYPH_INVOKER = SDF_GLYPH_SITE.dynamicInvoker();
    private static final MethodHandle SDF_BOX_INVOKER = SDF_BOX_SITE.dynamicInvoker();
    private static final MethodHandle LINE_INVOKER = LINE_SITE.dynamicInvoker();

    private static volatile boolean fastWriteDisabled;
    private static volatile boolean sdfGlyphConnected;
    private static volatile boolean sdfBoxConnected;
    private static volatile boolean lineConnected;

    private static volatile Map<String, Object> settingsMap;
    private static volatile BooleanSupplier ownsInputSamplingSupplier;
    private static volatile Runnable onExternalInputConsumedCallback;
    private static volatile Runnable deferTextCache;

    private static MethodHandle constantFalse(MethodType type) {
        return MethodHandles.dropArguments(MethodHandles.constant(boolean.class, false), 0, type.parameterArray());
    }

    static {
        if (MOD_LOADED) {
            try {
                ObjectShare share = FabricLoader.getInstance().getObjectShare();
                share.whenAvailable(SHARE_FAST_WRITE, (key, value) -> onFastWriteAvailable(value));
                share.whenAvailable(SHARE_FRAME_PACER, (key, value) -> onFramePacerAvailable(value));
                share.whenAvailable(SHARE_SETTINGS, (key, value) -> onSettingsAvailable(value));
                share.whenAvailable("ephemera:defer_text_cache", (key, value) -> {
                    if (value instanceof Runnable defer) deferTextCache = defer;
                });
            } catch (Throwable t) {
                AuroraClient.LOGGER.warn("[Ephemera] Failed to subscribe to ObjectShare bridge: {}", t.toString());
            }
        }
    }

    private EphemeraBridge() {}

    public record OptionInfo(
            String key,
            String label,
            String description,
            String category,
            boolean value,
            boolean defaultValue,
            boolean requiresRestart
    ) {}

    private static boolean detectLoaded() {
        try {
            return FabricLoader.getInstance().isModLoaded("ephemera");
        } catch (Throwable ignored) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static void onFastWriteAvailable(Object value) {
        if (!(value instanceof Map<?, ?> raw) || fastWriteDisabled) return;
        Object glyph = raw.get("sdfGlyph");
        Object box = raw.get("sdfBox");
        Object line = raw.get("line");
        boolean changed = false;
        if (glyph instanceof MethodHandle mh) {
            if (mh.type().equals(SDF_GLYPH_TYPE)) {
                SDF_GLYPH_SITE.setTarget(mh);
                sdfGlyphConnected = true;
                changed = true;
            } else {
                AuroraClient.LOGGER.warn("[Ephemera] Ignoring sdfGlyph bridge with unexpected signature {}", mh.type());
            }
        }
        if (box instanceof MethodHandle mh) {
            if (mh.type().equals(SDF_BOX_TYPE)) {
                SDF_BOX_SITE.setTarget(mh);
                sdfBoxConnected = true;
                changed = true;
            } else {
                AuroraClient.LOGGER.warn("[Ephemera] Ignoring sdfBox bridge with unexpected signature {}", mh.type());
            }
        }
        if (line instanceof MethodHandle mh) {
            if (mh.type().equals(LINE_TYPE)) {
                LINE_SITE.setTarget(mh);
                lineConnected = true;
                changed = true;
            } else {
                AuroraClient.LOGGER.warn("[Ephemera] Ignoring line bridge with unexpected signature {}", mh.type());
            }
        }
        if (changed) {
            MutableCallSite.syncAll(new MutableCallSite[]{SDF_GLYPH_SITE, SDF_BOX_SITE, LINE_SITE});
        }
        AuroraClient.LOGGER.info("[Ephemera] Connected direct fast-write bridge (sdfGlyph={}, sdfBox={}, line={})",
                sdfGlyphConnected, sdfBoxConnected, lineConnected);
    }

    private static void onFramePacerAvailable(Object value) {
        if (value instanceof Map<?, ?> raw) {
            Object consumedCb = raw.get("onExternalInputConsumed");
            if (consumedCb instanceof Runnable r) {
                onExternalInputConsumedCallback = r;
            }
            Object inputOwner = raw.get("ownsInputSampling");
            if (inputOwner instanceof BooleanSupplier bs) {
                ownsInputSamplingSupplier = bs;
                return;
            }
            Object pacerOwner = raw.get("ownsAuroraPacing");
            if (pacerOwner instanceof BooleanSupplier bs) {
                ownsInputSamplingSupplier = bs;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void onSettingsAvailable(Object value) {
        if (value instanceof Map<?, ?> raw) {
            settingsMap = (Map<String, Object>) raw;
            AuroraClient.LOGGER.info("[Ephemera] Connected settings bridge ({})", statusSummary());
        }
    }

    /** True when the Ephemera mod is present in this Fabric runtime. */
    public static boolean isLoaded() {
        return MOD_LOADED;
    }

    /** True once Ephemera has published its settings bridge into Fabric ObjectShare. */
    public static boolean hasSettings() {
        return MOD_LOADED && settingsMap != null;
    }

    /**
     * True when Ephemera's frame pacer or buffered/resampled raw-mouse runtime owns per-frame
     * mouse delta delivery, so Aurora's manual {@code inputSamplingDecoupled} drain stands down
     * rather than splitting one frame's camera motion across two {@code player.turn} calls.
     */
    public static boolean ownsInputSampling() {
        if (!MOD_LOADED) return false;
        BooleanSupplier supplier = ownsInputSamplingSupplier;
        if (supplier == null) return false;
        try {
            return supplier.getAsBoolean();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Notifies Ephemera that Aurora consumed this frame's accumulated cursor delta at
     * {@code runTick} HEAD so Ephemera's mid-frame low-latency re-poll hooks do not inject a
     * second {@code player.turn} call on slow tick frames.
     */
    public static void notifyInputConsumed() {
        if (!MOD_LOADED) return;
        Runnable cb = onExternalInputConsumedCallback;
        if (cb == null) return;
        try {
            cb.run();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Delegates an Aurora SDF glyph draw (1, 2, or 4 quads) to Ephemera's single-reservation
     * native vertex writer when available. Returns {@code false} to fall back to Aurora's
     * standard {@link VertexConsumer} path.
     */
    public static boolean writeSdfGlyph(VertexConsumer out, Matrix4fc pose, int light,
                                        float penX, float penY,
                                        float quadLeft, float quadTop, float quadRight, float quadBottom,
                                        float boldOffset, float shadowOffset,
                                        int color, int shadowColor,
                                        boolean bold, boolean italic,
                                        float u0, float u1, float v0, float v1) {
        if (!MOD_LOADED) return false;
        try {
            return (boolean) SDF_GLYPH_INVOKER.invokeExact(
                    out, pose, light, penX, penY,
                    quadLeft, quadTop, quadRight, quadBottom,
                    boldOffset, shadowOffset, color, shadowColor,
                    bold, italic, u0, u1, v0, v1);
        } catch (Throwable t) {
            disableFastWrite("sdfGlyph", t);
            return false;
        }
    }

    /**
     * Delegates an Aurora SDF wireframe box draw to Ephemera's single-reservation native line writer.
     */
    public static boolean writeSdfBox(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                      double x1, double y1, double z1,
                                      double x2, double y2, double z2,
                                      float r, float g, float b, float a, float width) {
        if (!MOD_LOADED) return false;
        try {
            return (boolean) SDF_BOX_INVOKER.invokeExact(
                    buf, m, camPos, x1, y1, z1, x2, y2, z2, r, g, b, a, width);
        } catch (Throwable t) {
            disableFastWrite("sdfBox", t);
            return false;
        }
    }

    /**
     * Delegates an Aurora world-space line segment draw to Ephemera's native line writer.
     */
    public static boolean writeLine(VertexConsumer buf, Matrix4f m, Vec3 camPos,
                                    double x1, double y1, double z1,
                                    double x2, double y2, double z2,
                                    float r, float g, float b, float a,
                                    float width, boolean sdf) {
        if (!MOD_LOADED) return false;
        try {
            return (boolean) LINE_INVOKER.invokeExact(
                    buf, m, camPos, x1, y1, z1, x2, y2, z2, r, g, b, a, width, sdf);
        } catch (Throwable t) {
            disableFastWrite("line", t);
            return false;
        }
    }

    private static void disableFastWrite(String op, Throwable t) {
        if (!fastWriteDisabled) {
            fastWriteDisabled = true;
            sdfGlyphConnected = false;
            sdfBoxConnected = false;
            lineConnected = false;
            SDF_GLYPH_SITE.setTarget(FALSE_SDF_GLYPH);
            SDF_BOX_SITE.setTarget(FALSE_SDF_BOX);
            LINE_SITE.setTarget(FALSE_LINE);
            MutableCallSite.syncAll(new MutableCallSite[]{SDF_GLYPH_SITE, SDF_BOX_SITE, LINE_SITE});
            AuroraClient.LOGGER.warn("[Ephemera] Disabling direct fast-write bridge after {} failure: {}", op, t.toString());
        }
    }

    /** Skip new prepared-text entries for the rest of this frame. Existing hits stay usable. */
    public static void deferTextCache() {
        Runnable defer = deferTextCache;
        if (defer == null) return;
        try {
            defer.run();
        } catch (RuntimeException | LinkageError failure) {
            deferTextCache = null;
            AuroraClient.LOGGER.warn("[Ephemera] Disabling text cache deferral", failure);
        }
    }

    public static String statusSummary() {
        String s = readStringSupplier("statusSummary");
        return s != null && !s.isBlank() ? s : "Ephemera rendering engine";
    }

    /**
     * One line for the copied diagnostics report: Ephemera's own summary and whether the
     * direct fast-write bridge is carrying Aurora's glyph and line writes. Empty when
     * Ephemera is not installed.
     */
    public static String diagnosticsLine() {
        if (!MOD_LOADED) return "";
        String fastWrite;
        if (fastWriteDisabled) {
            fastWrite = "off after a failure";
        } else if (!sdfGlyphConnected && !sdfBoxConnected && !lineConnected) {
            fastWrite = "not connected";
        } else {
            fastWrite = "on (sdfGlyph=" + sdfGlyphConnected + ", sdfBox=" + sdfBoxConnected
                    + ", line=" + lineConnected + ")";
        }
        return (hasSettings() ? statusSummary() : "settings bridge not connected")
                + " | direct fast-write " + fastWrite;
    }

    public static String healthSummary() {
        String health = readStringSupplier("mixinHealth");
        return health == null || health.isBlank() ? "Health unavailable" : health;
    }

    /** Called only when collecting a local report, never from a frame callback. */
    public static String settingsReport() {
        if (!isLoaded()) return "";
        var out = new StringBuilder("\nEphemera settings\n").append(healthSummary()).append('\n');
        for (OptionInfo opt : options()) {
            out.append("- ").append(opt.label()).append(": ").append(opt.value() ? "on" : "off");
            if (opt.requiresRestart()) out.append(" (restart required for changes)");
            out.append('\n');
        }
        return out.toString();
    }

    public static String backend() {
        String s = readStringSupplier("backend");
        return s != null ? s : "UNKNOWN";
    }

    public static boolean isMeshShaderActive() {
        Map<String, Object> map = settingsMap;
        if (map != null && map.get("meshShaderActive") instanceof BooleanSupplier bs) {
            try {
                return bs.getAsBoolean();
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public static List<OptionInfo> options() {
        Map<String, Object> map = settingsMap;
        if (map == null || !(map.get("options") instanceof Supplier<?> supplier)) {
            return List.of();
        }
        try {
            Object raw = supplier.get();
            if (!(raw instanceof List<?> list)) return List.of();
            List<OptionInfo> out = new ArrayList<>(list.size());
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) continue;
                String key = stringOrEmpty(m.get("key"));
                String label = stringOrEmpty(m.get("label"));
                if (key.isEmpty() || label.isEmpty()) continue;
                String description = stringOrEmpty(m.get("description"));
                String category = stringOrEmpty(m.get("category"));
                boolean val = m.get("value") instanceof Boolean b && b;
                boolean defVal = m.get("defaultValue") instanceof Boolean b
                        ? b
                        : !"diagnosticsHudOverlay".equals(key);
                boolean restart = m.get("requiresRestart") instanceof Boolean b && b;
                out.add(new OptionInfo(key, label, description, category, val, defVal, restart));
            }
            return List.copyOf(out);
        } catch (Throwable t) {
            AuroraClient.LOGGER.warn("[Ephemera] Failed to read Ephemera option list: {}", t.toString());
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    public static boolean getBoolean(String key) {
        Map<String, Object> map = settingsMap;
        if (map != null && map.get("get") instanceof Predicate<?> pred) {
            try {
                return ((Predicate<String>) pred).test(key);
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public static void setBoolean(String key, boolean value) {
        Map<String, Object> map = settingsMap;
        if (map != null && map.get("set") instanceof BiPredicate<?, ?> setter) {
            try {
                ((BiPredicate<String, Boolean>) setter).test(key, value);
            } catch (Throwable t) {
                AuroraClient.LOGGER.warn("[Ephemera] Failed to update option '{}': {}", key, t.toString());
            }
        }
    }

    @SuppressWarnings("unchecked")
    public static void openConfigScreen(Screen parent) {
        Map<String, Object> map = settingsMap;
        if (map != null && map.get("openConfigScreen") instanceof Function<?, ?> fn) {
            try {
                Object result = ((Function<Object, Object>) fn).apply(parent);
                if (result instanceof Screen screen) {
                    NativeUi.setScreen(Minecraft.getInstance(), screen);
                }
            } catch (Throwable t) {
                AuroraClient.LOGGER.warn("[Ephemera] Failed to open Ephemera settings screen: {}", t.toString());
            }
        }
    }

    private static String readStringSupplier(String key) {
        Map<String, Object> map = settingsMap;
        if (map != null && map.get(key) instanceof Supplier<?> supplier) {
            try {
                Object val = supplier.get();
                return val instanceof String s ? s : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static String stringOrEmpty(Object value) {
        return value instanceof String s ? s : "";
    }
}
