package com.aurora.client.hud.module;

import com.aurora.client.adapter.NativeGame;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.InfoHud;
import com.aurora.client.config.InfoHud.Row;
import com.aurora.client.diagnostics.HardwareMonitor;
import com.aurora.client.hud.HudAnchor;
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
    private final HudTextCache labels = new HudTextCache(8);
    public static final String ID = "info";

    // Refresh dynamic strings ~10 times per second into reusable buffers (zero steady-state allocs).
    private static final long REFRESH_MS = 100L;
    private long nextRefreshMs = Long.MIN_VALUE;
    private final ArrayList<String> linesBuf = new ArrayList<>(12);
    private final InfoHud.Lines sampleBuf = new InfoHud.Lines(null);
    private final StringBuilder rowSb = new StringBuilder(48);
    private int linesVersion;

    // Per-row primitive dirty caches so unchanged rows allocate 0 bytes across 10 Hz refreshes.
    private boolean lastCompact;
    private int lastFps = Integer.MIN_VALUE;
    private String fpsLine;
    private int lastTenths = Integer.MIN_VALUE;
    private String frameLine;
    private String lastCpuRaw;
    private String cpuLine;
    private String lastGpuRaw;
    private String gpuLine;
    private long lastMemPct = Long.MIN_VALUE, lastMemUsedMb = Long.MIN_VALUE, lastMemMaxMb = Long.MIN_VALUE;
    private String memLine;
    private int lastX = Integer.MIN_VALUE, lastY = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
    private String xyzLine;
    private int lastYawInt = Integer.MIN_VALUE;
    private Direction lastDir;
    private String facingLine;
    private int lastLocalX = Integer.MIN_VALUE, lastLocalZ = Integer.MIN_VALUE;
    private String localLine;
    private int lastChunkX = Integer.MIN_VALUE, lastChunkZ = Integer.MIN_VALUE;
    private String chunkLine;
    private int lastHeightY = Integer.MIN_VALUE, lastSea = Integer.MIN_VALUE;
    private String heightLine;
    private Holder<Biome> lastBiome;
    private String biomeLine;
    private Identifier lastDim;
    private String dimLine;
    private int lastSky = Integer.MIN_VALUE, lastBlock = Integer.MIN_VALUE;
    private String lightLine;
    private long lastPlayedSec = Long.MIN_VALUE;
    private String playedLine;

    private static final int XYZ = 1, CHUNK_LOCAL = 2, CHUNK = 4, RELATIVE_Y = 8;
    private int coordinateRows = Integer.MIN_VALUE;
    private int lastOrderHash = Integer.MIN_VALUE;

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

    private void clearRowCaches() {
        fpsLine = frameLine = cpuLine = gpuLine = memLine = xyzLine = facingLine = null;
        localLine = chunkLine = heightLine = biomeLine = dimLine = lightLine = playedLine = null;
        lastFps = lastTenths = lastX = lastY = lastZ = lastYawInt = Integer.MIN_VALUE;
        lastLocalX = lastLocalZ = lastChunkX = lastChunkZ = lastHeightY = lastSea = Integer.MIN_VALUE;
        lastSky = lastBlock = Integer.MIN_VALUE;
        lastMemPct = lastMemUsedMb = lastMemMaxMb = lastPlayedSec = Long.MIN_VALUE;
        lastCpuRaw = lastGpuRaw = null;
        lastDir = null;
        lastBiome = null;
        lastDim = null;
    }

    private List<String> lines() {
        // A privacy, layout, compact, or order switch must take effect before the next measurement or draw.
        var cfg = AuroraConfig.get();
        int visible = position(cfg) ? visibleCoordinates(cfg, com.aurora.client.util.StreamerMode.hideCoords()) : 0;
        if (performance(cfg)) visible |= 16;
        if (graph(cfg)) visible |= 128;
        if (world(cfg)) visible |= 32;
        if (position(cfg)) visible |= 64;
        if (cfg.infoCompact) visible |= 256;
        int orderHash = (cfg.infoPerformanceOrder * 31 + cfg.infoPositionOrder) * 31 + cfg.infoWorldOrder;
        long now = System.currentTimeMillis();
        if (coordinateRows != visible || lastOrderHash != orderHash || now >= nextRefreshMs) {
            coordinateRows = visible;
            lastOrderHash = orderHash;
            nextRefreshMs = now + REFRESH_MS;
            computeLines(cfg);
        }
        return linesBuf;
    }

    private void computeLines(AuroraConfig cfg) {
        Minecraft client = Minecraft.getInstance();
        linesBuf.clear();
        if (client == null) {
            graphIndex = -1;
            linesVersion++;
            return;
        }
        boolean compact = cfg.infoCompact;
        if (compact != lastCompact) {
            lastCompact = compact;
            clearRowCaches();
        }
        LocalPlayer player = client.player;
        ClientLevel level = client.level;

        sampleBuf.reset(cfg);
        boolean perf = performance(cfg);
        int fps = perf && (cfg.showFps || cfg.infoShowFrameTime) ? client.getFps() : 0;
        if (perf && cfg.showFps) {
            if (fpsLine == null || fps != lastFps) {
                lastFps = fps;
                rowSb.setLength(0);
                rowSb.append(compact ? "FPS " : "FPS: ").append(fps);
                fpsLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.FPS, fpsLine);
        }

        if (perf && cfg.infoShowFrameTime) {
            int tenths = fps > 0 ? (int) Math.round(10_000.0 / fps) : 0;
            if (frameLine == null || tenths != lastTenths) {
                lastTenths = tenths;
                rowSb.setLength(0);
                rowSb.append(compact ? "Frame " : "Frame: ").append(tenths / 10).append('.').append(tenths % 10).append(" ms");
                frameLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.FRAME, frameLine);
        }
        if (graph(cfg)) sampleBuf.addRaw(Row.GRAPH, compact ? "FT" : "Frame time");
        if (perf && cfg.infoShowCpu) {
            String raw = HardwareMonitor.cpu();
            if (cpuLine == null || (raw != lastCpuRaw && (raw == null || !raw.equals(lastCpuRaw)))) {
                lastCpuRaw = raw;
                rowSb.setLength(0);
                rowSb.append(compact ? "CPU " : "CPU: ").append(raw);
                cpuLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.CPU, cpuLine);
        }
        if (perf && cfg.infoShowGpu) {
            String raw = HardwareMonitor.gpu();
            if (gpuLine == null || (raw != lastGpuRaw && (raw == null || !raw.equals(lastGpuRaw)))) {
                lastGpuRaw = raw;
                rowSb.setLength(0);
                rowSb.append(compact ? "GPU " : "GPU frame: ").append(raw);
                gpuLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.GPU, gpuLine);
        }
        if (perf && cfg.infoShowMemory) {
            Runtime rt = Runtime.getRuntime();
            long max = rt.maxMemory();
            long used = rt.totalMemory() - rt.freeMemory();
            long pct = max > 0 ? used * 100L / max : 0L;
            long usedMb = used >> 20;
            long maxMb = max >> 20;
            if (memLine == null || pct != lastMemPct || usedMb != lastMemUsedMb || maxMb != lastMemMaxMb) {
                lastMemPct = pct;
                lastMemUsedMb = usedMb;
                lastMemMaxMb = maxMb;
                rowSb.setLength(0);
                rowSb.append(compact ? "RAM " : "Mem: ").append(pct).append("% (").append(usedMb).append('/').append(maxMb).append(" MB)");
                memLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.MEMORY, memLine);
        }
        sampleBuf.flush(linesBuf);
        if ((coordinateRows & XYZ) != 0 && player != null) {
            BlockPos p = player.blockPosition();
            int px = p.getX(), py = p.getY(), pz = p.getZ();
            if (xyzLine == null || px != lastX || py != lastY || pz != lastZ) {
                lastX = px; lastY = py; lastZ = pz;
                rowSb.setLength(0);
                rowSb.append(compact ? "XYZ " : "XYZ: ").append(px).append(" / ").append(py).append(" / ").append(pz);
                xyzLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.XYZ, xyzLine);
        }

        // Survival QoL rows — every line guarded on the toggle AND on
        // having a live player + level, so the module never NPEs while
        // the player is on the title screen / mid-dimension-change.
        if (position(cfg) && cfg.infoShowFacing && player != null) {
            int yawInt = normalizeYawInt(player.getYRot());
            Direction dir = player.getDirection();
            if (facingLine == null || yawInt != lastYawInt || dir != lastDir) {
                lastYawInt = yawInt;
                lastDir = dir;
                facingLine = buildFacing(rowSb, compact, yawInt, dir);
            }
            sampleBuf.addRaw(Row.FACING, facingLine);
        }
        if ((coordinateRows & CHUNK_LOCAL) != 0 && player != null) {
            BlockPos p = player.blockPosition();
            // Mojang's chunk-local arithmetic: bottom 4 bits of world coord.
            // Works for both positive and negative world coords because it's
            // a bitmask, not a modulo.
            int lx = p.getX() & 15, lz = p.getZ() & 15;
            if (localLine == null || lx != lastLocalX || lz != lastLocalZ) {
                lastLocalX = lx; lastLocalZ = lz;
                rowSb.setLength(0);
                rowSb.append(compact ? "Local " : "In-chunk: ").append(lx).append(", ").append(lz);
                localLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.LOCAL, localLine);
        }
        if ((coordinateRows & CHUNK) != 0 && player != null) {
            ChunkPos cp = player.chunkPosition();
            int cx = NativeGame.chunkX(cp), cz = NativeGame.chunkZ(cp);
            if (chunkLine == null || cx != lastChunkX || cz != lastChunkZ) {
                lastChunkX = cx; lastChunkZ = cz;
                rowSb.setLength(0);
                rowSb.append(compact ? "Ch " : "Chunk: ").append(cx).append(", ").append(cz);
                chunkLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.CHUNK, chunkLine);
        }
        if ((coordinateRows & RELATIVE_Y) != 0 && player != null && level != null) {
            int y = player.blockPosition().getY();
            int sea = level.getSeaLevel();
            if (heightLine == null || y != lastHeightY || sea != lastSea) {
                lastHeightY = y; lastSea = sea;
                int delta = y - sea;
                rowSb.setLength(0);
                rowSb.append(compact ? "Y " : "Y: ").append(y).append(" (");
                if (delta >= 0) rowSb.append('+');
                rowSb.append(delta).append(')');
                heightLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.HEIGHT, heightLine);
        }
        sampleBuf.flush(linesBuf);
        boolean w = world(cfg);
        if (w && cfg.infoShowBiome && player != null && level != null) {
            Holder<Biome> biome = level.getBiome(player.blockPosition());
            if (biomeLine == null || biome != lastBiome) {
                lastBiome = biome;
                var keyOpt = biome.unwrapKey();
                String name = keyOpt.isPresent() ? shortId(keyOpt.get().identifier()) : "?";
                rowSb.setLength(0);
                rowSb.append(compact ? "Bio " : "Biome: ").append(name);
                biomeLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.BIOME, biomeLine);
        }
        if (w && cfg.infoShowDimension && level != null) {
            Identifier dimId = level.dimension().identifier();
            if (dimLine == null || dimId != lastDim) {
                lastDim = dimId;
                rowSb.setLength(0);
                rowSb.append(compact ? "Dim " : "Dim: ").append(shortId(dimId));
                dimLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.DIMENSION, dimLine);
        }
        if (w && cfg.infoShowLightAtFeet && player != null && level != null) {
            BlockPos p = player.blockPosition();
            int sky   = level.getBrightness(LightLayer.SKY,   p);
            int block = level.getBrightness(LightLayer.BLOCK, p);
            if (lightLine == null || sky != lastSky || block != lastBlock) {
                lastSky = sky; lastBlock = block;
                int max = Math.max(sky, block);
                rowSb.setLength(0);
                rowSb.append(compact ? "L " : "Light: ").append(max).append(" (sky ").append(sky).append(" / block ").append(block).append(')');
                lightLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.LIGHT, lightLine);
        }

        // Performance & input telemetry.
        if (w && cfg.infoShowPlaytime) {
            long ms;
            if (cfg.infoPlaytimePerWorld) {
                String scope = WorldScope.current();
                ms = "none".equals(scope) ? 0L
                        : cfg.playtimePerWorld.getOrDefault(scope, 0L)
                                + com.aurora.client.feature.impl.PlaytimeFeature.pendingMsFor(scope);
            } else {
                ms = cfg.playtimeTotalMs;
            }
            long sec = ms <= 0L ? 0L : ms / 1000L;
            if (playedLine == null || sec != lastPlayedSec) {
                lastPlayedSec = sec;
                rowSb.setLength(0);
                rowSb.append(compact ? "Play " : "Played: ");
                appendDuration(rowSb, sec);
                playedLine = rowSb.toString();
            }
            sampleBuf.addRaw(Row.PLAYED, playedLine);
        }

        sampleBuf.flush(linesBuf);
        graphIndex = sampleBuf.graphIndex;
        linesVersion++;
    }

    /**
     * Compact human-readable duration. Tiers:
     * {@code <1m → "12s"}, {@code <1h → "5m 12s"},
     * {@code <1d → "2h 5m"}, otherwise {@code "3d 2h"}.
     * Always exactly two tiers so the column width stays bounded.
     */
    private static void appendDuration(StringBuilder sb, long s) {
        if (s < 0L) s = 0L;
        long m = s / 60L; s %= 60L;
        long h = m / 60L; m %= 60L;
        long d = h / 24L; h %= 24L;
        if (d > 0) sb.append(d).append("d ").append(h).append('h');
        else if (h > 0) sb.append(h).append("h ").append(m).append('m');
        else if (m > 0) sb.append(m).append("m ").append(s).append('s');
        else sb.append(s).append('s');
    }

    /**
     * Cardinal direction + raw yaw. Yaw is normalized to (-180, 180] so the
     * sign cleanly indicates left/right of due south (the vanilla zero
     * heading), which lines up with the F3 readout players are used to.
     */
    private static int normalizeYawInt(float yawDeg) {
        float y = yawDeg % 360f;
        if (y > 180f) y -= 360f;
        else if (y < -180f) y += 360f;
        return Math.round(y);
    }

    private static String buildFacing(StringBuilder sb, boolean compact, int yawInt, Direction facing) {
        char cardinal = switch (facing) {
            case NORTH -> 'N';
            case SOUTH -> 'S';
            case EAST  -> 'E';
            case WEST  -> 'W';
            default    -> '?'; // UP/DOWN never returned by getDirection() for a player
        };
        sb.setLength(0);
        sb.append(compact ? "Dir " : "Facing: ").append(cardinal).append(" (").append(yawInt).append("\u00B0)");
        return sb.toString();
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

    private int widthLinesVersion = -1;
    private boolean widthGraph;
    private Font widthFontRef;
    private long widthStyleKey = Long.MIN_VALUE;
    private int cachedMaxWidth = 80;

    @Override
    public int getWidth() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.font == null) return 80;
        Font tr = client.font;
        List<String> lines = lines();
        long sk = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        boolean hasGraph = graph(AuroraConfig.get());
        if (linesVersion == widthLinesVersion && hasGraph == widthGraph && tr == widthFontRef && sk == widthStyleKey) {
            return cachedMaxWidth;
        }
        int max = 0;
        for (int i = 0; i < lines.size(); i++) {
            int w = tr.width(lines.get(i));
            if (w > max) max = w;
        }
        cachedMaxWidth = Math.max(max, hasGraph ? 60 : 40);
        widthLinesVersion = linesVersion;
        widthGraph = hasGraph;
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
            int runStart = -1, runH = 0, runColor = 0;
            for (int i = 0; i < 60; i++) {
                int us = HardwareMonitor.graphMicros(i);
                int barH = us == 0 ? 0 : Math.clamp(Math.round(us * 8f / goal), 1, 20);
                int barColor = us >= 50000 ? 0xffff6666 : us > goal ? 0xffffbe54 : color;
                if (barH == runH && (barH == 0 || barColor == runColor)) continue;
                if (runStart >= 0 && runH > 0) {
                    ctx.fill(x + runStart, bottom - runH, x + i, bottom, runColor);
                }
                runStart = barH > 0 ? i : -1;
                runH = barH;
                runColor = barColor;
            }
            if (runStart >= 0 && runH > 0) {
                ctx.fill(x + runStart, bottom - runH, x + 60, bottom, runColor);
            }
        }
        for (int i = 0; i < lines.size(); i++) {
            labels.draw(i, ctx, tr, lines.get(i), x, y + i * lh + (graphIndex >= 0 && i > graphIndex ? 21 : 0), color);
        }
    }
    @Override public String featureRegistryId() { return "info_module"; }
}
