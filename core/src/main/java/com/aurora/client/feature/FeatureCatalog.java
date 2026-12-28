package com.aurora.client.feature;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one list of Aurora's features and of the mixins each one depends on
 * (ADR 0004).
 *
 * <p>Everything else derives from here: the Modules grid
 * ({@code module/ModuleManager}) builds its cards from the
 * {@link Tab#MODULES} entries in this order, {@code screen/FeatureRegistry}
 * takes each entry's name and tab from here and adds only the settings UI,
 * and {@code health/FeatureHealth} uses the mixin bindings to turn a feature
 * off when one of its mixins could not be applied. {@code FeatureCatalogTest}
 * keeps this file, {@code aurora.mixins.json}, {@code FeatureRegistry} and
 * {@code AuroraConfig} in agreement.
 *
 * <p>No Minecraft imports: this class belongs to the Minecraft-free core
 * (ADR 0003).
 */
public final class FeatureCatalog {
    private FeatureCatalog() {}

    /** Which tab of the main Aurora screen shows the feature. */
    public enum Tab { MODULES, SETTINGS }

    /**
     * What a feature means for fair play (ADR 0007). The wording here is what
     * {@code docs/FAIR_PLAY.md} tells server owners, so it must stay true.
     */
    public enum FairPlay {
        COSMETIC("Cosmetic", "Changes only how things look or sound on your own screen."),
        VANILLA_INFORMATION("Vanilla equivalent",
                "Shows your own state or information the vanilla game already presents, or extends a setting or tool vanilla already has."),
        INFORMATION_ADVANTAGE("Information advantage",
                "Shows something about other players or the world that vanilla does not present, or allows a view vanilla does not. Ships off."),
        LOCAL_TIMING("Local timing",
                "Changes when something happens on your own screen. What the game sends to the server, and when, is unchanged.");

        public final String label;
        public final String meaning;

        FairPlay(String label, String meaning) {
            this.label = label;
            this.meaning = meaning;
        }
    }

    /**
     * A user-facing feature.
     *
     * @param summary      the short text on the feature's grid card; empty for
     *                     Settings-tab entries, which have no card
     * @param fairPlay     the feature's fair-play class
     * @param fairPlayNote what the feature does, in terms a server owner can check
     * @param offByDefault boolean {@code AuroraConfig} fields that must be
     *                     {@code false} in a fresh install: the feature's own
     *                     switch when the whole feature is an information
     *                     advantage, otherwise the switches inside it that are
     */
    public record Feature(String id, String name, String summary, Tab tab,
                          FairPlay fairPlay, String fairPlayNote, List<String> offByDefault) {}

    /**
     * What one mixin is for.
     *
     * @param mixin    name as listed in {@code aurora.mixins.json}
     * @param provides what stops working without it, as a phrase that
     *                 completes "Not working in this session: ..."
     * @param features ids of the features that need it; empty for mixins
     *                 that serve Aurora as a whole
     * @param gates    boolean {@code AuroraConfig} fields that are forced off
     *                 for the session when the mixin is not working, so the
     *                 rest of the feature does not run half-attached
     * @param yieldsTo mod ids that own the same area: when one is loaded the
     *                 mixin is not applied and stands down (ADR 0009)
     * @param requires mod id the mixin patches into; without it the mixin is
     *                 not applied and stands down; empty for vanilla targets
     * @param ephemeraCapability startup capability advertised by Ephemera when it owns this hook
     */
    public record MixinBinding(String mixin, String provides, List<String> features, List<String> gates,
                               List<String> yieldsTo, String requires, String ephemeraCapability) {
        /**
         * Why this mixin should not be applied, or null when it should.
         * {@code loaded} answers whether a mod id is installed.
         */
        public String standDownReason(java.util.function.Predicate<String> loaded) {
            return standDownReason(loaded, capability -> false);
        }

        public String standDownReason(java.util.function.Predicate<String> loaded,
                                      java.util.function.Predicate<String> ephemeraCapabilities) {
            if (!requires.isEmpty() && !loaded.test(requires)) return "only patches " + requires + ", which is not installed";
            for (String mod : yieldsTo) if (loaded.test(mod)) return "handled by " + mod;
            if (!ephemeraCapability.isEmpty() && loaded.test("ephemera") && ephemeraCapabilities.test(ephemeraCapability)) {
                return "handled by ephemera";
            }
            return null;
        }
    }

    private static final Map<String, Feature> FEATURES = new LinkedHashMap<>();
    private static final Map<String, MixinBinding> MIXINS = new LinkedHashMap<>();
    private static final Map<String, List<String>> FEATURE_GATES = new LinkedHashMap<>();

    /**
     * All boolean {@code AuroraConfig} gate fields owned exclusively by
     * {@code featureId} (used by crash quarantine so disabling one feature
     * turns off all of its switches without touching another feature).
     */
    public static List<String> gatesForFeature(String featureId) {
        return FEATURE_GATES.getOrDefault(featureId, List.of());
    }

    private static void featureGates(String id, String... gates) {
        require(id);
        FEATURE_GATES.put(id, List.of(gates));
    }

    /** Every feature: the Modules grid in card order, then the Settings tab in display order. */
    public static List<Feature> features() {
        return Collections.unmodifiableList(new ArrayList<>(FEATURES.values()));
    }

    /** The features on one tab, in display order. */
    public static List<Feature> featuresOn(Tab tab) {
        List<Feature> out = new ArrayList<>();
        for (Feature f : FEATURES.values()) if (f.tab() == tab) out.add(f);
        return Collections.unmodifiableList(out);
    }

    /** The feature with this id, or null. */
    public static Feature feature(String id) { return FEATURES.get(id); }

    /** The feature with this id; an unknown id is a programming error. */
    public static Feature require(String id) {
        Feature f = FEATURES.get(id);
        if (f == null) throw new IllegalStateException("Feature '" + id + "' is not in FeatureCatalog");
        return f;
    }

    /** Every mixin binding, in {@code aurora.mixins.json} order. */
    public static List<MixinBinding> mixins() {
        return ActiveMixins.BINDINGS;
    }

    /** The adapter manifest selects native hooks; their feature/gate definitions stay here. */
    private static final class ActiveMixins {
        static final List<MixinBinding> BINDINGS = load();
        private static List<MixinBinding> load() {
            try (var stream = FeatureCatalog.class.getResourceAsStream("/aurora.mixins.json")) {
                if (stream == null) throw new IllegalStateException("Missing adapter mixin manifest");
                var manifest = com.google.gson.JsonParser.parseReader(
                        new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                List<MixinBinding> result = new ArrayList<>();
                var names = new java.util.HashSet<String>();
                for (var entry : manifest.getAsJsonArray("client")) {
                    String name = entry.getAsString();
                    MixinBinding binding = MIXINS.get(name);
                    if (binding == null || !names.add(name)) throw new IllegalStateException("Unknown or duplicate adapter mixin: " + name);
                    result.add(binding);
                }
                return List.copyOf(result);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
    }

    /** The binding for this mixin name, or null. */
    public static MixinBinding mixin(String name) { return MIXINS.get(name); }

    private static void module(String id, String name, String summary) {
        FEATURES.put(id, new Feature(id, name, summary, Tab.MODULES, null, "", List.of()));
    }

    private static void setting(String id, String name) {
        FEATURES.put(id, new Feature(id, name, "", Tab.SETTINGS, null, "", List.of()));
    }

    /** Records a feature's fair-play class; every feature gets exactly one call. */
    private static void classify(String id, FairPlay fairPlay, String note, String... offByDefault) {
        Feature f = require(id);
        if (f.fairPlay() != null) throw new IllegalStateException("Feature '" + id + "' is classified twice");
        FEATURES.put(id, new Feature(f.id(), f.name(), f.summary(), f.tab(), fairPlay, note, List.of(offByDefault)));
    }

    /**
     * Starts a binding; chain {@link Binding#gates} when the mixin has config
     * gates, and {@link Binding#yieldsTo} or {@link Binding#requires} when
     * whether it applies depends on another mod (ADR 0009).
     */
    private static Binding mixin(String name, String provides, String... features) {
        Binding b = new Binding(name);
        MIXINS.put(name, new MixinBinding(name, provides, List.of(features), List.of(), List.of(), "", ""));
        return b;
    }

    private record Binding(String name) {
        Binding gates(String... gates) {
            MixinBinding m = MIXINS.get(name);
            MIXINS.put(name, new MixinBinding(name, m.provides(), m.features(), List.of(gates), m.yieldsTo(), m.requires(), m.ephemeraCapability()));
            return this;
        }

        Binding yieldsTo(String... mods) {
            MixinBinding m = MIXINS.get(name);
            MIXINS.put(name, new MixinBinding(name, m.provides(), m.features(), m.gates(), List.of(mods), m.requires(), m.ephemeraCapability()));
            return this;
        }

        Binding requires(String mod) {
            MixinBinding m = MIXINS.get(name);
            MIXINS.put(name, new MixinBinding(name, m.provides(), m.features(), m.gates(), m.yieldsTo(), mod, m.ephemeraCapability()));
            return this;
        }

        Binding yieldsToEphemera(String capability) {
            MixinBinding m = MIXINS.get(name);
            MIXINS.put(name, new MixinBinding(name, m.provides(), m.features(), m.gates(), m.yieldsTo(), m.requires(), capability));
            return this;
        }
    }

    static {
        // ---- Modules grid, in card order ----
        module("zoom", "Zoom", "Optical-style zoom bound to a key. Hold it to narrow your field of view and magnify whatever you're looking at.");
        module("full_bright", "Full Bright", "Overrides Minecraft's gamma so dark areas become fully visible. Caves, the underwater, and night-time terrain light up.");
        module("visual_effects", "Visual Effects", "Adjust motion blur and world color saturation.");
        module("overlays", "Overlays", "Adjust fire, shields, fog, liquid clarity, time, weather and skies.");
        module("player_health", "Health Indicators", "Shows the health of mobs and players above them, as a number or as vanilla's heart bar, and your own health as an exact number on the HUD.");
        module("free_look", "Free Look", "Hold a key to swivel the camera around your character without changing the direction you're actually moving or facing.");
        module("saturation_bar", "Saturation Bar", "Overlays your hidden saturation level on top of the food bar.");
        module("block_overlay", "Block Overlay", "Replaces the thin vanilla block-selection box with a customizable outline and/or colored fill.");
        module("toggle_sprint_sneak", "Sprint & Sneak", "Turns sprint and sneak into press-once toggles instead of hold-to-keep keys.");
        module("alerts", "Alerts", "Icon and text warnings for low armor durability and potion effects about to expire, shown as two draggable HUD modules — Armor Alert and Potion Alert — instead of a shared popup. All alerts share the same sound system.");
        module("crosshair", "Crosshair", "Replaces the vanilla crosshair with a fully customizable one.");
        module("hitbox", "Hitbox", "Choose which entities show hitboxes and style normal and targeted boxes separately.");
        module("better_hitreg", "Better Hitreg", "Client-side hit registration feedback for PvP — plays your hit sound and hurt animation after a latency you choose instead of waiting for the server. Original project by Jass.");
        module("hit_color", "Hit Color", "Recolors the red flash that overlays an entity when it takes damage.");
        module("glint_color", "Glint Color", "Recolors the animated shimmer that enchanted items and armor give off.");
        module("info_module", "Info HUD", "Build a custom debug display with performance, position and world panels.");
        module("cps", "CPS", "Shows your current clicks-per-second as a HUD counter.");
        module("armor_hud", "Armor HUD", "Displays your equipped armor pieces — and optionally your main and off hands — with their remaining durability on the HUD.");
        module("inventory_hud", "Inventory HUD", "Displays your main inventory grid on the HUD — and optionally your hotbar — so you can check supplies at a glance.");
        module("reach_display", "Reach Display", "Shows your last attack distance for five seconds.");
        module("potion_hud", "Potion HUD", "A cleaner replacement for the default status-effect icons, listing your active potion effects with a readable countdown timer.");
        module("nametags", "Nametags", "Style player names and show ping, totem pops and Aurora logos.");
        module("streamer_mode", "Streamer Mode", "Hide names, your skin, coordinates and server addresses on screen.");
        module("ping", "Ping", "Show numeric ping on your HUD or in the tab list.");
        module("totem_pop", "Totem Pop Counter", "Counts how many Totems of Undying you've popped, and optionally tracks nearby players' pops too.");
        module("waypoints", "Waypoints", "Place persistent world markers rendered as beacon beams and/or block highlights.");
        module("container_preview", "Container Preview", "Hover over a shulker box (or your ender chest) in any inventory to see its full contents in a grid tooltip.");
        module("item_physics", "Item Physics", "Gives dropped items more natural physics — they lie flat where they land instead of hovering and spinning.");
        module("particles", "Particles", "Per-particle control over every vanilla particle type — hide ones you find distracting and resize the rest.");
        module("item_scale", "Item Scale", "Resize, rotate and position individual items.");
        module("held_item_seams", "Held Item Seam Fix", "Hides the hairline seams that can appear between the faces of your first-person held items at certain camera angles.");
        module("animations", "Animations", "Adjust player poses, hand movement, item use and camera motion.");
        module("keystrokes", "Keystrokes", "Displays your WASD, mouse, jump, and sneak keys as a HUD overlay that lights up in real time as you press them.");
        module("minimap", "Minimap", "A top-down map of the world around you, shown as a HUD overlay. Renders terrain, waypoints, and nearby entities as colored dots.");
        module("scoreboard", "Scoreboard HUD", "Replaces the vanilla scoreboard sidebar with a HUD module you can move, resize and restyle. Off in a fresh install, so existing installs keep vanilla's sidebar.");
        module("vanilla_hud", "Vanilla HUD", "Move, scale or hide vanilla's boss bar, action bar, titles, subtitles, toasts and advancement pop-ups from the HUD editor.");
        module("world_map", "World Map", "A full-screen, pannable world map of your explored terrain.");
        module("chat", "Chat", "Compact duplicate messages, local timestamps, in-chat search, click-to-copy, player chat heads, chat peek keybind, and per-server chat history.");
        module("media_controls", "Media Controls", "Play local music, control desktop players and show the current track and live spectrum on the HUD.");
        module("memory", "Memory", "Keeps the last few minutes of play so a key can save them as a clip to watch again.");

        module("pulsar", "Pulsar", "Review local combat recordings, compare them and export offline reports.");

        // ---- Settings tab, in display order ----
        setting("custom_title", "Custom Title");
        // No card or page entry since 2026-12-07 (owner): the pack manager and its Modrinth
        // browser are reached from Options -> Resource Packs and Settings -> Tools. The
        // feature still owns the folder mixins, their health notes and crash attribution.
        setting("resourcepack_browser", "Resource Pack Manager");
        setting("text_fonts", "Text & Fonts");
        setting("theme", "Theme");
        // Display Settings ("miscellaneous") was one feature holding these
        // until 2026-11-23; each now has its own fair-play class, mixin
        // health note and reset, and its own entry on a Settings-tab page.
        setting("decoupled_input", "Decoupled Input");
        setting("tab_list", "Tab List");
        setting("text_editing", "Text Editing");
        setting("sound_volumes", "Per-Sound Volume");
        setting("server_list", "Server List");
        // Client optimizations Aurora owns (ADR 0009). Most have no row of
        // their own; the Settings tab's Performance page shows the few with
        // a visible trade-off.
        setting("performance", "Performance");
        // Shown on the Settings tab's Display page with its switch in the header.
        setting("gradient_dither", "Gradient Dithering");
        setting("smooth_fog", "Smooth Fog");

        // ---- Fair play (ADR 0007). docs/FAIR_PLAY.md repeats these lines. ----
        classify("pulsar", FairPlay.INFORMATION_ADVANTAGE, "Records locally observed combat, including opponents, and derives fight analytics and offline reports. It never changes attacks or sends packets.", "pulsarEnabled");
        classify("zoom", FairPlay.VANILLA_INFORMATION, "Narrows the field of view while a key is held, as the vanilla spyglass does.");
        // ADR 0007 also keeps these two visibility aids off despite their vanilla-equivalent class.
        classify("full_bright", FairPlay.VANILLA_INFORMATION, "Extends the vanilla Brightness setting past its maximum, so unlit areas are visible. Off in a fresh install.", "fullBright");
        classify("visual_effects", FairPlay.COSMETIC, "Adjusts world motion blur and color saturation without affecting the HUD.");
        classify("overlays", FairPlay.VANILLA_INFORMATION, "Changes fire, shields and skies. Estimating other players' shield cooldowns from sounds is an information advantage and ships off. Distance fog, fluid clarity and local time and weather overrides ship off.", "shieldStatusShowOthers", "noFogEnabled", "underwaterClarityEnabled", "lavaClarityEnabled", "localTimeEnabled", "localWeatherEnabled");
        classify("player_health", FairPlay.INFORMATION_ADVANTAGE, "Shows the health of nearby mobs and players above them, and your own health to two decimals. Vanilla does not show other players' health. Players have their own switch, also off.", "playerHealthIndicators", "playerHealthShowPlayers", "playerHealthHudEnabled");
        classify("free_look", FairPlay.INFORMATION_ADVANTAGE, "Lets the camera look around without turning the character, a view vanilla does not allow.", "freeLookEnabled");
        classify("saturation_bar", FairPlay.VANILLA_INFORMATION, "Shows your own saturation on the food bar.");
        classify("block_overlay", FairPlay.COSMETIC, "Restyles the outline of the block you are looking at.");
        classify("toggle_sprint_sneak", FairPlay.VANILLA_INFORMATION, "Press-once sprint and sneak, as vanilla's accessibility options offer.");
        classify("alerts", FairPlay.VANILLA_INFORMATION, "Warns about your own armor durability and your own expiring effects, as two HUD modules.");
        classify("crosshair", FairPlay.COSMETIC, "Replaces the crosshair's shape and color.");
        classify("hitbox", FairPlay.VANILLA_INFORMATION, "Draws the hitboxes of the entities the game draws, as vanilla's F3+B does, with custom colors.");
        classify("better_hitreg", FairPlay.LOCAL_TIMING, "Plays your hit's sound, hurt animation and particles on your screen after a delay you choose instead of waiting for the server's copy. It does not change what the game sends for movement or combat, or when, and it sends nothing of its own. The feature is off in a fresh install.", "hitregEnabled");
        classify("hit_color", FairPlay.COSMETIC, "Recolors the flash on an entity that takes damage and sets how long it shows.");
        classify("glint_color", FairPlay.COSMETIC, "Recolors the enchantment glint.");
        classify("info_module", FairPlay.VANILLA_INFORMATION, "Shows FPS, coordinates, biome and similar readouts that the F3 screen also has.");
        classify("cps", FairPlay.VANILLA_INFORMATION, "Counts your own clicks.");
        classify("armor_hud", FairPlay.VANILLA_INFORMATION, "Shows your own armor, hands and their durability.");
        classify("inventory_hud", FairPlay.VANILLA_INFORMATION, "Shows your own inventory slots on the HUD. Off in a fresh install.", "inventoryHudEnabled");
        classify("reach_display", FairPlay.VANILLA_INFORMATION, "Shows the distance of your own last hit.");
        classify("potion_hud", FairPlay.VANILLA_INFORMATION, "Lists your own active effects, as the vanilla effect icons do.");
        classify("ping", FairPlay.VANILLA_INFORMATION, "Shows latency as numbers: your own, and other players' as the tab list already reports it.");
        classify("totem_pop", FairPlay.VANILLA_INFORMATION, "Counts your own totem pops. Counting other players' pops on the HUD is an information advantage and ships off.", "totemShowOthers");
        classify("waypoints", FairPlay.VANILLA_INFORMATION, "Marks positions you chose, and where you died, from your own coordinates.");
        classify("container_preview", FairPlay.VANILLA_INFORMATION, "Shows a shulker box's contents as a grid instead of vanilla's text list, and your ender chest as you last saw it.");
        classify("item_physics", FairPlay.COSMETIC, "Changes how dropped items lie and tumble on your screen.");
        classify("particles", FairPlay.COSMETIC, "Hides, resizes or recolors particle types on your screen.");
        classify("item_scale", FairPlay.COSMETIC, "Changes the size and position of the item in your hand.");
        classify("held_item_seams", FairPlay.COSMETIC, "Hides texture seams on the item in your hand.");
        classify("animations", FairPlay.COSMETIC, "Changes how your own hands, items, camera bob and damage tilt are drawn, your own sneaking pose and the way player models walk backwards, eat, drink, block, shoot, read maps, row, climb and crawl. Use timing, attacks and what is sent to the server are unchanged.");
        classify("keystrokes", FairPlay.VANILLA_INFORMATION, "Shows your own key and mouse presses.");
        classify("minimap", FairPlay.VANILLA_INFORMATION, "A map of terrain your client has loaded, with your waypoints and dots for nearby mobs. Dots for other players are an information advantage and ship off.", "minimapShowPlayers");
        classify("scoreboard", FairPlay.VANILLA_INFORMATION, "Replaces the vanilla scoreboard sidebar with a movable, resizable module that shows the same rows and scores as vanilla. Off in a fresh install.", "scoreboardEnabled");
        classify("vanilla_hud", FairPlay.VANILLA_INFORMATION, "Moves, scales or hides vanilla's boss bar, action bar, titles, subtitles, toasts and advancement pop-ups without adding new information. Off in a fresh install.", "vanillaHudEnabled");
        classify("world_map", FairPlay.VANILLA_INFORMATION, "A full-screen map of terrain you have already visited.");
        classify("resourcepack_browser", FairPlay.COSMETIC, "Organizes resource packs, downloads them from Modrinth and optionally keeps the interface usable during reloads.");
        classify("chat", FairPlay.VANILLA_INFORMATION, "Reformats incoming chat locally (compacting duplicates, adding local timestamps and online player heads, searching, copying, peeking, and keeping longer per-server history). Off in a fresh install; never sends messages or packets.", "chatEnabled");
        classify("memory", FairPlay.INFORMATION_ADVANTAGE, "Keeps the last minutes of what the server sent you and saves them as clips on your computer. Clips can be rewatched with a free camera, a view vanilla does not allow; watching one leaves the world you are in. It only reads incoming packets and never sends any.", "memoryEnabled");
        classify("media_controls", FairPlay.COSMETIC, "Plays local music or controls desktop media. The optional visualizer analyzes local tracks or, with separate permission, Windows playback audio.");
        classify("decoupled_input", FairPlay.LOCAL_TIMING, "Applies mouse movement at the start of each frame instead of later in it. What is sent to the server, and when, is unchanged.");
        classify("tab_list", FairPlay.COSMETIC, "Hides the server header, footer or player heads, highlights your own row and sets background opacity. Shows shared Aurora logos beside names when the player is loaded.");
        classify("nametags", FairPlay.COSMETIC, "Style names, show your own tag in third person and add numeric ping. Showing other players' totem pops is an information advantage and ships off. Logo display and sharing start on and have separate switches.", "nametagTotemPopsEnabled");
        classify("text_editing", FairPlay.VANILLA_INFORMATION, "Adds optional Unicode navigation and undo and redo in single-line text fields, including chat drafts.");
        classify("sound_volumes", FairPlay.COSMETIC, "Lowers or mutes individual sounds (0–100% attenuation only); nothing is made louder than vanilla.");
        classify("streamer_mode", FairPlay.COSMETIC, "Masks your own name, skin, coordinates and server address on your screen, and can replace other players' names with labels. It hides information; it never adds any.", "streamerModeEnabled");
        classify("server_list", FairPlay.VANILLA_INFORMATION, "Reorders the Multiplayer server list by dragging, as vanilla's move buttons do.");
        classify("custom_title", FairPlay.COSMETIC, "Aurora's title screen and menu styling.");
        classify("text_fonts", FairPlay.COSMETIC, "Changes the font.");
        classify("theme", FairPlay.COSMETIC, "Changes the colors of Aurora's own screens.");
        classify("performance", FairPlay.LOCAL_TIMING, "Caches, skips or reschedules work your own client does to load, draw and play sound. A new singleplayer world's loading screen closes half a second sooner; what is sent to a multiplayer server, and when, is unchanged.");
        classify("gradient_dither", FairPlay.COSMETIC, "Adds a fixed pattern of less than half a color step to the sky, fog, clouds and terrain, so smooth gradients do not show bands. Average colors stay the same and nothing becomes easier to see.");
        classify("smooth_fog", FairPlay.COSMETIC, "Replaces Minecraft's linear fog ramp with a smooth S-curve across the exact same fog start and end distances, removing harsh fog rings on distant terrain, sky, clouds and entities.");

        // ---- Mixins, in aurora.mixins.json order ----
        mixin("WindowMixin", "restoring the window before native fullscreen");
        mixin("TitlePanoramaMixin", "Aurora title panoramas", "custom_title").gates("customTitleScreen");
        mixin("TitleScreenMixin", "the Aurora title screen", "custom_title").gates("customTitleScreen");
        mixin("InGameHudMixin", "hiding the vanilla crosshair under Aurora's", "crosshair").gates("crosshairEnabled");
        mixin("ScoreboardSidebarMixin", "replacing the vanilla scoreboard sidebar", "scoreboard").gates("scoreboardEnabled");
        mixin("VanillaBossBarMixin", "moving, scaling or hiding the boss bar", "vanilla_hud").gates("vanillaHudEnabled");
        mixin("VanillaHudOverlayMixin", "moving, scaling or hiding the action bar, titles and subtitles", "vanilla_hud").gates("vanillaHudEnabled");
        mixin("VanillaToastMixin", "moving, scaling or hiding toasts and advancement pop-ups", "vanilla_hud").gates("vanillaHudEnabled");
        mixin("GameRendererMixin", "zooming the view", "zoom").gates("zoomEnabled");
        mixin("RenderTargetMixin", "nothing (kept empty for compatibility)");
        mixin("PlayerListHudMixin", "numeric ping and styling in the tab list", "ping", "tab_list")
                .gates("tabPingEnabled", "tabListHideHeader", "tabListHideFooter", "tabListHighlightSelf", "tabListCustomBackground");
        mixin("PlayerTabHeadsMixin", "hiding player heads in the tab list", "tab_list").gates("tabListHideHeads");
        mixin("PlayerTabLogoMixin", "smoothing tab names and showing Aurora logos", "tab_list", "nametags", "text_fonts").gates("nametagAuroraLogo");
        mixin("InGameHudFoodMixin", "the saturation overlay on the food bar", "saturation_bar").gates("saturationBarEnabled");
        mixin("MouseMixin", "adjusting zoom and mouse sensitivity while zoomed", "zoom").gates("zoomEnabled");
        mixin("EntityMixin", "the Free Look camera", "free_look").gates("freeLookEnabled");
        mixin("CameraUpdateMixin", "the Free Look camera", "free_look")
                .gates("freeLookEnabled");
        mixin("VertexRenderingMixin", "replacing the vanilla block outline", "block_overlay").gates("blockOverlayEnabled");
        mixin("SimpleOptionMixin", "raising brightness past the vanilla limit", "full_bright").gates("fullBright");
        mixin("OptionsGammaSaveMixin", "saving your own brightness while Full Bright is on", "full_bright").gates("fullBright");
        mixin("EntityRenderDispatcherMixin", "replacing the vanilla hitboxes", "hitbox")
                .gates("hitboxEnabled");
        mixin("HitboxVisibleEntitiesMixin", "matching hitboxes to visible entities", "hitbox")
                .gates("hitboxEnabled");
        mixin("GameRendererBobMixin", "the view-bob strength", "animations");
        mixin("SharpHandsMixin", "keeping hands and held items sharp during motion blur", "visual_effects")
                .gates("motionBlurKeepHandsSharp");
        mixin("HeldItemRendererMixin", "the swing animation curve", "animations");
        mixin("MouseAccessor", "decoupled mouse input", "decoupled_input").gates("inputSamplingDecoupled");
        mixin("MinecraftClientRenderMixin", "decoupled mouse input and blurred glass", "decoupled_input")
                .gates("inputSamplingDecoupled", "infoFrameGraph");
        mixin("MixinOverlayTexture", "recoloring the hurt flash", "hit_color").gates("hitColorEnabled");
        mixin("EquipmentLayerRendererMixin", "tinting armor and trims with the hit color", "hit_color")
                .gates("hitColorTintArmor", "hitColorTintArmorTrims");
        mixin("HitColorFlashLengthMixin", "the hurt flash length", "hit_color").gates("hitColorEnabled");
        mixin("ReloadableTextureMixin", "recoloring the enchantment glint", "glint_color").gates("glintColorEnabled");
        mixin("GlintRenderTypesMixin", "Alternative Glint", "glint_color").gates("glintColorAlternative");
        mixin("pulsar.MinecraftMixin", "Pulsar empty-swing observations", "pulsar").gates("pulsarEnabled");
        mixin("pulsar.GameModeMixin", "Pulsar attack observations", "pulsar").gates("pulsarEnabled");
        mixin("pulsar.LivingEntityMixin", "Pulsar jump observations", "pulsar").gates("pulsarEnabled");
        mixin("pulsar.PacketListenerMixin", "Pulsar server evidence", "pulsar").gates("pulsarEnabled");
        mixin("GlintBufferSourceMixin", "Alternative Glint", "glint_color").gates("glintColorAlternative");
        mixin("RenderTypesGlintAccessor", "Alternative Glint", "glint_color").gates("glintColorAlternative");
        mixin("InGameHudPotionOverlayMixin", "hiding the vanilla effect icons behind the Potion HUD", "potion_hud");
        mixin("NoFogMixin", "pushing back the distance fog", "overlays").gates("noFogEnabled");
        mixin("UnderwaterClarityMixin", "underwater clarity", "overlays").gates("underwaterClarityEnabled");
        mixin("MouseClickTrackerMixin", "counting clicks for the CPS readouts", "cps", "keystrokes");
        mixin("DamageTiltMixin", "the 1.8-style damage tilt", "animations").gates("damageTiltEnabled");
        mixin("HandMotionMixin", "hand sway, first-person item use and classic block poses", "animations")
                .gates("animBlockHitSwing", "animFirstPersonBrush", "animFirstPersonGoatHorn");
        mixin("HandEquipMixin", "skipping equip dips and slot-only re-equip", "animations").gates("animNoUseDip", "animNoCooldownDip");
        mixin("RetroBodyTurnMixin", "retro backwards walking", "animations").gates("animRetroBackwardsWalk");
        mixin("AvatarMotionStateMixin", "player motion snapshots", "animations")
                .gates("animArchery", "animMapReading", "animRowing", "animLadder", "animSprint", "animSwim", "animGlide").yieldsTo("notenoughanimations");
        mixin("AvatarMotionMixin", "player motion sampling", "animations")
                .gates("animArchery", "animMapReading", "animRowing", "animLadder", "animSprint", "animSwim", "animGlide").yieldsTo("notenoughanimations");
        mixin("ThirdPersonPoseMixin", "third-person item use, movement and crawling", "animations")
                .gates("animConsumePose", "animDetailedConsume", "animBrush", "animGoatHorn", "animShieldTracking",
                        "animCrawl", "animArchery", "animMapReading", "animRowing", "animLadder", "animSprint", "animSwim", "animGlide").yieldsTo("notenoughanimations");
        mixin("ThirdPersonDrinkMixin", "tipping food and drinks in third person", "animations")
                .gates("animConsumePose", "animDetailedConsume").yieldsTo("notenoughanimations");
        mixin("RemoteItemUseMixin", "keeping other players' item use in time", "animations")
                .gates("animConsumePose", "animDetailedConsume", "animBrush", "animGoatHorn", "animShieldTracking",
                        "animArchery").yieldsTo("notenoughanimations");
        mixin("ClassicSneakPoseMixin", "the classic sneak pose", "animations").gates("animClassicSneak");
        mixin("HotbarItemBounceMixin", "the hotbar item bounce", "animations").gates("hotbarBounceEnabled");
        mixin("AuroraLoginBrandMixin", "including Aurora in the login brand", "nametags").gates("shareAuroraLogo");
        mixin("AuroraLogoOptionsMixin", "sharing your Aurora logo", "nametags").gates("shareAuroraLogo");
        mixin("AvatarSkinPartsAccessor", "reading shared Aurora logos", "nametags").gates("nametagAuroraLogo");
        mixin("PlayerEntityRendererMixin", "smooth nametags, Aurora logos, ping, totem pops and Streamer Mode masking", "nametags", "streamer_mode", "text_fonts")
                .gates("nametagAuroraLogo", "nametagPingEnabled", "nametagTotemPopsEnabled", "streamerModeEnabled");
        mixin("LivingEntityRendererNameTagMixin", "showing your own nametag in third person", "nametags")
                .gates("nametagStyleShowSelf");
        mixin("NameTagStyleMixin", "nametag scale and background opacity", "nametags")
                .gates("nametagStyleCustomBackground");
        mixin("NameTagShadowMixin", "drop shadow on nametag text", "nametags")
                .gates("nametagStyleTextShadow");
        mixin("LivingEntityRendererExtractMixin", "entity health labels", "player_health")
                .gates("playerHealthIndicators");
        mixin("LavaClarityMixin", "lava clarity", "overlays").gates("lavaClarityEnabled");
        mixin("LavaOverlayMixin", "hiding and adjusting the first-person fire and lava overlay", "overlays")
                .gates("fireOverlayHide");
        mixin("LocalTimeMixin", "client-side local time override", "overlays").gates("localTimeEnabled");
        mixin("LocalWeatherMixin", "client-side local weather override", "overlays").gates("localWeatherEnabled");
        mixin("CustomSkyMixin", "custom skies, celestial visibility and star brightness", "overlays")
                .gates("customSkyHideVoid");
        mixin("ClientPlayerAttackMixin", "limiting entity health to entities you attacked", "player_health")
                .gates("playerHealthOnlyAttacked");
        mixin("ClientPlayNetworkHandlerWorldJoinMixin", "clearing per-entity caches when you change worlds");
        mixin("HeldItemRendererTweaksMixin", "item scale, legacy swing arc and shield position", "item_scale", "animations", "overlays")
                .gates("itemScaleEnabled", "smoothAnimationsEnabled", "shieldTweaksEnabled", "shieldStatusEnabled");
        mixin("HeldItemSeamFixMixin", "the held item seam fix", "held_item_seams").gates("fixHeldItemSeams");
        mixin("PlayerHealthLabelMixin", "entity health labels", "player_health").gates("playerHealthIndicators");
        mixin("ParticleAccessor", "resizing and recoloring particles", "particles")
                .gates("particleControlsEnabled");
        mixin("ClientPacketListenerEntityEventMixin", "counting totem pops", "totem_pop", "nametags").gates("totemPopEnabled", "nametagTotemPopsEnabled");
        mixin("ItemTooltipImageMixin", "container previews in tooltips", "container_preview").gates("containerPreviewEnabled");
        mixin("ItemContainerContentsTooltipMixin", "container previews in tooltips", "container_preview")
                .gates("containerPreviewEnabled");
        mixin("ItemEntityRendererExtractMixin", "dropped item physics", "item_physics").gates("itemPhysicsEnabled");
        mixin("ItemEntityRendererSubmitMixin", "dropped item physics", "item_physics").gates("itemPhysicsEnabled");
        mixin("ItemEntityRenderStateMixin", "dropped item physics", "item_physics").gates("itemPhysicsEnabled");
        mixin("ParticleEngineMixin", "hiding, resizing and recoloring particles", "particles").gates("particleControlsEnabled");
        mixin("PlayerItemInHandLayerMixin", "the shield status color in third person", "overlays").gates("shieldStatusEnabled");
        mixin("ShieldSpecialRendererMixin", "the shield status color", "overlays").gates("shieldStatusEnabled");
        mixin("ShieldSoundMixin", "estimating other players' shield cooldowns", "overlays").gates("shieldStatusShowOthers");
        mixin("MixinFont", "Aurora's fonts", "text_fonts");
        // Gateless on purpose (ADR 0004's "harmless alone" arm): it only
        // maintains the window-scope counter, read while textRendererMode is
        // AURORA_ONLY (an enum, so it cannot be a boolean gate); when the mixin
        // is not working AURORA_ONLY falls back to the open-screen check and
        // this binding makes FeatureHealth report that on Text & Fonts.
        mixin("ScreenTextScopeMixin", "scoping the custom font to Aurora windows", "text_fonts");
        mixin("MenuMouseMixin", "scaling menu pointer coordinates on 26.4", "theme");
        mixin("ScreenMenuScaleMixin", "scaling Aurora windows independently of Minecraft's GUI scale", "theme");
        mixin("MouseMenuScaleMixin", "converting pointer coordinates for Aurora's Menu size", "theme");
        mixin("TrueTypeProviderDefinitionMixin", "crisp Aurora fonts at every GUI scale", "text_fonts");
        // Distance-field text is the only text path; raster text is the fallback while these are not working.
        // ImmediatelyFast needs no stand-down: its font_atlas_resizing enlarges Aurora's SDF pages too,
        // and SDF glyphs use each page's actual size (2026-11-20).
        mixin("SdfFontManagerMixin", "smooth scaling for custom text", "text_fonts")
                .yieldsTo("modernui", "caxton");
        mixin("SdfGlyphRenderStateMixin", "smooth scaling for custom text", "text_fonts")
                .yieldsTo("modernui", "caxton");
        mixin("SdfGuiTextMixin", "smooth scaling for custom text", "text_fonts")
                .yieldsTo("modernui", "caxton");
        // Gateless on purpose (ADR 0004's "harmless alone" arm): it only records that the Shader Loader applied, so
        // SDF text and shader-drawn shapes do not judge a compile made before Aurora's shaders were visible (RRLS).
        // When it is not working they decide as they did before it existed.
        mixin("ShaderManagerAppliedMixin", "waiting for the shader loader before compiling Aurora's shaders", "text_fonts");
        mixin("FontManagerAccessor", "crisp Aurora fonts at every GUI scale", "text_fonts");
        mixin("FontSetAccessor", "crisp Aurora fonts at every GUI scale", "text_fonts");
        mixin("MinecraftFontManagerAccessor", "crisp Aurora fonts at every GUI scale", "text_fonts");
        mixin("ScreenshotMixin", "blurred glass (it cannot be paused safely during screenshots)");
        mixin("GuiRendererGlassMixin", "blurred glass (26.1 captures must run after the world is drawn)");
        mixin("BrowserBackgroundMixin", "title backdrop on settings, server and world screens", "custom_title").gates("customTitleScreen");
        mixin("WorldDetailsMixin", "world description contrast", "custom_title").gates("customTitleScreen");
        mixin("WorldTabMixin", "world creation tabs", "custom_title").gates("customTitleScreen");
        mixin("BrowserTextMixin", "server and world menu styling", "custom_title").gates("customTitleScreen");
        mixin("BrowserWidthMixin", "server and world menu styling", "custom_title").gates("customTitleScreen");
        mixin("ServerFormMixin", "server address forms", "custom_title").gates("customTitleScreen");
        mixin("WorldFooterMixin", "world creation divider", "custom_title").gates("customTitleScreen");
        mixin("WorldFormMixin", "world creation layout", "custom_title").gates("customTitleScreen");
        mixin("BrowserListMixin", "server and world selection cards", "custom_title").gates("customTitleScreen");
        // Optional window styling checks its own health so an IAS change cannot disable the title screen.
        mixin("IasScreenMixin", "In-Game Account Switcher windows").requires("ias");
        mixin("IasEntryMixin", "In-Game Account Switcher rows").requires("ias");
        mixin("IasSkinMixin", "In-Game Account Switcher skin preview").requires("ias");
        mixin("IasFieldMixin", "In-Game Account Switcher field surrounds").requires("ias");
        mixin("AbstractButtonMixin", "Aurora styling on vanilla buttons", "custom_title").gates("customTitleScreen");
        mixin("EditBoxMixin", "Aurora styling on text fields", "custom_title").gates("customTitleScreen");
        mixin("TextEditingMixin", "Unicode navigation and undo in text fields", "text_editing")
                .gates("textEditingUnicode", "textEditingUndo").yieldsTo("modernui");
        mixin("ServerListDragReorderMixin", "drag-to-reorder in the server list", "server_list").gates("serverListDragReorder");
        mixin("SelectionListDragOffsetMixin", "moving server rows apart while one is dragged", "server_list").gates("serverListDragReorder");
        mixin("SoundVolumeMixin", "per-sound volume attenuation (0–100%)", "sound_volumes").gates("soundVolumesEnabled");
        mixin("StreamerSkinMixin", "hiding your own skin in Streamer Mode", "streamer_mode").gates("streamerModeEnabled");
        mixin("StreamerPlayerInfoSkinMixin", "hiding your own tab-list skin in Streamer Mode", "streamer_mode").gates("streamerModeEnabled");
        mixin("StreamerTabNameMixin", "masking player names in the tab list in Streamer Mode", "streamer_mode").gates("streamerModeEnabled");
        mixin("StreamerChatMixin", "redacting names and server addresses in chat in Streamer Mode", "streamer_mode").gates("streamerModeEnabled");
        mixin("StreamerDirectJoinMixin", "masking the Direct Connection IP field in Streamer Mode", "streamer_mode").gates("streamerModeEnabled");
        mixin("StreamerManageServerMixin", "masking the Edit Server IP field in Streamer Mode", "streamer_mode").gates("streamerModeEnabled");
        mixin("StreamerConnectScreenMixin", "redacting server addresses while connecting in Streamer Mode", "streamer_mode").gates("streamerModeEnabled");
        mixin("StreamerServerEntryMixin", "masking raw IP titles in the server list in Streamer Mode", "streamer_mode").gates("streamerModeEnabled");
        mixin("ChatComponentSuiteMixin", "Chat Suite formatting, compact duplicates, chat heads, longer history and Chat Peek", "chat").gates("chatEnabled");
        mixin("ChatScreenSuiteMixin", "Chat Suite in-chat search and click-to-copy", "chat").gates("chatEnabled");
        mixin("MultiplayerServerListWidgetMixin", "numeric ping in the server list", "ping");
        mixin("ClientLevelWorldMapMixin", "refreshing the maps when a block changes", "world_map", "minimap");
        mixin("ItemStackRenderStateAccessor", "flat item icons in Aurora screens");
        mixin("ItemLayerQuadsAccessor", "flat item icons in Aurora screens");
        mixin("ScreenPanoramaAccessor", "blurred glass over the menu panorama");
        mixin("KeyMappingComboMixin", "Ctrl, Shift and Alt combos on key bindings");
        mixin("KeyMappingGlobalMatchMixin", "Ctrl, Shift and Alt combos on screenshot, fullscreen and global shortcuts");
        mixin("KeyBindsScreenComboMixin", "Ctrl, Shift and Alt combos in the Controls screen");
        mixin("KeyBindsListEntryConflictMixin", "keybind conflict warnings for Aurora and profile hotkeys in Controls");
        mixin("PackRecoveryMixin", "resource pack recovery", "resourcepack_browser")
                .gates("resourcepackRestore", "resourcepackAutoUpdate");
        mixin("HardwareTimerMixin", "GPU frame timing", "info_module").gates("infoShowGpu");
        mixin("BackgroundReloadMixin", "background resource pack reloads", "resourcepack_browser")
                .gates("resourcepackBackgroundReload").yieldsTo("rrls");
        mixin("FolderRepositorySourceMixin", "discovering resource packs inside subfolders", "resourcepack_browser")
                .gates("resourcepackFoldersEnabled");
        mixin("PackSelectionScreenMixin", "folder-aware resource pack manager in Options", "resourcepack_browser")
                .gates("resourcepackFoldersEnabled");
        // ---- Performance (ADR 0009) ----
        mixin("LevelLoadTrackerMixin", "skipping the level loading delay", "performance")
                .gates("perfSkipLevelLoadDelay").yieldsTo("ephemera");
        // Entity Culling and Ephemera own occlusion culling of entities and block
        // entities. Sodium's entity culling works per section and composes
        // with this; MoreCulling, ImmediatelyFast and EMF use neither seam.
        mixin("OcclusionFrameMixin", "skipping entities hidden behind terrain", "performance")
                .gates("perfEntityOcclusion").yieldsTo("entityculling", "ephemera");
        mixin("OcclusionBodyMixin", "skipping entities hidden behind terrain", "performance")
                .gates("perfEntityOcclusion").yieldsTo("entityculling", "ephemera");
        mixin("OcclusionChestMixin", "skipping entities hidden behind terrain", "performance")
                .gates("perfEntityOcclusion").yieldsTo("entityculling", "ephemera");
        mixin("OcclusionDirtyMixin", "skipping entities hidden behind terrain", "performance")
                .gates("perfEntityOcclusion").yieldsTo("entityculling", "ephemera");
        mixin("OcclusionLeashMixin", "skipping entities hidden behind terrain", "performance")
                .gates("perfEntityOcclusion").yieldsTo("entityculling", "ephemera");
        mixin("MinecraftProfileAccessor", "startup without waiting for the profile", "performance").gates("perfNoProfileWait");
        mixin("InitialScreensProfileMixin", "startup without waiting for the profile", "performance").gates("perfNoProfileWait");
        mixin("SoundEngineListenerMixin", "skipping unchanged sound listener updates", "performance")
                .gates("perfSoundListenerThrottle").yieldsTo("ephemera");
        mixin("DebugScreenEntryCacheMixin", "the F3 entry cache", "performance")
                .gates("perfDebugEntryCache").yieldsTo("ephemera");
        mixin("FontDecorationMergeMixin", "merged underline and strikethrough quads", "performance")
                .gates("perfMergeTextDecorations").yieldsToEphemera("engine_ownership");
        // ModernFix (5.27.20) only makes unihex providers lazy; it owns no FontManager or FontSet work.
        mixin("FontManagerDeferredMixin", "preparing unused Aurora fonts on first use", "performance")
                .gates("perfDeferAuroraFonts");
        mixin("FontSetDeferredMixin", "preparing unused Aurora fonts on first use", "performance")
                .gates("perfDeferAuroraFonts");
        mixin("MipmapGeneratorFastMixin", "faster sprite mipmap generation", "performance")
                .gates("perfFastMipmaps").yieldsTo("ephemera");
        mixin("UnihexProviderCacheMixin", "reusing unchanged vanilla Unifont tables across reloads", "performance")
                .gates("perfUnihexCache").yieldsTo("modernfix", "modernui", "caxton", "ephemera");
        mixin("ModelLoadCacheMixin", "reusing unchanged vanilla unbaked models across reloads", "performance")
                .gates("perfModelLoadCache").yieldsTo("modernfix", "ephemera");
        mixin("BlockStateLoadCacheMixin", "reusing unchanged vanilla blockstate definitions across reloads", "performance")
                .gates("perfModelLoadCache").yieldsTo("modernfix", "ephemera");
        mixin("ClientItemLoadCacheMixin", "reusing unchanged vanilla item definitions across reloads", "performance")
                .gates("perfModelLoadCache").yieldsTo("modernfix", "ephemera");
        // Updated Ephemera owns both sprite and glint redraw cadence. ImmediatelyFast's
        // batch_animated_item_updates moves animated items
        // into its own atlas subclass and redraws them in one batch; keeping
        // their slots there freezes them (26.3 set A, 2026-11-12).
        mixin("TextureManagerAnimationMixin", "redrawing animated GUI items only when they change", "performance")
                .gates("perfGuiItemBaking").yieldsTo("immediatelyfast").yieldsToEphemera("engine_ownership");
        mixin("ItemStackRenderStateAnimationMixin", "redrawing animated GUI items only when they change", "performance")
                .gates("perfGuiItemBaking").yieldsTo("immediatelyfast").yieldsToEphemera("engine_ownership");
        mixin("CuboidItemModelAnimationMixin", "redrawing animated GUI items only when they change", "performance")
                .gates("perfGuiItemBaking").yieldsTo("immediatelyfast").yieldsToEphemera("engine_ownership");
        mixin("GuiItemAtlasBakingMixin", "redrawing animated GUI items only when they change", "performance")
                .gates("perfGuiItemBaking").yieldsTo("immediatelyfast").yieldsToEphemera("engine_ownership");
        // Glint-only items leave the animated set, so ImmediatelyFast's
        // animated atlas never sees them and needs no stand-down.
        mixin("ItemStackRenderStateGlintMixin", "redrawing glinting GUI items only when the glint moves", "performance")
                .gates("perfGuiGlintBaking").yieldsToEphemera("engine_ownership");
        mixin("CuboidItemModelGlintMixin", "redrawing glinting GUI items only when the glint moves", "performance")
                .gates("perfGuiGlintBaking").yieldsToEphemera("engine_ownership");
        mixin("GuiItemAtlasGlintMixin", "redrawing glinting GUI items only when the glint moves", "performance")
                .gates("perfGuiGlintBaking").yieldsToEphemera("engine_ownership");
        mixin("OversizedItemGlintMixin", "redrawing glinting GUI items only when the glint moves", "performance")
                .gates("perfGuiGlintBaking").yieldsToEphemera("engine_ownership");
        mixin("TextureTransformAccessor", "redrawing glinting GUI items only when the glint moves", "performance")
                .gates("perfGuiGlintBaking").yieldsToEphemera("engine_ownership");
        // No mod owns this. ImmediatelyFast's animated atlas draws through
        // GuiItemAtlas.drawToSlot, the scope. Sodium bakes flat items with its
        // ImprovedItemModelBuilder (the side faces stay ordinary quads) and
        // writes quads in BufferBuilder.putBakedQuad, below the call site
        // wrapped here. EMF/ETF, Iris and Continuity do not touch these quads,
        // and MoreCulling's item culling is for item frames.
        mixin("BakedQuadEdgeOnMixin", "leaving out GUI item faces that cover no pixel", "performance")
                .gates("perfGuiFlatFaces");
        mixin("GuiItemAtlasFlatFacesMixin", "leaving out GUI item faces that cover no pixel", "performance")
                .gates("perfGuiFlatFaces");
        mixin("ItemFeatureRendererFlatFacesMixin", "leaving out GUI item faces that cover no pixel", "performance")
                .gates("perfGuiFlatFaces");
        // VulkanMod (26.1) replaces OpenGL rendering; Ephemera owns engine GL dispatch caching;
        // an Iris shader pack is checked at draw time.
        mixin("GlTextureMipCacheMixin", "caching OpenGL texture mip-range parameters", "performance")
                .gates("perfGlDispatch").yieldsTo("vulkanmod", "ephemera");
        mixin("GlCommandEncoderDispatchMixin", "skipping redundant OpenGL draw-setup driver calls", "performance")
                .gates("perfGlDispatch").yieldsTo("vulkanmod", "ephemera");
        mixin("FrameBufferCacheMixin", "caching single-target OpenGL framebuffer lookups", "performance")
                .gates("perfGlDispatch").yieldsTo("vulkanmod", "ephemera");
        mixin("VertexArrayCacheSeparateMixin", "caching OpenGL vertex array lookups by format array identity", "performance")
                .gates("perfGlDispatch").yieldsTo("vulkanmod", "ephemera");
        mixin("SpriteContentsMipsAccessor", "freeing uploaded sprite mipmaps", "performance")
                .gates("perfFreeSpriteMipmaps").yieldsTo("ephemera");
        mixin("TextureAtlasFreeMipsMixin", "freeing uploaded sprite mipmaps", "performance")
                .gates("perfFreeSpriteMipmaps").yieldsTo("ephemera");
        // Polytone selects custom depth nodes; Gnetum routes HUD submissions into its own layers;
        // Only some Ephemera ports provide their own GUI layering.
        mixin("GuiRenderStateNodeMixin", "faster GUI layering", "performance")
                .gates("perfGuiLayering").yieldsTo("polytone", "gnetum").yieldsToEphemera("gui_layering");
        mixin("GuiRenderStateLayeringMixin", "faster GUI layering", "performance")
                .gates("perfGuiLayering").yieldsTo("polytone", "gnetum").yieldsToEphemera("gui_layering");
        mixin("GuiRendererElementOrderMixin", "faster GUI layering", "performance")
                .gates("perfGuiLayering").yieldsTo("polytone", "gnetum").yieldsToEphemera("gui_layering");
        mixin("FormattedBidiReorderMixin", "skipping bidirectional reordering for left-to-right text", "performance")
                .gates("perfLeftToRightText").yieldsTo("modernui", "caxton", "ephemera");
        // VulkanMod (26.1) compiles shaders its own way; an Iris shader pack is checked at draw time.
        mixin("GradientDitherSourceMixin", "dithered sky, fog and terrain shaders", "gradient_dither")
                .gates("gradientDither").yieldsTo("vulkanmod").yieldsToEphemera("world_visual_ownership");
        mixin("GradientDitherPipelineMixin", "dithered sky, fog and terrain shaders", "gradient_dither")
                .gates("gradientDither").yieldsTo("vulkanmod").yieldsToEphemera("world_visual_ownership");
        mixin("SmoothFogSourceMixin", "smooth fog curve in world shaders", "smooth_fog")
                .gates("smoothFog").yieldsTo("vulkanmod").yieldsToEphemera("world_visual_ownership");
        mixin("SmoothFogPipelineMixin", "smooth fog curve in world shaders", "smooth_fog")
                .gates("smoothFog").yieldsTo("vulkanmod").yieldsToEphemera("world_visual_ownership");
        for (String hitreg : List.of("AttackMixin", "DamageMixin", "EntityAccessor", "NetworkMixin",
                "PlayerMixin", "ServerMixin")) {
            // Better Hitreg's timing core only works whole: one missing piece
            // (the server-copy cancel without the local replay, say) is worse
            // than none, so any failure turns the entire feature off.
            mixin("hitreg." + hitreg, "Better Hitreg", "better_hitreg").gates("hitregEnabled");
        }
        mixin("memory.ServerDataAccessor", "the recording preference for the incoming server", "memory").gates("memoryEnabled");
        mixin("memory.ConnectionMemoryMixin", "recording packets the client handles as they arrive", "memory").gates("memoryEnabled");
        mixin("memory.PacketProcessorMemoryMixin", "recording packets in the order the client applies them", "memory").gates("memoryEnabled");
        mixin("memory.QueuedPacketMemoryMixin", "recording packets in the order the client applies them", "memory").gates("memoryEnabled");
        mixin("memory.PlayerInfoUpdatePacketAccessor", "the tab list in Memory keyframes and the viewer's camera", "memory").gates("memoryEnabled");
        mixin("memory.BossHealthOverlayAccessor", "boss bars in Memory keyframes", "memory").gates("memoryEnabled");
        // Gateless on purpose (ADR 0004's "harmless alone" arm): it acts only while a clip is being watched.
        mixin("memory.MemoryPauseMixin", "the Memory viewer's controls on Esc and its keys", "memory");
        // Gateless on purpose, like the pause hook: each acts only while a clip is being watched.
        mixin("memory.MemoryFovMixin", "the field of view of Memory's camera paths", "memory");
        mixin("memory.MemoryRollMixin", "the roll of Memory's camera paths", "memory");
        mixin("memory.MemoryNametagMixin", "hiding nametags in Memory clips", "memory");
        mixin("memory.MemoryEntityVisibilityMixin", "hiding entities in Memory clips", "memory");
        mixin("memory.MemoryTerrainMixin", "hiding blocks in Memory clips", "memory");
        mixin("memory.MemorySceneMixin", "hiding block entities and the sky in Memory clips", "memory");
        mixin("memory.MemoryCloudsMixin", "hiding clouds in Memory clips", "memory");
        mixin("memory.MemoryParticlesMixin", "hiding particles in Memory clips", "memory");
        mixin("memory.MemoryFogMixin", "clearing fog in Memory clips", "memory");
        mixin("memory.MemoryChatMixin", "a Memory clip's chat above the viewer's bar", "memory");
        mixin("memory.MemoryExportClockMixin", "the steady clock of Memory's video export", "memory");
        mixin("memory.MemoryExportCaptureMixin", "reading frames back for Memory's video export", "memory");
        mixin("memory.MemoryExportAudioLibraryMixin", "switching OpenAL to loopback for Memory's audio export", "memory");
        mixin("memory.MemoryExportAudioEngineMixin", "syncing Minecraft's sound engine during Memory's audio export", "memory");
        mixin("memory.MemoryExportCameraMixin", "the export aspect ratio of Memory's video export", "memory");
        // VulkanMod (26.1) presents frames its own way, so the preview has no blit to redirect.
        mixin("memory.MemoryExportPresentMixin", "the scaled preview of Memory's video export", "memory")
                .yieldsTo("vulkanmod");
        mixin("CrashReportMixin", "attributing Aurora crashes and quarantining crashing features");

        // ---- Feature-level boolean gates (owned exclusively by each feature for crash quarantine) ----
        featureGates("zoom", "zoomEnabled");
        featureGates("full_bright", "fullBright");
        featureGates("visual_effects", "visualEffectsEnabled");
        featureGates("overlays", "overlaysEnabled", "noFogEnabled", "shieldTweaksEnabled", "shieldStatusEnabled", "shieldStatusShowOthers",
                "underwaterClarityEnabled", "lavaClarityEnabled", "localTimeEnabled", "localWeatherEnabled",
                "customSkyHideVoid", "fireOverlayHide");
        featureGates("player_health", "playerHealthIndicators", "playerHealthHudEnabled",
                "playerHealthShowPlayers", "playerHealthOnlyAttacked");
        featureGates("free_look", "freeLookEnabled");
        featureGates("saturation_bar", "saturationBarEnabled");
        featureGates("block_overlay", "blockOverlayEnabled");
        featureGates("toggle_sprint_sneak", "toggleSprintSneakEnabled", "toggleSprintSneakHudEnabled");
        featureGates("alerts", "armorAlertEnabled", "toolDurabilityAlertEnabled", "effectExpiryAlertEnabled",
                "armorAlertHudEnabled", "effectExpiryHudEnabled");
        featureGates("crosshair", "crosshairEnabled");
        featureGates("hitbox", "hitboxEnabled");
        featureGates("better_hitreg", "hitregEnabled");
        featureGates("hit_color", "hitColorEnabled", "hitColorTintArmor", "hitColorTintArmorTrims");
        featureGates("glint_color", "glintColorEnabled", "glintColorAlternative");
        featureGates("info_module", "infoEnabled", "infoShowCpu", "infoShowGpu", "infoFrameGraph");
        featureGates("cps", "cpsEnabled");
        featureGates("armor_hud", "armorHudEnabled");
        featureGates("inventory_hud", "inventoryHudEnabled");
        featureGates("reach_display", "reachEnabled");
        featureGates("potion_hud", "potionHudEnabled");
        featureGates("ping", "pingHudEnabled", "tabPingEnabled");
        featureGates("totem_pop", "totemPopEnabled", "totemShowOthers");
        featureGates("waypoints", "waypointsEnabled");
        featureGates("container_preview", "containerPreviewEnabled");
        featureGates("item_physics", "itemPhysicsEnabled");
        featureGates("particles", "particleControlsEnabled");
        featureGates("item_scale", "itemScaleEnabled");
        featureGates("held_item_seams", "fixHeldItemSeams");
        featureGates("animations", "smoothAnimationsEnabled", "damageTiltEnabled", "animBlockHitSwing",
                "animFirstPersonBrush", "animFirstPersonGoatHorn",
                "animNoUseDip", "animNoCooldownDip", "animRetroBackwardsWalk", "animClassicSneak",
                "animConsumePose", "animDetailedConsume", "animBrush", "animGoatHorn", "animShieldTracking",
                "animCrawl", "animArchery", "animMapReading", "animRowing", "animLadder", "animSprint", "animSwim", "animGlide",
                "hotbarBounceEnabled");
        featureGates("keystrokes", "keystrokesEnabled");
        featureGates("minimap", "minimapEnabled");
        featureGates("scoreboard", "scoreboardEnabled");
        featureGates("vanilla_hud", "vanillaHudEnabled");
        featureGates("world_map", "worldMapEnabled");
        featureGates("resourcepack_browser", "resourcepackFoldersEnabled", "resourcepackBackgroundReload", "resourcepackAutoUpdate", "resourcepackRestore");
        featureGates("chat", "chatEnabled");
        featureGates("media_controls", "mediaControlsEnabled", "mediaNowPlayingHudEnabled");
        featureGates("memory", "memoryEnabled");
        featureGates("pulsar", "pulsarEnabled");
        featureGates("custom_title", "customTitleScreen");
        featureGates("text_fonts");
        featureGates("theme", "themeEnabled");
        featureGates("decoupled_input", "inputSamplingDecoupled");
        featureGates("tab_list", "tabListHideHeader", "tabListHideFooter", "tabListHideHeads",
                "tabListHighlightSelf", "tabListCustomBackground");
        featureGates("nametags", "nametagsEnabled", "nametagPingEnabled", "nametagTotemPopsEnabled", "nametagAuroraLogo", "shareAuroraLogo", "nametagStyleShowSelf", "nametagStyleTextShadow", "nametagStyleCustomBackground");
        featureGates("text_editing", "textEditingUnicode", "textEditingUndo");
        featureGates("sound_volumes", "soundVolumesEnabled");
        featureGates("streamer_mode", "streamerModeEnabled");
        featureGates("server_list", "serverListDragReorder");
        featureGates("performance", "perfSkipLevelLoadDelay", "perfEntityOcclusion", "perfNoProfileWait",
                "perfSoundListenerThrottle", "perfDebugEntryCache", "perfMergeTextDecorations",
                "perfDeferAuroraFonts", "perfFastMipmaps",
                "perfUnihexCache", "perfModelLoadCache",
                "perfGuiItemBaking", "perfGuiGlintBaking", "perfGuiFlatFaces",
                "perfGlDispatch", "perfFreeSpriteMipmaps", "perfGuiLayering", "perfLeftToRightText",
                "perfMinimapRefreshCap", "perfTextLayoutCache");
        featureGates("gradient_dither", "gradientDither");
        featureGates("smooth_fog", "smoothFog");
    }
}
