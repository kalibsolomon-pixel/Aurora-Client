package com.aurora.client.screen;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.InfoHud;
import com.aurora.client.screen.setting.ButtonSetting;
import com.aurora.client.screen.setting.FeatureSetting;
import net.minecraft.client.Minecraft;

/** Shared routes for HUD settings, including the individual panels of a split widget. */
final class HudControls {
    private HudControls() {}

    static FeatureSetting layout(String id) {
        return layout(id, "");
    }

    static FeatureSetting layout(String id, String name) {
        return ButtonSetting.semantic(name.isEmpty() ? "Layout" : "Layout · " + name, () -> {
            var client = Minecraft.getInstance();
            if (client.level == null || AuroraClient.modules() == null || AuroraClient.modules().get(id) == null) return;
            NativeUi.setScreen(client, new HudEditorScreen(NativeUi.screen(client), id));
        }).description(() -> Minecraft.getInstance().level == null ? "Join a world to edit your layout."
                : "Move, resize, hide or lock this widget. Reset Positions restores placement and widget size, keeping extra scale.")
                .disabled(() -> Minecraft.getInstance().level == null || AuroraClient.modules() == null
                        || AuroraClient.modules().get(id) == null);
    }

    static long scoreboardPercent(AuroraConfig cfg) {
        var manager = AuroraClient.modules();
        var widget = manager == null ? null : manager.get("scoreboard");
        return Math.round(100 * cfg.scoreboardScale * (widget == null ? 1 : widget.scale));
    }

    /** Stage a choice until Apply. Reading this preview never mutates the live config. */
    static final class PresetChoice {
        private InfoHud.Preset pending;

        InfoHud.Preset shown(AuroraConfig cfg) {
            return pending == null ? InfoHud.Preset.current(cfg) : pending;
        }

        void choose(InfoHud.Preset preset) { pending = preset; }

        String rows(AuroraConfig cfg, InfoHud.Group group) {
            var preset = shown(cfg);
            if (preset == InfoHud.Preset.CUSTOM) return "Custom";
            return switch (group) {
                case PERFORMANCE -> switch (preset) {
                    case PVP -> "FPS, Frame time";
                    case DEBUG, PERFORMANCE -> "FPS, Frame time, Graph, CPU, GPU, RAM";
                    default -> "FPS";
                };
                case POSITION -> switch (preset) {
                    case PVP -> "Facing";
                    case SURVIVAL -> "XYZ, Facing";
                    case DEBUG -> "XYZ, Facing, In-chunk, Chunk, Sea level";
                    default -> "None";
                };
                case WORLD -> switch (preset) {
                    case SURVIVAL, DEBUG -> "Biome, Dimension, Light, Playtime";
                    default -> "None";
                };
            };
        }

        void apply(AuroraConfig cfg) {
            if (pending == null) return;
            pending.apply(cfg);
            pending = null;
            AuroraConfig.save();
        }

        boolean pending() { return pending != null; }
    }

    static String panels(AuroraConfig cfg) {
        var panels = new java.util.StringJoiner(", ");
        if (cfg.infoPerformance && (cfg.showFps || cfg.infoShowFrameTime || cfg.infoFrameGraph
                || cfg.infoShowCpu || cfg.infoShowGpu || cfg.infoShowMemory)) panels.add("Performance");
        if (cfg.infoPosition && (cfg.infoShowFacing || !com.aurora.client.util.StreamerMode.hideCoords()
                && (cfg.showCoords || cfg.infoShowChunkCoords || cfg.infoShowChunkLocal || cfg.infoShowYRelSea)))
            panels.add("Position");
        if (cfg.infoWorld && (cfg.infoShowBiome || cfg.infoShowDimension || cfg.infoShowLightAtFeet
                || cfg.infoShowPlaytime)) panels.add("World");
        if (panels.length() == 0) return "No readings";
        return (cfg.infoSplit ? "Split · " : "One panel · ") + panels;
    }
}
