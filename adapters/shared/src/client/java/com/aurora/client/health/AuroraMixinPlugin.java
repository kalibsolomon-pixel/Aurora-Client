package com.aurora.client.health;

import com.aurora.client.compat.EphemeraOwnership;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Config plugin for {@code aurora.mixins.json} (ADR 0004).
 *
 * <p>The config is {@code required: false}, so a mixin that cannot apply is
 * skipped instead of stopping the game. This plugin makes that visible: it
 * registers {@link AuroraMixinErrorHandler} to record every failure, notes
 * each mixin that did apply, and honours {@code -Daurora.mixin.disable} so a
 * player or tester can switch a conflicting mixin off by name.
 *
 * <p>It lives outside {@code com.aurora.client.mixin} on purpose: classes in
 * a mixin package cannot be loaded as ordinary classes.
 */
public final class AuroraMixinPlugin implements IMixinConfigPlugin {
    public static final String MIXIN_PACKAGE = MixinHealth.MIXIN_PACKAGE;

    public static final String DISABLE_PROPERTY = MixinHealth.DISABLE_PROPERTY;

    private static final Logger LOGGER = LoggerFactory.getLogger("aurora/health");

    private final Set<String> disabled = new HashSet<>();

    @Override
    public void onLoad(String mixinPackage) {
        String raw = System.getProperty(DISABLE_PROPERTY, "");
        for (String name : raw.split(",")) {
            String trimmed = name.trim();
            if (!trimmed.isEmpty()) disabled.add(trimmed);
        }
        if (!disabled.isEmpty()) LOGGER.warn("Mixins turned off by -D{}: {}", DISABLE_PROPERTY, disabled);
        Mixins.registerErrorHandlerClass(AuroraMixinErrorHandler.class.getName());
    }

    @Override
    public String getRefMapperConfig() { return null; }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        String name = MixinHealth.shortName(mixinClassName);
        if (disabled.contains(name)) {
            MixinHealth.noteFailure(name, targetClassName, MixinHealth.Cause.DISABLED_BY_OPTION, "");
            return false;
        }
        // ADR 0009: an optimization yields to a mod that owns its area, and a
        // patch into another mod applies only when that mod is installed.
        var binding = com.aurora.client.feature.FeatureCatalog.mixin(name);
        String reason = binding == null ? null
                : binding.standDownReason(FabricLoader.getInstance()::isModLoaded, EphemeraOwnership::has);
        if (reason == null && binding != null && "ias".equals(binding.requires())) {
            String version = FabricLoader.getInstance().getModContainer("ias").orElseThrow()
                    .getMetadata().getVersion().getFriendlyString();
            if (!supportsIasScreens(version)) reason = "unrecognized IAS screen version " + version;
        }
        if (reason == null) return true;
        MixinHealth.noteStoodDown(name, reason);
        return false;
    }

    // IAS has no widget layout API. Only target the releases whose screen structure we know.
    static boolean supportsIasScreens(String version) {
        return switch (version) {
            case "9.0.8+26.1.2-fabric", "9.0.8+26.2-fabric", "9.0.8+26.3-fabric" -> true;
            default -> false;
        };
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
        MixinHealth.addTargets(myTargets);
    }

    @Override
    public List<String> getMixins() { return null; }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        String name = MixinHealth.shortName(mixinClassName);
        MixinHealth.noteApplied(name);
        // Injection points are checked here, not by Mixin's require (see InjectionCheck).
        ClassNode mixinNode;
        List<String> unmatched;
        try {
            mixinNode = mixinInfo.getClassNode(0);
            registerHandlers(targetClassName, targetClass, mixinClassName, name, mixinNode);
            unmatched = InjectionCheck.unmatched(targetClass, mixinNode);
        } catch (Throwable t) {
            LOGGER.warn("Could not check the injection points of {}", name, t);
            return;
        }
        if (!unmatched.isEmpty()) {
            String detail = "no injection point matched for " + String.join(", ", unmatched);
            LOGGER.error("Mixin {} applied to {} but {}; the features that need it are off for this session.",
                    name, targetClassName, detail);
            MixinHealth.noteFailure(name, targetClassName, MixinHealth.Cause.APPLY_FAILED, detail);
        }
    }

    private static final String MIXIN_MERGED_DESC = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";

    private static void registerHandlers(String targetClassName, ClassNode targetClass,
                                         String mixinClassName, String shortName, ClassNode mixinNode) {
        if (targetClass == null || targetClass.methods == null) return;
        String dottedMixin = mixinClassName.replace('/', '.');
        Set<String> mixinMethodNames = new HashSet<>();
        if (mixinNode != null && mixinNode.methods != null) {
            for (MethodNode m : mixinNode.methods) {
                if (m.name != null && !"<init>".equals(m.name) && !"<clinit>".equals(m.name)) {
                    mixinMethodNames.add(m.name);
                }
            }
        }
        for (MethodNode m : targetClass.methods) {
            if (m.name == null) continue;
            if (mergedFromMixin(m, dottedMixin)) {
                MixinHealth.noteHandler(targetClassName, m.name, shortName);
            } else if (m.name.contains("$aurora$") && MixinHealth.mixinForHandler(targetClassName, m.name) == null) {
                int lastDollar = m.name.lastIndexOf('$');
                String tail = lastDollar >= 0 ? m.name.substring(lastDollar + 1) : m.name;
                if (mixinMethodNames.contains(tail) || mixinMethodNames.contains("aurora$" + tail)) {
                    MixinHealth.noteHandler(targetClassName, m.name, shortName);
                }
            }
        }
    }

    private static boolean mergedFromMixin(MethodNode method, String dottedMixin) {
        return hasMixinMerged(method.visibleAnnotations, dottedMixin)
                || hasMixinMerged(method.invisibleAnnotations, dottedMixin);
    }

    private static boolean hasMixinMerged(List<AnnotationNode> annotations, String dottedMixin) {
        if (annotations == null) return false;
        for (AnnotationNode ann : annotations) {
            if (!MIXIN_MERGED_DESC.equals(ann.desc) || ann.values == null) continue;
            for (int i = 0; i + 1 < ann.values.size(); i += 2) {
                if ("mixin".equals(ann.values.get(i)) && dottedMixin.equals(ann.values.get(i + 1))) {
                    return true;
                }
            }
        }
        return false;
    }
}
