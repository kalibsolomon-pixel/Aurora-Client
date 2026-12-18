package com.aurora.client.diagnostics;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.FeatureCatalog;
import com.aurora.client.health.FeatureHealth;
import com.aurora.client.health.MixinHealth;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** The dashboard and clipboard use the same ownership decisions as the startup plugin. */
public final class OptimizationOwners {
    private OptimizationOwners() {}

    public record Entry(String gate, String label, Predicate<AuroraConfig> enabled) {}

    public static final List<Entry> ALL = List.of(
            new Entry("perfSkipLevelLoadDelay", "World loading delay", c -> c.perfSkipLevelLoadDelay),
            new Entry("perfNoProfileWait", "Profile loading", c -> c.perfNoProfileWait),
            new Entry("perfDeferAuroraFonts", "Deferred fonts", c -> c.perfDeferAuroraFonts),
            new Entry("perfFastMipmaps", "Fast mipmaps", c -> c.perfFastMipmaps),
            new Entry("perfUnihexCache", "Unifont reload cache", c -> c.perfUnihexCache),
            new Entry("perfModelLoadCache", "Model reload cache", c -> c.perfModelLoadCache),
            new Entry("perfSoundListenerThrottle", "Sound listener updates", c -> c.perfSoundListenerThrottle),
            new Entry("perfDebugEntryCache", "F3 updates", c -> c.perfDebugEntryCache),
            new Entry("perfMinimapRefreshCap", "Minimap refresh cap", c -> c.perfMinimapRefreshCap),
            new Entry("perfEntityOcclusion", "Entity occlusion", c -> c.perfEntityOcclusion),
            new Entry("perfFreeSpriteMipmaps", "Sprite memory", c -> c.perfFreeSpriteMipmaps),
            new Entry("perfGlDispatch", "OpenGL dispatch", c -> c.perfGlDispatch),
            new Entry("perfGuiItemBaking", "Item drawing", c -> c.perfGuiItemBaking),
            new Entry("perfGuiGlintBaking", "Enchantment glint", c -> c.perfGuiGlintBaking),
            new Entry("perfGuiFlatFaces", "Flat item faces", c -> c.perfGuiFlatFaces),
            new Entry("perfGuiLayering", "GUI layers", c -> c.perfGuiLayering),
            new Entry("perfMergeTextDecorations", "Text decorations", c -> c.perfMergeTextDecorations),
            new Entry("perfLeftToRightText", "Left-to-right text", c -> c.perfLeftToRightText),
            new Entry("perfTextLayoutCache", "Text layout", c -> c.perfTextLayoutCache)
    );

    public static String owner(String gate, Map<String, String> skipped, Set<String> blocked) {
        if (blocked.contains(gate)) return "Unavailable this session";
        boolean present = gate.equals("perfTextLayoutCache") || gate.equals("perfMinimapRefreshCap");
        for (var hook : FeatureCatalog.mixins()) {
            if (!hook.gates().contains(gate)) continue;
            present = true;
            String reason = skipped.get(hook.mixin());
            if (reason != null && reason.startsWith("handled by ")) return name(reason.substring(11));
        }
        return present ? "Aurora" : "Unavailable on this version";
    }

    public static String owner(String gate) {
        return owner(gate, MixinHealth.standDowns(), FeatureHealth.blockedGates());
    }

    public static String name(String mod) {
        return switch (mod) {
            case "ephemera" -> "Ephemera";
            case "entityculling" -> "Entity Culling";
            case "immediatelyfast" -> "ImmediatelyFast";
            case "vulkanmod" -> "VulkanMod";
            case "modernui" -> "Modern UI";
            case "caxton" -> "Caxton";
            case "polytone" -> "Polytone";
            case "gnetum" -> "Gnetum";
            case "notenoughanimations" -> "Not Enough Animations";
            case "rrls" -> "RRLS";
            case "modernfix" -> "ModernFix";
            default -> mod;
        };
    }

    public record Overlap(String mod, String area) {}
    public static List<Overlap> overlaps(Map<String, String> skipped) {
        var areas = new java.util.LinkedHashMap<String, java.util.Set<String>>();
        for (var binding : FeatureCatalog.mixins()) {
            String why = skipped.get(binding.mixin());
            if (why == null || !why.startsWith("handled by ")) continue;
            String mod = why.substring(11);
            if (mod.equals("ephemera")) continue;
            String area = switch (mod) {
                case "rrls" -> "Background reloads";
                case "notenoughanimations" -> "Third-person poses";
                case "entityculling" -> "Entity occlusion";
                case "immediatelyfast" -> "Item drawing";
                case "modernui", "caxton" -> "Text rendering";
                case "polytone", "gnetum" -> "GUI layers";
                case "vulkanmod" -> "Graphics backend";
                case "modernfix" -> "Resource loading";
                default -> binding.provides();
            };
            areas.computeIfAbsent(name(mod), k -> new java.util.LinkedHashSet<>()).add(area);
        }
        return areas.entrySet().stream().map(e -> new Overlap(e.getKey(), String.join(", ", e.getValue()))).toList();
    }

    public static String report(AuroraConfig cfg) {
        var skipped = MixinHealth.standDowns();
        var blocked = FeatureHealth.blockedGates();
        StringBuilder text = new StringBuilder("\nOptimization owners\n");
        for (Entry entry : ALL) {
            String owner = owner(entry.gate, skipped, blocked);
            text.append("- ").append(entry.label).append(": ").append(owner);
            if (owner.equals("Aurora")) text.append(entry.enabled.test(cfg) ? " (on)" : " (off)");
            text.append('\n');
        }
        for (Overlap overlap : overlaps(skipped))
            text.append("- ").append(overlap.mod).append(" handles ").append(overlap.area).append('\n');
        return text.toString();
    }
}
