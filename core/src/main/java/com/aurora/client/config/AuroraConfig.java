package com.aurora.client.config;

import com.aurora.client.hud.HudAnchor;
import com.aurora.client.worldmap.WaypointLabel;
import com.aurora.client.theme.ThemeDefinition;
import com.aurora.client.theme.ThemeMigrator;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Simple GSON-backed config. Persists to {@code config/aurora.json}.
 *
 * <p>Module positions live in {@link #moduleLayouts}, keyed by module id,
 * so adding or removing modules doesn't invalidate existing configs.
 */
public class AuroraConfig implements Cloneable {
    /** Field initializers supply schema fallbacks; the reviewed portable resource supplies release defaults. */
    public AuroraConfig() { ReleaseDefaults.apply(this); }

    /** Pulsar is optional; recording data stays outside profiles in phenomena/. */
    public boolean pulsarEnabled = false;
    public int pulsarKey = 14; // SDL physical K
    public dev.phenomena.config.Config pulsarSettings = new dev.phenomena.config.Config();

    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Logger LOGGER = LoggerFactory.getLogger("Aurora");

    private static Path configPath() { return ConfigDirectory.get().resolve("aurora.json"); }
    private static Path lastGoodPath() { return ConfigDirectory.get().resolve("aurora.json.last-good"); }

    private static AuroraConfig INSTANCE = new AuroraConfig();

    /**
     * True when the last {@link #load()} found an existing aurora.json on
     * disk (as opposed to a fresh install, which takes the {@code else}
     * branch and creates one). Read by {@code EffectExpiryMigrator} to
     * tell "config with prior data" (migrate the inclusion list so alert
     * behavior carries over) from "genuinely fresh config" (leave the
     * inclusion list empty — the new paradigm's default). The check lives
     * here because {@code load()} creates the file on fresh installs, so
     * a later existence probe would always say "existing".
     */
    private static boolean loadedFromExistingFile = false;
    private static boolean configWritesBlocked = false;
    /** Wall-clock millis of the last {@link #save()} snapshot; 0 before the first. */
    private static volatile long lastSaveMs = 0L;

    /** Whether the last {@link #load()} read a pre-existing config file. */
    public static boolean loadedFromDisk() { return loadedFromExistingFile; }

    /**
     * Dedicated single-thread executor for config persistence. Disk writes are
     * slow and unpredictable (antivirus scanning, slow HDDs, network drives),
     * so {@link #save()} never touches the filesystem on the calling thread.
     *
     * <p>This is critical: {@code save()} is called from the client tick thread
     * (e.g. the playtime autosave and every UI setting change). Blocking
     * that thread stalls keepalive packet processing on
     * {@code ClientPacketListener}, which is the direct cause of the
     * "seemingly random" multiplayer disconnects — the server stops receiving
     * keepalive responses within its timeout window and drops us.
     */
    private static final AtomicJsonWriter WRITER = new AtomicJsonWriter("Aurora-ConfigSave");

    /** Upper bound the shutdown flush may wait for the final config write. */
    public static final long SHUTDOWN_FLUSH_MS = 3000L;

    /**
     * Snapshot of factory defaults — built once at class init from a fresh
     * {@code new AuroraConfig()}, so every public field on this instance
     * carries the exact value that field's initializer produces. Used by
     * {@link #resetByPrefix(String)} as the source-of-truth for resets,
     * independent of any state the live {@code INSTANCE} may be carrying.
     */
    private static final AuroraConfig DEFAULTS = new AuroraConfig();

    /** Independent, deep copy of the effective release defaults, including machine initializers.
     * Call at row construction, never from a render/getter loop. */
    public static AuroraConfig defaults() {
        return GSON.fromJson(GSON.toJsonTree(DEFAULTS), AuroraConfig.class);
    }

    /** Shared immutable snapshot of factory defaults for internal read-only comparisons (no Gson copy). */
    static AuroraConfig defaultsReadOnly() {
        return DEFAULTS;
    }

    /**
     * Reset every {@code public}, non-static, non-final field on the live
     * config whose name starts with {@code camelCasePrefix} back to its
     * factory-default value. Used by the per-feature "Reset" affordances
     * in the Aurora UI; matching is by camelCase prefix so a feature id
     * like {@code free_look} cleanly resets {@code freeLook*}.
     *
     * <p>Silently ignores fields that fail to reflect (e.g. transient
     * collections that GSON skipped) — never throws to a caller.
     */
    public static void resetByPrefix(String camelCasePrefix) {
        if (camelCasePrefix == null || camelCasePrefix.isEmpty()) return;
        for (var field : AuroraConfig.class.getFields()) {
            int mod = field.getModifiers();
            if (java.lang.reflect.Modifier.isStatic(mod) || java.lang.reflect.Modifier.isFinal(mod)) continue;
            if (!field.getName().startsWith(camelCasePrefix)) continue;
            if (field.getName().equals("memoryStorageGiB") || field.getName().equals("memoryObsAutoPort")) continue;
            // Waypoint records and navigation are user data, not appearance defaults.
            if (field.getName().equals("waypointsByWorld") || field.getName().equals("waypointNavigationByWorld")) continue;
            try {
                Object def = field.get(DEFAULTS);
                // Object-valued fields must not alias the DEFAULTS snapshot
                // - hand the live config its own copy (ThemeDefinition, and
                // the mutable collections for the same reason: a shared
                // Set/Map would let later edits mutate the factory default).
                if (def != null && !field.getType().isPrimitive() && !field.getType().isEnum()) {
                    def = GSON.fromJson(GSON.toJsonTree(def, field.getGenericType()), field.getGenericType());
                }
                field.set(INSTANCE, def);
                // A reset replaces the player's value on purpose; whatever
                // FeatureHealth remembered for a held-off switch is stale.
                com.aurora.client.health.FeatureHealth.forget(field.getName());
            } catch (IllegalAccessException ignored) {}
        }
        com.aurora.client.health.FeatureHealth.enforce(INSTANCE);
    }

    /** Convenience: reset every prefix in the given list. */
    public static void resetByPrefixes(java.util.List<String> prefixes) {
        if (prefixes == null) return;
        for (String p : prefixes) resetByPrefix(p);
    }

    // ---- Profiles ----
    /**
     * Name of the profile currently applied to the live config. Managed by
     * {@link com.aurora.client.config.profile.ProfileManager}; persisted here
     * so the client resumes the same profile across restarts. This field is
     * excluded from profile snapshots (see
     * {@link com.aurora.client.config.profile.ProfileFieldSet}) to avoid the
     * circularity of a profile rewriting its own pointer.
     */
    public String activeProfile = "default";

    // Private persistence metadata, never a setting in a profile, reset or portable export.
    // Legacy files have no checkpoint and keep the profile-first startup rule.
    private String checkpointProfile;
    private long checkpointRevision;
    private transient boolean profileBound;

    public long checkpointRevision(String name) {
        return name.equals(activeProfile) && name.equals(checkpointProfile) ? checkpointRevision : 0;
    }

    public void bindProfile(String name, long revision) {
        profileBound = true;
        activeProfile = checkpointProfile = name;
        checkpointRevision = revision;
    }

    public long advanceCheckpoint() {
        return ++checkpointRevision;
    }

    /**
     * "Separate controls" on the Profiles screen (2026-11-12): when true,
     * each profile carries its own key bindings — Aurora's and the game's
     * own Controls — and a switch applies them; when false, bindings stay
     * as they are whichever profile is active. Global, never per profile
     * ({@code ProfileFieldSet.EXCLUDED}). True keeps the behaviour profiles
     * always had for Aurora's keys.
     */
    public boolean profilesOwnControls = true;
    public boolean profilesOwnPacks = false;

    /**
     * Ctrl / Shift / Alt on Minecraft's own key bindings ({@code KeyCombo}
     * bits, by binding name; owner request 2026-11-12). options.txt keeps the
     * plain key, so removing Aurora leaves working plain bindings. Aurora's
     * own keys keep their modifiers in their int fields instead. Global:
     * profiles carry the game's bindings in their controls map
     * ({@code ProfileFieldSet.EXCLUDED}).
     */
    public Map<String, Integer> vanillaKeyModifiers = new HashMap<>();

    // ---- General ----
    public boolean customTitleScreen = true;
    public TitleBackdrop customTitleBackdrop = TitleBackdrop.ROTATION;
    /** Retained for config compatibility. The split menu ignores the former layout choice. */
    public boolean moduleGridView = true;
    /**
     * Sidebar order shared across profiles. An empty list restores catalog order.
     * Writers assign a new list: the card list rebuilds when this reference changes.
     */
    public List<String> moduleCardOrder = new ArrayList<>();
    public List<String> favoriteFeatureIds = new ArrayList<>();
    public List<String> recentFeatureIds = new ArrayList<>();
    /** Group the saved order by category without discarding a custom arrangement. */
    public boolean moduleCategories = true;
    /** H in the HUD Editor toggles this viewing preference across profiles and restarts. */
    public boolean hudEditorGuideHidden = false;
    public boolean hudEditorAlignmentGuides = false;
    public boolean hudEditorSnapping = false;

    public enum TextRendererMode {
        OFF("Off"),
        AURORA_ONLY("Aurora UI Only"),
        ALL_TEXT("All Text");

        private final String label;

        TextRendererMode(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /**
     * The bundled font families. Each ships Regular, Medium, SemiBold and
     * Bold files ({@code <stem>-<weight>.ttf}) and, where the family has one,
     * matching italics, built by {@code tools/build_fonts.py}.
     */
    public enum FontType {
        INTER("Inter", "inter"),
        /** Retired 2026-11-12: Inter with Italic on ({@link TextStyleMigrator}); kept so old files parse. */
        INTER_ITALIC("Inter Italic", "inter"),
        JETBRAINS_MONO("JetBrains Mono", "jetbrains-mono"),
        // NOTE: Avoid thin/light fonts — at 11px they render too faint to read.
        // Removed: Source Han Sans CN (too thin), Montserrat (too thin), Raleway (too thin).
        ROBOTO("Roboto", "roboto"),
        POPPINS("Poppins", "poppins"),
        DM_SANS("DM Sans", "dm-sans"),
        PUBLIC_SANS("Public Sans", "public-sans"),
        NUNITO("Nunito", "nunito"),
        FIGTREE("Figtree", "figtree"),
        FIRA_SANS("Fira Sans", "fira-sans"),
        SANSSERIF("SansSerif", null);

        private final String label;
        private final String fileStem;

        FontType(String label, String fileStem) {
            this.label = label;
            this.fileStem = fileStem;
        }

        public String getLabel() {
            return label;
        }

        /** The bundled files' name stem ({@code roboto} → {@code roboto-semibold.ttf}); null for the vanilla font. */
        public String fileStem() {
            return fileStem;
        }

        /** The families the Font picker offers: legacy identifiers stay out of the list. */
        public static FontType[] choices() {
            return java.util.Arrays.stream(values()).filter(f -> f != INTER_ITALIC && f != SANSSERIF).toArray(FontType[]::new);
        }
    }

    public TextRendererMode textRendererMode = TextRendererMode.AURORA_ONLY;
    public FontType activeFont = FontType.INTER;

    // ---- Text options (Settings → Appearance → Text, 2026-11-12) ----
    // They apply wherever the text renderer applies; with it Off, vanilla
    // text is untouched. Every family ships real Regular/Medium/SemiBold/Bold
    // files, so Weight never uses Minecraft's offset-redraw bold.

    /** Font weight; each weight is its own bundled file. Medium is the pre-2026-11-12 look. */
    public enum TextWeight {
        REGULAR("Regular", "regular"),
        MEDIUM("Medium", "medium"),
        SEMIBOLD("SemiBold", "semibold"),
        BOLD("Bold", "bold");

        private final String label;
        private final String suffix;

        TextWeight(String label, String suffix) {
            this.label = label;
            this.suffix = suffix;
        }

        public String getLabel() { return label; }

        /** The provider-id suffix, e.g. {@code roboto_semibold}. */
        public String suffix() { return suffix; }
    }

    /** Letter case applied to drawn (and measured) text. */
    public enum TextCase {
        NORMAL("Aa"),
        UPPER("AA"),
        LOWER("aa");

        private final String label;

        TextCase(String label) { this.label = label; }

        public String getLabel() { return label; }
    }

    /** HUD text shadow: none, Minecraft's drop shadow, or a full outline. Aurora's menus never shadow text. */
    public enum TextShadow {
        OFF("Off"),
        NORMAL("Normal"),
        FULL("Full");

        private final String label;

        TextShadow(String label) { this.label = label; }

        public String getLabel() { return label; }
    }

    public TextWeight textWeight = TextWeight.MEDIUM;
    public boolean textItalic = false;
    public boolean textUnderline = false;
    public TextCase textCase = TextCase.NORMAL;
    public TextShadow textHudShadow = TextShadow.NORMAL; // factory Normal since 2026-11-14 (owner decision)

    /**
     * Windowed Aurora text size (ADR 0011). Each option selects bundled raster definitions
     * generated by {@code tools/build_fonts.py} (body/heading/title: Default 8/9/11, Large 9/10/12,
     * Largest 10/11/13), and a caption one step below body (7/8/9) for supporting text.
     * Machine setting: kept out of profiles and out of {@code defaults/3.2.0.json}.
     */
    public enum TextSize {
        DEFAULT("Default", 7, 8, 9, 11, "_7", "_ui", "", "_title"),
        LARGE("Large", 8, 9, 10, 12, "_ui", "", "_10", "_12"),
        LARGEST("Largest", 9, 10, 11, 13, "", "_10", "_title", "_13");

        private final String label;
        private final int captionPx, bodyPx, headingPx, titlePx;
        private final String captionSuffix, bodySuffix, headingSuffix, titleSuffix;

        TextSize(String label, int captionPx, int bodyPx, int headingPx, int titlePx,
                 String captionSuffix, String bodySuffix, String headingSuffix, String titleSuffix) {
            this.label = label;
            this.captionPx = captionPx;
            this.bodyPx = bodyPx;
            this.headingPx = headingPx;
            this.titlePx = titlePx;
            this.captionSuffix = captionSuffix;
            this.bodySuffix = bodySuffix;
            this.headingSuffix = headingSuffix;
            this.titleSuffix = titleSuffix;
        }

        public String getLabel() { return label; }
        public int captionPx() { return captionPx; }
        public int bodyPx() { return bodyPx; }
        public int headingPx() { return headingPx; }
        public int titlePx() { return titlePx; }
        public String captionSuffix() { return captionSuffix; }
        public String bodySuffix() { return bodySuffix; }
        public String headingSuffix() { return headingSuffix; }
        public String titleSuffix() { return titleSuffix; }
    }

    /**
     * Aurora window scale (ADR 0011): {@code 0} = Auto (screen height / 540, snapped to quarters in
     * [1.5, 6]); otherwise an explicit scale in quarter steps from 1.5 to 6. Machine setting: kept
     * out of profiles and out of {@code defaults/3.2.0.json}.
     */
    public float menuScale = 0f;
    /** Aurora window text size (ADR 0011). Machine setting: kept out of profiles and defaults JSON. */
    public TextSize textSize = TextSize.DEFAULT;

    // ---- Search (Settings → Tools → Search; General until 2026-11-23) ----
    /** Focus the search field when the Aurora menu opens or its page changes. */
    public boolean searchInstant = true;
    public boolean reducedMotion = false;
    public enum TransitionSpeed {
        RELAXED(1.5), NORMAL(1), QUICK(0.65), INSTANT(0);
        public final double durationScale;
        TransitionSpeed(double scale) { durationScale = scale; }
    }
    public TransitionSpeed transitionSpeed = TransitionSpeed.NORMAL;
    /** Typos a search word may carry and still match (0 = exact only, at most 3). */
    public int searchTypoTolerance = 2;

    // General preferences, shared across profiles.
    public boolean textEditingUnicode = false;
    public boolean textEditingUndo = false;
    public boolean startupChime = false;
    public ArmorAlertSoundChoice startupChimeSound = ArmorAlertSoundChoice.PLING;

    // ---- Theme ----
    /** Master switch: false = fixed factory palette instead of the user's colors. */
    public boolean themeEnabled = true;
    /**
     * Structured theme definition (Stage 1 token rework) - the single
     * source of truth for the UI's colors. Replaces the old flat
     * {@code themePrimaryColor}/{@code themeSecondaryColor} pair; legacy
     * values are migrated on load by
     * {@link com.aurora.client.theme.ThemeMigrator}.
     */
    public ThemeDefinition theme = clientTheme();

    private static ThemeDefinition clientTheme() {
        var theme = ThemeDefinition.defaults();
        theme.accent = 0xFFB5E3BE;
        theme.background = 0xFF283540;
        theme.backgroundOpacity = 0.82;
        return theme;
    }

    /**
     * Self-healing accessor for the theme definition. Never returns null:
     * if the field was missing/null in a corrupt config, factory defaults
     * are re-created and stored back so subsequent writes persist.
     */
    public ThemeDefinition themeOrDefault() {
        if (theme == null) theme = ThemeDefinition.defaults();
        return theme;
    }

    // ---- Features ----
    public boolean zoomEnabled = true;
    public double  zoomLevel   = 4.0D;
    public double zoomSmoothness = 0.2; // Seconds to ease in or out, with a 10 ms minimum.
    public boolean fullBright = false;
    public int fullBrightGamma = 500; // percentage, 100..1500
    public boolean smoothAnimationsEnabled = false;
    public AnimationCurve swingAnimationCurve = AnimationCurve.QUARTIC_OUT;
    // viewBobCurve was removed 2026-11-18: vanilla's bobView no longer takes a
    // partial tick, so there is nothing to curve. Saved values are ignored.

    // ---- Expanded animation options ----
    /** First-person swing arc style. VANILLA = modern curved path; LEGACY_1_8 = steeper old-style arc. */
    public SwingStyle swingStyle = SwingStyle.VANILLA;

    public enum SwingStyle {
        VANILLA,
        LEGACY_1_8
    }

    /** Multiplier on the camera head-bob amplitude. 1.0 = vanilla, 0.0 = none, 2.0 = double. */
    public double viewBobAmplitude = 1.0;

    // ---- Animations, 2026-11-18 pass (OverflowAnimations research, items 1-4) ----
    // Every option is display-only and its default is vanilla. The shared
    // "anim" prefix is the Animations reset prefix for all of them.
    /** Share of vanilla's view-lag hand sway kept when turning: 1 = vanilla, 0 = the hands follow the view rigidly. */
    public double animHandSway = 1.0;
    /** How the first-person eat/drink motion is drawn. */
    public EatStyle animEatStyle = EatStyle.VANILLA;
    public boolean animFirstPersonBrush = false;
    public boolean animFirstPersonGoatHorn = false;
    /** How a non-shield item in a blocking use is held in first person. */
    public BlockStyle animBlockStyle = BlockStyle.VANILLA;
    /** Keep drawing a swing that is still running when a non-shield block starts (1.7 block-hit look). */
    public boolean animBlockHitSwing = false;
    /** Skip the hand dip vanilla plays after a successful item use. */
    public boolean animNoUseDip = false;
    /** Skip the main-hand dip that follows the attack cooldown. */
    public boolean animNoCooldownDip = false;
    /** When the main-hand item re-equips (dips and rises). */
    public ReequipMode animReequip = ReequipMode.VANILLA;
    /** Every drawn player turns its body toward the way it walks, backwards too (1.8). */
    public boolean animRetroBackwardsWalk = false;
    /** Your own avatar crouches with 1.8's taller pose. */
    public boolean animClassicSneak = false;
    public boolean animConsumePose = false;
    public boolean animDetailedConsume = false;
    public boolean animBrush = false;
    public boolean animGoatHorn = false;
    public boolean animShieldTracking = false;
    public boolean animCrawl = false;
    public boolean animArchery = false;
    public boolean animMapReading = false;
    public boolean animRowing = false;
    public boolean animSprint = false;
    public boolean animSwim = false;
    public boolean animGlide = false;
    public boolean animLadder = false;

    public enum EatStyle { VANILLA, COMPACT, DETAILED }
    public enum BlockStyle { VANILLA, CLASSIC }
    public enum ReequipMode {
        VANILLA,
        /** Dip only on a hotbar slot change; same-slot count, durability and component updates show at once. */
        SLOT_ONLY
    }

    public enum AnimationCurve {
        LINEAR,
        SINE,
        SMOOTHSTEP,
        QUARTIC,
        QUINTIC,
        CUBIC_OUT,
        QUARTIC_OUT,
        QUICK_STRIKE,
        HEAVY_STRIKE,
        /** @deprecated use QUINTIC. Kept for save-compat. */
        @Deprecated
        CUBIC_HERMITE
    }
    public boolean inputSamplingDecoupled = false;

    // ---- Streamer Mode (Settings → Privacy → Streamer Mode) ----
    public boolean streamerModeEnabled = false;
    public boolean streamerHideOwnName = true;
    public String  streamerSelfAlias = "You";
    public boolean streamerHideOwnSkin = true;
    public boolean streamerHideServerAddress = true;
    public boolean streamerHideCoords = true;
    public boolean streamerHideOtherNames = false;
    public String  streamerOpponentLabel = "Opponent";
    public boolean streamerOpponentNumbered = true;
    public boolean streamerOpponentColorEnabled = false;
    public int     streamerOpponentColor = 0xFFFFFFFF;

    // ---- Chat Suite ----
    public enum ChatTimestampFormat {
        HH_MM("24-hour (HH:mm)"),
        HH_MM_SS("24-hour (HH:mm:ss)"),
        H_MM_A("12-hour (h:mm AM/PM)");

        private final String label;
        ChatTimestampFormat(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public boolean chatEnabled = false;
    public boolean chatCompactDuplicates = true;
    public int     chatCompactWindow = 8;
    public boolean chatTimestampsEnabled = true;
    public ChatTimestampFormat chatTimestampFormat = ChatTimestampFormat.HH_MM;
    public boolean chatSearchEnabled = true;
    public boolean chatCopyEnabled = true;
    public boolean chatHeadsEnabled = true;
    public boolean chatPeekEnabled = true;
    public int chatPeekKey = -1; // SDL scancode; unbound by default
    public int     chatHistoryLimit = 1000;
    public boolean chatPerServerHistory = true;
    public int     chatPerServerMaxSaved = 200;
    /**
     * Gradient Dithering: the sky, fog, clouds and terrain get an ordered dither of under half
     * an 8-bit step, so smooth gradients stop banding (render/GradientDither). Stands down
     * while an Iris shader pack draws the world.
     */
    public boolean gradientDither = true;
    /**
     * Smooth Fog: replaces Minecraft's piecewise-linear fog ramp with a smooth
     * cubic Hermite curve across the exact same fog start/end bounds
     * (render/SmoothFog). Stands down while an Iris shader pack draws the world.
     */
    public boolean smoothFog = false;

    // Advisory only. Never set a limiter or change the game's options.
    public enum PerformanceTarget {
        QUALITY(60), BALANCED(120), COMPETITIVE(240), CUSTOM(0);

        private final int fps;
        PerformanceTarget(int fps) { this.fps = fps; }
        public int fps(int custom) { return fps == 0 ? Math.clamp(custom, 30, 1000) : fps; }
    }
    public PerformanceTarget perfTarget = PerformanceTarget.BALANCED;
    public int perfCustomFps = 144;

    // ---- Performance (ADR 0009) ----
    // Client optimizations Aurora owns. Every field is named perf*, so
    // resetByPrefix("perf") resets the section. They are machine settings:
    // profiles leave them alone (ProfileFieldSet) and the portable release
    // defaults (assets/aurora/defaults) do not carry them, so the initializer
    // here is the default. Only the ones with a visible trade-off have a row
    // on the Settings tab's Performance page; the rest are config-only
    // switches for diagnosis.
    /** The level loading screen closes when the level is ready, without vanilla's extra half second. */
    public boolean perfSkipLevelLoadDelay = true;
    /** Startup screens are built without waiting for the session server's profile. */
    public boolean perfNoProfileWait = true;
    /** A sound listener update identical to the last one sent is not queued again. */
    public boolean perfSoundListenerThrottle = true;
    /** F3 entries are asked for their lines once per game tick and replayed between. */
    public boolean perfDebugEntryCache = true;
    /** Consecutive underline and strikethrough segments are drawn as one quad. */
    public boolean perfMergeTextDecorations = true;
    /** GUI items animated only by their sprites are redrawn when the sprites advance, not every frame. */
    public boolean perfGuiItemBaking = true;
    /** GUI items whose only animation is an enchantment glint are redrawn when the glint has moved, not every frame. */
    public boolean perfGuiGlintBaking = true;
    /** Entities and block entities that opaque terrain certainly hides are not extracted (ADR 0009). */
    public boolean perfEntityOcclusion = true;
    /** GUI item drawings leave out faces that cover no pixel head-on, such as the side faces of flat items. */
    public boolean perfGuiFlatFaces = true;
    /** Blaze3D OpenGL draw setup caches texture mip ranges, single-target FBO lookups, VAO array bindings and per-pass draw buffers. */
    public boolean perfGlDispatch = true;
    /** Sprites drop their CPU copies of mip levels above 0 once the atlas is uploaded. */
    public boolean perfFreeSpriteMipmaps = true;
    /** A moving camera repaints the minimap's terrain at most 60 times a second. */
    public boolean perfMinimapRefreshCap = true;
    /** Prepare unused Aurora font faces on first text lookup instead of every reload. */
    public boolean perfDeferAuroraFonts = true;
    /** Skip unnecessary coverage samples in cutout sprite mipmaps. */
    public boolean perfFastMipmaps = true;
    /** Reuse unchanged vanilla Unifont glyph tables across resource pack reloads. */
    public boolean perfUnihexCache = true;
    /** Reuse built-in model, blockstate and item definitions across resource pack reloads. */
    public boolean perfModelLoadCache = true;
    /** GUI layers index their elements' bounds, and GUI elements sort on unboxed keys: the same layers and order, found faster. */
    public boolean perfGuiLayering = true;
    /** Text with no right-to-left characters skips the bidirectional reordering pass; its visual order is the same. */
    public boolean perfLeftToRightText = true;
    /** Reuse short custom-font labels across measurement and drawing. */
    public boolean perfTextLayoutCache = true;

    public boolean fixHeldItemSeams = true;
    public double heldItemInflation = 1.001; // 1.0 = no fix, 1.005 = strong fix
    public boolean hitColorEnabled = false;
    public int hitColor = 0x66FF0000; // ARGB: ~40% red, similar to vanilla flash
    /** Ticks the hurt flash shows after a hit, 1..10; vanilla's full flash is 10. */
    public int hitColorFlashTicks = 10;
    public boolean hitColorTintArmor = true; // also tint armor when an entity is hurt
    /** Optional hurt overlay on the separate armor-trim pass. Requires Tint Armor. */
    public boolean hitColorTintArmorTrims = false;
    // ---- Enchant Glint Recolor (mirrors the Hit Color field set) ----
    public boolean glintColorEnabled = false;
    /** Opt-in mask blending so dark glints can cast moving shadows. */
    public boolean glintColorAlternative = false;
    /** Mask opacity in percent, independent of RGB brightness. */
    public int glintColorIntensity = 100;
    /** RGB drawn through the glint mask; alpha scales its coverage. */
    public int glintColor = 0xFFFF0000;
    public boolean glintColorTintArmor = true; // also recolor worn-armor glint
    // ---- Info module (performance, position and world) ----
    public boolean showFps    = true;
    public boolean showCoords = true;
    public boolean infoSplit = false;
    public int infoKey = -1;
    public boolean infoHold = false;
    public boolean infoCompact = false;
    public boolean infoPanelStyles = false;
    public int infoPerformanceOrder = 123456;
    public int infoPerformanceColor = -31987;
    public HudBackground infoPerformanceBgMode = HudBackground.NONE;
    public int infoPerformanceBgColor = -2147483648;
    public int infoPositionOrder = 12345;
    public int infoPositionColor = -31987;
    public HudBackground infoPositionBgMode = HudBackground.NONE;
    public int infoPositionBgColor = -2147483648;
    public int infoWorldOrder = 1234;
    public int infoWorldColor = -31987;
    public HudBackground infoWorldBgMode = HudBackground.NONE;
    public int infoWorldBgColor = -2147483648;
    public boolean infoPerformance = true;
    public boolean infoPosition = true;
    public boolean infoWorld = true;
    /**
     * Shared informational-text color for the plain-readout HUD modules
     * (Info, CPS, Stats, Totem Pops, Reach, Armor text, Ping fallback,
     * Keystrokes labels). 0 = follow the theme accent (factory default,
     * resolved via {@link com.aurora.client.theme.HudText}); any non-zero
     * ARGB is an explicit override and wins verbatim — including legacy
     * configs that persisted the old white default 0xFFFFFFFF.
     */
    public int     hudColor   = 0;

    // Null preserves legacy HUD colors; each feature can override its own text independently.
    public Integer infoModuleTextColor = null;
    public Integer cpsTextColor = null;
    public Integer armorHudTextColor = null;
    public Integer reachDisplayTextColor = null;
    public Integer potionHudTextColor = null;
    public Integer pingHudTextColor = null;
    public Integer totemPopTextColor = null;
    public Integer keystrokesTextColor = null;
    public Integer toggleSprintSneakTextColor = null;


    // ---- Info module — extended survival/QoL rows ----
    /** "Facing: N (-12°)" — cardinal direction + yaw degrees. */
    public boolean infoShowFacing       = false;
    /** "In-chunk: 7, 12" — block coords within the current chunk (0..15). */
    public boolean infoShowChunkLocal   = false;
    /** "Chunk: 3, -2" — chunk indices. */
    public boolean infoShowChunkCoords  = false;
    /** "Y: 71 (+8)" — height with delta from sea level for the current dim. */
    public boolean infoShowYRelSea      = false;
    /** "Biome: minecraft:plains". */
    public boolean infoShowBiome        = false;
    /** "Dim: overworld". */
    public boolean infoShowDimension    = false;
    /** "Light: 14 (sky 15 / block 0)" at the player's feet. */
    public boolean infoShowLightAtFeet  = false;

    // ---- Info module — performance & input telemetry ----
    /** "Frame: 6.9 ms" — average frame time derived from the FPS counter. */
    public boolean infoShowFrameTime    = false;
    /** "Mem: 38% (780/2048 MB)" — JVM heap usage. */
    public boolean infoFrameGraph = false;
    public boolean infoShowCpu = false;
    public boolean infoShowGpu = false;
    public boolean infoShowMemory       = false;
    // ---- Info module — playtime tracker ----
    /** Show a "Played:" row in the Info HUD. */
    public boolean infoShowPlaytime     = false;
    /**
     * When {@code true} the Info HUD shows time spent in the current
     * world / server only. When {@code false} it shows the global total
     * across all saves and servers.
     */
    public boolean infoPlaytimePerWorld = true;
    /** Lifetime total milliseconds spent in any world. */
    public long playtimeTotalMs = 0L;
    /**
     * Per-scope playtime in milliseconds, keyed by {@code WorldScope.current()}
     * (e.g. {@code "sp:my_world"}, {@code "mp:play.example.com"}). Updated
     * each tick by {@code PlaytimeFeature} and persisted as part of the
     * config JSON.
     */
    public java.util.Map<String, Long> playtimePerWorld = new java.util.HashMap<>();

    // ---- Module enables ----
    public boolean infoEnabled        = true;
    public boolean pingHudEnabled = true;
    /** The ping HUD's backdrop (it had none before 2026-11-19, so NONE keeps its look). */
    public HudBackground pingHudBgMode = HudBackground.NONE;
    public int pingHudBgColor = 0x80000000;
    public boolean nametagPingEnabled = true;
    public boolean cpsEnabled         = true;
    public boolean armorHudEnabled    = true;
    public boolean reachEnabled       = true;
    public ArmorDurabilityFormat armorDurabilityFormat = ArmorDurabilityFormat.REMAINING;

    public enum ArmorDurabilityFormat {
        REMAINING, REMAINING_OF_MAX, PERCENTAGE, NONE
    }
    public boolean armorAlertEnabled = true;
    public int armorAlertThresholdPct = 10;  // 1..100
    public boolean armorAlertSound = true;   // master enable for the alert sound
    public ArmorAlertSoundChoice armorAlertSoundChoice = ArmorAlertSoundChoice.PLING;
    public boolean armorShowDurabilityBars = true; // factory on since 2026-11-14 (owner decision)
    /** Lay the four armor pieces horizontally (helmet → boots, left → right). */
    public boolean armorHorizontal = false;
    /** Also render the main hand in the Armor HUD (only while it holds something). */
    public boolean armorHudShowMainHand = false;
    /** Also render the off hand in the Armor HUD (only while it holds something). */
    public boolean armorHudShowOffHand = false;

    public enum ArmorAlertSoundChoice {
        // Saved selections of the removed arrow sound fall back to Pling.
        @com.google.gson.annotations.SerializedName(value = "PLING", alternate = {"ARROW_HIT"})
        PLING, EXPERIENCE_ORB, BELL, ARMOR_EQUIP, ANVIL_LAND, NOTE_BASS
    }

    // ---- Status Alerts (effect expiry) ----
    /** Alert when a potion effect is about to expire (seconds remaining). */
    public boolean effectExpiryAlertEnabled = true;
    /** Seconds remaining at which the effect-expiry alert fires. */
    public int effectExpiryThresholdSeconds = 10;
    /**
     * Registry ids (e.g. {@code "minecraft:strength"}) of effects that DO
     * raise the effect-expiry alert — the curated inclusion list behind the
     * Alerts → Per-Effect Alerts section (the {@code ItemScaleSetting}
     * search-then-add pattern: search, add, remove; only added effects
     * alert AND render rows). Empty = no effect alerts, which is the
     * new-install default; configs that predate the inclusion model are
     * populated once by {@code EffectExpiryMigrator} so their alert
     * behavior carries over.
     */
    public List<String> effectExpiryIncludedEffects = new ArrayList<>();
    /**
     * LEGACY, one version old: the exclusion-set model the per-effect
     * feature first shipped with (absent = alert). Read exactly once by
     * {@code EffectExpiryMigrator} (which flips it into
     * {@link #effectExpiryIncludedEffects}) and by nothing else. Kept
     * declared so old configs and profiles load it silently instead of
     * tripping ProfileManager's "field no longer exists" skip.
     */
    public Set<String> effectExpiryExcludedEffects = new HashSet<>();
    /**
     * One-shot guard for {@code EffectExpiryMigrator} — same discipline as
     * {@link #migratedHitregProperties}: arms even on fresh installs, and
     * excluded from profile snapshots so a profile apply can neither wipe
     * it (re-running the migration over the user's later curation) nor be
     * undone by one.
     */
    public boolean migratedEffectExpiryExclusions = false;
    /** When true, also alert on held-tool low durability (not just armor). */
    public boolean toolDurabilityAlertEnabled = true;

    // ---- Alert HUD modules ----
    // The shared popup card no longer shows these two sources: each renders
    // as its own movable, resizable HUD module with the standard per-module
    // background / text / layout / scale / profile / reset rules (HudModule).
    // The alert sound stays shared (armorAlertSound + armorAlertSoundChoice).
    /** Armor/tool durability alert rows render as a HUD module (module id armor_alert). */
    public boolean armorAlertHudEnabled = true;
    public HudBackground armorAlertBgMode = HudBackground.NONE;
    public int armorAlertBgColor = 0x80000000;
    /** Null follows the shared hudColor; any non-zero ARGB overrides it. */
    public Integer armorAlertTextColor = null;
    /** Effect-expiry alert rows render as a HUD module (module id potion_alert). */
    public boolean effectExpiryHudEnabled = true;
    public HudBackground effectExpiryBgMode = HudBackground.NONE;
    public int effectExpiryBgColor = 0x80000000;
    /** Null follows the shared hudColor; any non-zero ARGB overrides it. */
    public Integer effectExpiryTextColor = null;

    // ---- Batch 2 features ----
    /** Off in a fresh install: an information advantage (ADR 0007). */
    public boolean freeLookEnabled       = false;
    public double freeLookSensitivity    = 1.0;  // 0.1..3.0 multiplier on MouseHandler delta
    public boolean saturationBarEnabled  = true;
    public boolean tabPingEnabled        = true;
    /** Append "ms" to numeric ping values in the tab list (e.g. "42ms"). */
    public boolean tabPingShowMs         = false;
    /** Draw drop shadow behind numeric ping values in the tab list. */
    public boolean tabPingShadow         = true;

    // ---- Tab List & Nametag styling (Display Settings) ----
    /** Hide server-provided header banner above the multiplayer tab list. */
    public boolean tabListHideHeader     = false;
    /** Hide server-provided footer banner below the multiplayer tab list. */
    public boolean tabListHideFooter     = false;
    /** Hide player face icons in the tab list and reclaim their column width. */
    public boolean tabListHideHeads      = false;
    /** Tint the local player's own row in the tab list with the theme accent. */
    public boolean tabListHighlightSelf  = false;
    /** Override vanilla's tab-list backdrop opacity with {@link #tabListBgOpacity}. */
    public boolean tabListCustomBackground = false;
    /** Custom tab-list backdrop opacity (0.0 transparent .. 1.0 opaque; vanilla is 0.5). */
    public double tabListBgOpacity       = 0.5;

    /** Local decorations only. Sharing the logo and masking names remain independent. */
    public boolean nametagsEnabled = true;

    public double effectiveNametagScale() { return nametagsEnabled ? nametagStyleScale : 1.0; }
    public boolean showAuroraLogo() { return nametagsEnabled && nametagAuroraLogo; }

    /** Display the Aurora mark on visible player nametags with an Aurora identity. */
    public boolean nametagAuroraLogo = true;
    /** Installation-wide. Profiles cannot change whether we share the badge with a server. */
    public boolean shareAuroraLogo = true;
    /** Render the local player's own nametag in third-person camera views (F5). */
    public boolean nametagStyleShowSelf          = false;
    /** Draw drop shadow behind floating entity/player nametag text. */
    public boolean nametagStyleTextShadow        = false;
    /** Override vanilla's nametag background box opacity with {@link #nametagStyleBgOpacity}. */
    public boolean nametagStyleCustomBackground  = false;
    /** Custom nametag background opacity (0.0 no box .. 1.0 solid black; vanilla is 0.25). */
    public double nametagStyleBgOpacity          = 0.25;
    /** Uniform size multiplier for floating nametags (0.5..2.0; vanilla is 1.0). */
    public double nametagStyleScale              = 1.0;
    public boolean toggleSprintSneakEnabled = true;
    public boolean toggleSprintSneakHudEnabled = true;
    /**
     * Whether Aurora's sprint toggle was on when last changed, so it comes back after a
     * restart. Runtime state, not a setting: kept out of profiles ({@code ProfileFieldSet})
     * and out of the release defaults, so the initializer is the default.
     */
    public boolean sprintToggledAurora = false;
    /**
     * Whether vanilla's Sprint: Toggle was on when last seen in a world, so it comes back
     * after a restart, a respawn or a server switch ({@code SprintToggleMemory}). Runtime
     * state like {@link #sprintToggledAurora}.
     */
    public boolean sprintToggledVanilla = false;

    /**
     * How the Toggle Sprint/Sneak HUD module is rendered.
     *
     * <ul>
     *   <li>{@code BOTH} — the classic single module showing both
     *       {@code "Sprint: ON/OFF"} and {@code "Sneak: ON/OFF"} rows.</li>
     *   <li>{@code INDIVIDUAL} — splits into two independent, draggable
     *       HUD modules (one for sprint, one for sneak) that the user can
     *       position, resize and show/hide separately in the HUD editor.</li>
     *   <li>{@code BRACKETED_TEXT} — a compact single-line module that
     *       only lists currently active toggles inside brackets, e.g.
     *       {@code "[Sprint]"} / {@code "[Sneak]"} / {@code "[Sprint] [Sneak]"}.
     *       Renders nothing while neither toggle is active.</li>
     * </ul>
     */
    public ToggleSprintDisplayMode toggleSprintSneakDisplayMode = ToggleSprintDisplayMode.BOTH;

    public enum ToggleSprintDisplayMode {
        BOTH,
        INDIVIDUAL,
        BRACKETED_TEXT
    }

    // Block Overlay — outline + face fill on the targeted block.
    public boolean blockOverlayEnabled = true;             // master toggle
    public boolean blockOverlayOutlineEnabled = true;      // sub-toggle: wireframe outline
    public int     blockOverlayOutlineColor = 0xFF000000;  // outline ARGB
    public boolean blockOverlayFillEnabled = false;        // sub-toggle: face fill (opt-in)
    public int     blockOverlayFillColor = 0x40FFFFFF;     // fill ARGB (translucent white default)
    public BlockOverlayMode blockOverlayMode = BlockOverlayMode.SOLID;
    public float   blockOverlayRainbowSpeed = 1.0f;        // cycles per second
    public double blockOverlayLineWidth = 2.0;    // line width in pixels (GPU-expanded)

    public boolean potionHudEnabled = true;

    public enum HudBackground { NONE, @com.google.gson.annotations.SerializedName(value = "SOLID", alternate = {"AURORA"}) SOLID, VANILLA }

    public boolean overlaysEnabled = false;
    public boolean visualEffectsEnabled = false;

    // ---- Shield tweaks (first person) ----
    public boolean shieldTweaksEnabled = false;
    public ShieldStyle shieldStyle = ShieldStyle.VANILLA;

    public enum ShieldStyle {
        /** Vanilla rendering — no transform applied. */
        VANILLA,
        /** Translate downward to clear the field of view, slight scale-down. */
        LOWERED,
        /** Rotate around Y-axis so the shield is held edge-on, plus translate to outer edge. */
        SIDE,
        /** Uniform scale-down with vanilla position. */
        COMPACT
    }

    // ---- Shield statuses (color overlay on rendered shields) ----
    /** Master toggle for the shield-status color overlay. When off the
     *  ShieldSpecialRenderer mixin returns vanilla {@code -1} and no
     *  tint is applied. */
    public boolean shieldStatusEnabled = false;
    /** ARGB tint applied to a shield model when it is considered "available":
     *  the local player's shield while NOT on cooldown, or another holder's
     *  shield while they are NOT actively blocking. See
     *  {@link com.aurora.client.feature.impl.ShieldStatusFeature} for the
     *  full state-resolution logic. Note: the alpha channel is reinterpreted
     *  as tint strength because shield rendering uses cutout blending. */
    public int shieldStatusAvailableColor = 0x6630D158; // iOS green @ 40% alpha
    /** ARGB tint applied to a shield model when it is considered "disabled":
     *  the local player's shield during the cooldown that follows an axe
     *  disabling it ({@code Player.getCooldowns().isOnCooldown(SHIELD)} —
     *  vanilla applies a 100-tick cooldown via {@code ShieldItem#disableFor}).
     *  Other players' cooldowns aren't synced to clients, so we can't detect
     *  their disabled state and their shields always use the available color. */
    public int shieldStatusDisabledColor  = 0x66FF453A; // iOS red @ 40% alpha

    // ---- Item Scale Module ----
    public boolean itemScaleEnabled = false;
    public float mainHandDefaultScale = 1.0f;
    public float offHandDefaultScale = 1.0f;
    public Map<String, ItemScaleData> itemScales = new HashMap<>();

    public static class ItemScaleData implements Cloneable {
        ItemScaleData snapshotCopy() {
            try { return (ItemScaleData) super.clone(); }
            catch (CloneNotSupportedException impossible) { throw new AssertionError(impossible); }
        }

        public float scale = 1.0f;
        public float translationX = 0.0f;
        public float translationY = 0.0f;
        public float translationZ = 0.0f;
        public float pitch = 0.0f;
        public float yaw = 0.0f;
        public float roll = 0.0f;

        public ItemScaleData() {}
    }

    // ---- Health Indicators (feature id player_health; named Entity Health until 2026-11-18) ----
    /** Health above entities. The HUD readout has its own switch, {@link #playerHealthHudEnabled}. */
    public boolean playerHealthIndicators = false;
    public boolean playerHealthOnlyAttacked = false;
    /**
     * Also label other players, not only mobs (ADR 0007: an information
     * advantage, so off by default). Configs and profiles saved before this
     * switch existed are carried over by {@link PlayerHealthMigrator}.
     */
    public boolean playerHealthShowPlayers = false;

    /**
     * How entity health is displayed above their heads when
     * {@link #playerHealthIndicators} is on.
     *
     * <ul>
     *   <li>{@code NUMBER} — a numeric value with a heart prefix
     *       (e.g. "❤ 16"), the classic behaviour.</li>
     *   <li>{@code HEARTS} — vanilla's own health bar: its heart sprites,
     *       containers, absorption, blinking on damage and low-health
     *       jiggle, as you would see it for yourself on the HUD.</li>
     * </ul>
     */
    public HealthDisplayMode playerHealthDisplayMode = HealthDisplayMode.NUMBER;

    /**
     * Your own health as an exact number (two decimals, e.g. "19.47") in a
     * draggable HUD module. Independent of {@link #playerHealthIndicators}
     * (the labels above entities); the card is on while either is.
     */
    public boolean playerHealthHudEnabled = false;
    /** The health HUD's own backdrop and text color (null follows the HUD color), like every HUD module. */
    public HudBackground playerHealthHudBgMode = HudBackground.NONE;
    public int playerHealthHudBgColor = 0x80000000;
    public Integer playerHealthHudTextColor = null;

    public enum HealthDisplayMode {
        NUMBER("Number"),
        HEARTS("Hearts");

        private final String label;

        HealthDisplayMode(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    public boolean noFogEnabled = false;
    public double fogDistanceMultiplier = 4.0; // 1x = vanilla, 20x = effectively no fog
    public boolean underwaterClarityEnabled = false;
    public double underwaterFogMultiplier = 8.0;

    // Lava clarity — same idea, separate fog modifier. Its old fire switch
    // (lavaHideOverlay) became Hide Fire Overlay; see FireOverlayMigrator.
    public boolean lavaClarityEnabled = false;
    public double  lavaFogMultiplier = 8.0;

    // ---- Pack Tweaks additions: post-processing, local time/weather, custom skies, fire ----
    /** World motion blur strength (0.0 Off .. 0.85). Cosmetic. */
    public double motionBlurStrength = 0.0;
    public enum MotionBlurType {
        CLASSIC, DIRECTIONAL, FRAME_BLEND, NATURAL, HYBRID;

        public boolean usesCamera() { return this == DIRECTIONAL || this == HYBRID; }
        public boolean usesHistory() { return this != DIRECTIONAL; }
    }
    public MotionBlurType motionBlurType = MotionBlurType.CLASSIC;
    /** Blur the world before first-person hands and items are drawn. */
    public boolean motionBlurKeepHandsSharp = false;
    /** World colour saturation multiplier (0.0 grayscale .. 1.0 vanilla .. 2.0 vibrant). Cosmetic. */
    public double colorSaturation = 1.0;

    /** Override rendered client-side time of day (vanilla-equivalent, off by default). */
    public boolean localTimeEnabled = false;
    /** Local time of day in ticks (0 sunrise, 6000 noon, 12000 sunset, 18000 midnight). */
    public int localTimeTicks = 6000;

    public enum LocalWeather { CLEAR, RAIN, THUNDER }
    /** Override rendered client-side weather (vanilla-equivalent, off by default). */
    public boolean localWeatherEnabled = false;
    /** Client-side weather preset when {@link #localWeatherEnabled} is true. */
    public LocalWeather localWeatherMode = LocalWeather.CLEAR;

    public enum CustomSkyMode { VANILLA, CLEAR_DAY, SUNSET, AURORA_NIGHT, CUSTOM_COLOR }
    /** Sky dome preset or custom color override (cosmetic). */
    public CustomSkyMode customSkyMode = CustomSkyMode.VANILLA;
    public enum AuroraQuality { LOW, HIGH, ULTRA }
    public enum AuroraPalette { BOREAL, GLACIER, VIOLET }
    /** Follow the actual sky, including local time overrides. */
    public boolean customSkyNightOnly = true;
    public AuroraQuality customSkyQuality = AuroraQuality.HIGH;
    public AuroraPalette customSkyPalette = AuroraPalette.BOREAL;
    public double customSkyBrightness = 1.0;
    public double customSkySpeed = 1.0;
    /** Sky dome color used when {@link #customSkyMode} is {@link CustomSkyMode#CUSTOM_COLOR}. */
    public int customSkyColor = 0xFF1A2850;
    /** Render the sun in the sky. */
    public boolean customSkyShowSun = true;
    /** Render the moon in the sky. */
    public boolean customSkyShowMoon = true;
    /** Render stars in the night/custom sky. */
    public boolean customSkyShowStars = true;
    /** Multiplier on star brightness (0.0..3.0; 1.0 = vanilla). */
    public double customSkyStarBrightness = 1.0;
    /** Hide the dark void horizon disc rendered below Y=63. */
    public boolean customSkyHideVoid = false;

    /** Hide the first-person fire overlay completely (independent of Lava Clarity). */
    public boolean fireOverlayHide = false;
    /** Vertical offset for the first-person fire overlay (-0.50 low fire .. 0.20). */
    public double fireOverlayHeight = 0.0;
    /** Opacity of the first-person fire overlay (0.0..1.0; 0.9 = vanilla). */
    public double fireOverlayOpacity = 0.9;

    // Per-module background settings
    /** Default plain HUD backdrop; legacy AURORA modes migrate to SOLID. */
    public HudBackground infoBgMode = HudBackground.SOLID;
    public int infoBgColor = 0x80000000;

    public HudBackground keystrokesBgMode = HudBackground.NONE;
    public int keystrokesBgColor = 0xFF14141C;

    public HudBackground cpsBgMode = HudBackground.NONE;
    public int cpsBgColor = 0x80000000;

    public HudBackground armorHudBgMode = HudBackground.NONE;
    public int armorHudBgColor = 0x80000000;

    public HudBackground reachBgMode = HudBackground.NONE;
    public int reachBgColor = 0x80000000;

    public HudBackground sprintHudBgMode = HudBackground.NONE;
    public int sprintHudBgColor = 0x80000000;

    public HudBackground potionBgMode = HudBackground.NONE;
    /** With the VANILLA background: a list with names (STANDARD) or a row of icons with their time (CONDENSED). */
    public PotionVanillaLayout potionVanillaLayout = PotionVanillaLayout.STANDARD;

    public enum PotionVanillaLayout {
        STANDARD, CONDENSED;
        public String getLabel() { return this == STANDARD ? "Standard" : "Condensed"; }
    }
    public int potionBgColor = 0x80000000;
    /**
     * Effects in one line of the Potion HUD (a row when Condensed, a column
     * otherwise) before it wraps into a new line nearer the screen centre.
     */
    public int potionMaxPerLine = 6;

    // ---- Totem pop counter ----
    public boolean totemPopEnabled  = false;
    /** Show additional lines for other players' pops, not just your own. */
    public boolean totemShowOthers  = false;
    /** How many other players to display when {@link #totemShowOthers} is on. */
    public int     totemTopOthers   = 3;
    /** Reset the self counter on every death. */
    public boolean totemResetOnDeath = true;
    public HudBackground totemPopBgMode = HudBackground.NONE;
    public int totemPopBgColor = 0x80000000;
    /** Append "[N]" to other players' nametags showing their totem pop count. */
    public boolean nametagTotemPopsEnabled = false; // off in a fresh install (ADR 0007)

    // ---- Aurora keybinds ----
    // Stored as SDL physical scancodes (literals: the core cannot see LWJGL;
    // AuroraConfigKeyDefaultsTest checks them). -1 means unbound. Polled directly via
    // AuroraKey polls held state; AuroraKeybinds syncs these with vanilla Controls.
    /** Persisted keyboard format; profile-scoped so imported profiles migrate independently. */
    public int keybindVersion = KeybindMigrator.VERSION;

    public int zoomKey         = 6;  // SDL scancode C
    public int freeLookKey     = 25;  // SDL scancode V
    public int toggleSprintKey = 13;  // SDL scancode J
    public int toggleSneakKey  = 14;  // SDL scancode K
    public int hudEditorKey    = 229; // SDL scancode Right Shift
    /** Press to toggle the hitbox sub-toggles ({@link #hitboxEnabled} +
     *  {@link #hitboxTargetEnabled}) on/off together. -1 = unbound. */
    public int hitboxToggleKey = -1;
    /** Press to call {@code TotemPopFeature.resetAll()}. -1 = unbound. */
    public int totemResetKey   = -1;
    /** Press to drop a waypoint at the player's current block position. -1 = unbound. */
    public int waypointDropKey = -1;
    public boolean waypointMultiBlockDrop = false;
    public boolean waypointPaintCrosshair = false;
    /** Press to open the Waypoint Manager screen. -1 = unbound. */
    public int waypointManagerKey = -1;

    // ---- Waypoints ----
    /**
     * Lightweight POJO persisted in the config JSON. One per logical waypoint.
     * Scoped per-world via {@link #waypointsByWorld}.
     */
    public static class Waypoint implements Cloneable {
        Waypoint snapshotCopy() {
            try { return (Waypoint) super.clone(); }
            catch (CloneNotSupportedException impossible) { throw new AssertionError(impossible); }
        }

        public String id = java.util.UUID.randomUUID().toString();
        public boolean visible = true;
        public String group = "";
        public String description = "";
        public WaypointMarker marker = WaypointMarker.DIAMOND;
        /** Optional Material Symbol. Empty uses the original marker shape. */
        public String icon = "";
        public WaypointLabel label = WaypointLabel.DEFAULT;
        /** Null inherits Display Style. */
        public WaypointDisplay display;
        /** Null for an ordinary single-block waypoint. */
        public com.aurora.client.worldmap.WaypointBlocks blocks;

        public int blockCount() { return blocks == null ? 1 : 1 + blocks.offsets().size(); }
        /** Display name. Editable in the manager screen. */
        public String name = "Waypoint";
        public int x = 0, y = 64, z = 0;
        /** Vanilla dimension id, e.g. {@code "minecraft:overworld"}. */
        public String dimension = "minecraft:overworld";
        /** ARGB. Beam + label color. */
        public int color = 0xFFFFAA00;
        public long createdAtMs = 0L;
        /** Marks waypoints auto-dropped by the death-waypoint sub-feature. */
        public boolean death = false;

        public Waypoint() {}
        public Waypoint(String name, int x, int y, int z, String dimension, int color) {
            this.name = name;
            this.x = x; this.y = y; this.z = z;
            this.dimension = dimension;
            this.color = color;
            this.createdAtMs = System.currentTimeMillis();
        }
    }

    /**
     * How a waypoint's world marker is drawn.
     *
     * <ul>
     *   <li>{@code BEAM} — vertical beacon-style column.</li>
     *   <li>{@code BLOCK} — translucent highlight on the exact block(s)
     *       where the waypoint was placed.</li>
     *   <li>{@code BOTH} — beam + block highlight together.</li>
     * </ul>
     */
    public enum WaypointDisplay { BEAM, BLOCK, BOTH }
    public enum WaypointMarker { DIAMOND, SQUARE, CROSS }

    public int waypointMaxVisible = 64;
    public int waypointWorldMarkerLimit = 16;
    public int waypointMaxDistance = 10000;
    public java.util.Set<String> waypointHiddenGroups = new java.util.HashSet<>();
    public java.util.Map<String, String> waypointNavigationByWorld = new java.util.HashMap<>();
    public boolean minimapShowBiome = false;
    public boolean worldMapShowWaypointNames = true;

    public boolean waypointsEnabled       = false;
    public WaypointDisplay waypointDisplay = WaypointDisplay.BEAM;
    /** Beam width in blocks (square cross-section). */
    public double  waypointBeamWidth      = 0.30;
    /** Multiplier on the screen-space label font size. 1.0 = vanilla 10px. */
    public double  waypointLabelScale     = 1.00;
    /**
     * Horizontal (X/Z) radius in blocks around the stored block position
     * when {@link WaypointDisplay#BLOCK} (or {@link WaypointDisplay#BOTH})
     * is active. The highlight is always exactly one block tall — the
     * radius only widens the floor slab, it never grows vertically.
     * {@code 0} = single block; {@code 1} = 3×3 slab; {@code r} =
     * {@code (2r+1)×(2r+1)} slab.
     */
    public int     waypointBlockRadius    = 0;
    /**
     * Zero follows each waypoint. Otherwise use the chosen RGB with the waypoint fade.
     */
    public int     waypointBlockOutlineColorOverride = 0;
    /** Show the screen-space label (name + distance) above the beam. */
    public boolean waypointShowLabel      = true;
    /** Auto-drop a "Death @ HH:mm" waypoint when the local player dies. */
    public boolean deathWaypointEnabled   = true;
    /** Replace the previous death waypoint instead of accumulating them. */
    public boolean deathWaypointReplacesPrevious = true;
    /**
     * Maximum death waypoints kept when {@link #deathWaypointReplacesPrevious}
     * is off. The oldest (by creation time) is pruned when a new death
     * waypoint would exceed the cap. Values below 1 are treated as 1.
     */
    public int deathWaypointMaxCount = 3;
    /** Color for auto-dropped death waypoints. */
    public int     deathWaypointColor     = 0xFFFF3344;
    /**
     * Per-world lists, keyed by {@link com.aurora.client.util.WorldScope#current()}.
     * GSON serializes nested lists fine; an empty map is created on first
     * use to keep the JSON clean for fresh installs.
     */
    public java.util.Map<String, java.util.List<Waypoint>> waypointsByWorld = new java.util.HashMap<>();

    public enum BlockOverlayMode {
        SOLID, RAINBOW
    }

    // ---- Crosshair ----
    public enum CrosshairStyle { CROSS, DOT, CIRCLE, SQUARE, CUSTOM }

    public boolean        crosshairEnabled = false;
    public CrosshairStyle crosshairStyle   = CrosshairStyle.CROSS;
    public int     crosshairColor     = 0xFFFFFFFF;
    public int     crosshairSize      = 5;
    public int     crosshairThickness = 1;
    public int     crosshairGap       = 2;
    /**
     * Blend the crosshair like vanilla's: it inverts what is behind it, so it
     * stays visible on any background. The colour still applies (white is
     * vanilla's look).
     */
    public boolean crosshairVanillaBlend = false;
    public boolean crosshairAttackIndicatorEnabled = false;
    public int crosshairAttackIndicatorSize = 100;
    public boolean crosshairIndicatorEnabled = false;
    public CrosshairStyle crosshairIndicatorStyle = CrosshairStyle.CROSS;
    public int crosshairIndicatorSize = 5;
    public int crosshairIndicatorThickness = 1;
    public int crosshairIndicatorGap = 2;
    public int crosshairIndicatorColor = 0xFFFF5555; // default reddish so it visibly differs
    public boolean[] crosshairCustomPixels = defaultCustomPixels();
    public int crosshairCustomWidth = 11;
    public int crosshairCustomHeight = 11;
    public boolean[] crosshairIndicatorCustomPixels = defaultCustomPixels();
    public int crosshairIndicatorCustomWidth = 11;
    public int crosshairIndicatorCustomHeight = 11;

    /** Default custom-canvas pattern: single lit pixel dead-center of the 11×11 grid. */
    private static boolean[] defaultCustomPixels() {
        boolean[] out = new boolean[121];
        out[5 * 11 + 5] = true;  // center pixel
        return out;
    }

   // ----Hitboxes----
   public boolean hitboxEnabled = true;
    public boolean hitboxEyeLine = true;
    public boolean hitboxLookDirection = true;
    public double hitboxLookLength = 2.0;
    public int hitboxColor = 0xFFFFFFFF;
    public double hitboxLineWidth = 2.0;          // line width in pixels (GPU-expanded)
    public boolean hitboxProjectileColorEnabled = false;
    public int hitboxProjectileColor = 0xFFFFFF00;
    public double hitboxProjectileLineWidth = 2.0;
    public boolean hitboxTargetEnabled = true;
    public boolean hitboxTargetEyeLine = true;
    public boolean hitboxTargetLookDirection = true;
    public int hitboxTargetColor = 0xFFFF5555;

    // ---- Particle controls ----
    /** Master toggle for the per-particle visibility/scale system. When
     *  off, the ParticleEngine mixin no-ops regardless of the maps below. */
    public boolean particleControlsEnabled = true;
    /** Per-particle visibility, keyed by registry id (e.g. "minecraft:flame").
     *  Absent key ⇒ visible. */
    public Map<String, Boolean> particleVisibility = new HashMap<>();
    /** Per-particle scale multiplier, keyed by registry id. Absent key ⇒ 1.0. */
    public Map<String, Float> particleScale = new HashMap<>();
    /**
     * Per-particle ARGB color overlay, keyed by registry id. Absent key ⇒
     * no tint (vanilla colors). The RGB channels are multiplied into the
     * particle's {@code rCol/gCol/bCol}; the alpha channel controls tint
     * strength (0 = no effect, 255 = full recolor).
     */
    public Map<String, Integer> particleColor = new HashMap<>();

    // ---- Module layouts (anchor + offset for each module id) ----
    public Map<String, ModuleLayout> moduleLayouts = new HashMap<>();

    public static class ModuleLayout implements Cloneable {
        ModuleLayout snapshotCopy() {
            try { return (ModuleLayout) super.clone(); }
            catch (CloneNotSupportedException impossible) { throw new AssertionError(impossible); }
        }

        public HudAnchor anchor;
        public int       offsetX;
        public int       offsetY;
        public boolean   enabled = true;
        public float     scale   = 1.0f;
        public boolean   locked  = false;

        public ModuleLayout() {}
        public ModuleLayout(HudAnchor a, int ox, int oy, boolean en, float sc) {
            this.anchor = a; this.offsetX = ox; this.offsetY = oy;
            this.enabled = en; this.scale = sc;
        }
        public ModuleLayout(HudAnchor a, int ox, int oy, boolean en, float sc, boolean lk) {
            this.anchor = a; this.offsetX = ox; this.offsetY = oy;
            this.enabled = en; this.scale = sc; this.locked = lk;
        }
    }

    // Smooth feel features
    public boolean damageTiltEnabled = false;
    public double damageTiltStrength = 1.0; // fraction of the full 1.8 roll

    public boolean classicDamageTiltActive() { return smoothAnimationsEnabled && damageTiltEnabled; }

    public double effectiveDamageTiltStrength(double vanillaStrength) {
        return classicDamageTiltActive() ? Math.clamp(damageTiltStrength, 0.0, 1.0) : vanillaStrength;
    }

    public boolean hotbarBounceEnabled = false;

    // ---- Container Preview ----
    /** Master switch for the rich container tooltip preview. */
    public boolean containerPreviewEnabled    = true;
    /** Show preview for shulker box items (any color). */
    public boolean containerPreviewShulker    = true;
    /** Show preview for the local player's ender chest items when hovering an Ender Chest item. */
    public boolean containerPreviewEnderChest = true;
    /** Display container data already on a carried block item. */
    public boolean containerPreviewOtherBlocks = true;
    /** Render stack counts under each preview slot. */
    public boolean containerPreviewShowCounts = true;

    // ---- Item Physics ----
    /** Master switch for item-physics rendering tweaks. */
    public boolean itemPhysicsEnabled        = false;
    /** Lay dropped items flat on the ground (suppresses bob + spin while grounded). */
    public boolean itemPhysicsFlatOnGround   = true;
    /** Strength of the in-air X-axis tumble, 0..2. 1.0 ≈ a full flip every ~1.6s at full speed. */
    public double  itemPhysicsTumbleStrength = 1.0;

    // ---- Multiplayer server list ----
    /**
     * Allow reordering servers in the multiplayer server list by click-and-drag
     * instead of vanilla's up/down arrow buttons.
     */
    public boolean serverListDragReorder = true;

    // ---- Per-Sound Volume (0–100% attenuation only, cosmetic) ----
    /** Master toggle for per-sound volume attenuation (0–100% only; never amplifies). */
    public boolean soundVolumesEnabled = true;
    /** Sound event id (e.g. "minecraft:block.portal.ambient") -> attenuation multiplier in [0.0, 1.0]. */
    public java.util.Map<String, Float> soundVolumes = new java.util.LinkedHashMap<>();

    // ---- Keystrokes HUD Module ----
    /** Master toggle for the keystrokes overlay. */
    public boolean keystrokesEnabled = false;
    public enum KeystrokesKeyStyle {
        // FLAT is the Lunar-style key: legend on a flat coloured face (owner, 2026-11-17). The
        // retired TRANSLUCENT shell-and-rim style loads as FLAT.
        @com.google.gson.annotations.SerializedName(value = "FLAT", alternate = {"TRANSLUCENT"}) FLAT("Flat"),
        KEYCAP("3D Keycap");
        private final String label;
        KeystrokesKeyStyle(String label) { this.label = label; }
        public String getLabel() { return label; }
    }
    /** FLAT by default; saved TRANSLUCENT values load as FLAT (owner retired that style, 2026-11-17). */
    public KeystrokesKeyStyle keystrokesKeyStyle = KeystrokesKeyStyle.FLAT;
    /** Show the W/A/S/D movement block (follows your movement keybinds). */
    public boolean keystrokesShowMovement = true;
    /** Show the left/right mouse buttons. */
    public boolean keystrokesShowMouse = true;
    /** Show the middle (pick-block) mouse button. Only used when Show Mouse is on. */
    public boolean keystrokesShowMiddleMouse = true;
    /** Show the rolling clicks-per-second counter. */
    public boolean keystrokesShowCps = true;
    /** Show the spacebar (jump) bar. */
    public boolean keystrokesShowSpacebar = true;
    /** Show the sneak/sprint key row. */
    public boolean keystrokesShowExtra = true;
    /**
     * ARGB accent color used for the pressed state of a key. {@code 0} (the
     * default, R6 Part 2) means "follow the theme accent" — the pressed-key
     * highlight tracks {@code ThemeManager.color(ACCENT)}; any explicit ARGB
     * value overrides it.
     */
    public int keystrokesAccentColor = 0;
    /** Backing panel opacity, 0..1. Key labels are unaffected. */
    public double keystrokesBgOpacity = 0.55;
    /**
     * Additional tracked keys as SDL scancodes (e.g. F = 9),
     * auto-arranged in rows of three below the standard rows. Capped at
     * {@link com.aurora.client.hud.module.KeystrokesModule#MAX_EXTRA_KEYS}.
     */
    public java.util.List<Integer> keystrokesExtraKeys = new java.util.ArrayList<>();

    // ---- Minimap ----
    /** Master toggle for the minimap HUD module. */
    public boolean minimapEnabled = false;
    /** Press to show/hide the minimap. -1 = unbound. */
    public int minimapToggleKey = -1;

    /** Minimap pixel size (edge length — the map is square). */
    public int minimapSize = 128;

    // ---- Scoreboard HUD ----
    /**
     * Master toggle for the Scoreboard HUD module: the vanilla sidebar is
     * replaced by a customizable one. Off keeps vanilla rendering untouched
     * for existing installs, so no migrator is needed.
     */
    public boolean scoreboardEnabled = false;
    /** Background style of the scoreboard module. */
    public HudBackground scoreboardBackground = HudBackground.SOLID;
    /** Flat panel color used when the background is SOLID. */
    public int scoreboardBgColor = -14543302; // 0xFF212121, the theme panel default
    /** Base color for scoreboard text; null keeps vanilla's white. Server formatting still wins where a line has its own color. */
    public Integer scoreboardTextColor = null;
    /** Extra content scale on top of the universal layout scale, 0.5..3. */
    public double scoreboardScale = 1.0;

    // ---- Vanilla HUD Control ----
    /**
     * Master toggle for Vanilla HUD control: exposes vanilla's boss bar,
     * action bar, titles, subtitles, toasts and advancement pop-ups in the
     * HUD editor so they can be moved, scaled or hidden. Off in a fresh
     * install so existing installs stay untouched until enabled.
     */
    public boolean vanillaHudEnabled = false;
    public boolean vanillaHudShowBossBar = true;
    public boolean vanillaHudShowActionBar = true;
    public boolean vanillaHudShowTitles = true;
    public boolean vanillaHudShowSubtitles = true;
    public boolean vanillaHudShowToasts = true;
    public boolean vanillaHudShowAdvancements = true;

    // ---- Inventory HUD ----
    /** Master toggle for the Inventory HUD overlay. Off in a fresh install to keep factory overhead at zero. */
    public boolean inventoryHudEnabled = false;
    /** Inventory HUD panel with slot dividers (SOLID) or floating items (NONE). */
    public HudBackground inventoryHudBgMode = HudBackground.SOLID;
    /** Panel fill color used when {@link #inventoryHudBgMode} is {@link HudBackground#SOLID}. */
    public int inventoryHudBgColor = 0x80000000;
    /** Show stack count numbers on items (durability bars and cooldowns remain visible). */
    public boolean inventoryHudShowCounts = true;
    /** Include the 9 hotbar slots below the 27-slot main inventory. */
    public boolean inventoryHudShowHotbar = false;
    /** Pack only occupied slots into a tight grid instead of keeping the fixed 9x3 layout. */
    public boolean inventoryHudCompact = false;
    /** Hide the Inventory HUD completely when all displayed slots are empty. */
    public boolean inventoryHudHideWhenEmpty = false;

    // ---- Better Hitreg (BetterHitreg by Jass, integrated) ----
    // Only the custom client-side hitreg remains (owner direction
    // 2026-11-15); the tracking, audio, render, practice-arena, color and
    // keybind fields were removed. Old configs and profiles that still carry
    // them load with a "field no longer exists" skip.
    /**
     * Master enable for the whole Better Hitreg feature card. Distinct from
     * the original mod's "custom hitreg" switch (which only gates the
     * client-side hit feedback): when this is off every hitreg mixin is
     * dormant.
     */
    public boolean hitregEnabled = true;

    // One field per kept key of the original hitreg.properties (migrated
    // once by HitregMigrator; the property key is noted on each field). All
    // share the "hitreg" prefix so the card's Reset covers them as one
    // group. hitregDelayMs 0 is NOT "off" (hitregCustomHitreg is the switch).
    /** {@code toggle} — the original "custom hitreg" master: replaces the server's hit feedback with the client's own. */
    public boolean hitregCustomHitreg = true;
    /** {@code hitreg} — ms the client waits before playing its own hit feedback (0 = next frame). */
    public int hitregDelayMs = 0;
    /** {@code safeRegsOnly} */          public boolean hitregSafeRegsOnly = true;
    /** {@code ignoreShieldHolders} */   public boolean hitregIgnoreShieldHolders = false;

    /**
     * Set once {@code HitregMigrator} has run (whether or not a
     * hitreg.properties file existed), so the one-way migration can never
     * fire twice and overwrite settings edited since. Excluded from profile
     * snapshots and from every reset prefix on purpose.
     */
    public boolean migratedHitregProperties = false;

    // ---- Blur panel test harness ----
    /**
     * Press to open the isolated blur-panel test screen. -1 = unbound by
     * default; bind via vanilla Controls → "Blur Panel Test". Verification
     * harness for the blur+tint panel foundation — intentionally not
     * reachable from any other screen.
     */
    public int blurTestKey = -1;

    /**
     * How many blocks fit across the minimap's diameter. Lower = more zoomed-in.
     * A value of 64 means the minimap shows a 64×64 block area centered on the player.
     */
    public int minimapZoom = 64;
    /** Circular (true) vs square (false) minimap shape. */
    public boolean minimapCircular = true;
    /**
     * Rotate the map with the player's facing direction (true) or keep north
     * up (false). Default north-locked — cheaper (no rotation re-sampling)
     * and matches the fullscreen map's fixed orientation.
     */
    public boolean minimapRotateWithPlayer = false;
    /** Show terrain (block colors sampled from the chunk). */
    public boolean minimapShowTerrain = true;
    /** Alpha of the terrain layer (0..1). */
    public double minimapTerrainAlpha = 1.0;
    /**
     * When on, the minimap reads terrain from the World Map's captured
     * region tiles (the same cache the fullscreen map renders from) and only
     * falls back to live chunk sampling for columns not yet captured —
     * cheaper per sample and consistent with the fullscreen map. Ignored
     * whenever the World Map feature is disabled; live sampling covers
     * everything in that case.
     */
    @Deprecated // Legacy serialized preference; both map presentations now always share the engine.
    public boolean minimapUseWorldMapCache = true;
    /** Show waypoints from {@link com.aurora.client.feature.impl.WaypointFeature} as colored dots. */
    public boolean minimapShowWaypoints = true;
    /**
     * Show the block distance next to waypoints pinned to the minimap rim
     * (out-of-view direction/distance indicator). At most four labels.
     */
    public boolean minimapShowWaypointDistance = true;
    /** Show other entities (players, mobs) as dots. */
    public boolean minimapShowEntities = true;
    /** Show hostile mobs (zombies, skeletons, etc.) as red dots. */
    public boolean minimapShowHostiles = false;
    /** Show passive/neutral mobs as green dots. */
    public boolean minimapShowPassives = true;
    /** Show other players as white dots. */
    public boolean minimapShowPlayers = false; // off in a fresh install (ADR 0007)
    /** Show a directional arrow for the player at the center. */
    public boolean minimapShowSelfArrow = true;
    /** Show a coordinate readout below the minimap. */
    public boolean minimapShowCoords = true;
    /** Show a cardinal-direction compass (N/E/S/W) ring around the minimap. */
    public boolean minimapShowCompass = true;
    /** Minimap background mode. */
    public HudBackground minimapBgMode = HudBackground.SOLID;
    /**
     * Minimap border/frame color (ARGB). {@code 0} (factory default) is the
     * follow-accent sentinel resolved via {@code HudText.color()} — ring and
     * compass take the theme accent; any non-zero value wins verbatim
     * (legacy configs that persisted the old black default are unchanged).
     */
    public int minimapBorderColor = 0;
    /** Minimap coordinate text color (ARGB). */
    public int minimapCoordColor = 0xFFFFFFFF;

    // ---- World Map ----
    /**
     * Master toggle for the World Map module card.
     */
    public boolean worldMapEnabled = true;

    /**
     * SDL key that opens the fullscreen world map. Default M.
     */
    public int worldMapKey = 16; // SDL scancode M

    /**
     * Maximum chunks re-sampled into region tiles per client tick — the
     * frame-time budget knob for the capture pipeline. 2 chunks/tick keeps
     * the cost under ~1-2ms while filling a full render distance in a few
     * seconds.
     */
    public int worldMapCaptureBudget = 2;

    /**
     * Region tiles (32×32 chunks, one 512×512 texture each) kept in the
     * RAM/GPU LRU cache. Dirty tiles are saved to disk on eviction.
     */
    public int worldMapCacheRegions = 64;

    // ---- Resource Pack Manager ----
    // The Modrinth browser's own switch (resourcepackBrowserEnabled) was retired on 2026-12-07
    // with its feature card; the browser now opens only from the manager's footer.
    /**
     * Enables folder-aware resource pack discovery and Aurora's folder-aware
     * Resource Pack Manager in Options → Resource Packs.
     */
    public boolean resourcepackFoldersEnabled = true;
    public boolean resourcepackAutoUpdate = false;
    public boolean resourcepackRestore = true;
    public boolean resourcepackBackgroundReload = false;

    // ---- Media Controls & Now Playing HUD ----
    /** Master toggle for cross-platform OS media control keybinds and Windows Now Playing HUD. */
    public boolean mediaControlsEnabled = false;
    /** Displays local music or the Windows media session on the HUD. */
    public boolean mediaNowPlayingHudEnabled = false;
    public boolean mediaLocalMusic = false;
    public int mediaLocalVolume = 35;
    public boolean mediaHudSpectrum = false;
    /** Machine permission. Imported profiles must never enable desktop loopback. */
    public boolean mediaDesktopSpectrum = false;
    public boolean mediaHudShowArtist = true;
    public boolean mediaHudShowProgress = true;
    /** The track's cover art beside the title (Windows: whatever the player publishes). */
    public boolean mediaHudShowArt = true;
    public boolean mediaHudHideWhenIdle = true;
    public int mediaHudMaxWidth = 180;
    public HudBackground mediaHudBgMode = HudBackground.SOLID;
    public int mediaHudBgColor = 0x90000000;
    public int mediaHudTextColor = 0xFFFFFFFF;
    public int mediaPlayPauseKey = -1;
    public int mediaNextKey = -1;
    public int mediaPrevKey = -1;
    public int mediaVolUpKey = -1;
    public int mediaVolDownKey = -1;

    // ---- Memory (ADR 0012) ----
    public int memoryStorageGiB = 0;
    /** Machine-only OBS settings. The credential stays in the OS vault. */
    public boolean memoryStartObs = false;
    public boolean memoryObsStartReplayBuffer = false;
    public int memoryObsAutoPort = 0;
    /** Keeps the last few minutes of play in memory so they can be saved as a clip. */
    public boolean memoryEnabled = false;
    /** How much a clip covers, in seconds; a clip starts at the keyframe before it, up to 30 s earlier. */
    public int memoryLengthSeconds = 120;
    /** The most memory the buffer may use, in MB; the oldest minutes go first. */
    public int memoryBufferMb = 256;
    public int memoryClipKey = -1;
    /** Starts and stops a full recording, written to disk as it goes. */
    public int memoryRecordKey = -1;
    public int memoryPauseKey = -1;
    public int memoryMarkerKey = -1;
    /** Starts a recording on every join. */
    public boolean memoryAutoRecord = false;
    /** A server switch starts the recording's next part instead of ending it. */
    public boolean memoryContinueAcrossServers = true;
    /** The red dot and time in the top-right corner while recording. */
    public boolean memoryRecordingIndicator = true;
    /**
     * Records the player's own microphone into clips, stored on this computer only. Off until
     * the player turns it on; the recording indicator shows while it listens.
     */
    public boolean memoryMicrophone = false;
    /** The capture device's name, or empty for the system's default. */
    public String memoryMicrophoneDevice = "";
    /** Quieter than this, in decibels, counts as silence and isn't recorded. */
    public int memoryMicrophoneThreshold = -50;
    /** Records what other people say over Simple Voice Chat, as the player heard it. */
    public boolean memoryVoiceChat = false;
    /** Video export: a video through FFmpeg, or a folder of PNG frames. */
    public com.aurora.client.memory.MemoryExportPlan.Format memoryExportFormat = com.aurora.client.memory.MemoryExportPlan.Format.MP4;
    public com.aurora.client.memory.MemoryExportPlan.Resolution memoryExportResolution = com.aurora.client.memory.MemoryExportPlan.Resolution.WINDOW;
    public com.aurora.client.memory.MemoryExportPlan.FrameRate memoryExportFrameRate = com.aurora.client.memory.MemoryExportPlan.FrameRate.FPS_60;
    public com.aurora.client.memory.MemoryExportPlan.Quality memoryExportQuality = com.aurora.client.memory.MemoryExportPlan.Quality.HIGH;
    /** Exports record the clip's interface too: chat, scoreboard, boss bar, titles (Window resolution only). */
    public Map<String, com.aurora.client.memory.MemoryPreset> memoryPresets = new HashMap<>();
    public boolean memoryExportHud = false;
    /** Captures Minecraft's own sounds and music into exports via OpenAL loopback; speakers stay silent during export. */
    public boolean memoryExportAudio = true;
    public com.aurora.client.memory.MemoryVideoCodec memoryExportCodec = com.aurora.client.memory.MemoryVideoCodec.H264;
    /** FFmpeg's name for the encoder, or empty to let Memory pick one. */
    public String memoryExportEncoder = "";
    /** Video bitrate in kbps, or 0 to encode to the quality instead. */
    public int memoryExportBitrate = 0;
    /** The Custom resolution's size. */
    public int memoryExportWidth = 1920;
    public int memoryExportHeight = 1080;
    /** A frame rate that isn't one of the presets, or 0 to use {@link #memoryExportFrameRate}. */
    public int memoryExportCustomFps = 0;
    /** Rendered frames blended into each video frame as motion blur; 1 is off. */
    public int memoryExportBlur = 1;
    /** Renders at twice the size and averages down, for smooth edges. */
    public boolean memoryExportSmooth = false;
    public boolean memoryExportMicrophone = true;
    public boolean memoryExportVoiceChat = true;
    /** Game sound in exports, in percent. */
    public int memoryExportGameVolume = 100;
    public com.aurora.client.memory.MemoryAudioCodec memoryExportAudioCodec = com.aurora.client.memory.MemoryAudioCodec.AAC;
    public int memoryExportAudioBitrate = 192;
    /** Adds the game, microphone and voice chat as their own tracks after the mix. */
    public boolean memoryExportSeparateTracks = false;


    public static AuroraConfig get() { return INSTANCE; }

    public static void load() {
        configWritesBlocked = false;
        Path path = configPath();
        Path lastGood = lastGoodPath();
        try {
            AtomicJsonWriter.deleteStaleTemps(path);
            AtomicJsonWriter.deleteStaleTemps(lastGood);
            if (Files.exists(path)) {
                String json = Files.readString(path);
                AuroraConfig loaded = parseConfigJson(json, true);
                loadedFromExistingFile = true;
                INSTANCE = loaded;
                // Snapshot once per launch after a clean load + migration so a
                // later corruption can restore from this file instead of defaults.
                snapshotLastGood(lastGood, loaded);
            } else {
                // Fresh install — record that there was NO prior data, so
                // EffectExpiryMigrator can leave the inclusion list empty
                // (the new paradigm's default) instead of pre-populating it.
                loadedFromExistingFile = false;
                INSTANCE = new AuroraConfig();
                save();
            }
        } catch (Exception e) {
            // IOException (disk problems) or JsonSyntaxException (corrupt
            // file): preserve recoverable input first, then try the last-good
            // snapshot before falling back to defaults. Loading must never
            // crash client init.
            LOGGER.error("Failed to load Aurora config from {}", path, e);
            // Preserve recoverable input before later autosaves can replace it.
            try {
                if (Files.exists(path)) {
                    Path backup = path.resolveSibling("aurora.json.corrupt-" + java.util.UUID.randomUUID() + ".bak");
                    Files.copy(path, backup);
                    LOGGER.info("Backed up unreadable Aurora config to {}", backup.getFileName());
                }
            } catch (IOException backupFailure) {
                configWritesBlocked = true;
                LOGGER.error("Config backup failed; config writes disabled to preserve original", backupFailure);
            }
            if (!restoreFromLastGood(lastGood)) {
                loadedFromExistingFile = false;
                INSTANCE = new AuroraConfig();
                ConfigRecoveryNotices.record("Aurora settings couldn't be read, reset to defaults");
            }
        }
    }

    private static boolean configSetting(String key) {
        if (key.equals("keybindVersion")) return false;
        if (key.equals("themePrimaryColor") || key.equals("themeSecondaryColor") || key.equals("lavaHideOverlay")
                || key.equals("customTitlePanorama") || key.equals("shareAuroraLogo") || key.equals("effectExpiryExcludedEffects")
                || key.equals("motionBlurDirectional")) return true;
        try {
            int flags = AuroraConfig.class.getField(key).getModifiers();
            return !java.lang.reflect.Modifier.isStatic(flags) && !java.lang.reflect.Modifier.isFinal(flags);
        } catch (NoSuchFieldException unknown) {
            return false;
        }
    }

    private static AuroraConfig parseConfigJson(String json, boolean allowPulsarBackup) {
        // Check before migrations add their own schema markers to an empty object.
        var original = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        if (original.entrySet().stream().noneMatch(e -> configSetting(e.getKey()) && !e.getValue().isJsonNull()))
            throw new com.google.gson.JsonParseException("Config has no settings");
        // Theme pre-pass: fold legacy themePrimary/themeSecondary keys
        // into the structured "theme" object and drop malformed theme
        // members so one bad field can't take the whole config down.
        json = ThemeMigrator.migrateConfigJson(json, LOGGER);
        json = PlayerHealthMigrator.migrateConfigJson(json, LOGGER);
        json = FireOverlayMigrator.migrateConfigJson(json, LOGGER);
        json = KeybindMigrator.migrateConfigJson(json, LOGGER);
        json = TextStyleMigrator.migrateConfigJson(json, LOGGER);
        json = TitleBackdrop.migrateConfig(json);
        var root = ResourcePackMigrator.migrateConfig(json);
        if (root.isJsonObject()) {
            NametagMigrator.migrateConfig(root.getAsJsonObject().asMap());
            DisplayMigrator.migrate(root.getAsJsonObject().asMap());
        }
        AuroraConfig loaded = GSON.fromJson(root, AuroraConfig.class);
        if (loaded == null) throw new com.google.gson.JsonParseException("Config is null");
        try {
            if (loaded.pulsarSettings == null) loaded.pulsarSettings = new dev.phenomena.config.Config();
            loaded.pulsarSettings.validate();
        } catch (RuntimeException invalidPulsar) {
            if (allowPulsarBackup) {
                // Preserve the complete input before any autosave replaces the bad member.
                // Other Aurora preferences remain usable.
                try {
                    Files.copy(configPath(), configPath().resolveSibling("aurora.json.pulsar-invalid-" + java.util.UUID.randomUUID() + ".bak"));
                } catch (IOException backupFailure) {
                    configWritesBlocked = true;
                    LOGGER.error("Pulsar settings backup failed; config writes disabled to preserve input", backupFailure);
                }
            }
            LOGGER.warn("Invalid Pulsar settings; using Pulsar defaults", invalidPulsar);
            loaded.pulsarSettings = new dev.phenomena.config.Config();
        }
        loaded.normalizeCollections();
        // Before the explicit choice, arranging a list automatically removed its headings.
        if (loaded.moduleCardOrder != null && !loaded.moduleCardOrder.isEmpty()
                && !com.google.gson.JsonParser.parseString(json).getAsJsonObject().has("moduleCategories"))
            loaded.moduleCategories = false;
        if (loaded.theme == null) loaded.theme = ThemeDefinition.defaults();
        // VANILLA backgrounds are offered only where a vanilla
        // texture backs the module; fold everything else to SOLID.
        HudBackgroundPolicy.normalize(loaded);
        return loaded;
    }

    /** Restores mutable empty collections where persisted data explicitly supplied null. */
    public void normalizeCollections() {
        if (motionBlurType == null) motionBlurType = MotionBlurType.CLASSIC;
        favoriteFeatureIds = DisplayMigrator.destinations(favoriteFeatureIds);
        recentFeatureIds = DisplayMigrator.destinations(recentFeatureIds);
        if (!InfoHud.validOrder(infoPerformanceOrder, 6)) infoPerformanceOrder = 123456;
        if (!InfoHud.validOrder(infoPositionOrder, 5)) infoPositionOrder = 12345;
        if (!InfoHud.validOrder(infoWorldOrder, 4)) infoWorldOrder = 1234;
        if (memoryPresets == null) memoryPresets = new HashMap<>();
        if (moduleLayouts == null) moduleLayouts = new HashMap<>();
        if (particleVisibility == null) particleVisibility = new HashMap<>();
        if (particleScale == null) particleScale = new HashMap<>();
        if (particleColor == null) particleColor = new HashMap<>();
        if (itemScales == null) itemScales = new HashMap<>();
        if (keystrokesExtraKeys == null) keystrokesExtraKeys = new ArrayList<>();
        if (effectExpiryIncludedEffects == null) effectExpiryIncludedEffects = new ArrayList<>();
        if (effectExpiryExcludedEffects == null) effectExpiryExcludedEffects = new HashSet<>();
        if (waypointHiddenGroups == null) waypointHiddenGroups = new HashSet<>();
        if (waypointNavigationByWorld == null) waypointNavigationByWorld = new HashMap<>();
        if (waypointsByWorld == null) waypointsByWorld = new HashMap<>();
        if (soundVolumes == null) soundVolumes = new java.util.LinkedHashMap<>();
        if (playtimePerWorld == null) playtimePerWorld = new HashMap<>();
        if (vanillaKeyModifiers == null) vanillaKeyModifiers = new HashMap<>();
        menuScale = com.aurora.client.ui.util.MenuScale.sanitize(menuScale);
        if (textSize == null) textSize = TextSize.DEFAULT;
        if (startupChimeSound == null) startupChimeSound = ArmorAlertSoundChoice.PLING;
    }

    private static void snapshotLastGood(Path lastGood, AuroraConfig loaded) {
        try {
            WRITER.submit(lastGood, serialize(loaded));
        } catch (Throwable t) {
            LOGGER.warn("Failed to queue last-good snapshot for Aurora config", t);
        }
    }

    private static boolean restoreFromLastGood(Path lastGood) {
        String pending = WRITER.latest(lastGood);
        if (pending == AtomicJsonWriter.DELETED) return false;
        if (pending == null && !Files.exists(lastGood)) return false;
        try {
            String json = pending != null ? pending : Files.readString(lastGood);
            AuroraConfig restored = parseConfigJson(json, false);
            java.time.Instant modified = null;
            if (Files.exists(lastGood)) {
                try { modified = Files.getLastModifiedTime(lastGood).toInstant(); }
                catch (IOException ignored) {}
            }
            String when = ConfigRecoveryNotices.formatTimestamp(modified);
            INSTANCE = restored;
            loadedFromExistingFile = true;
            LOGGER.warn("Restored Aurora config from {} (saved {})", lastGood.getFileName(), when);
            ConfigRecoveryNotices.record("Aurora settings restored from " + when);
            return true;
        } catch (Exception e) {
            LOGGER.error("Last-good Aurora config snapshot {} could not be read; falling back to defaults",
                    lastGood.getFileName(), e);
            return false;
        }
    }

    /** Copy on the client thread. Only the newest queued snapshot needs encoding. */
    public static void save() { save(true); }

    /** A switch or rename changes the pointer without editing the profile's settings. */
    public static void saveProfilePointer() { save(false); }

    public static boolean canSaveConfig() { return !configWritesBlocked; }

    /** Retain the old profile until a config snapshot with the new name has reached disk. */
    public static java.util.concurrent.CompletableFuture<Boolean> persistRename() {
        if (!configWritesBlocked) {
            try {
                var snapshot = new ConfigSnapshot(INSTANCE);
                var written = WRITER.submitLazyWithResult(configPath(), snapshot::json);
                lastSaveMs = System.currentTimeMillis();
                return written;
            } catch (RuntimeException e) {
                LOGGER.error("Failed to snapshot the renamed profile", e);
            }
        }
        return java.util.concurrent.CompletableFuture.completedFuture(false);
    }

    private static void save(boolean edited) {
        if (configWritesBlocked) return;
        try {
            if (edited && INSTANCE.profileBound) INSTANCE.advanceCheckpoint();
            enqueue(new ConfigSnapshot(INSTANCE));
        } catch (RuntimeException e) {
            LOGGER.error("Failed to snapshot Aurora config", e);
        }
    }

    /** One revision and one detached copy for the profile and, when requested, the main file. */
    public static ConfigSnapshot profileSnapshot(boolean includeConfig) {
        INSTANCE.advanceCheckpoint();
        ConfigSnapshot snapshot = new ConfigSnapshot(INSTANCE);
        if (includeConfig && !configWritesBlocked) enqueue(snapshot);
        return snapshot;
    }

    private static void enqueue(ConfigSnapshot snapshot) {
        WRITER.submitLazy(configPath(), snapshot::json);
        lastSaveMs = System.currentTimeMillis();
    }

    AuroraConfig shallowCopy() {
        try { return (AuroraConfig) super.clone(); }
        catch (CloneNotSupportedException impossible) { throw new AssertionError(impossible); }
    }

    long revision() { return checkpointRevision; }

    /**
     * Wall-clock millis of the last {@link #save()} snapshot. Every snapshot
     * carries the playtime counters, so the playtime autosave skips its own
     * full serialization when another save already went out recently.
     */
    public static long lastSaveMs() { return lastSaveMs; }

    /**
     * Persist the config and wait (bounded) until it is on disk. Used on JVM
     * shutdown, where the daemon writer would otherwise be killed. The write
     * goes through the SAME ordered writer as {@link #save()}: an older queued
     * async snapshot is superseded and can never land after this one, and no
     * second thread competes for the temp file (both happened before
     * 2026-10-19 — CONFIG_PERSISTENCE_RELIABILITY_REPORT.md).
     *
     * @return true if the write was confirmed on disk within the bound
     */
    public static boolean saveBlocking() {
        if (configWritesBlocked) return false;
        try {
            WRITER.submit(configPath(), serialize(INSTANCE));
        } catch (Throwable t) {
            LOGGER.error("Failed to serialize Aurora config", t);
            return false;
        }
        boolean ok = WRITER.flush(SHUTDOWN_FLUSH_MS);
        if (!ok) LOGGER.error("Aurora config was NOT confirmed saved; the previous aurora.json is intact");
        return ok;
    }

    /**
     * The config as it should be written to disk. Switches that
     * {@link com.aurora.client.health.FeatureHealth} is holding off for this
     * session (a mixin could not be applied) are written with the player's
     * own value, so a broken session never overwrites a saved preference.
     * With nothing held off this is exactly {@code GSON.toJson(INSTANCE)}.
     */
    private static String serialize(AuroraConfig cfg) {
        Map<String, Boolean> kept = com.aurora.client.health.FeatureHealth.rememberedValues();
        if (kept.isEmpty()) return GSON.toJson(cfg);
        com.google.gson.JsonObject tree = GSON.toJsonTree(cfg).getAsJsonObject();
        for (Map.Entry<String, Boolean> e : kept.entrySet()) {
            if (tree.has(e.getKey())) tree.addProperty(e.getKey(), e.getValue());
        }
        return GSON.toJson(tree);
    }

    /** Waits (bounded) for queued config writes; true if all landed. */
    public static boolean flushPending(long timeoutMs) { return WRITER.flush(timeoutMs); }
}

