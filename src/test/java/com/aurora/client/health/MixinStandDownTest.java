package com.aurora.client.health;

import com.aurora.client.config.profile.ProfileFieldSet;
import com.aurora.client.feature.FeatureCatalog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A mixin that yields to another mod is not applied and is not a failure (ADR 0009). */
class MixinStandDownTest {
    @BeforeEach void clean() {
        MixinHealth.resetForTests();
        FeatureHealth.resetForTests();
    }

    @AfterEach void restore() {
        MixinHealth.resetForTests();
        FeatureHealth.resetForTests();
    }

    @Test void backgroundReloadAndPlayerPosesYieldOnlyToTheirRespectiveMods() {
        var reload = FeatureCatalog.mixin("BackgroundReloadMixin");
        var poses = FeatureCatalog.mixin("ThirdPersonPoseMixin");
        assertNull(reload.standDownReason(Set.of("ephemera", "notenoughanimations")::contains, capability -> true));
        assertNull(poses.standDownReason(Set.of("ephemera", "rrls")::contains, capability -> true));
        var together = Set.of("ephemera", "rrls", "notenoughanimations");
        assertEquals("handled by rrls", reload.standDownReason(together::contains));
        assertEquals("handled by notenoughanimations", poses.standDownReason(together::contains));
        for (String hook : Set.of("ThirdPersonDrinkMixin", "RemoteItemUseMixin", "AvatarMotionMixin", "AvatarMotionStateMixin"))
            assertEquals("handled by notenoughanimations", FeatureCatalog.mixin(hook).standDownReason(together::contains));
    }

    @Test void aBindingStandsDownForTheModItYieldsToAndWithoutTheModItPatches() {
        var vanilla = new FeatureCatalog.MixinBinding("X", "x", List.of(), List.of(), List.of("sodium", "embeddium"), "", "");
        assertNull(vanilla.standDownReason(Set.of()::contains));
        assertEquals("handled by embeddium", vanilla.standDownReason(Set.of("embeddium")::contains));

        var patch = new FeatureCatalog.MixinBinding("Y", "y", List.of(), List.of(), List.of(), "sodium", "");
        assertEquals("only patches sodium, which is not installed", patch.standDownReason(Set.of()::contains));
        assertNull(patch.standDownReason(Set.of("sodium")::contains));
    }

    @Test void accountStylingOnlyTargetsKnownOptionalScreens() {
        for (String hook : List.of("IasScreenMixin", "IasEntryMixin", "IasSkinMixin", "IasFieldMixin")) {
            var binding = FeatureCatalog.mixin(hook);
            assertEquals("only patches ias, which is not installed", binding.standDownReason(id -> false));
            assertNull(binding.standDownReason("ias"::equals));
            assertTrue(binding.gates().isEmpty(), "An IAS problem must not disable the custom title screen");
        }
        for (String line : List.of("26.1.2", "26.2", "26.3")) {
            assertTrue(AuroraMixinPlugin.supportsIasScreens("9.0.8+" + line + "-fabric"));
        }
        assertFalse(AuroraMixinPlugin.supportsIasScreens("9.0.9+26.3-fabric"));
        assertFalse(AuroraMixinPlugin.supportsIasScreens("9.0.8+26.4-fabric"));
        assertFalse(AuroraMixinPlugin.supportsIasScreens("9.0.8"));
    }

    @Test void aStoodDownMixinBlocksNoGateAndReportsNoIssue() {
        MixinHealth.noteStoodDown("FontManagerDeferredMixin", "handled by somemod");
        assertTrue(MixinHealth.stoodDown("FontManagerDeferredMixin"));
        assertFalse(MixinHealth.failed("FontManagerDeferredMixin"));
        assertFalse(FeatureHealth.anyIssues());
        assertTrue(FeatureHealth.blockedGates().isEmpty());
        assertEquals("All 80 Aurora mixins applied or stood down (1 stood down).",
                MixinAudit.summary(80, MixinHealth.standDowns().size()));
        assertEquals("All 80 Aurora mixins applied.", MixinAudit.summary(80, 0));
    }

    /** ModernFix 5.27.20 only makes unihex providers lazy; font set preparation stays Aurora's. */
    @Test void fontPreparationRunsAlongsideModernFix() {
        for (String name : List.of("FontManagerDeferredMixin", "FontSetDeferredMixin")) {
            var binding = FeatureCatalog.mixin(name);
            assertNull(binding.standDownReason(Set.of()::contains));
            assertNull(binding.standDownReason(Set.of("modernfix")::contains));
        }
    }

    /** SDF text uses each atlas page's own size, so ImmediatelyFast's larger font pages need no stand-down. */
    @Test void sdfTextYieldsOnlyToModsThatOwnTextRendering() {
        for (String name : List.of("SdfFontManagerMixin", "SdfGlyphRenderStateMixin", "SdfGuiTextMixin")) {
            var binding = FeatureCatalog.mixin(name);
            assertNull(binding.standDownReason(Set.of("immediatelyfast", "modernfix", "sodium")::contains));
            assertEquals("handled by modernui", binding.standDownReason(Set.of("modernui")::contains));
            assertEquals("handled by caxton", binding.standDownReason(Set.of("caxton")::contains));
        }
    }

    @Test void entityCullingOwnsEveryOcclusionHook() {
        for (String name : List.of("OcclusionFrameMixin", "OcclusionBodyMixin", "OcclusionChestMixin",
                "OcclusionDirtyMixin", "OcclusionLeashMixin")) {
            var binding = FeatureCatalog.mixin(name);
            assertEquals(List.of("perfEntityOcclusion"), binding.gates());
            assertEquals("handled by entityculling", binding.standDownReason(Set.of("entityculling")::contains));
            assertNull(binding.standDownReason(Set.of("sodium", "moreculling", "immediatelyfast",
                    "entity_model_features")::contains));
        }
    }

    @Test void glDispatchAndSmoothFogYieldToVulkanMod() {
        for (String name : List.of("GlTextureMipCacheMixin", "GlCommandEncoderDispatchMixin",
                "FrameBufferCacheMixin", "VertexArrayCacheSeparateMixin")) {
            var binding = FeatureCatalog.mixin(name);
            assertEquals(List.of("perfGlDispatch"), binding.gates());
            assertEquals("handled by vulkanmod", binding.standDownReason(Set.of("vulkanmod")::contains));
            assertNull(binding.standDownReason(Set.of("sodium", "iris", "immediatelyfast", "moreculling",
                    "entityculling")::contains));
        }
        for (String name : List.of("SmoothFogSourceMixin", "SmoothFogPipelineMixin")) {
            var binding = FeatureCatalog.mixin(name);
            assertEquals(List.of("smoothFog"), binding.gates());
            assertEquals("handled by vulkanmod", binding.standDownReason(Set.of("vulkanmod")::contains));
            assertNull(binding.standDownReason(Set.of("sodium", "iris", "immediatelyfast")::contains));
        }
    }

    @Test void guiAndTextOptimizationsYieldIndependently() {
        var text = FeatureCatalog.mixin("FormattedBidiReorderMixin");
        var layers = List.of("GuiRenderStateNodeMixin", "GuiRenderStateLayeringMixin", "GuiRendererElementOrderMixin");
        for (String layer : layers) {
            var binding = FeatureCatalog.mixin(layer);
            assertNull(binding.standDownReason("ephemera"::equals, "engine_ownership"::equals), layer);
            assertEquals("handled by ephemera",
                    binding.standDownReason("ephemera"::equals, "gui_layering"::equals), layer);
        }
        for (String owner : List.of("polytone", "gnetum")) {
            var loaded = Set.of(owner);
            assertNull(text.standDownReason(loaded::contains));
            for (String layer : layers) {
                assertEquals("handled by " + owner, FeatureCatalog.mixin(layer).standDownReason(loaded::contains));
            }
        }
        for (String owner : List.of("modernui", "caxton")) {
            var loaded = Set.of(owner);
            assertEquals("handled by " + owner, text.standDownReason(loaded::contains));
            for (String layer : layers) assertNull(FeatureCatalog.mixin(layer).standDownReason(loaded::contains));
        }
    }

    @Test void ephemeraOwnsEnginePerformanceHooksWhileKeepingAuroraFeaturesActive() {
        Set<String> loaded = Set.of("ephemera");
        for (String name : List.of(
                "LevelLoadTrackerMixin",
                "OcclusionFrameMixin", "OcclusionBodyMixin", "OcclusionChestMixin",
                "OcclusionDirtyMixin", "OcclusionLeashMixin",
                "SoundEngineListenerMixin", "DebugScreenEntryCacheMixin",
                "GlTextureMipCacheMixin", "GlCommandEncoderDispatchMixin",
                "FrameBufferCacheMixin", "VertexArrayCacheSeparateMixin",
                "SpriteContentsMipsAccessor", "TextureAtlasFreeMipsMixin",
                "FormattedBidiReorderMixin",
                "MipmapGeneratorFastMixin",
                "UnihexProviderCacheMixin", "ModelLoadCacheMixin",
                "BlockStateLoadCacheMixin", "ClientItemLoadCacheMixin")) {
            assertEquals("handled by ephemera", FeatureCatalog.mixin(name).standDownReason(loaded::contains),
                    name + " must yield to ephemera");
        }
        // Older releases of Ephemera leave Aurora's item and world shader hooks in charge.
        for (String kept : List.of(
                "SdfFontManagerMixin", "SdfGlyphRenderStateMixin", "SdfGuiTextMixin",
                "GradientDitherSourceMixin", "GradientDitherPipelineMixin",
                "SmoothFogSourceMixin", "SmoothFogPipelineMixin",
                "FontManagerDeferredMixin", "FontSetDeferredMixin",
                "GuiItemAtlasBakingMixin", "GuiItemAtlasGlintMixin", "GuiItemAtlasFlatFacesMixin")) {
            assertNull(FeatureCatalog.mixin(kept).standDownReason(loaded::contains),
                    kept + " must remain active alongside ephemera");
        }
    }

    @Test void pairedEphemeraOwnsGuiItemCadence() {
        Set<String> loaded = Set.of("ephemera");
        for (String name : List.of("TextureManagerAnimationMixin", "ItemStackRenderStateAnimationMixin",
                "CuboidItemModelAnimationMixin", "GuiItemAtlasBakingMixin", "ItemStackRenderStateGlintMixin",
                "CuboidItemModelGlintMixin", "GuiItemAtlasGlintMixin", "OversizedItemGlintMixin",
                "TextureTransformAccessor")) {
            var binding = FeatureCatalog.mixin(name);
            assertNull(binding.standDownReason(loaded::contains), name);
            assertEquals("handled by ephemera",
                    binding.standDownReason(loaded::contains, "engine_ownership"::equals), name);
        }
        for (String name : List.of("GlintRenderTypesMixin", "SdfGlyphRenderStateMixin", "GuiItemAtlasFlatFacesMixin")) {
            assertNull(FeatureCatalog.mixin(name).standDownReason(loaded::contains, capability -> true), name);
        }
    }

    @Test void worldShaderOwnershipIsAnIndependentVersionCapability() {
        Set<String> loaded = Set.of("ephemera");
        for (String name : List.of("GradientDitherSourceMixin", "GradientDitherPipelineMixin",
                "SmoothFogSourceMixin", "SmoothFogPipelineMixin")) {
            var binding = FeatureCatalog.mixin(name);
            assertNull(binding.standDownReason(loaded::contains, "engine_ownership"::equals), name);
            assertEquals("handled by ephemera",
                    binding.standDownReason(loaded::contains, "world_visual_ownership"::equals), name);
        }
    }

    @Test void resourcePackReloadOptimizationsYieldToTheirOwners() {
        assertNull(FeatureCatalog.mixin("MipmapGeneratorFastMixin").standDownReason(Set.of("modernfix", "iris")::contains));
        for (String owner : List.of("modernfix", "modernui", "caxton")) {
            assertEquals("handled by " + owner,
                    FeatureCatalog.mixin("UnihexProviderCacheMixin").standDownReason(Set.of(owner)::contains));
        }
        for (String name : List.of("ModelLoadCacheMixin", "BlockStateLoadCacheMixin", "ClientItemLoadCacheMixin")) {
            assertEquals("handled by modernfix",
                    FeatureCatalog.mixin(name).standDownReason(Set.of("modernfix")::contains));
        }
    }

    @Test void everyPerformanceGateIsAPerfFieldKeptOutOfProfiles() {
        for (FeatureCatalog.MixinBinding b : FeatureCatalog.mixins()) {
            if (!b.features().contains("performance")) continue;
            assertFalse(b.gates().isEmpty(), b.mixin() + " needs a perf* gate (ADR 0009)");
            for (String gate : b.gates()) {
                assertTrue(gate.startsWith(ProfileFieldSet.PERFORMANCE_PREFIX), gate);
                assertFalse(ProfileFieldSet.isProfileScoped(gate), gate + " must stay out of profiles");
            }
        }
    }
}
