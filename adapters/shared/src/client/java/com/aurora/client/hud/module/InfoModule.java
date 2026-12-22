package com.aurora.client.hud.module;

import com.aurora.client.adapter.NativeGame;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.InfoHud;
import com.aurora.client.config.InfoHud.Row;
import com.aurora.client.diagnostics.HardwareMonitor;
import com.aurora.client.hud.HudAnchor;
import com.aurora.client.util.CachedValue;
import com.aurora.client.util.WorldScope;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;

import java.util.ArrayList;
import java.util.List;

/** A single debug panel, or three independently positioned sections. */
public class InfoModule extends HudModule {
    public static final String ID = "info";

    // Refresh dynamic strings ~10 times per second instead of every frame.
    private final CachedValue<List<String>> linesCache = new CachedValue<>(100L, this::computeLines);

    private static final int XYZ = 1, CHUNK_LOCAL = 2, CHUNK = 4, RELATIVE_Y = 8;
    private int coordinateRows;

    public enum Panel { MAIN, PERFORMANCE, POSITION, WORLD }
    private int graphIndex = -1;
    private static boolean held;

    public static void tick(Minecraft client) {
        var cfg = AuroraConfig.get();
        boolean pressed = com.aurora.client.util.AuroraKeybinds.consumePress("key.aurora.info");
        boolean playing = client.player != null && com.aurora.client.adapter.NativeUi.screen(client) == null;
        held = cfg.infoHold && (playing && com.aurora.client.util.AuroraKey.isDown(cfg.infoKey)
                || com.aurora.client.adapter.NativeUi.screen(client) instanceof com.aurora.client.screen.HudEditorScreen);
        if (playing && !cfg.infoHold && pressed) {
            cfg.infoEnabled = !cfg.infoEnabled;
            AuroraConfig.save();
        }
    }

    public static boolean active(AuroraConfig cfg) {
        return active(cfg, held);
    }

    static boolean active(AuroraConfig cfg, boolean down) {
        return cfg.infoEnabled && (!cfg.infoHold || cfg.infoKey < 0 || down);
    }

    private InfoHud.Group group() {
        return switch (panel) {
            case POSITION -> InfoHud.Group.POSITION;
            case WORLD -> InfoHud.Group.WORLD;
            default -> InfoHud.Group.PERFORMANCE;
        };
    }

    private final Panel panel;

    public InfoModule() { this(Panel.MAIN); }

    public InfoModule(Panel panel) {
        super(switch (panel) {
            case MAIN -> ID;
            case PERFORMANCE -> "info_performance";
            case POSITION -> "info_position";
            case WORLD -> "info_world";
        });
        this.panel = panel;
        if (panel == Panel.POSITION) anchor = HudAnchor.TOP_CENTER;
        if (panel == Panel.WORLD) { anchor = HudAnchor.MIDDLE_LEFT; offsetY = 0; }
    }

    @Override public String displayName() {
        if (!AuroraConfig.get().infoSplit) return "Info HUD";
        return switch (panel) {
            case MAIN -> "Info HUD";
            case PERFORMANCE -> "Performance";
            case POSITION -> "Position";
            case WORLD -> "World";
        };
    }

    private boolean performance(AuroraConfig cfg) {
        return cfg.infoPerformance && panel == (cfg.infoSplit ? Panel.PERFORMANCE : Panel.MAIN);
    }

    private boolean position(AuroraConfig cfg) {
        return cfg.infoPosition && panel == (cfg.infoSplit ? Panel.POSITION : Panel.MAIN);
    }

    private boolean world(AuroraConfig cfg) {
        return cfg.infoWorld && panel == (cfg.infoSplit ? Panel.WORLD : Panel.MAIN);
    }

    private boolean graph(AuroraConfig cfg) {
        return performance(cfg) && cfg.infoFrameGraph;
    }

    static int visibleCoordinates(AuroraConfig cfg, boolean hidden) {
        if (hidden) return 0;
        return (cfg.showCoords ? XYZ : 0)
                | (cfg.infoShowChunkLocal ? CHUNK_LOCAL : 0)
                | (cfg.infoShowChunkCoords ? CHUNK : 0)
                | (cfg.infoShowYRelSea ? RELATIVE_Y : 0);
    }

    private List<String> lines() {
        // A privacy or location switch must take effect before the next measurement or draw.
        var cfg = AuroraConfig.get();
        int visible = position(cfg) ? visibleCoordinates(cfg, com.aurora.client.util.StreamerMode.hideCoords()) : 0;
        if (performance(cfg)) visible |= 16;
        if (graph(cfg)) visible |= 128;
        if (world(cfg)) visible |= 32;
        if (position(cfg)) visible |= 64;
        if (coordinateRows != visible) {
            coordinateRows = visible;
            linesCache.invalidate();
        }
        return linesCache.get();
    }

    private List<String> computeLines() {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return List.of();
        AuroraConfig cfg = AuroraConfig.get();
        LocalPlayer player = client.player;
        ClientLevel level = client.level;

        List<String> lines = new ArrayList<>(8);
        var sample = new InfoHud.Lines(cfg);
        if (performance(cfg) && cfg.showFps) sample.add(Row.FPS, "FPS: " + client.getFps());

        if (performance(cfg) && cfg.infoShowFrameTime) {
            int fps = client.getFps();
            int tenths = fps > 0 ? (int) Math.round(10_000.0 / fps) : 0;
            sample.add(Row.FRAME, "Frame: " + (tenths / 10) + '.' + (tenths % 10) + " ms");
        }
        if (graph(cfg)) sample.add(Row.GRAPH, "Frame time");
        if (performance(cfg) && cfg.infoShowCpu) sample.add(Row.CPU, "CPU: " + HardwareMonitor.cpu());
        if (performance(cfg) && cfg.infoShowGpu) sample.add(Row.GPU, "GPU frame: " + HardwareMonitor.gpu());
        if (performance(cfg) && cfg.infoShowMemory) {
            Runtime rt = Runtime.getRuntime();
            long max = rt.maxMemory();
            long used = rt.totalMemory() - rt.freeMemory();
            long pct = max > 0 ? used * 100L / max : 0L;
            sample.add(Row.MEMORY, "Mem: " + pct + "% (" + (used >> 20) + "/" + (max >> 20) + " MB)");
        }
        sample.flush(lines);
        if ((coordinateRows & XYZ) != 0 && player != null) {
            BlockPos p = player.blockPosition();
            sample.add(Row.XYZ, "XYZ: " + p.getX() + " / " + p.getY() + " / " + p.getZ());
        }

        // Survival QoL rows — every line guarded on the toggle AND on
        // having a live player + level, so the module never NPEs while
        // the player is on the title screen / mid-dimension-change.
        if (position(cfg) && cfg.infoShowFacing && player != null) {
            sample.add(Row.FACING, formatFacing(player.getYRot(), player.getDirection()));
        }
        if ((coordinateRows & CHUNK_LOCAL) != 0 && player != null) {
            BlockPos p = player.blockPosition();
            // Mojang's chunk-local arithmetic: bottom 4 bits of world coord.
            // Works for both positive and negative world coords because it's
            // a bitmask, not a modulo.
            sample.add(Row.LOCAL, "In-chunk: " + (p.getX() & 15) + ", " + (p.getZ() & 15));
        }
        if ((coordinateRows & CHUNK) != 0 && player != null) {
            ChunkPos cp = player.chunkPosition();
            sample.add(Row.CHUNK, "Chunk: " + NativeGame.chunkX(cp) + ", " + NativeGame.chunkZ(cp));
        }
        if ((coordinateRows & RELATIVE_Y) != 0 && player != null && level != null) {
            int y = player.blockPosition().getY();
            int sea = level.getSeaLevel();
            int delta = y - sea;
            String sign = delta >= 0 ? "+" : "";
            sample.add(Row.HEIGHT, "Y: " + y + " (" + sign + delta + ")");
        }
        sample.flush(lines);
        if (world(cfg) && cfg.infoShowBiome && player != null && level != null) {
            Holder<Biome> biome = level.getBiome(player.blockPosition());
            String name = biome.unwrapKey()
                    .map(k -> shortId(k.identifier()))
                    .orElse("?");
            sample.add(Row.BIOME, "Biome: " + name);
        }
        if (world(cfg) && cfg.infoShowDimension && level != null) {
            sample.add(Row.DIMENSION, "Dim: " + shortId(level.dimension().identifier()));
        }
        if (world(cfg) && cfg.infoShowLightAtFeet && player != null && level != null) {
            BlockPos p = player.blockPosition();
            int sky   = level.getBrightness(LightLayer.SKY,   p);
            int block = level.getBrightness(LightLayer.BLOCK, p);
            int max   = Math.max(sky, block);
            sample.add(Row.LIGHT, "Light: " + max + " (sky " + sky + " / block " + block + ")");
        }

        // Performance & input telemetry.
        if (world(cfg) && cfg.infoShowPlaytime) {
            long ms;
            if (cfg.infoPlaytimePerWorld) {
                String scope = WorldScope.current();
                ms = "none".equals(scope) ? 0L : cfg.playtimePerWorld.getOrDefault(scope, 0L);
            } else {
                ms = cfg.playtimeTotalMs;
            }
            sample.add(Row.PLAYED, "Played: " + formatDuration(ms));
        }

        sample.flush(lines);
        graphIndex = sample.graphIndex;
        return lines;
    }

    /**
     * Compact human-readable duration. Tiers:
     * {@code <1m → "12s"}, {@code <1h → "5m 12s"},
     * {@code <1d → "2h 5m"}, otherwise {@code "3d 2h"}.
     * Always exactly two tiers so the column width stays bounded.
     */
    private static String formatDuration(long ms) {
        if (ms < 0L) ms = 0L;
        long s = ms / 1000L;
        long m = s / 60L; s %= 60L;
        long h = m / 60L; m %= 60L;
        long d = h / 24L; h %= 24L;
        if (d > 0) return d + "d " + h + "h";
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m " + s + "s";
        return s + "s";
    }

    /**
     * Cardinal direction + raw yaw. Yaw is normalized to (-180, 180] so the
     * sign cleanly indicates left/right of due south (the vanilla zero
     * heading), which lines up with the F3 readout players are used to.
     */
    private static String formatFacing(float yawDeg, Direction facing) {
        float y = yawDeg % 360f;
        if (y > 180f) y -= 360f;
        else if (y < -180f) y += 360f;
        String cardinal = switch (facing) {
            case NORTH -> "N";
            case SOUTH -> "S";
            case EAST  -> "E";
            case WEST  -> "W";
            default    -> "?"; // UP/DOWN never returned by getDirection() for a player
        };
        return "Facing: " + cardinal + " (" + Math.round(y) + "\u00B0)";
    }

    /** "minecraft:plains" → "plains"; foreign namespaces keep the prefix so it's still unambiguous. */
    private static String shortId(Identifier id) {
        if (id == null) return "?";
        return "minecraft".equals(id.getNamespace()) ? id.getPath() : id.toString();
    }

    @Override protected int anchoredY(int screenH, int height) {
        int y = super.anchoredY(screenH, height);
        var manager = AuroraClient.modules();
        if (panel == Panel.WORLD && anchor == HudAnchor.MIDDLE_LEFT && offsetX == 4 && offsetY == 0 && manager != null) {
            var above = manager.get("info_performance");
            if (above != null && above.enabled && above.isConfigEnabled() && above.anchor == HudAnchor.TOP_LEFT
                    && above.offsetX < offsetX + getScaledWidth()) {
                int h = above.getScaledHeight();
                int below = above.screenY(screenH, h) + h + 4;
                if (below > y && below + height <= screenH) return below;
            }
        }
        if (panel == Panel.POSITION || panel == Panel.WORLD
                || anchor != HudAnchor.TOP_LEFT || offsetX != 4 || offsetY != 4) return y;
        var keys = manager == null ? null : manager.get(KeystrokesModule.ID);
        if (keys == null || !keys.enabled || !keys.isConfigEnabled() || keys.anchor != HudAnchor.TOP_LEFT
                || keys.offsetX >= offsetX + getScaledWidth() || keys.offsetY >= y + height) return y;
        int below = keys.offsetY + keys.getScaledHeight() + 4;
        return below > y && below + height <= screenH ? below : y;
    }

    @Override public boolean showsNothing() { return lines().isEmpty(); }
    @Override protected float backgroundAlpha() { return showsNothing() ? 0f : 1f; }
    @Override protected AuroraConfig.HudBackground backgroundMode() { return group().background(AuroraConfig.get()); }
    @Override protected int backgroundColor() { return group().fill(AuroraConfig.get()); }

    @Override
    public boolean isConfigEnabled() {
        var cfg = AuroraConfig.get();
        return active(cfg) && (performance(cfg) || position(cfg) || world(cfg));
    }

    private List<String> widthLinesRef;
    private Font widthFontRef;
    private int widthStyleKey = Integer.MIN_VALUE;
    private int cachedMaxWidth = 80;

    @Override
    public int getWidth() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 80;
        Font tr = client.font;
        List<String> lines = lines();
        int sk = com.aurora.client.ui.util.AuroraFontRenderer.styleKey();
        if (lines == widthLinesRef && tr == widthFontRef && sk == widthStyleKey) {
            return cachedMaxWidth;
        }
        int max = 0;
        for (int i = 0; i < lines.size(); i++) {
            int w = tr.width(lines.get(i));
            if (w > max) max = w;
        }
        cachedMaxWidth = Math.max(max, graph(AuroraConfig.get()) ? 60 : 40);
        widthLinesRef = lines;
        widthFontRef = tr;
        widthStyleKey = sk;
        return cachedMaxWidth;
    }


    @Override
    public int getHeight() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 10;
        int n = lines().size();
        return Math.max(1, n) * (client.font.lineHeight + 1) + (graph(AuroraConfig.get()) ? 21 : 0);
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!active(cfg)) return;
        Font tr = client.font;
        if (tr == null) return;
        int color = com.aurora.client.theme.HudText.color(group().color(cfg), cfg.hudColor);
        int lh = tr.lineHeight + 1;
        List<String> lines = lines();
        if (graphIndex >= 0) {
            int bottom = y + (graphIndex + 1) * lh + 20;
            var target = cfg.perfTarget == null ? AuroraConfig.PerformanceTarget.BALANCED : cfg.perfTarget;
            int goal = 1_000_000 / target.fps(cfg.perfCustomFps);
            for (int i = 0; i < 60; i++) {
                int us = HardwareMonitor.graphMicros(i);
                if (us == 0) continue;
                int height = Math.clamp(Math.round(us * 8f / goal), 1, 20);
                ctx.fill(x + i, bottom - height, x + i + 1, bottom,
                        us >= 50000 ? 0xffff6666 : us > goal ? 0xffffbe54 : color);
            }
        }
        for (int i = 0; i < lines.size(); i++) {
            com.aurora.client.hud.HudTextPainter.draw(ctx,tr, lines.get(i), x, y + i * lh + (graphIndex >= 0 && i > graphIndex ? 21 : 0), color);
        }
    }
    @Override public String featureRegistryId() { return "info_module"; }
}
