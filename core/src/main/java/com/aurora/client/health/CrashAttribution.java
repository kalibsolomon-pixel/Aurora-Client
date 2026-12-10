package com.aurora.client.health;

import com.aurora.client.feature.FeatureCatalog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Stack-based crash attribution for Aurora Client (2026-12-06).
 *
 * <p>Scans a crashing {@link Throwable} and its cause chain for:
 * <ol>
 *   <li>Mixin handler frames registered by {@code AuroraMixinPlugin.postApply}
 *       in {@link MixinHealth#mixinForHandler(String, String)} (or direct
 *       {@code com.aurora.client.mixin.*} frames), mapped to features through
 *       {@link FeatureCatalog#mixin(String)};</li>
 *   <li>Direct {@code com.aurora.*} and {@code dev.phenomena.*} frames, mapped
 *       to their owning feature when unambiguous, or treated as shared Aurora
 *       code otherwise.</li>
 * </ol>
 *
 * <p>Attribution is intentionally conservative: a feature is pinned and
 * quarantined only when the crashing stack implicates <em>exactly one</em>
 * feature. If multiple features appear on the stack, or only shared Aurora code
 * (UI, render utils, config, shared mixins), no feature is blamed and nothing
 * is turned off.
 */
public final class CrashAttribution {
    private CrashAttribution() {}

    /** Result of analyzing one crash stack. */
    public record Result(
            boolean involved,
            String pinnedFeatureId,
            String pinnedFeatureName,
            String exceptionName,
            String hookReason,
            List<String> matchedFeatures,
            List<String> matchedMixins
    ) {
        public static Result none() {
            return new Result(false, null, null, "", "", List.of(), List.of());
        }

        public boolean pinned() {
            return pinnedFeatureId != null && !pinnedFeatureId.isEmpty();
        }
    }

    /** Analyzes {@code throwable} and its cause chain. Never throws. */
    public static Result analyze(Throwable throwable) {
        if (throwable == null) return Result.none();
        try {
            return analyzeUnchecked(throwable);
        } catch (Throwable ignored) {
            return Result.none();
        }
    }

    private static Result analyzeUnchecked(Throwable throwable) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Throwable> chain = new ArrayList<>();
        Throwable cur = throwable;
        while (cur != null && visited.add(cur)) {
            chain.add(cur);
            cur = cur.getCause();
        }
        // Walk from innermost (root) cause outward so the primary failing hook
        // and exception name reflect the actual point of failure.
        Collections.reverse(chain);

        String exceptionName = simpleExceptionName(chain.get(0));
        boolean auroraInvolved = false;
        Set<String> matchedFeatures = new LinkedHashSet<>();
        Set<String> matchedMixins = new LinkedHashSet<>();
        String firstHookReason = null;

        for (Throwable t : chain) {
            StackTraceElement[] trace = t.getStackTrace();
            if (trace == null) continue;
            for (StackTraceElement frame : trace) {
                if (frame == null) continue;
                String cls = frame.getClassName();
                String method = frame.getMethodName();
                if (cls == null || isAttributionSelfFrame(cls)) continue;

                // 1. Registered mixin handler frame (or direct mixin class frame).
                String mixinName = MixinHealth.mixinForHandler(cls, method);
                if (mixinName == null && cls.startsWith(MixinHealth.MIXIN_PACKAGE + ".")) {
                    mixinName = MixinHealth.shortName(cls);
                }
                if (mixinName != null) {
                    if ("CrashReportMixin".equals(mixinName)) continue;
                    auroraInvolved = true;
                    matchedMixins.add(mixinName);
                    FeatureCatalog.MixinBinding binding = FeatureCatalog.mixin(mixinName);
                    if (binding != null && !binding.features().isEmpty()) {
                        matchedFeatures.addAll(binding.features());
                        if (firstHookReason == null) {
                            firstHookReason = describeMixinHook(mixinName, binding);
                        }
                    }
                    continue;
                }

                // 2. Direct Aurora / Phenomena frames.
                if (cls.startsWith("com.aurora.") || cls.startsWith("dev.phenomena.")) {
                    auroraInvolved = true;
                    String featureId = featureForClass(cls);
                    if (featureId != null) {
                        matchedFeatures.add(featureId);
                        if (firstHookReason == null) {
                            firstHookReason = describeClassHook(cls, featureId);
                        }
                    }
                }
            }
        }

        if (!auroraInvolved) return Result.none();

        List<String> featureList = List.copyOf(matchedFeatures);
        List<String> mixinList = List.copyOf(matchedMixins);
        if (featureList.size() == 1) {
            String id = featureList.get(0);
            FeatureCatalog.Feature feature = FeatureCatalog.feature(id);
            String displayName = feature != null ? feature.name() : id;
            String hook = firstHookReason != null && !firstHookReason.isBlank()
                    ? firstHookReason
                    : "the " + displayName + " hook";
            return new Result(true, id, displayName, exceptionName, hook, featureList, mixinList);
        }

        // Multiple features or only shared Aurora code: never blame a single feature.
        return new Result(true, null, null, exceptionName,
                firstHookReason != null ? firstHookReason : "", featureList, mixinList);
    }

    /** Formats the plain-text "-- Aurora --" section appended to a Minecraft crash report. */
    public static String formatCrashSection(Result result, String auroraVersion) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("-- Aurora --\n");
        sb.append("Details:\n");
        sb.append("\tAurora Version: ").append(auroraVersion != null && !auroraVersion.isBlank() ? auroraVersion : "unknown").append('\n');
        if (result == null || !result.involved()) {
            sb.append("\tAurora Involved: no\n");
        } else if (result.pinned()) {
            sb.append("\tAurora Involved: yes\n");
            sb.append("\tAttributed Feature: ").append(result.pinnedFeatureName())
                    .append(" (").append(result.pinnedFeatureId()).append(")\n");
            sb.append("\tReason: ").append(formatWhy(result.exceptionName(), result.hookReason())).append('\n');
            sb.append("\tAction: Quarantined automatically for next launch\n");
        } else {
            sb.append("\tAurora Involved: yes (shared code or multiple features; nothing quarantined)\n");
            if (!result.matchedFeatures().isEmpty()) {
                sb.append("\tFeatures on Stack: ").append(String.join(", ", result.matchedFeatures())).append('\n');
            }
            if (!result.exceptionName().isEmpty()) {
                sb.append("\tException: ").append(result.exceptionName()).append('\n');
            }
        }
        if (result != null && !result.matchedMixins().isEmpty()) {
            sb.append("\tAurora Mixins on Stack: ").append(String.join(", ", result.matchedMixins())).append('\n');
        }
        Set<String> quarantined = CrashQuarantine.quarantinedFeatures();
        if (!quarantined.isEmpty()) {
            sb.append("\tQuarantined Features: ").append(String.join(", ", quarantined)).append('\n');
        }
        List<MixinHealth.Failure> failures = MixinHealth.failures();
        if (!failures.isEmpty()) {
            List<String> names = new ArrayList<>(failures.size());
            for (MixinHealth.Failure f : failures) names.add(f.mixin());
            sb.append("\tFailed Mixins: ").append(String.join(", ", names)).append('\n');
        }
        return sb.toString();
    }

    /** Formats the plain-English "why" phrase: {@code "NullPointerException in the hit-timing hook"}. */
    public static String formatWhy(String exceptionName, String hookReason) {
        boolean hasEx = exceptionName != null && !exceptionName.isBlank();
        boolean hasHook = hookReason != null && !hookReason.isBlank();
        if (hasEx && hasHook) return exceptionName + " in " + hookReason;
        if (hasEx) return exceptionName;
        if (hasHook) return hookReason;
        return "an unexpected error";
    }

    /** Builds the title-screen crash notice sentence for {@code record}. */
    public static String noticeMessage(CrashQuarantine.SuspectRecord record) {
        if (record == null) return "";
        if (record.isPinned()) {
            String name = record.featureName() != null && !record.featureName().isBlank()
                    ? record.featureName()
                    : record.featureId();
            String why = formatWhy(record.exceptionName(), record.hookReason());
            return name + " caused your last crash (" + why + "). It has been turned off.";
        }
        return "Aurora was involved in your last crash.";
    }

    private static boolean isAttributionSelfFrame(String cls) {
        return cls.equals("com.aurora.client.health.CrashAttribution")
                || cls.equals("com.aurora.client.health.CrashQuarantine")
                || cls.equals("com.aurora.client.mixin.CrashReportMixin");
    }

    private static String simpleExceptionName(Throwable t) {
        if (t == null) return "Exception";
        Class<?> c = t.getClass();
        String name = c.getSimpleName();
        while ((name == null || name.isEmpty()) && c.getSuperclass() != null) {
            c = c.getSuperclass();
            name = c.getSimpleName();
        }
        return name == null || name.isEmpty() ? "Exception" : name;
    }

    /**
     * Maps a direct Aurora/Phenomena class name to its owning feature ID, or
     * {@code null} for shared infrastructure (UI, render utils, config, theme
     * engine, HUD container, diagnostics, etc.).
     */
    static String featureForClass(String cls) {
        // Strip inner-class suffix ($...) for clean matching.
        int dollar = cls.indexOf('$');
        String base = dollar >= 0 ? cls.substring(0, dollar) : cls;

        if (base.startsWith("dev.phenomena.") || base.startsWith("com.aurora.client.pulsar.")) return "pulsar";
        if (base.startsWith("com.aurora.client.hitreg.")) return "better_hitreg";
        if (base.startsWith("com.aurora.client.chat.")) return "chat";
        if (base.startsWith("com.aurora.client.minimap.")) return "minimap";
        if (base.startsWith("com.aurora.client.worldmap.")) return "world_map";
        if (base.startsWith("com.aurora.client.waypoint.")) return "waypoints";
        if (base.startsWith("com.aurora.client.media.")) return "media_controls";
        if (base.startsWith("com.aurora.client.memory.")) return "memory";
        if (base.startsWith("com.aurora.client.performance.")) return "performance";
        if (base.startsWith("com.aurora.client.hud.preview.")) return "container_preview";
        if (base.startsWith("com.aurora.client.resourcepack.")) return "resourcepack_browser";

        return switch (base) {
            // Feature implementations
            case "com.aurora.client.feature.impl.ZoomFeature" -> "zoom";
            case "com.aurora.client.feature.impl.FullBrightFeature" -> "full_bright";
            case "com.aurora.client.feature.impl.FreeLookFeature" -> "free_look";
            case "com.aurora.client.feature.impl.BlockOverlayFeature",
                 "com.aurora.client.hud.BlockOverlayRenderer" -> "block_overlay";
            case "com.aurora.client.feature.impl.AutoSprintFeature",
                 "com.aurora.client.feature.impl.ToggleSprintFeature",
                 "com.aurora.client.hud.module.ToggleSprintSneakModule",
                 "com.aurora.client.hud.module.ToggleIndividualModule" -> "toggle_sprint_sneak";
            case "com.aurora.client.feature.impl.ArmorAlertFeature",
                 "com.aurora.client.feature.impl.StatusAlertFeature",
                 "com.aurora.client.hud.module.ArmorAlertHudModule",
                 "com.aurora.client.hud.module.EffectExpiryHudModule",
                 "com.aurora.client.hud.AlertManager",
                 "com.aurora.client.hud.AlertRenderer",
                 "com.aurora.client.hud.AlertHudState" -> "alerts";
            case "com.aurora.client.hud.CrosshairRenderer" -> "crosshair";
            case "com.aurora.client.feature.impl.HitboxFeature",
                 "com.aurora.client.hud.HitboxRenderer",
                 "com.aurora.client.hud.HitboxVisibleEntities" -> "hitbox";
            case "com.aurora.client.util.GlintColor" -> "glint_color";
            case "com.aurora.client.util.HitColor",
                 "com.aurora.client.util.HitColorHelper" -> "hit_color";
            case "com.aurora.client.feature.impl.FpsDisplayFeature",
                 "com.aurora.client.hud.module.InfoModule" -> "info_module";
            case "com.aurora.client.feature.impl.ClickTrackerFeature",
                 "com.aurora.client.hud.module.CpsModule" -> "cps";
            case "com.aurora.client.hud.module.ArmorModule" -> "armor_hud";
            case "com.aurora.client.hud.module.InventoryModule" -> "inventory_hud";
            case "com.aurora.client.feature.impl.ReachTrackerFeature",
                 "com.aurora.client.hud.module.ReachModule" -> "reach_display";
            case "com.aurora.client.hud.module.PotionModule" -> "potion_hud";
            case "com.aurora.client.hud.module.PingModule" -> "ping";
            case "com.aurora.client.hud.module.HealthHudModule",
                 "com.aurora.client.hud.EntityHeartBar",
                 "com.aurora.client.hud.HealthReadout" -> "player_health";
            case "com.aurora.client.feature.impl.TotemPopFeature",
                 "com.aurora.client.hud.module.TotemPopModule" -> "totem_pop";
            case "com.aurora.client.feature.impl.WaypointFeature",
                 "com.aurora.client.hud.WaypointRenderer" -> "waypoints";
            case "com.aurora.client.feature.impl.ContainerPreviewFeature" -> "container_preview";
            case "com.aurora.client.feature.impl.ItemPhysicsFeature" -> "item_physics";
            case "com.aurora.client.feature.impl.ParticleControlFeature" -> "particles";
            case "com.aurora.client.feature.impl.HotbarBounceTracker" -> "animations";
            case "com.aurora.client.feature.impl.ShieldStatusFeature" -> "pack_tweaks";
            case "com.aurora.client.hud.SaturationOverlay" -> "saturation_bar";
            case "com.aurora.client.hud.module.KeystrokesModule",
                 "com.aurora.client.hud.KeycapRenderer" -> "keystrokes";
            case "com.aurora.client.feature.impl.MinimapFeature",
                 "com.aurora.client.hud.module.MinimapModule" -> "minimap";
            case "com.aurora.client.hud.module.ScoreboardModule" -> "scoreboard";
            case "com.aurora.client.hud.module.VanillaHudModule",
                 "com.aurora.client.hud.VanillaHudOverlayHelper" -> "vanilla_hud";
            case "com.aurora.client.feature.impl.WorldMapFeature" -> "world_map";
            case "com.aurora.client.feature.impl.MediaControlsFeature",
                 "com.aurora.client.hud.module.NowPlayingModule" -> "media_controls";
            case "com.aurora.client.feature.impl.MemoryFeature",
                 "com.aurora.client.adapter.MemoryNative" -> "memory";
            case "com.aurora.client.util.StreamerMode" -> "streamer_mode";
            case "com.aurora.client.screen.AuroraTitleScreen" -> "custom_title";
            case "com.aurora.client.screen.ResourcePackBrowserScreen",
                 "com.aurora.client.screen.ResourcePackManagerScreen" -> "resourcepack_browser";
            default -> null; // Shared Aurora code (UI, render util, config, theme, diagnostics, etc.)
        };
    }

    /** Produces a concise, plain-English hook name for a mixin binding (Q21). */
    static String describeMixinHook(String mixinName, FeatureCatalog.MixinBinding binding) {
        if (mixinName.startsWith("hitreg.")) return "the hit-timing hook";
        if (mixinName.startsWith("pulsar.")) return "the Pulsar combat hook";
        if (mixinName.equals("ChatComponentSuiteMixin")) return "the chat renderer";
        if (mixinName.equals("ChatScreenSuiteMixin")) return "the chat screen hook";
        if (mixinName.equals("GameRendererMixin") || mixinName.equals("MouseMixin")) return "the zoom hook";
        if (mixinName.equals("TitleScreenMixin") || mixinName.equals("AbstractButtonMixin")
                || mixinName.equals("EditBoxMixin")) return "the title screen hook";
        if (mixinName.equals("InGameHudMixin")) return "the crosshair hook";
        if (mixinName.equals("ScoreboardSidebarMixin")) return "the scoreboard hook";
        if (mixinName.startsWith("Vanilla")) return "the vanilla HUD hook";
        if (mixinName.equals("EntityMixin") || mixinName.equals("CameraUpdateMixin")) return "the Free Look camera hook";
        if (mixinName.equals("VertexRenderingMixin")) return "the block overlay hook";
        if (mixinName.equals("SimpleOptionMixin")) return "the brightness hook";
        if (mixinName.equals("EntityRenderDispatcherMixin") || mixinName.equals("HitboxVisibleEntitiesMixin")) {
            return "the hitbox renderer";
        }
        if (mixinName.equals("MixinOverlayTexture") || mixinName.equals("EquipmentLayerRendererMixin")
                || mixinName.equals("HitColorOverlayRefreshMixin")) return "the hit-color hook";
        if (mixinName.equals("ReloadableTextureMixin") || mixinName.startsWith("Glint")
                || mixinName.equals("RenderTypesGlintAccessor")) return "the glint renderer";
        if (mixinName.equals("NoFogMixin")) return "the fog hook";
        if (mixinName.equals("SoundVolumeMixin")) return "the sound volume hook";
        if (mixinName.startsWith("Streamer")) return "the Streamer Mode hook";
        if (mixinName.startsWith("Particle")) return "the particle hook";
        if (mixinName.startsWith("ItemEntityRenderer")) return "the item physics renderer";
        if (mixinName.equals("ItemTooltipImageMixin") || mixinName.equals("ItemContainerContentsTooltipMixin")) {
            return "the container tooltip hook";
        }
        if (mixinName.equals("FolderRepositorySourceMixin") || mixinName.equals("PackSelectionScreenMixin")) {
            return "the resource pack hook";
        }
        if (mixinName.startsWith("GradientDither")) return "the gradient dithering shader hook";
        if (mixinName.startsWith("SmoothFog")) return "the smooth fog shader hook";
        if (mixinName.startsWith("Occlusion")) return "the entity occlusion hook";
        if (mixinName.startsWith("GuiItemAtlas") || mixinName.startsWith("CuboidItemModel")
                || mixinName.startsWith("ItemStackRenderState") || mixinName.equals("BakedQuadEdgeOnMixin")
                || mixinName.equals("OversizedItemGlintMixin")) return "the GUI item optimization hook";
        if (mixinName.startsWith("Gl") || mixinName.equals("FrameBufferCacheMixin")
                || mixinName.equals("VertexArrayCacheSeparateMixin")) return "the OpenGL dispatch hook";
        if (mixinName.startsWith("GuiRenderState") || mixinName.equals("GuiRendererElementOrderMixin")) {
            return "the GUI layering hook";
        }
        if (binding != null && binding.provides() != null && !binding.provides().isBlank()) {
            String provides = binding.provides().trim();
            if (provides.length() <= 48) {
                return provides.startsWith("the ") ? provides + " hook" : "the " + provides + " hook";
            }
        }
        return "an Aurora hook";
    }

    private static String describeClassHook(String cls, String featureId) {
        if (cls.startsWith("com.aurora.client.hitreg.")) return "the hit-timing hook";
        if (cls.startsWith("com.aurora.client.chat.")) return "the chat renderer";
        if (cls.startsWith("dev.phenomena.") || cls.startsWith("com.aurora.client.pulsar.")) return "the Pulsar recorder";
        if (cls.startsWith("com.aurora.client.minimap.") || cls.endsWith("MinimapModule")) return "the minimap renderer";
        if (cls.startsWith("com.aurora.client.worldmap.") || cls.endsWith("WorldMapFeature")) return "the world map renderer";
        if (cls.startsWith("com.aurora.client.waypoint.") || cls.endsWith("WaypointRenderer")) return "the waypoint renderer";
        if (cls.startsWith("com.aurora.client.hud.module.")) {
            FeatureCatalog.Feature f = FeatureCatalog.feature(featureId);
            return "the " + (f != null ? f.name() : featureId) + " HUD";
        }
        if (cls.startsWith("com.aurora.client.hud.")) {
            FeatureCatalog.Feature f = FeatureCatalog.feature(featureId);
            return "the " + (f != null ? f.name() : featureId) + " renderer";
        }
        FeatureCatalog.Feature f = FeatureCatalog.feature(featureId);
        return "the " + (f != null ? f.name() : featureId) + " hook";
    }
}
