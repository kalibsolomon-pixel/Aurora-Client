package com.aurora.client.hud;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.util.GridDims;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.CameraType;
import com.aurora.client.adapter.NativePipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

/** Draws the normal or in-reach crosshair and the optional vanilla attack cooldown. */
public final class CrosshairRenderer {
    private static final Identifier ATTACK_FULL = Identifier.withDefaultNamespace("hud/crosshair_attack_indicator_full");
    private static final Identifier ATTACK_BACKGROUND = Identifier.withDefaultNamespace("hud/crosshair_attack_indicator_background");
    private static final Identifier ATTACK_PROGRESS = Identifier.withDefaultNamespace("hud/crosshair_attack_indicator_progress");

    public void render(GuiGraphicsExtractor ctx) {
        if (com.aurora.client.memory.MemoryExport.interfaceExport()) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.crosshairEnabled) return;

        Minecraft client = Minecraft.getInstance();
        if (client == null || client.options == null) return;
        if (com.aurora.client.adapter.NativeUi.isHudHidden(client)) return;
        if (client.options.getCameraType() != CameraType.FIRST_PERSON) return;
        if (com.aurora.client.adapter.NativeUi.screen(client) != null) return;
        if (client.debugEntries != null
                && client.debugEntries.isCurrentlyEnabled(DebugScreenEntries.THREE_DIMENSIONAL_CROSSHAIR)) return;
        if (client.gameMode != null && client.gameMode.getPlayerMode() == GameType.SPECTATOR
                && !canRenderCrosshairForSpectator(client)) return;

        // The GUI projection uses fractional dimensions. guiWidth/Height round up.
        var window = client.getWindow();
        int guiScale = window.getGuiScale();
        float cx = window.getWidth() / (2f * guiScale);
        float cy = window.getHeight() / (2f * guiScale);
        boolean useIndicator = cfg.crosshairIndicatorEnabled && isAimingAtEntity(client);

        drawConfigured(ctx, cfg, useIndicator, cx, cy, 1f, Math.max(1f, (float) guiScale));
        if (cfg.crosshairAttackIndicatorEnabled && client.player != null && !client.player.isSpectator()) {
            drawAttackIndicator(ctx, client, cfg, useIndicator, cx, cy);
        }
    }

    private static void drawAttackIndicator(GuiGraphicsExtractor ctx, Minecraft client, AuroraConfig cfg,
                                            boolean useIndicator, float cx, float cy) {
        LocalPlayer player = client.player;
        float cooldown = player.getAttackStrengthScale(0.0f);
        boolean ready = cooldown >= 1.0f && player.getCurrentItemAttackStrengthDelay() > 5.0f
                && client.crosshairPickEntity instanceof LivingEntity target && target.isAlive();
        if (!ready && cooldown >= 1.0f) return;
        var attackRange = player.getActiveItem().get(DataComponents.ATTACK_RANGE);
        if (ready && attackRange != null) {
            ready = client.hitResult != null && attackRange.isInRange(player, client.hitResult.getLocation());
            if (!ready && cooldown >= 1.0f) return;
        }

        var layout = useIndicator
                ? CrosshairAttackIndicator.layout(cfg.crosshairAttackIndicatorSize, cfg.crosshairIndicatorStyle,
                        cfg.crosshairIndicatorSize, cfg.crosshairIndicatorThickness, cfg.crosshairIndicatorGap,
                        cfg.crosshairIndicatorCustomWidth, cfg.crosshairIndicatorCustomHeight)
                : CrosshairAttackIndicator.layout(cfg.crosshairAttackIndicatorSize, cfg.crosshairStyle,
                        cfg.crosshairSize, cfg.crosshairThickness, cfg.crosshairGap,
                        cfg.crosshairCustomWidth, cfg.crosshairCustomHeight);

        ctx.pose().pushMatrix();
        ctx.pose().translate(cx, cy + layout.top());
        ctx.pose().scale(layout.scale(), layout.scale());
        if (ready) {
            ctx.blitSprite(NativePipelines.CROSSHAIR, ATTACK_FULL, -8, 0, 16, 16);
        } else {
            ctx.blitSprite(NativePipelines.CROSSHAIR, ATTACK_BACKGROUND, -8, 0, 16, 4);
            int progress = Math.clamp((int) (cooldown * 17), 0, 16);
            if (progress > 0) ctx.blitSprite(NativePipelines.CROSSHAIR, ATTACK_PROGRESS,
                    16, 4, 0, 0, -8, 0, progress, 4);
        }
        ctx.pose().popMatrix();
    }

    // Both samples can be visible every frame. Keep their geometry independently so
    // two different canvases never evict each other while the player is painting.
    private static final ShapeCache NORMAL = new ShapeCache();
    private static final ShapeCache REACH = new ShapeCache();

    /** Same centre, blend and pixel coverage in both the menu and the HUD. */
    public static void drawConfigured(GuiGraphicsExtractor ctx, AuroraConfig cfg, boolean indicator,
                                      float cx, float cy, float zoom) {
        drawConfigured(ctx, cfg, indicator, cx, cy, zoom, MenuScaleContext.activeScale());
    }

    private static void drawConfigured(GuiGraphicsExtractor ctx, AuroraConfig cfg, boolean indicator,
                                       float cx, float cy, float zoom, float activeScale) {
        ShapeCache cache = indicator ? REACH : NORMAL;
        AuroraConfig.CrosshairStyle style = safe(indicator ? cfg.crosshairIndicatorStyle : cfg.crosshairStyle);
        int size = Math.max(1, indicator ? cfg.crosshairIndicatorSize : cfg.crosshairSize);
        int thick = Math.max(1, indicator ? cfg.crosshairIndicatorThickness : cfg.crosshairThickness);
        int gap = Math.max(0, indicator ? cfg.crosshairIndicatorGap : cfg.crosshairGap);
        int color = indicator ? cfg.crosshairIndicatorColor : cfg.crosshairColor;
        if (style == AuroraConfig.CrosshairStyle.DOT || style == AuroraConfig.CrosshairStyle.CIRCLE
                || style == AuroraConfig.CrosshairStyle.SQUARE) {
            cache.drawRasterAt(ctx, style, size, thick, gap, color, cfg.crosshairVanillaBlend, activeScale * zoom, cx, cy, zoom);
            return;
        }
        ctx.pose().pushMatrix();
        ctx.pose().translate(cx, cy);
        if (zoom != 1f) ctx.pose().scale(zoom, zoom);
        cache.draw(ctx, style, size, thick, gap, color,
                indicator ? cfg.crosshairIndicatorCustomPixels : cfg.crosshairCustomPixels,
                indicator ? cfg.crosshairIndicatorCustomWidth : cfg.crosshairCustomWidth,
                indicator ? cfg.crosshairIndicatorCustomHeight : cfg.crosshairCustomHeight,
                cfg.crosshairVanillaBlend, activeScale * zoom);
        ctx.pose().popMatrix();
    }

    /** Legacy shape entry point. The caller supplies the original half-pixel translation. */
    public static void drawShape(GuiGraphicsExtractor ctx, AuroraConfig.CrosshairStyle style,
                                 int cx, int cy, int size, int thick, int gap, int color,
                                 boolean[] customPixels, int customW, int customH) {
        drawShape(ctx, style, cx, cy, size, thick, gap, color, customPixels, customW, customH, false);
    }

    public static void drawShape(GuiGraphicsExtractor ctx, AuroraConfig.CrosshairStyle style,
                                 int cx, int cy, int size, int thick, int gap, int color,
                                 boolean[] customPixels, int customW, int customH, boolean invert) {
        style = safe(style);
        float bias = switch (style) {
            case CROSS -> (thick & 1) * 0.5f;
            case DOT, CIRCLE, SQUARE -> 0.5f;
            case CUSTOM -> 0f;
        };
        ctx.pose().pushMatrix();
        ctx.pose().translate(cx + bias, cy + bias);
        NORMAL.draw(ctx, style, size, thick, gap, color, customPixels, customW, customH, invert, MenuScaleContext.activeScale());
        ctx.pose().popMatrix();
    }

    private static void fill(GuiGraphicsExtractor ctx, boolean invert, int x0, int y0, int x1, int y1, int color) {
        if (invert) ctx.fill(NativePipelines.GUI_INVERT, x0, y0, x1, y1, invertInk(color));
        else ctx.fill(x0, y0, x1, y1, color);
    }

    /**
     * The inverting blend reads colour, not alpha, so coverage and the colour's
     * own alpha are folded into the RGB: white at full alpha inverts fully, a
     * half-covered edge pixel half way.
     */
    static int invertInk(int argb) {
        int a = argb >>> 24;
        int r = ((argb >> 16 & 0xFF) * a + 127) / 255;
        int g = ((argb >> 8 & 0xFF) * a + 127) / 255;
        int b = ((argb & 0xFF) * a + 127) / 255;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static AuroraConfig.CrosshairStyle safe(AuroraConfig.CrosshairStyle s) {
        return s != null ? s : AuroraConfig.CrosshairStyle.CROSS;
    }

    private static boolean canRenderCrosshairForSpectator(Minecraft client) {
        HitResult hit = client.hitResult;
        if (hit == null) return false;
        if (hit.getType() == HitResult.Type.ENTITY) {
            return ((EntityHitResult) hit).getEntity() instanceof MenuProvider;
        }
        if (hit.getType() == HitResult.Type.BLOCK && client.level != null) {
            BlockPos pos = ((BlockHitResult) hit).getBlockPos();
            Level level = client.level;
            return level.getBlockState(pos).getMenuProvider(level, pos) != null;
        }
        return false;
    }

    private static boolean isAimingAtEntity(Minecraft client) {
        if (client.player == null || client.level == null) return false;
        // Vanilla's Minecraft.pick already clips entity raycasts against solid blocks
        // at player.entityInteractionRange(), so reusing crosshairPickEntity prevents
        // lighting up through walls and avoids a per-frame entity scan in crowds.
        Entity target = client.crosshairPickEntity;
        if (target == null && client.hitResult instanceof EntityHitResult ehr) {
            target = ehr.getEntity();
        }
        return target instanceof LivingEntity living && living.isAlive()
                && !living.isSpectator() && target != client.player;
    }

    private static final class ShapeCache {
        void draw(GuiGraphicsExtractor ctx, AuroraConfig.CrosshairStyle style, int size, int thick, int gap,
                  int color, boolean[] pixels, int w, int h, boolean invert, double density) {
            switch (style) {
                case DOT, CIRCLE, SQUARE -> drawRaster(ctx, style, size, thick, gap, color, invert, density);
                case CROSS -> drawCross(ctx, size, thick, gap, color, invert, density);
                case CUSTOM -> drawCustom(ctx, size, color, pixels, w, h, invert, density);
            }
        }

        private AuroraConfig.CrosshairStyle rasterStyle;
        private int rasterSize, rasterThickness, rasterGap;
        private double rasterScale;
        private CrosshairBatch runs;

        void drawRaster(GuiGraphicsExtractor ctx, AuroraConfig.CrosshairStyle style, int size, int thickness,
                        int gap, int color, boolean invert, double scale) {
            drawRasterAt(ctx, style, size, thickness, gap, color, invert, scale, 0f, 0f, 1f);
        }

        void drawRasterAt(GuiGraphicsExtractor ctx, AuroraConfig.CrosshairStyle style, int size, int thickness,
                          int gap, int color, boolean invert, double scale, float cx, float cy, float zoom) {
            if (runs == null || style != rasterStyle || size != rasterSize || thickness != rasterThickness
                    || gap != rasterGap || scale != rasterScale) {
                runs = new CrosshairBatch(CrosshairRaster.raster(style, size, thickness, gap, scale));
                rasterStyle = style;
                rasterSize = size;
                rasterThickness = thickness;
                rasterGap = gap;
                rasterScale = scale;
            }
            runs.drawAt(ctx, cx, cy, zoom, scale, color, invert);
        }

        private int crossSize, crossThickness, crossGap;
        private int[] arms;

        void drawCross(GuiGraphicsExtractor ctx, int size, int thick, int gap, int color, boolean invert, double density) {
            if (arms == null || size != crossSize || thick != crossThickness || gap != crossGap) {
                arms = crossRects(size, thick, gap);
                crossSize = size;
                crossThickness = thick;
                crossGap = gap;
            }
            // Only odd-width arms are centred on a cell instead of the seam.
            float center = (thick & 1) * 0.5f;
            drawRects(ctx, arms, center, center, density, color, invert);
        }

        private int canvasWidth, canvasHeight;
        private boolean[] canvas;
        private int[] cells;

        void drawCustom(GuiGraphicsExtractor ctx, int size, int color, boolean[] pixels, int w, int h, boolean invert, double density) {
            if (pixels == null || pixels.length == 0) return;
            if ((long) w * h != pixels.length || w <= 0 || h <= 0) {
                GridDims dims = GridDims.resolve(pixels.length, w, h);
                if (!dims.matches(pixels)) return;
                w = dims.w;
                h = dims.h;
            }
            // The editor paints in place. Compare the actual cells, including on a profile swap.
            if (w != canvasWidth || h != canvasHeight || !Arrays.equals(canvas, pixels)) {
                canvasWidth = w;
                canvasHeight = h;
                canvas = pixels.clone();
                cells = customRects(pixels, w, h);
            }
            float scale = (float) CrosshairGeometry.span(AuroraConfig.CrosshairStyle.CUSTOM, size, 1, 0) / Math.max(w, h);
            ctx.pose().scale(scale, scale);
            drawRects(ctx, cells, w / 2f, h / 2f, density * scale, color, invert);
        }

        private int[] reducedSource;
        private double reducedScale;
        private CrosshairBatch reduced;

        private void drawRects(GuiGraphicsExtractor ctx, int[] rects, float cx, float cy, double density,
                               int color, boolean invert) {
            if (density < 1) {
                // A thin arm or painted cell can otherwise land entirely between pixel centres.
                if (rects != reducedSource || density != reducedScale) {
                    reduced = new CrosshairBatch(CrosshairRaster.downsample(rects, cx, cy, density));
                    reducedSource = rects;
                    reducedScale = density;
                }
                reduced.draw(ctx, density, color, invert);
                return;
            }
            ctx.pose().translate(-cx, -cy);
            for (int i = 0; i < rects.length; i += 4)
                fill(ctx, invert, rects[i], rects[i + 1], rects[i + 2], rects[i + 3], color);
        }
    }

    /** Disjoint coverage keeps translucent joints even and prevents double inversion. */
    static int[] crossRects(int size, int thick, int gap) {
        int low = -(thick / 2), high = low + thick;
        int start = gap + (thick & 1);
        int[] arms = {
                -gap - size, low, -gap, high,
                start, low, start + size, high,
                low, -gap - size, high, -gap,
                low, start, high, start + size,
        };
        if (gap == 0) {
            // Close the hub even for a one-pixel stroke.
            arms = Arrays.copyOf(arms, 20);
            arms[16] = arms[17] = low;
            arms[18] = arms[19] = high;
        }
        return RectUnion.of(arms);
    }

    /**
     * The lit cells as disjoint rectangles: each row's runs, and a run identical to one in the
     * row above extends that rectangle down. A plus-shaped grid is 3 fills instead of one per
     * row. Neighbouring rectangles share exact edges, so the coverage (and an inverting blend)
     * is the same as one fill per run.
     */
    static int[] customRects(boolean[] pixels, int gridW, int gridH) {
        int[] out = new int[16];
        int count = 0;
        // Index into out of the rectangle each run of the previous row ended, by its start column.
        int[] open = new int[gridW], next = new int[gridW];
        Arrays.fill(open, -1);
        for (int gy = 0; gy < gridH; gy++) {
            Arrays.fill(next, -1);
            int rowBase = gy * gridW;
            int gx = 0;
            while (gx < gridW) {
                if (!pixels[rowBase + gx]) {
                    gx++;
                    continue;
                }
                int runStart = gx;
                while (gx < gridW && pixels[rowBase + gx]) gx++;
                int above = open[runStart];
                if (above >= 0 && out[above + 2] == gx) {
                    out[above + 3] = gy + 1;
                    next[runStart] = above;
                } else {
                    if (count + 4 > out.length) out = Arrays.copyOf(out, out.length * 2);
                    out[count] = runStart; out[count + 1] = gy; out[count + 2] = gx; out[count + 3] = gy + 1;
                    next[runStart] = count;
                    count += 4;
                }
            }
            int[] swap = open; open = next; next = swap;
        }
        return Arrays.copyOf(out, count);
    }
}
