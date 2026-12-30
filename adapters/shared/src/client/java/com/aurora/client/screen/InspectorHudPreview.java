package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGame;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeKeyboard;
import com.aurora.client.adapter.NativePipelines;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.HitboxSettings;
import com.aurora.client.config.InfoHud;
import com.aurora.client.config.InfoHud.Row;
import com.aurora.client.diagnostics.HardwareMonitor;
import com.aurora.client.hud.HudTextPainter;
import com.aurora.client.hud.InventoryHudLayout;
import com.aurora.client.hud.KeycapRenderer;
import com.aurora.client.hud.WrapGrid;
import com.aurora.client.hud.module.HudModule;
import com.aurora.client.hud.module.KeystrokesModule;
import com.aurora.client.theme.HudStatus;
import com.aurora.client.theme.HudText;
import com.aurora.client.theme.KeycapProfile;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.text.SdfTextSupport;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.util.AuroraKey;
import com.aurora.client.util.HudBackgrounds;
import com.aurora.client.util.StreamerMode;
import com.aurora.client.util.WorldScope;
import com.aurora.client.worldmap.MapMarkers;
import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.adapter.NativeFabric;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Side-effect-free live HUD previews for {@link InspectorPreview}.
 *
 * <p>Reads the active {@link AuroraConfig} directly so every customization updates
 * immediately even while a feature is switched off or no world is loaded.
 */
final class InspectorHudPreview {
    enum Kind {
        SATURATION("Saturation preview", false),
        INFO("Info HUD preview", true),
        CPS("CPS preview", false),
        PING("Ping preview", false),
        REACH("Reach preview", false),
        KEYSTROKES("Keystrokes preview", true),
        TOGGLE_SPRINT("Sprint & Sneak preview", false),
        TOTEM_POP("Totem Pop preview", true),
        ARMOR("Armor HUD preview", true),
        POTION("Potion HUD preview", true),
        INVENTORY("Inventory HUD preview", true),
        SCOREBOARD("Scoreboard preview", true),
        HEALTH("Health preview", true),
        HITBOX("Hitbox preview", false),
        DAMAGE("Damage flash", true),
        GLINT("Enchantment glint", true),
        ALERTS("Alerts preview", true);

        final String label;
        final boolean tall;

        Kind(String label, boolean tall) {
            this.label = label;
            this.tall = tall;
        }

        int minHeight() { return tall ? 104 : 84; }
        int maxHeight() { return tall ? 128 : 112; }
    }

    static Kind forFeature(String id) {
        if (id == null) return null;
        return switch (id) {
            case "saturation_bar" -> Kind.SATURATION;
            case "info_module" -> Kind.INFO;
            case "cps" -> Kind.CPS;
            case "ping" -> Kind.PING;
            case "reach_display" -> Kind.REACH;
            case "keystrokes" -> Kind.KEYSTROKES;
            case "toggle_sprint_sneak" -> Kind.TOGGLE_SPRINT;
            case "totem_pop" -> Kind.TOTEM_POP;
            case "armor_hud" -> Kind.ARMOR;
            case "potion_hud" -> Kind.POTION;
            case "inventory_hud" -> Kind.INVENTORY;
            case "scoreboard" -> Kind.SCOREBOARD;
            case "player_health" -> Kind.HEALTH;
            case "hitbox" -> Kind.HITBOX;
            case "hit_color" -> Kind.DAMAGE;
            case "glint_color" -> Kind.GLINT;
            case "alerts" -> Kind.ALERTS;
            default -> null;
        };
    }

    static int preferredHeight(int preferred, Kind kind) {
        return Math.clamp(preferred, kind.minHeight(), kind.maxHeight());
    }

    /** Compute uniform scale keeping the element + pad inside the stage, capped at desiredScale. */
    static float fitScale(int contentW, int contentH, int pad, int stageW, int stageH, float desiredScale) {
        int totalW = Math.max(1, contentW + pad * 2);
        int totalH = Math.max(1, contentH + pad * 2);
        float fit = Math.min(stageW / (float) totalW, stageH / (float) totalH);
        return Math.min(desiredScale, Math.max(0.1f, fit));
    }

    private final Kind kind;

    // ---- Info HUD cache ----
    private static final int[] SAMPLE_FRAME_US = {
            6800, 7100, 6900, 7300, 7000, 6700, 7200, 7400, 6900, 6800,
            7100, 7600, 8200, 7400, 7000, 6900, 7200, 7100, 6800, 6900,
            7300, 7500, 9400, 12800, 9100, 7600, 7100, 6900, 7000, 6800,
            7200, 7100, 6900, 6800, 7000, 7300, 7400, 7100, 6900, 6800,
            7100, 7500, 8600, 7800, 7200, 7000, 6900, 7100, 7300, 7000,
            6800, 6900, 7100, 7400, 7200, 6900, 6800, 7000, 7100, 6900
    };
    private final List<String> infoLines = new ArrayList<>(18);
    private final InfoHud.Lines infoSampleBuf = new InfoHud.Lines(null);
    private int infoFingerprint = Integer.MIN_VALUE;
    private long infoStampMs;
    private int infoVersion;
    private Font infoMeasuredFont;
    private int infoMeasuredStyle = Integer.MIN_VALUE;
    private int infoMeasuredVersion = -1;
    // Performance, Position and World share one line buffer. Empty groups take no space.
    private int infoGraphIndex = -1;
    private final int[] infoBoundaries = new int[4];
    private final int[] infoWidths = new int[3];

    // ---- Ping cache ----
    private long pingStampMs;
    private int cachedPingMs = 28;
    private String cachedPingText = "Ping: 28 ms";

    // ---- Keystrokes geometry & cache ----
    private static final int KS_CELL = 22;
    private static final int KS_GAP = 3;
    private static final int KS_WIDTH = KS_CELL * 3 + KS_GAP * 2;
    private static final int KS_SPACE_H = 16;
    private static final int KS_CPS_H = 11;
    private static final int KS_EXTRA_COLS = 3;
    private static final int KS_MAX_EXTRA = KeystrokesModule.MAX_EXTRA_KEYS;
    private static final int KS_SLOT_W = 0, KS_SLOT_A = 1, KS_SLOT_S = 2, KS_SLOT_D = 3;
    private static final int KS_SLOT_LMB = 4, KS_SLOT_MMB = 5, KS_SLOT_RMB = 6;
    private static final int KS_SLOT_SPACE = 7, KS_SLOT_SNEAK = 8, KS_SLOT_SPRINT = 9;
    private static final int KS_SLOT_EXTRA0 = 10;
    private static final int KS_SLOTS = KS_SLOT_EXTRA0 + KS_MAX_EXTRA;
    private static final int KS_CPS_LINE = 10;
    private static final float KS_CPS_SCALE = 0.75f;
    private static final float KS_LEGEND_PAD = 3f, KS_KEYCAP_LEGEND_PAD = 1.5f;
    private static final String KS_SAMPLE_CPS_LINE = "L: 7   R: 4";
    private static final String KS_SAMPLE_L_CPS = "7 CPS";
    private static final String KS_SAMPLE_R_CPS = "4 CPS";

    /** Shared bounded Cherry-keycap cache so screen closes never leak GPU textures. */
    private static KeycapRenderer sharedKeycaps;
    private static KeycapRenderer keycaps() {
        if (sharedKeycaps == null) sharedKeycaps = new KeycapRenderer();
        return sharedKeycaps;
    }

    private final String[] ksLabels = new String[KS_SLOTS];
    private final int[] ksLabelWidths = new int[KS_SLOTS];
    private final Component[] ksComponents = new Component[KS_SLOTS + 3];
    private final String[] ksComponentValues = new String[KS_SLOTS + 3];
    private Style ksComponentStyle;
    private long ksLabelStampMs;
    private int ksLabelStyleKey = Integer.MIN_VALUE;
    private int ksExtraFp = Integer.MIN_VALUE;

    // ---- Static HUD samples ----
    private static final String SAMPLE_CPS_TEXT = "L: 7 CPS   R: 4 CPS";
    private static final String SAMPLE_REACH_TEXT = "Reach: 2.84b";
    private static final String[] TOTEM_SAMPLE_LINES = {
            "Pops: 2", "Alex: 4", "Steve: 3", "Kai: 2", "Noor: 2",
            "Sunny: 1", "Ari: 1", "Efe: 1", "Makena: 1", "Zuri: 1", "Mina: 1"
    };
    private static final String[] SCOREBOARD_NAMES = { "Red Team", "Blue Team", "Spectators" };
    private static final String[] SCOREBOARD_SCORES = { "12", "7", "2" };

    // ---- Armor sample & scratch ----
    private static final int ARMOR_ROW_H = 18;
    private static final int ARMOR_ICON = 16;
    private static final int ARMOR_TEXT_GAP = 3;
    private static final int ARMOR_COL_GAP = 4;
    private static final int ARMOR_PLAIN_PITCH = ARMOR_ICON + ARMOR_COL_GAP;
    private static final int BAR_W = 13, BAR_H = 2, BAR_FRAME = 0xFF000000;
    private static final float ARMOR_MIN_TEXT_SCALE = 0.5f;
    // Item components aren't bound on the title screen. Use the pack's icon textures for
    // deterministic samples in both contexts without constructing registry-backed stacks.
    private static Identifier itemTexture(String name) {
        return Identifier.withDefaultNamespace("textures/item/" + name + ".png");
    }

    private static void icon(GuiGraphicsExtractor g, Identifier item, int x, int y) {
        g.blit(NativePipelines.GUI_TEXTURED, item, x, y, 0, 0, 16, 16, 16, 16);
    }

    private record Gear(Identifier texture, int max, int remaining, String value, String fraction, String percent) {
        Gear(String name, int max, int left) {
            this(itemTexture(name), max, left, Integer.toString(left), left + "/" + max, Math.round(left * 100f / max) + "%");
        }

        String durability(AuroraConfig.ArmorDurabilityFormat format) {
            return switch (format) {
                case REMAINING -> value;
                case REMAINING_OF_MAX -> fraction;
                case PERCENTAGE -> percent;
                case NONE -> "";
            };
        }
    }

    private static final Gear[] GEAR = {
            new Gear("diamond_helmet", 363, 312), new Gear("diamond_chestplate", 528, 338),
            new Gear("diamond_leggings", 495, 203), new Gear("diamond_boots", 429, 77),
            new Gear("diamond_sword", 1561, 1218), new Gear("bow", 384, 200)
    };
    private final Gear[] armorScratch = new Gear[GEAR.length];
    private final String[] armorTextScratch = new String[6];

    // ---- Potion sample ----
    private static final int POTION_ICON = 18;
    private static final int POTION_CONTAINER = 24;
    private static final int POTION_CONTAINER_STEP = 25;
    private static final int POTION_ICON_GAP = 5;
    private static final int POTION_ROW_H = 22;
    private static final int POTION_ROW_GAP = 2;
    private static final int POTION_COL_GAP = 4;
    private static final int POTION_MIN_NAME_W = 60;
    private static final Identifier EFFECT_CONTAINER = Identifier.withDefaultNamespace("hud/effect_background");
    private static final Identifier EFFECT_CONTAINER_AMBIENT = Identifier.withDefaultNamespace("hud/effect_background_ambient");

    private record SampleEffect(Identifier sprite, String name, String mins, String secs, String condensed, boolean ambient) {}

    private static final SampleEffect[] SAMPLE_EFFECTS = {
            new SampleEffect(Identifier.withDefaultNamespace("mob_effect/speed"), "Speed II", "02", ":45", "2m", true),
            new SampleEffect(Identifier.withDefaultNamespace("mob_effect/strength"), "Strength", "01", ":18", "1m", false),
            new SampleEffect(Identifier.withDefaultNamespace("mob_effect/fire_resistance"), "Fire Resistance", null, "42", "42s", false)
    };

    // ---- Inventory sample ----
    private static final int INV_GRID_LINE = 0x24FFFFFF;
    private record Slot(int position, Identifier texture, String count) {
        Slot(int position, String name, int count) {
            this(position, itemTexture(name), count > 1 ? Integer.toString(count) : "");
        }
    }
    private static final Slot[] INVENTORY = {
            new Slot(0, "diamond_pickaxe", 1), new Slot(1, "golden_apple", 16),
            new Slot(2, "ender_pearl", 16), new Slot(3, "diamond", 8), new Slot(4, "iron_ingot", 64),
            new Slot(9, "cooked_beef", 32), new Slot(10, "arrow", 64), new Slot(18, "totem_of_undying", 1),
            new Slot(27, "diamond_sword", 1), new Slot(28, "bow", 1), new Slot(29, "water_bucket", 1)
    };

    // ---- Health & Alerts sprites ----
    private static final Identifier HEART_FULL = Identifier.withDefaultNamespace("hud/heart/full");
    private static final Identifier HEART_CONTAINER = Identifier.withDefaultNamespace("hud/heart/container");
    private static final Identifier ALERT_EFFECT_SPRITE = Identifier.withDefaultNamespace("mob_effect/strength");
    private static final int HEART_SIZE = 9;
    private static final int HEART_STEP = 8;

    // ---- Alerts cached labels ----
    private int lastArmorAlertPct = Integer.MIN_VALUE;
    private String cachedArmorAlertText = "";
    private int lastEffectAlertSec = Integer.MIN_VALUE;
    private String cachedEffectAlertText = "";

    InspectorHudPreview(Kind kind) {
        this.kind = kind;
    }

    Kind kind() { return kind; }

    /**
     * Renders the live HUD preview centered within {@code (stageX, stageY, stageW, stageH)}.
     * Caller must have raised {@code AuroraFontRenderer.setDrawingHud(true)}.
     *
     * @return an empty-state notice to display in UI chrome when all previewed elements are hidden, or {@code null}
     */
    String render(GuiGraphicsExtractor g, Minecraft mc, AuroraConfig cfg, int stageX, int stageY, int stageW, int stageH) {
        if (mc == null || mc.font == null || stageW <= 0 || stageH <= 0) return null;
        return switch (kind) {
            case SATURATION -> renderSaturation(g, stageX, stageY, stageW, stageH);
            case INFO -> renderInfo(g, mc, cfg, stageX, stageY, stageW, stageH);
            case CPS -> renderCps(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case PING -> renderPing(g, mc, cfg, stageX, stageY, stageW, stageH);
            case REACH -> renderReach(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case KEYSTROKES -> renderKeystrokes(g, mc, cfg, stageX, stageY, stageW, stageH);
            case TOGGLE_SPRINT -> renderToggleSprint(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case TOTEM_POP -> renderTotemPop(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case ARMOR -> renderArmor(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case POTION -> renderPotion(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case INVENTORY -> renderInventory(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case SCOREBOARD -> renderScoreboard(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case HITBOX -> renderHitboxes(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case DAMAGE, GLINT -> renderTint(g, cfg, stageX, stageY, stageW, stageH);
            case HEALTH -> renderHealth(g, mc.font, cfg, stageX, stageY, stageW, stageH);
            case ALERTS -> renderAlerts(g, mc.font, cfg, stageX, stageY, stageW, stageH);
        };
    }

    java.util.function.Supplier<HitboxSettings.Type> hitboxSelection = () -> HitboxSettings.Type.PLAYERS;

    /** Preview the same two outcomes as the world renderer. */
    private String renderHitboxes(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                                  int x, int y, int w, int h) {
        var type = hitboxSelection.get();
        var group = cfg.hitboxGroups.group(type);
        if (!group.enabled) return type.label + " off";
        boolean small = type == HitboxSettings.Type.ITEMS || type == HitboxSettings.Type.PROJECTILES;
        int cell = Math.max(86, Math.max(font.width("Normal"), font.width("Targeted")) + 16);
        boolean showReach = group.showNormal && group.normal.fill && group.normal.changeInReach;
        int columns = showReach ? 3 : 2;
        if (showReach) cell = Math.max(cell, font.width("In reach") + 16);
        beginCentered(g, cell * columns, 46 + font.lineHeight, 1, x, y, w, h, 1.25f);
        try {
            for (int i = 0; i < columns; i++) {
                boolean targeted = i == columns - 1;
                var style = group.resolve(targeted);
                int center = i * cell + cell / 2;
                String label = targeted ? "Targeted" : i == 0 ? "Normal" : "In reach";
                HudTextPainter.draw(g, font, label, center - font.width(label) / 2, 46, -1);
                if (style == null) {
                    HudTextPainter.draw(g, font, "Off", center - font.width("Off") / 2, 21 - font.lineHeight / 2, -1);
                    continue;
                }
                int color = style.color;
                int stroke = Math.max(1, Math.round((float) style.width));
                int left = center - 11, right = center + 11;
                int top = small ? 10 : 1, bottom = small ? 32 : 40;
                if (style.fill) g.fill(left, top, right, bottom, style.fillArgb(i > 0));
                g.fill(left, top, right, top + stroke, color);
                g.fill(left, bottom - stroke, right, bottom, color);
                g.fill(left, top + stroke, left + stroke, bottom - stroke, color);
                g.fill(right - stroke, top + stroke, right, bottom - stroke, color);
                int eye = small ? 21 : 9;
                if (style.eyeLine) g.fill(left, eye, right, eye + stroke, color);
                if (style.lookDirection)
                    g.fill(center, eye, center + 5 + (int) Math.round(1.5 * style.lookLength), eye + stroke, color);
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    /** Illustrate each effect on the same pack textures, without mutating the player's equipment. */
    private String renderTint(GuiGraphicsExtractor g, AuroraConfig cfg, int x, int y, int w, int h) {
        long ms = System.nanoTime() / 1_000_000L;
        boolean damage = kind == Kind.DAMAGE;
        boolean flash = cfg.reducedMotion || Math.floorMod(ms, 1800) < cfg.hitColorFlashTicks * 50;
        beginCentered(g, 60, 16, 2, x, y, w, h, 3f);
        try {
            for (int i = 0; i < 3; i++) {
                int left = i * 22;
                var texture = GEAR[i == 2 ? 4 : i].texture;
                icon(g, texture, left, 0);
                if (damage) {
                    if (flash && (i == 2 || cfg.hitColorTintArmor))
                        g.blit(NativePipelines.GUI_TEXTURED, texture, left, 0, 0, 0, 16, 16, 16, 16, cfg.hitColor);
                    if (i == 1) {
                        int trim = flash && cfg.hitColorTintArmor && cfg.hitColorTintArmorTrims ? cfg.hitColor : 0xffffd37a;
                        g.fill(left + 4, 11, left + 12, 12, trim);
                    }
                } else {
                    boolean custom = i == 2 || cfg.glintColorTintArmor;
                    int color = custom ? cfg.glintColor : 0xffad79ff;
                    int alpha = (color >>> 24) * (custom ? cfg.glintColorIntensity : 100) / 100;
                    int phase = cfg.reducedMotion ? 14 : (int) Math.floorMod(ms / 48, 22);
                    for (int row = 0; row < 16; row++) {
                        int start = Math.floorMod(phase + (custom && cfg.glintColorAlternative ? row : -row), 22) - 3;
                        int from = Math.max(0, start), to = Math.min(16, start + 5);
                        if (from < to && alpha > 0)
                            g.blit(NativePipelines.GUI_TEXTURED, texture, left + from, row, from, row, to - from, 1,
                                    16, 16, ThemeManager.withAlpha(color, alpha));
                    }
                }
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    private static final Identifier FOOD = Identifier.withDefaultNamespace("hud/food_full");

    private static String renderSaturation(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        beginCentered(g, 81, 9, 3, x, y, w, h, 2f);
        try {
            for (int i = 0; i < 10; i++) {
                int left = 72 - i * 8;
                g.blitSprite(NativePipelines.GUI_TEXTURED, FOOD, left, 0, 9, 9);
                if (i < 5) g.blit(NativePipelines.GUI_TEXTURED, com.aurora.client.hud.SaturationOverlay.ICONS,
                        left, 0, i < 4 ? 27 : 18, 0, 9, 9, 256, 256, 0xFFFFFFFF);
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    private static void beginCentered(GuiGraphicsExtractor g, int contentW, int contentH, int pad,
                                      int stageX, int stageY, int stageW, int stageH,
                                      float desiredScale) {
        float scale = fitScale(contentW, contentH, pad, stageW, stageH, desiredScale);
        boolean unit = Math.abs(scale - 1f) < 0.001f;
        float drawX = stageX + (stageW - contentW * scale) * 0.5f;
        float drawY = stageY + (stageH - contentH * scale) * 0.5f;
        g.pose().pushMatrix();
        if (unit) {
            g.pose().translate(Math.round(drawX), Math.round(drawY));
        } else {
            g.pose().translate(drawX, drawY);
            g.pose().scale(scale, scale);
        }
    }

    // ---- 1. Info HUD ----

    private String renderInfo(GuiGraphicsExtractor g, Minecraft mc, AuroraConfig cfg,
                              int stageX, int stageY, int stageW, int stageH) {
        Font font = mc.font;
        refreshInfoLines(mc, cfg);
        if (infoLines.isEmpty()) return "No rows enabled";

        int sk = AuroraFontRenderer.styleKey();
        if (infoMeasuredFont != font || infoMeasuredStyle != sk || infoMeasuredVersion != infoVersion) {
            for (int group = 0; group < 3; group++) {
                int width = group == 0 && cfg.infoPerformance && cfg.infoFrameGraph ? 60 : 40;
                for (int i = infoBoundaries[group]; i < infoBoundaries[group + 1]; i++)
                    width = Math.max(width, font.width(infoLines.get(i)));
                infoWidths[group] = width;
            }
            infoMeasuredFont = font;
            infoMeasuredStyle = sk;
            infoMeasuredVersion = infoVersion;
        }

        int lh = font.lineHeight + 1;
        int width = 0, height = 0;
        int graphHeight = cfg.infoPerformance && cfg.infoFrameGraph ? 21 : 0;
        for (int group = 0; group < 3; group++) {
            int count = infoBoundaries[group + 1] - infoBoundaries[group];
            if (count == 0) continue;
            if (cfg.infoSplit) {
                width += infoWidths[group] + (width == 0 ? 0 : 12);
                height = Math.max(height, count * lh + (group == 0 ? graphHeight : 0));
            } else {
                width = Math.max(width, infoWidths[group]);
                height = infoLines.size() * lh + graphHeight;
            }
        }
        int w = width, h = height;
        int color = HudText.color(InfoHud.Group.PERFORMANCE.color(cfg), cfg.hudColor);
        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            if (!cfg.infoSplit) HudBackgrounds.draw(g, 0, 0, w, h, cfg.infoBgMode, cfg.infoBgColor, 1f);
            int x = 0;
            for (int group = 0; group < 3; group++) {
                int first = infoBoundaries[group], end = infoBoundaries[group + 1];
                if (first == end) continue;
                var style = InfoHud.GROUPS.get(group);
                int ink = HudText.color(style.color(cfg), cfg.hudColor);
                if (cfg.infoSplit) HudBackgrounds.draw(g, x, 0, infoWidths[group],
                        (end - first) * lh + (group == 0 ? graphHeight : 0), style.background(cfg), style.fill(cfg), 1f);
                for (int i = first; i < end; i++)
                    HudTextPainter.draw(g, font, infoLines.get(i), x, (cfg.infoSplit ? i - first : i) * lh
                            + (i > infoGraphIndex && (!cfg.infoSplit || group == 0) ? graphHeight : 0), ink);
                if (cfg.infoSplit) x += infoWidths[group] + 12;
            }
            if (graphHeight > 0) {
                int bottom = (infoGraphIndex + 1) * lh + 20;
                var target = cfg.perfTarget == null ? AuroraConfig.PerformanceTarget.BALANCED : cfg.perfTarget;
                int goal = 1_000_000 / target.fps(cfg.perfCustomFps);
                boolean hasLive = false;
                for (int i = 0; i < 60; i++) {
                    if (HardwareMonitor.graphMicros(i) > 0) { hasLive = true; break; }
                }
                int runStart = -1, runH = 0, runColor = 0;
                for (int i = 0; i < 60; i++) {
                    int us = hasLive ? HardwareMonitor.graphMicros(i) : SAMPLE_FRAME_US[i];
                    int barH = us == 0 ? 0 : Math.clamp(Math.round(us * 8f / goal), 1, 20);
                    int barColor = us >= 50000 ? 0xffff6666 : us > goal ? 0xffffbe54 : color;
                    if (barH == runH && (barH == 0 || barColor == runColor)) continue;
                    if (runStart >= 0 && runH > 0) g.fill(runStart, bottom - runH, i, bottom, runColor);
                    runStart = barH > 0 ? i : -1;
                    runH = barH;
                    runColor = barColor;
                }
                if (runStart >= 0 && runH > 0) g.fill(runStart, bottom - runH, 60, bottom, runColor);
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    private void refreshInfoLines(Minecraft mc, AuroraConfig cfg) {
        boolean hideCoords = StreamerMode.hideCoords();
        int fp = infoConfigFingerprint(cfg, hideCoords);
        long now = System.currentTimeMillis();
        if (fp == infoFingerprint && infoStampMs != 0L && now - infoStampMs < 150L) return;
        infoFingerprint = fp;
        infoStampMs = now;
        infoVersion++;
        infoLines.clear();
        var sample = infoSampleBuf;
        sample.reset(cfg);

        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        int liveFps = mc.getFps();
        int fps = liveFps > 0 ? liveFps : 144;

        if (cfg.infoPerformance && cfg.showFps) sample.add(Row.FPS, "FPS: " + fps);
        if (cfg.infoPerformance && cfg.infoShowFrameTime) {
            int tenths = (int) Math.round(10_000.0 / fps);
            sample.add(Row.FRAME, "Frame: " + (tenths / 10) + '.' + (tenths % 10) + " ms");
        }
        if (cfg.infoPerformance && cfg.infoFrameGraph) sample.add(Row.GRAPH, "Frame time");
        if (cfg.infoPerformance && cfg.infoShowCpu) {
            String cpu = HardwareMonitor.cpu();
            sample.add(Row.CPU, "CPU: " + (cpu == null || "Sampling".equals(cpu) ? "18%" : cpu));
        }
        if (cfg.infoPerformance && cfg.infoShowGpu) {
            String gpu = HardwareMonitor.gpu();
            sample.add(Row.GPU, "GPU frame: " + (gpu == null || "Sampling".equals(gpu) ? "42%" : gpu));
        }
        if (cfg.infoPerformance && cfg.infoShowMemory) {
            Runtime rt = Runtime.getRuntime();
            long max = rt.maxMemory();
            long used = rt.totalMemory() - rt.freeMemory();
            long pct = max > 0 ? used * 100L / max : 0L;
            sample.add(Row.MEMORY, "Mem: " + pct + "% (" + (used >> 20) + "/" + (max >> 20) + " MB)");
        }
        sample.flush(infoLines);
        infoBoundaries[1] = infoLines.size();
        if (cfg.infoPosition && !hideCoords && cfg.showCoords) {
            if (player != null) {
                BlockPos p = player.blockPosition();
                sample.add(Row.XYZ, "XYZ: " + p.getX() + " / " + p.getY() + " / " + p.getZ());
            } else {
                sample.add(Row.XYZ, "XYZ: 128 / 64 / -240");
            }
        }
        if (cfg.infoPosition && cfg.infoShowFacing) {
            sample.add(Row.FACING, player != null ? formatFacing(player.getYRot(), player.getDirection()) : "Facing: N (-180\u00B0)");
        }
        if (cfg.infoPosition && !hideCoords && cfg.infoShowChunkLocal) {
            if (player != null) {
                BlockPos p = player.blockPosition();
                sample.add(Row.LOCAL, "In-chunk: " + (p.getX() & 15) + ", " + (p.getZ() & 15));
            } else {
                sample.add(Row.LOCAL, "In-chunk: 0, 0");
            }
        }
        if (cfg.infoPosition && !hideCoords && cfg.infoShowChunkCoords) {
            if (player != null) {
                ChunkPos cp = player.chunkPosition();
                sample.add(Row.CHUNK, "Chunk: " + NativeGame.chunkX(cp) + ", " + NativeGame.chunkZ(cp));
            } else {
                sample.add(Row.CHUNK, "Chunk: 8, -15");
            }
        }
        if (cfg.infoPosition && !hideCoords && cfg.infoShowYRelSea) {
            if (player != null && level != null) {
                int py = player.blockPosition().getY();
                int delta = py - level.getSeaLevel();
                sample.add(Row.HEIGHT, "Y: " + py + " (" + (delta >= 0 ? "+" : "") + delta + ")");
            } else {
                sample.add(Row.HEIGHT, "Y: 64 (+1)");
            }
        }
        sample.flush(infoLines);
        infoBoundaries[2] = infoLines.size();
        if (cfg.infoWorld && cfg.infoShowBiome) {
            if (player != null && level != null) {
                Holder<Biome> biome = level.getBiome(player.blockPosition());
                var keyOpt = biome.unwrapKey();
                sample.add(Row.BIOME, "Biome: " + (keyOpt.isPresent() ? shortId(keyOpt.get().identifier()) : "?"));
            } else {
                sample.add(Row.BIOME, "Biome: plains");
            }
        }
        if (cfg.infoWorld && cfg.infoShowDimension) {
            sample.add(Row.DIMENSION, "Dim: " + (level != null ? shortId(level.dimension().identifier()) : "overworld"));
        }
        if (cfg.infoWorld && cfg.infoShowLightAtFeet) {
            if (player != null && level != null) {
                BlockPos p = player.blockPosition();
                int sky = level.getBrightness(LightLayer.SKY, p);
                int block = level.getBrightness(LightLayer.BLOCK, p);
                sample.add(Row.LIGHT, "Light: " + Math.max(sky, block) + " (sky " + sky + " / block " + block + ")");
            } else {
                sample.add(Row.LIGHT, "Light: 15 (sky 15 / block 0)");
            }
        }
        if (cfg.infoWorld && cfg.infoShowPlaytime) {
            long ms;
            if (cfg.infoPlaytimePerWorld) {
                String scope = WorldScope.current();
                ms = ("none".equals(scope) || cfg.playtimePerWorld == null) ? 0L
                        : cfg.playtimePerWorld.getOrDefault(scope, 0L)
                                + com.aurora.client.feature.impl.PlaytimeFeature.pendingMsFor(scope);
            } else {
                ms = cfg.playtimeTotalMs;
            }
            sample.add(Row.PLAYED, "Played: " + (ms > 0L ? formatDuration(ms) : "2h 14m"));
        }
        sample.flush(infoLines);
        infoGraphIndex = sample.graphIndex;
        infoBoundaries[3] = infoLines.size();
    }

    private static int infoConfigFingerprint(AuroraConfig cfg, boolean hideCoords) {
        int b = 0;
        if (cfg.infoPerformance && cfg.showFps) b |= 1;
        if (cfg.showCoords) b |= 1 << 1;
        if (cfg.infoPosition && cfg.infoShowFacing) b |= 1 << 3;
        if (cfg.infoShowChunkLocal) b |= 1 << 4;
        if (cfg.infoShowChunkCoords) b |= 1 << 5;
        if (cfg.infoShowYRelSea) b |= 1 << 6;
        if (cfg.infoWorld && cfg.infoShowBiome) b |= 1 << 7;
        if (cfg.infoWorld && cfg.infoShowDimension) b |= 1 << 8;
        if (cfg.infoWorld && cfg.infoShowLightAtFeet) b |= 1 << 9;
        if (cfg.infoPerformance && cfg.infoShowFrameTime) b |= 1 << 10;
        if (cfg.infoPerformance && cfg.infoFrameGraph) b |= 1 << 11;
        if (cfg.infoPerformance && cfg.infoShowCpu) b |= 1 << 12;
        if (cfg.infoPerformance && cfg.infoShowGpu) b |= 1 << 13;
        if (cfg.infoPerformance && cfg.infoShowMemory) b |= 1 << 14;
        if (cfg.infoWorld && cfg.infoShowPlaytime) b |= 1 << 17;
        if (cfg.infoPlaytimePerWorld) b |= 1 << 18;
        if (hideCoords) b |= 1 << 19;
        if (cfg.infoPerformance) b |= 1 << 20;
        if (cfg.infoPosition) b |= 1 << 21;
        if (cfg.infoWorld) b |= 1 << 22;
        if (cfg.infoCompact) b |= 1 << 23;
        for (var group : InfoHud.GROUPS) b = b * 31 + group.order(cfg);
        return b;
    }

    private static String formatFacing(float yawDeg, Direction facing) {
        float y = yawDeg % 360f;
        if (y > 180f) y -= 360f;
        else if (y < -180f) y += 360f;
        String cardinal = switch (facing) {
            case NORTH -> "N";
            case SOUTH -> "S";
            case EAST -> "E";
            case WEST -> "W";
            default -> "?";
        };
        return "Facing: " + cardinal + " (" + Math.round(y) + "\u00B0)";
    }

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

    private static String shortId(Identifier id) {
        if (id == null) return "?";
        return "minecraft".equals(id.getNamespace()) ? id.getPath() : id.toString();
    }

    // ---- 2. CPS ----

    private String renderCps(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                             int stageX, int stageY, int stageW, int stageH) {
        int w = font.width(SAMPLE_CPS_TEXT);
        int h = font.lineHeight;
        int color = HudText.color(cfg.cpsTextColor, cfg.hudColor);
        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            HudBackgrounds.draw(g, 0, 0, w, h, cfg.cpsBgMode, cfg.cpsBgColor, 1f);
            HudTextPainter.draw(g, font, SAMPLE_CPS_TEXT, 0, 0, color);
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    // ---- 3. Ping ----

    private String renderPing(GuiGraphicsExtractor g, Minecraft mc, AuroraConfig cfg,
                              int stageX, int stageY, int stageW, int stageH) {
        long now = System.currentTimeMillis();
        if (pingStampMs == 0L || now - pingStampMs >= 200L) {
            pingStampMs = now;
            int live = queryLatency(mc);
            int ms = live >= 0 ? live : 28;
            if (ms != cachedPingMs || cachedPingText == null) {
                cachedPingMs = ms;
                cachedPingText = "Ping: " + ms + " ms";
            }
        }
        Font font = mc.font;
        int w = font.width(cachedPingText);
        int h = font.lineHeight;
        int color = cfg.pingHudTextColor != null ? cfg.pingHudTextColor : HudStatus.latencyColor(cachedPingMs);
        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            HudBackgrounds.draw(g, 0, 0, w, h, cfg.pingHudBgMode, cfg.pingHudBgColor, 1f);
            HudTextPainter.draw(g, font, cachedPingText, 0, 0, color);
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    private static int queryLatency(Minecraft mc) {
        if (mc == null || mc.player == null || mc.getConnection() == null) return -1;
        PlayerInfo entry = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        return entry == null ? -1 : entry.getLatency();
    }

    // ---- 4. Reach Display ----

    private String renderReach(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                               int stageX, int stageY, int stageW, int stageH) {
        int w = font.width(SAMPLE_REACH_TEXT);
        int h = font.lineHeight;
        int color = HudText.color(cfg.reachDisplayTextColor, cfg.hudColor);
        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            HudBackgrounds.draw(g, 0, 0, w, h, cfg.reachBgMode, cfg.reachBgColor, 1f);
            HudTextPainter.draw(g, font, SAMPLE_REACH_TEXT, 0, 0, color);
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    // ---- 5. Keystrokes ----

    private String renderKeystrokes(GuiGraphicsExtractor g, Minecraft mc, AuroraConfig cfg,
                                    int stageX, int stageY, int stageW, int stageH) {
        List<Integer> extra = cfg.keystrokesExtraKeys;
        int extraCount = extra == null ? 0 : Math.min(extra.size(), KS_MAX_EXTRA);
        boolean any = cfg.keystrokesShowMovement || cfg.keystrokesShowMouse || cfg.keystrokesShowCps
                || cfg.keystrokesShowSpacebar || cfg.keystrokesShowExtra || extraCount > 0;
        ksScale = 0;
        if (!any) return "No keys enabled";

        Font font = mc.font;
        ensureKeystrokeLabels(font, mc.options, cfg, extraCount);
        int mask = ksVisibilityMask(cfg, extraCount);
        int pressedSlot = firstVisibleKeystrokeSlot(cfg, extraCount);
        int h = keystrokesHeight(cfg, extraCount);

        float desiredScale = 1f;
        var mgr = AuroraClient.modules();
        var mod = mgr == null ? null : mgr.get(KeystrokesModule.ID);
        if (mod != null) desiredScale = Math.clamp(mod.scale, HudModule.MIN_SCALE, HudModule.MAX_SCALE);

        int accent = cfg.keystrokesAccentColor == 0
                ? ThemeManager.color(ThemeToken.ACCENT) : cfg.keystrokesAccentColor;
        int labelColor = cfg.keystrokesTextColor == null
                ? ThemeManager.color(ThemeToken.ON_SURFACE) : cfg.keystrokesTextColor;
        int idle = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.SURFACE), 0xEE);
        float bgAlpha = (float) Math.clamp(cfg.keystrokesBgOpacity, 0.0, 1.0);
        boolean keycap = cfg.keystrokesKeyStyle == AuroraConfig.KeystrokesKeyStyle.KEYCAP;

        ksScale = fitScale(KS_WIDTH, h, 5, stageW, stageH, desiredScale);
        ksX = stageX + (stageW - KS_WIDTH * ksScale) * .5f;
        ksY = stageY + (stageH - h * ksScale) * .5f;
        beginCentered(g, KS_WIDTH, h, 5, stageX, stageY, stageW, stageH, desiredScale);
        try {
            HudBackgrounds.draw(g, 0, 0, KS_WIDTH, h, cfg.keystrokesBgMode, cfg.keystrokesBgColor, bgAlpha);
            int cy = 0;

            if (cfg.keystrokesShowMovement) {
                drawKeystrokeKey(g, font, KS_CELL + KS_GAP, cy, KS_CELL, KS_CELL,
                        KS_SLOT_W, pressedSlot, mask, keycap, idle, accent, labelColor);
                cy += KS_CELL + KS_GAP;
                drawKeystrokeKey(g, font, 0, cy, KS_CELL, KS_CELL,
                        KS_SLOT_A, pressedSlot, mask, keycap, idle, accent, labelColor);
                drawKeystrokeKey(g, font, KS_CELL + KS_GAP, cy, KS_CELL, KS_CELL,
                        KS_SLOT_S, pressedSlot, mask, keycap, idle, accent, labelColor);
                drawKeystrokeKey(g, font, (KS_CELL + KS_GAP) * 2, cy, KS_CELL, KS_CELL,
                        KS_SLOT_D, pressedSlot, mask, keycap, idle, accent, labelColor);
                cy += KS_CELL + KS_GAP;
            }

            if (cfg.keystrokesShowMouse) {
                int mouseH = ksMouseHeight(cfg);
                if (cfg.keystrokesShowMiddleMouse) {
                    drawKeystrokeKey(g, font, 0, cy, KS_CELL, mouseH,
                            KS_SLOT_LMB, pressedSlot, mask, keycap, idle, accent, labelColor);
                    drawKeystrokeKey(g, font, KS_CELL + KS_GAP, cy, KS_CELL, mouseH,
                            KS_SLOT_MMB, pressedSlot, mask, keycap, idle, accent, labelColor);
                    drawKeystrokeKey(g, font, (KS_CELL + KS_GAP) * 2, cy, KS_CELL, mouseH,
                            KS_SLOT_RMB, pressedSlot, mask, keycap, idle, accent, labelColor);
                } else {
                    int side = (KS_WIDTH - KS_GAP) / 2;
                    drawKeystrokeKey(g, font, 0, cy, side, mouseH,
                            KS_SLOT_LMB, pressedSlot, mask, keycap, idle, accent, labelColor);
                    drawKeystrokeKey(g, font, side + KS_GAP, cy, KS_WIDTH - side - KS_GAP, mouseH,
                            KS_SLOT_RMB, pressedSlot, mask, keycap, idle, accent, labelColor);
                }
                cy += mouseH + KS_GAP;
            }

            if (cfg.keystrokesShowCps && !cfg.keystrokesShowMouse) {
                Component cpsComp = ksComponent(KS_SLOTS, KS_SAMPLE_CPS_LINE);
                if (keycap) {
                    keycaps().draw(g, 0, cy, KS_WIDTH, KS_CPS_H, 0f, 0f, idle, accent);
                    drawKeystrokeLegend(g, font, cpsComp, KeycapProfile.topX(KS_WIDTH),
                            cy + KeycapProfile.topY(KS_CPS_H, 0f),
                            KeycapProfile.topWidth(KS_WIDTH), KeycapProfile.topHeight(KS_CPS_H),
                            ksFitScale(KeycapProfile.topWidth(KS_WIDTH), font.width(cpsComp), true), labelColor);
                } else {
                    g.fill(0, cy, KS_WIDTH, cy + KS_CPS_H, idle);
                    drawKeystrokeLegend(g, font, cpsComp, 0, cy, KS_WIDTH, KS_CPS_H,
                            ksFitScale(KS_WIDTH, font.width(cpsComp), false), labelColor);
                }
                cy += KS_CPS_H + KS_GAP;
            }

            if (cfg.keystrokesShowSpacebar) {
                drawKeystrokeKey(g, font, 0, cy, KS_WIDTH, KS_SPACE_H,
                        KS_SLOT_SPACE, pressedSlot, mask, keycap, idle, accent, labelColor);
                cy += KS_SPACE_H + KS_GAP;
            }

            if (cfg.keystrokesShowExtra) {
                int side = (KS_WIDTH - KS_GAP) / 2;
                drawKeystrokeKey(g, font, 0, cy, side, KS_CELL,
                        KS_SLOT_SNEAK, pressedSlot, mask, keycap, idle, accent, labelColor);
                drawKeystrokeKey(g, font, side + KS_GAP, cy, KS_WIDTH - side - KS_GAP, KS_CELL,
                        KS_SLOT_SPRINT, pressedSlot, mask, keycap, idle, accent, labelColor);
                cy += KS_CELL + KS_GAP;
            }

            int exRows = (extraCount + KS_EXTRA_COLS - 1) / KS_EXTRA_COLS;
            for (int r = 0; r < exRows; r++) {
                for (int c = 0; c < KS_EXTRA_COLS; c++) {
                    int i = r * KS_EXTRA_COLS + c;
                    if (i >= extraCount) break;
                    drawKeystrokeKey(g, font, c * (KS_CELL + KS_GAP), cy, KS_CELL, KS_CELL,
                            KS_SLOT_EXTRA0 + i, pressedSlot, mask, keycap, idle, accent, labelColor);
                }
                cy += KS_CELL + KS_GAP;
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    private float ksX, ksY, ksScale;

    /** Use the same fitted preview geometry as the renderer, including compact mouse rows. */
    boolean toggleKeyGroup(double mouseX, double mouseY) {
        if (kind != Kind.KEYSTROKES || ksScale <= 0) return false;
        double x = (mouseX - ksX) / ksScale, y = (mouseY - ksY) / ksScale;
        if (x < 0 || x >= KS_WIDTH || y < 0) return false;
        var cfg = AuroraConfig.get();
        if (cfg.keystrokesShowMovement) {
            if (y < KS_CELL && (x < KS_CELL + KS_GAP || x >= 2 * KS_CELL + KS_GAP)) return false;
            if (y < KS_CELL * 2 + KS_GAP) {
                cfg.keystrokesShowMovement = false;
                AuroraConfig.save();
                return true;
            }
            y -= 2 * (KS_CELL + KS_GAP);
        }
        if (cfg.keystrokesShowMouse) {
            if (y < ksMouseHeight(cfg)) {
                if (y >= KS_CELL) cfg.keystrokesShowCps = false;
                else if (cfg.keystrokesShowMiddleMouse && x >= KS_CELL + KS_GAP && x < KS_CELL * 2 + KS_GAP)
                    cfg.keystrokesShowMiddleMouse = false;
                else cfg.keystrokesShowMouse = false;
                AuroraConfig.save();
                return true;
            }
            y -= ksMouseHeight(cfg) + KS_GAP;
        } else if (cfg.keystrokesShowCps) {
            if (y < KS_CPS_H) {
                cfg.keystrokesShowCps = false;
                AuroraConfig.save();
                return true;
            }
            y -= KS_CPS_H + KS_GAP;
        }
        if (cfg.keystrokesShowSpacebar && y < KS_SPACE_H) cfg.keystrokesShowSpacebar = false;
        else if (cfg.keystrokesShowExtra && y - (cfg.keystrokesShowSpacebar ? KS_SPACE_H + KS_GAP : 0) < KS_CELL)
            cfg.keystrokesShowExtra = false;
        else return false;
        AuroraConfig.save();
        return true;
    }

    private static int ksMouseHeight(AuroraConfig cfg) {
        return KS_CELL + (cfg.keystrokesShowCps ? 10 : 0);
    }

    private static int keystrokesHeight(AuroraConfig cfg, int extraCount) {
        int h = 0, rows = 0;
        if (cfg.keystrokesShowMovement) { h += KS_CELL * 2; rows += 2; }
        if (cfg.keystrokesShowMouse) { h += ksMouseHeight(cfg); rows += 1; }
        if (cfg.keystrokesShowCps && !cfg.keystrokesShowMouse) { h += KS_CPS_H; rows += 1; }
        if (cfg.keystrokesShowSpacebar) { h += KS_SPACE_H; rows += 1; }
        if (cfg.keystrokesShowExtra) { h += KS_CELL; rows += 1; }
        if (extraCount > 0) {
            int r = (extraCount + KS_EXTRA_COLS - 1) / KS_EXTRA_COLS;
            h += r * KS_CELL;
            rows += r;
        }
        return rows == 0 ? KS_CELL : h + (rows - 1) * KS_GAP;
    }

    private static int firstVisibleKeystrokeSlot(AuroraConfig cfg, int extraCount) {
        if (cfg.keystrokesShowMovement) return KS_SLOT_W;
        if (cfg.keystrokesShowMouse) return KS_SLOT_LMB;
        if (cfg.keystrokesShowSpacebar) return KS_SLOT_SPACE;
        if (cfg.keystrokesShowExtra) return KS_SLOT_SNEAK;
        if (extraCount > 0) return KS_SLOT_EXTRA0;
        return -1;
    }

    private static int ksVisibilityMask(AuroraConfig cfg, int extraCount) {
        int mask = 0;
        if (cfg.keystrokesShowMovement) mask |= 0x0F;
        if (cfg.keystrokesShowMouse) {
            mask |= (1 << KS_SLOT_LMB) | (1 << KS_SLOT_RMB);
            if (cfg.keystrokesShowMiddleMouse) mask |= 1 << KS_SLOT_MMB;
        }
        if (cfg.keystrokesShowSpacebar) mask |= 1 << KS_SLOT_SPACE;
        if (cfg.keystrokesShowExtra) mask |= (1 << KS_SLOT_SNEAK) | (1 << KS_SLOT_SPRINT);
        for (int i = 0; i < extraCount; i++) mask |= 1 << (KS_SLOT_EXTRA0 + i);
        return mask;
    }

    private void drawKeystrokeKey(GuiGraphicsExtractor ctx, Font font, int x, int y, int w, int h,
                                  int slot, int pressedSlot, int mask, boolean keycap,
                                  int idle, int accent, int labelColor) {
        float t = slot == pressedSlot ? 1f : 0f;
        float ax, ay, aw, ah;
        if (keycap) {
            keycaps().draw(ctx, x, y, w, h, 0f, t, idle, accent);
            ax = x + KeycapProfile.topX(w);
            ay = y + KeycapProfile.topY(h, t);
            aw = KeycapProfile.topWidth(w);
            ah = KeycapProfile.topHeight(h);
        } else {
            int cap = idle | 0xFF000000;
            int fill = t > 0f ? blendArgb(cap, accent | 0xFF000000, 0.85f) : cap;
            ctx.fill(x, y, x + w, y + h, fill);
            ax = x; ay = y; aw = w; ah = h;
        }
        boolean mouseWithCps = slot >= KS_SLOT_LMB && slot <= KS_SLOT_RMB && h > KS_CELL;
        float labelH = mouseWithCps ? Math.max(1f, ah - KS_CPS_LINE) : ah;
        String label = ksLabels[slot];
        if (label != null && !label.isEmpty() && ksLabelWidths[slot] > 0) {
            drawKeystrokeLegend(ctx, font, ksComponent(slot, label), ax, ay, aw, labelH,
                    ksLegendScale(slot, aw, mask, keycap), labelColor);
        }
        if (mouseWithCps && slot != KS_SLOT_MMB) {
            boolean left = slot == KS_SLOT_LMB;
            Component cps = ksComponent(KS_SLOTS + 1 + (left ? 0 : 1), left ? KS_SAMPLE_L_CPS : KS_SAMPLE_R_CPS);
            drawKeystrokeLegend(ctx, font, cps, ax, ay + labelH, aw, Math.min(KS_CPS_LINE, ah),
                    Math.min(KS_CPS_SCALE, ksFitScale(aw, font.width(cps), keycap)), labelColor);
        }
    }

    private float ksLegendScale(int slot, float areaW, int mask, boolean keycap) {
        int from, to;
        if (slot <= KS_SLOT_D) { from = KS_SLOT_W; to = KS_SLOT_D; }
        else if (slot <= KS_SLOT_RMB) { from = KS_SLOT_LMB; to = KS_SLOT_RMB; }
        else if (slot == KS_SLOT_SPACE) { from = to = KS_SLOT_SPACE; }
        else if (slot <= KS_SLOT_SPRINT) { from = KS_SLOT_SNEAK; to = KS_SLOT_SPRINT; }
        else { from = KS_SLOT_EXTRA0; to = KS_SLOTS - 1; }
        int widest = 0;
        for (int s = from; s <= to; s++) {
            if ((mask & (1 << s)) != 0 || s == slot) widest = Math.max(widest, ksLabelWidths[s]);
        }
        return ksFitScale(areaW, widest, keycap);
    }

    private static float ksFitScale(float areaW, int advance, boolean keycap) {
        float pad = keycap ? KS_KEYCAP_LEGEND_PAD : KS_LEGEND_PAD;
        return advance <= 0 ? 1f : Math.min(1f, (areaW - 2f * pad) / advance);
    }

    private static float ksQuantize(float scale, float density) {
        float snapped = (float) Math.floor(scale * density + 1e-4f) / density;
        return snapped >= scale * 0.85f ? snapped : scale;
    }

    private static void drawKeystrokeLegend(GuiGraphicsExtractor ctx, Font font, Component text,
                                            float x, float y, float w, float h, float scale, int color) {
        if (w <= 0 || h <= 0) return;
        Style style = text.getStyle();
        boolean sdf = SdfTextSupport.isSdfStyle(style);
        float density = sdf ? 1f : MapMarkers.density(ctx);
        if (!sdf) scale = ksQuantize(scale, density);
        var ink = AuroraFontRenderer.ink(font, style.isEmpty() ? null : style);
        float tx = x + w / 2f - scale * AuroraFontRenderer.inkMid(font, text);
        float ty = y + h / 2f - scale * ink.center();
        if (!sdf) {
            tx = Math.round(tx * density) / density;
            ty = Math.round(ty * density) / density;
        }
        ctx.pose().pushMatrix();
        try {
            ctx.pose().translate(tx, ty);
            if (scale != 1f) ctx.pose().scale(scale, scale);
            HudTextPainter.draw(ctx, font, text, 0, 0, color);
        } finally {
            ctx.pose().popMatrix();
        }
    }

    private Component ksComponent(int slot, String value) {
        Style active = AuroraFontRenderer.getActiveStyle();
        if (!Objects.equals(ksComponentStyle, active)) {
            Arrays.fill(ksComponents, null);
            ksComponentStyle = active;
        }
        if (ksComponents[slot] == null || !value.equals(ksComponentValues[slot])) {
            ksComponentValues[slot] = value;
            var c = Component.literal(value);
            ksComponents[slot] = active == null ? c : c.withStyle(active);
        }
        return ksComponents[slot];
    }

    private void ensureKeystrokeLabels(Font font, Options opts, AuroraConfig cfg, int extraCount) {
        int styleKey = AuroraFontRenderer.styleKey();
        int extraFp = extraKeysFingerprint(cfg.keystrokesExtraKeys, extraCount);
        long now = System.currentTimeMillis();
        if (styleKey == ksLabelStyleKey && extraFp == ksExtraFp
                && ksLabelStampMs != 0L && now - ksLabelStampMs < 2000L) return;
        ksLabelStyleKey = styleKey;
        ksExtraFp = extraFp;
        ksLabelStampMs = now;

        putKsLabel(font, KS_SLOT_W, bindLabel(opts == null ? null : opts.keyUp, "W"));
        putKsLabel(font, KS_SLOT_A, bindLabel(opts == null ? null : opts.keyLeft, "A"));
        putKsLabel(font, KS_SLOT_S, bindLabel(opts == null ? null : opts.keyDown, "S"));
        putKsLabel(font, KS_SLOT_D, bindLabel(opts == null ? null : opts.keyRight, "D"));
        putKsLabel(font, KS_SLOT_LMB, "LMB");
        putKsLabel(font, KS_SLOT_MMB, "MMB");
        putKsLabel(font, KS_SLOT_RMB, "RMB");
        putKsLabel(font, KS_SLOT_SPACE, bindLabel(opts == null ? null : opts.keyJump, "SPACE"));
        putKsLabel(font, KS_SLOT_SNEAK, bindLabel(opts == null ? null : opts.keyShift, "SHIFT"));
        putKsLabel(font, KS_SLOT_SPRINT, bindLabel(opts == null ? null : opts.keySprint, "CTRL"));

        List<Integer> extra = cfg.keystrokesExtraKeys;
        for (int i = 0; i < KS_MAX_EXTRA; i++) {
            String s = "";
            if (i < extraCount && extra != null) {
                Integer boxed = extra.get(i);
                int code = boxed == null ? AuroraKey.UNBOUND : boxed;
                if (code != AuroraKey.UNBOUND) s = rawKeyName(code);
            }
            putKsLabel(font, KS_SLOT_EXTRA0 + i, s);
        }
    }

    private void putKsLabel(Font font, int slot, String text) {
        ksLabels[slot] = text;
        ksLabelWidths[slot] = text.isEmpty() ? 0 : font.width(ksComponent(slot, text));
    }

    private static int extraKeysFingerprint(List<Integer> extra, int count) {
        int h = count;
        if (extra != null) {
            for (int i = 0; i < count; i++) {
                Integer v = extra.get(i);
                h = 31 * h + (v == null ? -1 : v);
            }
        }
        return h;
    }

    private static String bindLabel(KeyMapping km, String fallback) {
        try {
            if (km != null) {
                InputConstants.Key key = NativeFabric.getBoundKeyOf(km);
                if (key != null && !key.equals(InputConstants.UNKNOWN)) {
                    String s = key.getDisplayName().getString();
                    if (s != null) {
                        s = shortKeyName(s);
                        if (!s.isEmpty()) return s;
                    }
                }
            }
        } catch (Exception ignored) {}
        return fallback;
    }

    private static String rawKeyName(int storedKey) {
        try {
            String s = NativeKeyboard.key(storedKey).getDisplayName().getString();
            if (s != null && !(s = shortKeyName(s)).isEmpty()) return s;
        } catch (Exception ignored) {}
        return "?" + storedKey;
    }

    private static String shortKeyName(String name) {
        String s = name.trim();
        if (s.startsWith("Left ")) s = s.substring(5);
        else if (s.startsWith("Right ")) s = s.substring(6);
        s = switch (s) {
            case "Control" -> "Ctrl";
            case "Escape" -> "Esc";
            case "Backspace" -> "Bksp";
            case "Caps Lock" -> "Caps";
            case "Page Up" -> "PgUp";
            case "Page Down" -> "PgDn";
            case "Delete" -> "Del";
            case "Insert" -> "Ins";
            default -> s;
        };
        return s.length() > 8 ? s.substring(0, 8) : s;
    }

    private static int blendArgb(int from, int to, float t) {
        int a1 = (from >>> 24) & 0xFF, r1 = (from >>> 16) & 0xFF, g1 = (from >>> 8) & 0xFF, b1 = from & 0xFF;
        int a2 = (to >>> 24) & 0xFF, r2 = (to >>> 16) & 0xFF, g2 = (to >>> 8) & 0xFF, b2 = to & 0xFF;
        int a = a1 + Math.round((a2 - a1) * t);
        int r = r1 + Math.round((r2 - r1) * t);
        int g = g1 + Math.round((g2 - g1) * t);
        int b = b1 + Math.round((b2 - b1) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    // ---- 6. Sprint & Sneak ----

    private String renderToggleSprint(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                                      int stageX, int stageY, int stageW, int stageH) {
        var mode = cfg.toggleSprintSneakDisplayMode == null
                ? AuroraConfig.ToggleSprintDisplayMode.BOTH : cfg.toggleSprintSneakDisplayMode;
        Integer override = cfg.toggleSprintSneakTextColor;
        int labelCol = override == null ? 0xFFFFFFFF : override;
        int onCol = override == null ? HudStatus.ON : override;
        int offCol = override == null ? HudStatus.OFF : override;

        if (mode == AuroraConfig.ToggleSprintDisplayMode.BRACKETED_TEXT) {
            String text = "[Sprint]";
            int w = font.width(text) + 4;
            int h = font.lineHeight + 2;
            beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
            try {
                HudBackgrounds.draw(g, 0, 0, w, h, cfg.sprintHudBgMode, cfg.sprintHudBgColor, 1f);
                HudTextPainter.draw(g, font, text, 0, 0, onCol);
            } finally {
                g.pose().popMatrix();
            }
            return null;
        }

        int sprintLabelW = font.width("Sprint: ");
        int sneakLabelW = font.width("Sneak: ");
        int onW = font.width("ON");
        int offW = font.width("OFF");

        if (mode == AuroraConfig.ToggleSprintDisplayMode.INDIVIDUAL) {
            int w1 = sprintLabelW + onW + 4;
            int w2 = sneakLabelW + offW + 4;
            int gap = 16;
            int totalW = w1 + gap + w2;
            int h = font.lineHeight + 2;
            beginCentered(g, totalW, h, 4, stageX, stageY, stageW, stageH, 1f);
            try {
                HudBackgrounds.draw(g, 0, 0, w1, h, cfg.sprintHudBgMode, cfg.sprintHudBgColor, 1f);
                HudTextPainter.draw(g, font, "Sprint: ", 0, 0, labelCol);
                HudTextPainter.draw(g, font, "ON", sprintLabelW, 0, onCol);

                int x2 = w1 + gap;
                HudBackgrounds.draw(g, x2, 0, w2, h, cfg.sprintHudBgMode, cfg.sprintHudBgColor, 1f);
                HudTextPainter.draw(g, font, "Sneak: ", x2, 0, labelCol);
                HudTextPainter.draw(g, font, "OFF", x2 + sneakLabelW, 0, offCol);
            } finally {
                g.pose().popMatrix();
            }
            return null;
        }

        int w = Math.max(sprintLabelW + onW, sneakLabelW + offW) + 4;
        int h = font.lineHeight * 2 + 4;
        int row2Y = font.lineHeight + 2;
        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            HudBackgrounds.draw(g, 0, 0, w, h, cfg.sprintHudBgMode, cfg.sprintHudBgColor, 1f);
            HudTextPainter.draw(g, font, "Sprint: ", 0, 0, labelCol);
            HudTextPainter.draw(g, font, "ON", sprintLabelW, 0, onCol);
            HudTextPainter.draw(g, font, "Sneak: ", 0, row2Y, labelCol);
            HudTextPainter.draw(g, font, "OFF", sneakLabelW, row2Y, offCol);
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    // ---- 7. Totem Pop Counter ----

    private String renderTotemPop(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                                  int stageX, int stageY, int stageW, int stageH) {
        int count = cfg.totemShowOthers ? 1 + Math.clamp(cfg.totemTopOthers, 1, TOTEM_SAMPLE_LINES.length - 1) : 1;
        int maxW = 40;
        for (int i = 0; i < count; i++) {
            maxW = Math.max(maxW, font.width(TOTEM_SAMPLE_LINES[i]));
        }
        int lh = font.lineHeight + 1;
        int w = maxW;
        int h = count * lh;
        int color = HudText.color(cfg.totemPopTextColor, cfg.hudColor);
        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            HudBackgrounds.draw(g, 0, 0, w, h, cfg.totemPopBgMode, cfg.totemPopBgColor, 1f);
            for (int i = 0; i < count; i++) {
                HudTextPainter.draw(g, font, TOTEM_SAMPLE_LINES[i], 0, i * lh, color);
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    // ---- 8. Armor HUD ----

    private String renderArmor(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                               int stageX, int stageY, int stageW, int stageH) {
        Gear[] all = GEAR;
        int n = 0;
        for (int i = 0; i < 4; i++) armorScratch[n++] = all[i];
        if (cfg.armorHudShowMainHand) armorScratch[n++] = all[4];
        if (cfg.armorHudShowOffHand) armorScratch[n++] = all[5];

        var fmt = cfg.armorDurabilityFormat == null
                ? AuroraConfig.ArmorDurabilityFormat.REMAINING : cfg.armorDurabilityFormat;
        boolean hasText = fmt != AuroraConfig.ArmorDurabilityFormat.NONE;
        boolean vanilla = cfg.armorHudBgMode == AuroraConfig.HudBackground.VANILLA;
        boolean horizontal = cfg.armorHorizontal;
        boolean drawBars = cfg.armorShowDurabilityBars;
        int textColor = HudText.color(cfg.armorHudTextColor, cfg.hudColor);

        int maxText = 0;
        for (int i = 0; i < n; i++) {
            String t = armorScratch[i].durability(fmt);
            armorTextScratch[i] = t;
            if (!t.isEmpty()) maxText = Math.max(maxText, font.width(t));
        }

        int w, h;
        if (vanilla) {
            if (horizontal) {
                w = n * HudBackgrounds.CELL_PITCH + 2;
                h = (hasText && maxText > 0 ? font.lineHeight + ARMOR_TEXT_GAP : 0) + HudBackgrounds.CELL_PITCH + 2;
            } else {
                w = HudBackgrounds.CELL_PITCH + 2 + (maxText > 0 ? ARMOR_TEXT_GAP + maxText : 0);
                h = n * HudBackgrounds.CELL_PITCH + 2;
            }
        } else if (horizontal) {
            w = n * ARMOR_ICON + (n - 1) * ARMOR_COL_GAP;
            h = ARMOR_ICON + (hasText && maxText > 0 ? ARMOR_TEXT_GAP + font.lineHeight : 0);
        } else {
            w = ARMOR_ICON + (maxText > 0 ? ARMOR_TEXT_GAP + Math.max(maxText, 30) : 0);
            h = ARMOR_ROW_H * n;
        }

        int count = n;
        int finalMaxText = maxText;
        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            if (vanilla) {
                if (horizontal) {
                    int textSpace = hasText && finalMaxText > 0 ? font.lineHeight + ARMOR_TEXT_GAP : 0;
                    HudBackgrounds.hotbarStrip(g, 0, textSpace, count, 1f, 1f);
                    for (int i = 0; i < count; i++) {
                        Gear stack = armorScratch[i];
                        int iconX = 3 + i * HudBackgrounds.CELL_PITCH;
                        icon(g, stack.texture, iconX, textSpace + 3);
                        if (drawBars) drawDurabilityBar(g, stack, iconX + 2, textSpace + 16);
                        if (!armorTextScratch[i].isEmpty()) {
                            drawFittedArmorText(g, font, armorTextScratch[i],
                                    iconX + ARMOR_ICON / 2f, 0, HudBackgrounds.CELL_PITCH - 3, textColor);
                        }
                    }
                } else {
                    HudBackgrounds.hotbarVerticalStrip(g, 0, 0, count, 1f);
                    for (int i = 0; i < count; i++) {
                        Gear stack = armorScratch[i];
                        int rowY = i * HudBackgrounds.CELL_PITCH;
                        icon(g, stack.texture, 3, rowY + 3);
                        if (drawBars) drawDurabilityBar(g, stack, 5, rowY + 16);
                        if (!armorTextScratch[i].isEmpty()) {
                            int tx = HudBackgrounds.CELL_PITCH + 2 + ARMOR_TEXT_GAP;
                            int ty = rowY + (HudBackgrounds.CELL_PITCH + 2 - font.lineHeight) / 2;
                            HudTextPainter.draw(g, font, armorTextScratch[i], tx, ty, textColor);
                        }
                    }
                }
            } else {
                HudBackgrounds.draw(g, 0, 0, w, h, cfg.armorHudBgMode, cfg.armorHudBgColor, 1f);
                if (horizontal) {
                    int textSpace = hasText && finalMaxText > 0 ? font.lineHeight + ARMOR_TEXT_GAP : 0;
                    for (int i = 0; i < count; i++) {
                        Gear stack = armorScratch[i];
                        int iconX = i * ARMOR_PLAIN_PITCH;
                        icon(g, stack.texture, iconX, textSpace);
                        if (!armorTextScratch[i].isEmpty()) {
                            drawFittedArmorText(g, font, armorTextScratch[i],
                                    iconX + ARMOR_ICON / 2f, 0, ARMOR_PLAIN_PITCH - 2, textColor);
                        }
                        if (drawBars) drawDurabilityBar(g, stack, iconX + 2, textSpace + 13);
                    }
                } else {
                    for (int i = 0; i < count; i++) {
                        Gear stack = armorScratch[i];
                        int rowY = i * ARMOR_ROW_H;
                        int iconY = rowY + (ARMOR_ROW_H - ARMOR_ICON) / 2;
                        icon(g, stack.texture, 0, iconY);
                        if (!armorTextScratch[i].isEmpty()) {
                            int ty = rowY + (ARMOR_ROW_H - font.lineHeight) / 2;
                            HudTextPainter.draw(g, font, armorTextScratch[i], ARMOR_ICON + ARMOR_TEXT_GAP, ty, textColor);
                        }
                        if (drawBars) drawDurabilityBar(g, stack, 2, iconY + 13);
                    }
                }
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    private static void drawFittedArmorText(GuiGraphicsExtractor ctx, Font font, String text,
                                            float centerX, int y, int maxW, int color) {
        int tw = font.width(text);
        float s = tw > maxW ? Math.max(ARMOR_MIN_TEXT_SCALE, maxW / (float) tw) : 1f;
        boolean unit = s >= 0.999f;
        if (!unit) ctx.pose().pushMatrix();
        try {
            if (!unit) {
                ctx.pose().translate(centerX, y + font.lineHeight * (1f - s) / 2f);
                ctx.pose().scale(s, s);
            }
            HudTextPainter.draw(ctx, font, text, unit ? Math.round(centerX - tw / 2f) : Math.round(-tw / 2f),
                    unit ? y : 0, color);
        } finally {
            if (!unit) ctx.pose().popMatrix();
        }
    }

    private static void drawDurabilityBar(GuiGraphicsExtractor ctx, Gear gear, int x, int y) {
        float fraction = (float) gear.remaining / gear.max;
        int filled = Math.round(BAR_W * fraction);
        int rgb = Mth.hsvToRgb(fraction / 3f, 1f, 1f);
        ctx.fill(x, y, x + BAR_W, y + BAR_H, BAR_FRAME);
        if (filled > 0) ctx.fill(x, y, x + filled, y + 1, 0xFF000000 | (rgb & 0x00FFFFFF));
    }

    // ---- 9. Potion HUD ----

    private String renderPotion(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                                int stageX, int stageY, int stageW, int stageH) {
        boolean vanilla = cfg.potionBgMode == AuroraConfig.HudBackground.VANILLA;
        boolean condensed = vanilla && cfg.potionVanillaLayout == AuroraConfig.PotionVanillaLayout.CONDENSED;
        int perLine = Math.clamp(cfg.potionMaxPerLine, 1, 12);
        WrapGrid grid = WrapGrid.of(SAMPLE_EFFECTS.length, perLine);
        Integer override = cfg.potionHudTextColor;
        int textWhite = override == null ? 0xFFFFFFFF : override;
        int textGreen = override == null ? HudStatus.ON : override;

        if (condensed) {
            int w = grid.along() * POTION_CONTAINER_STEP - (POTION_CONTAINER_STEP - POTION_CONTAINER);
            int h = grid.lines() * POTION_CONTAINER_STEP - (POTION_CONTAINER_STEP - POTION_CONTAINER);
            beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
            try {
                for (int i = 0; i < SAMPLE_EFFECTS.length; i++) {
                    SampleEffect e = SAMPLE_EFFECTS[i];
                    int cx = grid.alongSlot(i, false) * POTION_CONTAINER_STEP;
                    int cy = grid.lineSlot(i, false) * POTION_CONTAINER_STEP;
                    g.blitSprite(NativePipelines.GUI_TEXTURED,
                            e.ambient ? EFFECT_CONTAINER_AMBIENT : EFFECT_CONTAINER,
                            cx, cy, POTION_CONTAINER, POTION_CONTAINER);
                    g.blitSprite(NativePipelines.GUI_TEXTURED, e.sprite,
                            cx + (POTION_CONTAINER - POTION_ICON) / 2,
                            cy + (POTION_CONTAINER - POTION_ICON) / 2,
                            POTION_ICON, POTION_ICON);
                    HudTextPainter.draw(g, font, e.condensed, cx + 2,
                            cy + POTION_CONTAINER - font.lineHeight, textWhite);
                }
            } finally {
                g.pose().popMatrix();
            }
            return null;
        }

        int iconW = vanilla ? POTION_CONTAINER : POTION_ICON;
        int rowH = vanilla ? POTION_CONTAINER : POTION_ROW_H;
        int rowStride = vanilla ? POTION_CONTAINER_STEP : POTION_ROW_H + POTION_ROW_GAP;
        int maxTextW = POTION_MIN_NAME_W;
        for (SampleEffect e : SAMPLE_EFFECTS) {
            maxTextW = Math.max(maxTextW, font.width(e.name));
            int tw = e.mins != null ? font.width(e.mins) + font.width(e.secs) : font.width(e.secs);
            maxTextW = Math.max(maxTextW, tw);
        }
        int colW = iconW + POTION_ICON_GAP + maxTextW + 4;
        int w = grid.lines() * colW + (grid.lines() - 1) * POTION_COL_GAP;
        int h = (grid.along() - 1) * rowStride + rowH;

        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            if (!vanilla) HudBackgrounds.draw(g, 0, 0, w, h, cfg.potionBgMode, cfg.potionBgColor, 1f);
            for (int i = 0; i < SAMPLE_EFFECTS.length; i++) {
                SampleEffect e = SAMPLE_EFFECTS[i];
                int colX = grid.lineSlot(i, false) * (colW + POTION_COL_GAP);
                int rowY = grid.alongSlot(i, false) * rowStride;
                if (vanilla) {
                    g.blitSprite(NativePipelines.GUI_TEXTURED,
                            e.ambient ? EFFECT_CONTAINER_AMBIENT : EFFECT_CONTAINER,
                            colX, rowY, POTION_CONTAINER, POTION_CONTAINER);
                }
                g.blitSprite(NativePipelines.GUI_TEXTURED, e.sprite,
                        colX + (iconW - POTION_ICON) / 2, rowY + (rowH - POTION_ICON) / 2,
                        POTION_ICON, POTION_ICON);
                int textX = colX + iconW + POTION_ICON_GAP;
                int line1Y = rowY + (rowH - (font.lineHeight * 2 + 1)) / 2;
                int line2Y = line1Y + font.lineHeight + 1;
                HudTextPainter.draw(g, font, e.name, textX, line1Y, textWhite);
                int tx = textX;
                if (e.mins != null) {
                    HudTextPainter.draw(g, font, e.mins, tx, line2Y, textGreen);
                    tx += font.width(e.mins);
                }
                HudTextPainter.draw(g, font, e.secs, tx, line2Y, textWhite);
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    // ---- 10. Inventory HUD ----

    private String renderInventory(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                                   int stageX, int stageY, int stageW, int stageH) {
        boolean showHotbar = cfg.inventoryHudShowHotbar;
        boolean compact = cfg.inventoryHudCompact;
        int totalSlots = InventoryHudLayout.slotCount(showHotbar);
        int nonEmpty = 0;
        for (Slot slot : INVENTORY) if (slot.position < totalSlots) nonEmpty++;
        int itemCount = nonEmpty;
        int w = InventoryHudLayout.gridWidth(compact, itemCount);
        int h = InventoryHudLayout.gridHeight(compact, itemCount, showHotbar);

        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            HudBackgrounds.draw(g, 0, 0, w, h, cfg.inventoryHudBgMode, cfg.inventoryHudBgColor, 1f);
            if (cfg.inventoryHudBgMode == AuroraConfig.HudBackground.SOLID) {
                drawInventoryGridLines(g, compact, itemCount, showHotbar);
            }
            for (int i = 0; i < itemCount; i++) {
                Slot slot = INVENTORY[i];
                int index = compact ? i : slot.position;
                int sx = InventoryHudLayout.slotX(index) + InventoryHudLayout.ICON_INSET;
                int sy = (compact ? InventoryHudLayout.compactSlotY(index) : InventoryHudLayout.fixedSlotY(index))
                        + InventoryHudLayout.ICON_INSET;
                icon(g, slot.texture, sx, sy);
                if (cfg.inventoryHudShowCounts && !slot.count.isEmpty())
                    g.text(font, slot.count, sx + 17 - font.width(slot.count), sy + 9, 0xffffffff, true);
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    private static void drawInventoryGridLines(GuiGraphicsExtractor ctx, boolean compact, int itemCount, boolean showHotbar) {
        int slot = InventoryHudLayout.SLOT_SIZE;
        if (compact) {
            int cols = InventoryHudLayout.compactCols(itemCount);
            int rows = InventoryHudLayout.compactRows(itemCount);
            int w = cols * slot, h = rows * slot;
            for (int c = 1; c < cols; c++) ctx.fill(c * slot, 0, c * slot + 1, h, INV_GRID_LINE);
            for (int r = 1; r < rows; r++) ctx.fill(0, r * slot, w, r * slot + 1, INV_GRID_LINE);
            return;
        }
        int w = InventoryHudLayout.COLUMNS * slot;
        int mainH = InventoryHudLayout.MAIN_ROWS * slot;
        for (int c = 1; c < InventoryHudLayout.COLUMNS; c++) ctx.fill(c * slot, 0, c * slot + 1, mainH, INV_GRID_LINE);
        for (int r = 1; r < InventoryHudLayout.MAIN_ROWS; r++) ctx.fill(0, r * slot, w, r * slot + 1, INV_GRID_LINE);
        if (showHotbar) {
            int sepY = mainH + InventoryHudLayout.HOTBAR_GAP / 2;
            ctx.fill(0, sepY, w, sepY + 1, INV_GRID_LINE);
            int hotbarY = mainH + InventoryHudLayout.HOTBAR_GAP;
            for (int c = 1; c < InventoryHudLayout.COLUMNS; c++) {
                ctx.fill(c * slot, hotbarY, c * slot + 1, hotbarY + slot, INV_GRID_LINE);
            }
        }
    }

    // ---- 11. Scoreboard HUD ----

    private String renderScoreboard(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                                    int stageX, int stageY, int stageW, int stageH) {
        int spacer = font.width(": ");
        int dataW = font.width("Scoreboard");
        for (int i = 0; i < SCOREBOARD_NAMES.length; i++) {
            dataW = Math.max(dataW, font.width(SCOREBOARD_NAMES[i]) + spacer + font.width(SCOREBOARD_SCORES[i]));
        }
        int w = dataW + 4;
        int h = 10 + SCOREBOARD_NAMES.length * 9;
        float desiredScale = HudControls.scoreboardPercent(cfg) / 100f;
        int textColor = cfg.scoreboardTextColor == null ? -1 : cfg.scoreboardTextColor;

        beginCentered(g, w, h, 4, stageX, stageY, stageW, stageH, desiredScale);
        try {
            HudBackgrounds.draw(g, 0, 0, w, h, cfg.scoreboardBackground, cfg.scoreboardBgColor, 1f);
            HudTextPainter.draw(g, font, "Scoreboard", (w - font.width("Scoreboard")) / 2, 0, textColor);
            for (int i = 0; i < SCOREBOARD_NAMES.length; i++) {
                int rowY = 10 + i * 9;
                HudTextPainter.draw(g, font, SCOREBOARD_NAMES[i], 2, rowY, i == 0 ? 0xffff5555 : i == 1 ? 0xff5555ff : textColor);
                String score = SCOREBOARD_SCORES[i];
                HudTextPainter.draw(g, font, score, w - 2 - font.width(score), rowY, 0xffff5555);
            }
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    // ---- 12. Health Indicators ----

    private String renderHealth(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                                int stageX, int stageY, int stageW, int stageH) {
        boolean heartsMode = cfg.playerHealthDisplayMode == AuroraConfig.HealthDisplayMode.HEARTS;
        int heartW = font.width("\u2764 ");
        int numW = font.width("16");
        int entityW = heartsMode ? (HEART_STEP * 9 + HEART_SIZE) : (heartW + numW + 4);
        int entityH = heartsMode ? HEART_SIZE : font.lineHeight + 2;

        String hudText = "19.47";
        int hudW = HEART_SIZE + 2 + font.width(hudText);
        int hudH = Math.max(HEART_SIZE, font.lineHeight);
        int hudColor = HudText.color(cfg.playerHealthHudTextColor, cfg.hudColor);

        int gap = 18;
        int first = Math.max(entityW, font.width("Above entities"));
        int second = Math.max(hudW, font.width("My health"));
        int totalW = first + gap + second;
        int totalH = Math.max(entityH, hudH);
        int offset = (first - entityW) / 2;
        beginCentered(g, totalW, totalH + font.lineHeight + 5, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            HudTextPainter.draw(g, font, "Above entities", (first - font.width("Above entities")) / 2, 0, -1);
            HudTextPainter.draw(g, font, "My health", first + gap + (second - font.width("My health")) / 2, 0, -1);
            g.pose().translate(offset, font.lineHeight + 5);
            int entityY = (totalH - entityH) / 2;
            if (heartsMode) {
                for (int i = 0; i < 10; i++) {
                    int hx = i * HEART_STEP;
                    g.blitSprite(NativePipelines.GUI_TEXTURED, HEART_CONTAINER, hx, entityY, HEART_SIZE, HEART_SIZE);
                    if (i < 8) {
                        g.blitSprite(NativePipelines.GUI_TEXTURED, HEART_FULL, hx, entityY, HEART_SIZE, HEART_SIZE);
                    }
                }
            } else {
                g.fill(0, entityY, entityW, entityY + entityH, 0x66000000);
                int ty = entityY + 1;
                HudTextPainter.draw(g, font, "\u2764 ", 2, ty, 0xFFFF5555);
                HudTextPainter.draw(g, font, "16", 2 + heartW, ty, 0xFFFFFFFF);
            }

            int hudX = first + gap + (second - hudW) / 2 - offset;
            int hudY = (totalH - hudH) / 2;
            HudBackgrounds.draw(g, hudX, hudY, hudW, hudH, cfg.playerHealthHudBgMode, cfg.playerHealthHudBgColor, 1f);
            g.blitSprite(NativePipelines.GUI_TEXTURED, HEART_FULL, hudX, hudY + (hudH - HEART_SIZE) / 2, HEART_SIZE, HEART_SIZE);
            HudTextPainter.draw(g, font, hudText, hudX + HEART_SIZE + 2, hudY + (hudH - font.lineHeight) / 2 + 1, hudColor);
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }

    // ---- 13. Alerts ----

    private String renderAlerts(GuiGraphicsExtractor g, Font font, AuroraConfig cfg,
                                int stageX, int stageY, int stageW, int stageH) {
        int pct = cfg.armorAlertThresholdPct;
        if (pct != lastArmorAlertPct) {
            lastArmorAlertPct = pct;
            cachedArmorAlertText = "Chestplate \u00B7 " + pct + "%";
        }
        int sec = cfg.effectExpiryThresholdSeconds;
        if (sec != lastEffectAlertSec) {
            lastEffectAlertSec = sec;
            cachedEffectAlertText = "Strength \u00B7 " + sec + "s";
        }

        int armorW = ARMOR_ICON + 4 + font.width(cachedArmorAlertText);
        int armorH = ARMOR_ROW_H;
        int potionW = POTION_ICON + POTION_ICON_GAP + font.width(cachedEffectAlertText);
        int potionH = POTION_ROW_H;
        int gap = 10;
        int totalW = Math.max(armorW, potionW);
        int totalH = armorH + gap + potionH;

        int armorColor = HudText.color(cfg.armorAlertTextColor, cfg.hudColor);
        int potionColor = HudText.color(cfg.effectExpiryTextColor, cfg.hudColor);

        beginCentered(g, totalW, totalH, 4, stageX, stageY, stageW, stageH, 1f);
        try {
            int ax = (totalW - armorW) / 2;
            HudBackgrounds.draw(g, ax, 0, armorW, armorH, cfg.armorAlertBgMode, cfg.armorAlertBgColor, 1f);
            icon(g, GEAR[1].texture, ax, (armorH - ARMOR_ICON) / 2);
            HudTextPainter.draw(g, font, cachedArmorAlertText, ax + ARMOR_ICON + 4,
                    (armorH - font.lineHeight) / 2, armorColor);

            int px = (totalW - potionW) / 2;
            int py = armorH + gap;
            HudBackgrounds.draw(g, px, py, potionW, potionH, cfg.effectExpiryBgMode, cfg.effectExpiryBgColor, 1f);
            g.blitSprite(NativePipelines.GUI_TEXTURED, ALERT_EFFECT_SPRITE, px, py + (potionH - POTION_ICON) / 2,
                    POTION_ICON, POTION_ICON);
            HudTextPainter.draw(g, font, cachedEffectAlertText, px + POTION_ICON + POTION_ICON_GAP,
                    py + (potionH - font.lineHeight) / 2, potionColor);
        } finally {
            g.pose().popMatrix();
        }
        return null;
    }
}
