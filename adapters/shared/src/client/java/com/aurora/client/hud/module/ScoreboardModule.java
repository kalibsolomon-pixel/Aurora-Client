package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.HudAnchor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Objects;

/**
 * Customizable replacement for the vanilla scoreboard sidebar, drawn
 * through the universal HUD module layer (position, scale, drag/resize,
 * lock and enable all come from {@link HudModule}).
 *
 * <p>Data pipeline: the per-adapter {@code ScoreboardSidebarMixin} resolves
 * the sidebar objective exactly as vanilla does (team-colored slot falling
 * back to {@code DisplaySlot.SIDEBAR}) in the same frame it would draw it,
 * hands it here via {@link #aurora$noteObjective}, and cancels vanilla's
 * draw. This module re-enters the cached objective through the module
 * manager's render path, so every sidebar is drawn exactly once and its
 * time counts toward the overhead budget like any other HUD module.
 *
 * <p>Row data is rebuilt at most once per tick (game-time + objective
 * identity stamp) into preallocated arrays — no per-frame allocations, no
 * streams in the render path, matching vanilla's ordering (score
 * descending, then owner case-insensitive) and its 15-row cap.
 *
 * <p>Size follows the live data (vanilla sidebar geometry), scaled by
 * {@code scoreboardScale}; position is the universal layout
 * (factory default MIDDLE_RIGHT, the closest static approximation of
 * vanilla's bottom-pinned-at-center placement).
 */
public final class ScoreboardModule extends HudModule {
    public static final String ID = "scoreboard";
    /** Same cap as vanilla's sidebar. */
    private static final int MAX_ROWS = 15;
    /** Vanilla's separator between a row name and its numeric score. */
    private static final String COLUMN_SPACER = ": ";

    /** Objective resolved by the adapter mixin for the current frame. */
    private Objective currentObjective;
    private Objective renderedObjective;
    private Object renderedLevel;
    private long renderStamp = Long.MIN_VALUE;
    private long renderedStyleKey = Long.MIN_VALUE;

    /**
     * Per-adapter F1 (hide HUD) check: 26.1 flags it on
     * {@code Options.hideGui}, 26.2/26.3 on {@code Hud.isHidden()}. Each
     * adapter's {@code AuroraClient} wires this once at startup; the default
     * reports never hidden.
     */
    public static volatile java.util.function.BooleanSupplier vanillaHudHidden = () -> false;

    private static final Comparator<PlayerScoreEntry> SCORE_ORDER =
            Comparator.comparingInt(PlayerScoreEntry::value).reversed()
                    .thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER);

    // Preallocated scratch: rebuilt per tick, read per frame.
    private final ArrayList<PlayerScoreEntry> scratchEntries = new ArrayList<>(16);
    private final Component[] names = new Component[MAX_ROWS];
    private final Component[] scores = new Component[MAX_ROWS];
    private final int[] scoreWidths = new int[MAX_ROWS];
    private final int[] nameWidths = new int[MAX_ROWS];
    private final String[] lastOwners = new String[MAX_ROWS];
    private final int[] lastValues = new int[MAX_ROWS];
    private final Component[] lastDisplays = new Component[MAX_ROWS];
    private final PlayerTeam[] lastTeams = new PlayerTeam[MAX_ROWS];
    private final Component[] lastPrefixes = new Component[MAX_ROWS];
    private final Component[] lastSuffixes = new Component[MAX_ROWS];
    private final Object[] lastTeamColors = new Object[MAX_ROWS];
    private final NumberFormat[] lastFormats = new NumberFormat[MAX_ROWS];
    private int lastCount = -1;
    private int rows;
    private Component title;
    private int titleWidth;
    private int nameColumnWidth;   // widest "name(: score)" cell, plus 4px padding
    private int spacerWidth;
    private long sampleStyleKey = Long.MIN_VALUE;
    private int cachedSampleWidth;
    private int cachedSampleTitleWidth;
    private final int[] cachedSampleScoreWidths = new int[3];

    /** Placeholders for the HUD editor when no sidebar objective is live. */
    private static final Component SAMPLE_TITLE = Component.literal("Scoreboard");
    private static final Component[] SAMPLE_NAMES = {
            Component.literal("Red Team"), Component.literal("Blue Team"), Component.literal("Spectators")
    };
    private static final String[] SAMPLE_SCORE_TEXTS = { "12", "7", "2" };

    public ScoreboardModule() {
        super(ID);
        resetLayoutToDefaults();
    }

    /** Per-adapter sidebar mixin: hand over the frame's sidebar objective (may be null). */
    public void aurora$noteObjective(Objective objective) {
        this.currentObjective = objective;
    }

    @Override public boolean isConfigEnabled() { return AuroraConfig.get().scoreboardEnabled; }

    @Override public void render(GuiGraphicsExtractor ctx, Minecraft client, int screenW, int screenH) {
        if (!enabled || !AuroraConfig.get().scoreboardEnabled) return;
        // Rebuild row metrics BEFORE super.render computes width/height and paints the universal
        // background so the box never lags a frame behind live scoreboard updates.
        boolean editor = com.aurora.client.adapter.NativeUi.screen(client) instanceof com.aurora.client.screen.HudEditorScreen;
        if (client.level != null && client.player != null) {
            aurora$rebuildIfNeeded(client);
        } else {
            currentObjective = null;
            rows = 0;
        }
        // No sidebar and no editor sample: skip sizing/background altogether.
        if (rows == 0 && !editor) return;
        super.render(ctx, client, screenW, screenH);
    }

    @Override public String featureRegistryId() { return ID; }

    @Override protected AuroraConfig.HudBackground backgroundMode() {
        // The universal background paints before renderContent: with no live
        // rows (and no editor sample) there is nothing to put it behind.
        Minecraft mc = Minecraft.getInstance();
        if (rows == 0 && !(com.aurora.client.adapter.NativeUi.screen(mc) instanceof com.aurora.client.screen.HudEditorScreen)) {
            return AuroraConfig.HudBackground.NONE;
        }
        return AuroraConfig.get().scoreboardBackground;
    }

    @Override protected int backgroundColor() { return AuroraConfig.get().scoreboardBgColor; }

    /** Base text color: vanilla's white unless set; a line's own formatting colors still apply. */
    private static int aurora$textColor() {
        Integer color = AuroraConfig.get().scoreboardTextColor;
        return color == null ? -1 : color;
    }

    /** Extra content scale on top of the universal layout scale. */
    private static float contentScale() {
        double raw = AuroraConfig.get().scoreboardScale;
        return (float) Math.min(Math.max(raw, HudModule.MIN_SCALE), HudModule.MAX_SCALE);
    }

    @Override public int getWidth() {
        return Math.round((dataWidth() + 4) * contentScale());
    }

    @Override public int getHeight() {
        return Math.round((dataHeight()) * contentScale());
    }

    /** Intrinsic content width (box without the 2px side paddings) at scale 1. */
    private int dataWidth() {
        if (rows == 0) return sampleWidth();
        return Math.max(titleWidth, nameColumnWidth);
    }

    private int dataHeight() {
        int displayRows = rows > 0 ? rows : SAMPLE_NAMES.length;
        return 10 + displayRows * 9;
    }

    private int sampleWidth() {
        long sk = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (sk == sampleStyleKey) return cachedSampleWidth;
        Minecraft mc = Minecraft.getInstance();
        int spacer = mc.font.width(COLUMN_SPACER);
        int tw = mc.font.width(SAMPLE_TITLE);
        cachedSampleTitleWidth = tw;
        int width = tw;
        for (int i = 0; i < SAMPLE_NAMES.length; i++) {
            int scoreWidth = mc.font.width(SAMPLE_SCORE_TEXTS[i]);
            cachedSampleScoreWidths[i] = scoreWidth;
            width = Math.max(width, mc.font.width(SAMPLE_NAMES[i]) + (scoreWidth > 0 ? spacer + scoreWidth : 0));
        }
        cachedSampleWidth = width;
        sampleStyleKey = sk;
        return width;
    }

    @Override public void resetLayoutToDefaults() {
        if (restoreReleaseLayout()) return;
        // Closest static approximation of vanilla's sidebar: right edge,
        // slightly above screen centre (vanilla pins the box's bottom at
        // centre + height/3, which no static offset reproduces for all
        // row counts).
        anchor = HudAnchor.MIDDLE_RIGHT; offsetX = -2; offsetY = -6;
        scale = 1; enabled = true; locked = false;
    }

    @Override protected void renderContent(GuiGraphicsExtractor g, Minecraft mc, int x, int y) {
        boolean editor = com.aurora.client.adapter.NativeUi.screen(mc) instanceof com.aurora.client.screen.HudEditorScreen;
        float s = contentScale();

        if (mc.level == null || mc.player == null) {
            // Leaving a world: drop the old world's rows, but still show the sample in the Title Screen HUD Editor.
            currentObjective = null;
            rows = 0;
            if (editor) {
                aurora$drawSampleContent(g, mc, x, y, s);
            }
            return;
        }
        if (vanillaHudHidden.getAsBoolean()) return; // F1 hides vanilla's sidebar too

        if (editor && currentObjective == null && rows == 0) {
            aurora$drawSampleContent(g, mc, x, y, s);
            return;
        }

        aurora$rebuildIfNeeded(mc);
        if (rows == 0) return; // nothing live: vanilla draws nothing either

        aurora$drawContent(g, mc, x, y, s);
    }

    private void aurora$drawContent(GuiGraphicsExtractor g, Minecraft mc, int x, int y, float s) {
        g.pose().pushMatrix();
        try {
            g.pose().translate(x, y);
            g.pose().scale(s, s);
            int contentWidth = dataWidth() + 4;
            int textColor = aurora$textColor();
            com.aurora.client.hud.HudTextPainter.draw(g, mc.font, title, (contentWidth - titleWidth) / 2, 0, textColor);
            for (int i = 0; i < rows; i++) {
                int rowY = 10 + i * 9;
                com.aurora.client.hud.HudTextPainter.draw(g, mc.font, names[i], 2, rowY, textColor);
                if (scoreWidths[i] > 0) {
                    com.aurora.client.hud.HudTextPainter.draw(g, mc.font, scores[i], contentWidth - 2 - scoreWidths[i], rowY, textColor);
                }
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    private void aurora$drawSampleContent(GuiGraphicsExtractor g, Minecraft mc, int x, int y, float s) {
        g.pose().pushMatrix();
        try {
            g.pose().translate(x, y);
            g.pose().scale(s, s);
            int contentWidth = sampleWidth() + 4;
            int textColor = aurora$textColor();
            com.aurora.client.hud.HudTextPainter.draw(g, mc.font, SAMPLE_TITLE, (contentWidth - cachedSampleTitleWidth) / 2, 0, textColor);
            for (int i = 0; i < SAMPLE_NAMES.length; i++) {
                int rowY = 10 + i * 9;
                com.aurora.client.hud.HudTextPainter.draw(g, mc.font, SAMPLE_NAMES[i], 2, rowY, textColor);
                com.aurora.client.hud.HudTextPainter.draw(g, mc.font, SAMPLE_SCORE_TEXTS[i],
                        contentWidth - 2 - cachedSampleScoreWidths[i], rowY, textColor);
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    /** Servers can give one row its own number format, which wins over the objective's. */
    static NumberFormat aurora$rowFormat(PlayerScoreEntry entry, NumberFormat objectiveFormat) {
        NumberFormat override = entry.numberFormatOverride();
        return override != null ? override : objectiveFormat;
    }

    /** Score text depends on the format as much as the value: many servers change only the format. */
    static boolean aurora$scoreUnchanged(int value, NumberFormat format, int lastValue, NumberFormat lastFormat) {
        return value == lastValue && format.equals(lastFormat);
    }

    /**
     * Rebuilds the row cache at most once per tick (or when the sidebar
     * objective changed), skipping Component formatting and font width work
     * for rows whose owner, value, display, team styling, and format match.
     */
    private void aurora$rebuildIfNeeded(Minecraft mc) {
        long stamp = mc.level.getGameTime();
        long sk = com.aurora.client.ui.util.AuroraFontRenderer.metricsKey();
        if (stamp == renderStamp && renderedObjective == currentObjective
                && renderedLevel == mc.level && renderedStyleKey == sk) return;
        boolean styleChanged = renderedStyleKey != sk;
        renderStamp = stamp;
        renderedObjective = currentObjective;
        renderedLevel = mc.level;
        renderedStyleKey = sk;

        if (currentObjective == null) {
            rows = 0; title = null; titleWidth = 0; nameColumnWidth = 0; lastCount = -1;
            return;
        }

        Scoreboard scoreboard = currentObjective.getScoreboard();
        NumberFormat format = currentObjective.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);

        scratchEntries.clear();
        for (PlayerScoreEntry entry : scoreboard.listPlayerScores(currentObjective)) {
            if (!entry.isHidden()) scratchEntries.add(entry);
        }
        scratchEntries.sort(SCORE_ORDER);

        if (styleChanged || spacerWidth == 0) this.spacerWidth = mc.font.width(COLUMN_SPACER);
        Component nextTitle = currentObjective.getDisplayName();
        if (styleChanged || !Objects.equals(nextTitle, this.title)) {
            this.title = nextTitle;
            this.titleWidth = mc.font.width(nextTitle);
        }

        int count = Math.min(scratchEntries.size(), MAX_ROWS);
        int biggest = this.titleWidth;
        for (int i = 0; i < count; i++) {
            PlayerScoreEntry entry = scratchEntries.get(i);
            String owner = entry.owner();
            int val = entry.value();
            Component disp = entry.display();
            PlayerTeam team = scoreboard.getPlayersTeam(owner);
            Component prefix = team != null ? team.getPlayerPrefix() : null;
            Component suffix = team != null ? team.getPlayerSuffix() : null;
            Object teamColor = team != null ? team.getColor() : null;

            boolean rowCached = !styleChanged && i < lastCount
                    && owner.equals(lastOwners[i])
                    && Objects.equals(disp, lastDisplays[i])
                    && team == lastTeams[i]
                    && Objects.equals(prefix, lastPrefixes[i])
                    && Objects.equals(suffix, lastSuffixes[i])
                    && Objects.equals(teamColor, lastTeamColors[i]);

            if (!rowCached) {
                lastOwners[i] = owner;
                lastDisplays[i] = disp;
                lastTeams[i] = team;
                lastPrefixes[i] = prefix;
                lastSuffixes[i] = suffix;
                lastTeamColors[i] = teamColor;
                Component name = PlayerTeam.formatNameForTeam(team, entry.ownerName());
                names[i] = name;
                nameWidths[i] = mc.font.width(name);
            }

            NumberFormat rowFormat = aurora$rowFormat(entry, format);
            boolean scoreCached = !styleChanged && i < lastCount && scores[i] != null
                    && aurora$scoreUnchanged(val, rowFormat, lastValues[i], lastFormats[i]);
            if (!scoreCached) {
                lastValues[i] = val;
                lastFormats[i] = rowFormat;
                Component score = entry.formatValue(format);
                scores[i] = score;
                scoreWidths[i] = mc.font.width(score);
            }

            int sw = scoreWidths[i];
            biggest = Math.max(biggest, nameWidths[i] + (sw > 0 ? spacerWidth + sw : 0));
        }
        scratchEntries.clear();
        this.lastCount = count;
        this.rows = count;
        this.nameColumnWidth = biggest;
    }
}
