package com.aurora.client.diagnostics;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.mixin.AvatarSkinPartsAccessor;
import com.aurora.client.ui.render.blur.BlurPanelRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraLogo;
import com.aurora.client.util.KeybindPortabilityReport;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The "Copy Diagnostics" action (ADR 0004): closes the open screen, measures
 * a few seconds of frames, then puts a plain-text report on the clipboard.
 * The player pastes it wherever they are asking for help; Aurora sends
 * nothing anywhere.
 */
public final class DiagnosticsReport {
    private DiagnosticsReport() {}

    private static final double WARMUP_SECONDS = 0.5;
    private static final double MEASURE_SECONDS = 5.0;
    private static volatile DiagnosticsHistory history;

    private static DiagnosticsHistory history() {
        if (history == null) {
            history = new DiagnosticsHistory(FabricLoader.getInstance().getConfigDir()
                    .resolve("aurora-diagnostics-history.json"));
        }
        return history;
    }

    public static void flushPending(long timeoutMs) {
        var active = history;
        if (active != null) active.flush(timeoutMs);
    }

    /** Start the benchmark; the report is copied when it finishes. Client thread. */
    public static void runAndCopy() {
        Minecraft mc = Minecraft.getInstance();
        // The benchmark is about the game, not about the Aurora screen this was pressed on.
        if (com.aurora.client.adapter.NativeUi.screen(mc) != null && mc.level != null) com.aurora.client.adapter.NativeUi.setScreen(mc, null);
        boolean started = FrameBenchmark.start(WARMUP_SECONDS, MEASURE_SECONDS, RenderUtil::fillsSubmitted,
                BlurPanelRenderer::capturesSubmitted, stats -> {
            try {
                Minecraft client = Minecraft.getInstance();
                buildRun(stats, report -> {
                    client.keyboardHandler.setClipboard(report);
                    toast(client, "Aurora diagnostics copied", "Paste the report where you are asking for help.");
                });
            } catch (Throwable t) {
                AuroraClient.LOGGER.error("Could not build the diagnostics report", t);
            }
        });
        if (started) toast(mc, "Measuring for 5 seconds", "The diagnostics report is copied when it finishes.");
    }

    /** Copies a comparison of the two latest completed runs. Client thread. */
    public static void copyLastDiff() {
        Minecraft mc = Minecraft.getInstance();
        history().latestComparison().whenComplete((diff, error) -> mc.execute(() -> {
            if (error != null) {
                AuroraClient.LOGGER.warn("Could not compare diagnostics runs", error);
                toast(mc, "Diagnostics comparison unavailable", "Could not read the run history.");
            } else if (diff.isEmpty()) {
                toast(mc, "Two diagnostics runs needed", "Use Copy Diagnostics to record a run.");
            } else {
                mc.keyboardHandler.setClipboard(scrub(diff.get().format(Integer.MAX_VALUE)));
                toast(mc, "Diagnostics diff copied", "Compared the two latest completed runs.");
            }
        }));
    }

    /** Copies a diagnostics snapshot immediately (without a 5 s benchmark), for title-screen crash notices. */
    public static boolean copyNow() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return false;
            mc.keyboardHandler.setClipboard(build(null));
            return true;
        } catch (Throwable t) {
            AuroraClient.LOGGER.error("Could not copy immediate diagnostics report", t);
            return false;
        }
    }

    /**
     * {@code -Daurora.diagnostics.log=true}: three seconds after a world is
     * joined with no screen open, run the benchmark and write the report to the log instead
     * of the clipboard. For scripted boots (the tested mod matrix).
     */
    private static final boolean LOG_ONCE = Boolean.getBoolean("aurora.diagnostics.log");
    /** {@code -Daurora.diagnostics.runs=N}: log N reports back to back, for a stable overhead baseline. */
    private static final int LOG_RUNS = Math.max(1, Integer.getInteger("aurora.diagnostics.runs", 1));
    private static int ticksInWorld;
    private static int logged;

    /** Once per client tick. */
    public static void tick(Minecraft mc) {
        FrameBenchmark.tick();
        HardwareMonitor.tick(mc);
        if (!LOG_ONCE || logged >= LOG_RUNS || FrameBenchmark.running()) return;
        // A level exists while ReceivingLevelScreen is still loading. Measuring
        // there consumes warm-up runs before the workload is actually available.
        ticksInWorld = mc.level == null || com.aurora.client.adapter.NativeUi.screen(mc) != null ? 0 : ticksInWorld + 1;
        if (ticksInWorld < 60) return;
        int run = ++logged;
        // Only scripted diagnostic boots sample the existing local avatar data. Keep the
        // result out of Copy Diagnostics, history, normal logs and the benchmark itself.
        if (run == 1 && mc.player != null && AuroraConfig.get().shareAuroraLogo
                && !MixinHealth.failed("AvatarSkinPartsAccessor")) {
            byte parts = mc.player.getEntityData().get(AvatarSkinPartsAccessor.aurora$skinParts());
            AuroraClient.LOGGER.info("[diagnostics] local Aurora logo flag: {}", AuroraLogo.echo(parts));
        }
        FrameBenchmark.start(0, MEASURE_SECONDS, RenderUtil::fillsSubmitted, BlurPanelRenderer::capturesSubmitted,
                stats -> buildRun(stats, report -> AuroraClient.LOGGER.info(
                        "[diagnostics] run {} of {}\n{}", run, LOG_RUNS, report)));
    }

    /** The report for the current session. */
    public static String build(FrameBenchmark.Stats stats) {
        Minecraft mc = Minecraft.getInstance();
        FabricLoader loader = FabricLoader.getInstance();
        return format(environment(mc, loader), loader, stats);
    }

    private static void buildRun(FrameBenchmark.Stats stats, Consumer<String> deliver) {
        Minecraft mc = Minecraft.getInstance();
        FabricLoader loader = FabricLoader.getInstance();
        var env = environment(mc, loader);
        String report = format(env, loader, stats);
        if (stats == null) {
            deliver.accept(report);
            return;
        }
        history().record(DiagnosticsSnapshot.capture(env, stats)).whenComplete((diff, error) -> mc.execute(() -> {
            if (error != null) AuroraClient.LOGGER.warn("Could not record diagnostics history", error);
            deliver.accept(error == null && diff.isPresent() ? report + "\n" + scrub(diff.get().format(12)) : report);
        }));
    }

    private static String format(DiagnosticsText.Environment env, FabricLoader loader, FrameBenchmark.Stats stats) {
        return DiagnosticsText.format(env, mods(loader), stats, RecentErrors.lines(), KeybindPortabilityReport.warnings(false))
                + scrub(OptimizationOwners.report(com.aurora.client.config.AuroraConfig.get())
                + com.aurora.client.compat.EphemeraBridge.settingsReport() + HardwareMonitor.report());
    }

    private static String scrub(String text) {
        return DiagnosticsText.scrub(text, System.getProperty("user.home"), System.getProperty("user.name"));
    }

    private static DiagnosticsText.Environment environment(Minecraft mc, FabricLoader loader) {
        return new DiagnosticsText.Environment(
                version(loader, "aurora"),
                SharedConstants.getCurrentVersion().name(),
                version(loader, "fabricloader"),
                NativeUi.gpuBackend(),
                gpu(),
                mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ", GUI scale " + mc.getWindow().getGuiScale()
                        + ", " + com.aurora.client.ui.util.MenuScaleContext.diagnosticsSummary(),
                measuredOn(mc),
                mc.level != null && NativeUi.screen(mc) == null,
                settings(mc),
                com.aurora.client.compat.EphemeraBridge.diagnosticsLine());
    }

    private static String version(FabricLoader loader, String id) {
        return loader.getModContainer(id).map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?");
    }

    private static String gpu() {
        try {
            return com.aurora.client.adapter.NativeUi.gpuInfo();
        } catch (Throwable t) {
            return "unknown";
        }
    }

    /** What the benchmark looked at. Never a world or server name. */
    private static String measuredOn(Minecraft mc) {
        if (mc.level == null) return "in a menu, where Minecraft limits the frame rate";
        String where = mc.hasSingleplayerServer() ? "in a singleplayer world" : "on a multiplayer server";
        return com.aurora.client.adapter.NativeUi.screen(mc) == null ? where : where + " with a screen open";
    }

    private static List<String> settings(Minecraft mc) {
        List<String> out = new ArrayList<>();
        try {
            out.add("fps limit " + mc.options.framerateLimit().get());
            out.add("vsync " + (mc.options.enableVsync().get() ? "on" : "off"));
            out.add("render distance " + mc.options.renderDistance().get());
        } catch (Throwable ignored) {}
        return out;
    }

    /** Top-level mods only: the modules nested inside another mod's jar are noise. */
    private static List<String> mods(FabricLoader loader) {
        List<String> out = new ArrayList<>();
        boolean fabricApi = loader.isModLoaded("fabric-api");
        for (ModContainer mod : loader.getAllMods()) {
            if (mod.getContainingMod().isPresent()) continue;
            String id = mod.getMetadata().getId();
            if (id.equals("java") || id.equals("minecraft") || id.equals("fabricloader")) continue;
            // In a development run Fabric API's modules are not nested; one line covers them.
            if (fabricApi && id.startsWith("fabric-") && !id.equals("fabric-api")) continue;
            out.add(id + " " + mod.getMetadata().getVersion().getFriendlyString());
        }
        out.sort(String::compareTo);
        return out;
    }

    private static void toast(Minecraft mc, String title, String message) {
        try {
            com.aurora.client.adapter.NativeUi.addSystemToast(mc, Component.literal(title), Component.literal(message));
        } catch (Throwable ignored) {}
    }
}
