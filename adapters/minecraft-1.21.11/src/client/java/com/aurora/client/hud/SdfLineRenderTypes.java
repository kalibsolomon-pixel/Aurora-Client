package com.aurora.client.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.OutputTarget;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

/**
 * Vanilla's translucent line type with Aurora's distance-field line shader:
 * same vertex format, depth, blend and layering as {@code linesTranslucent()},
 * plus an anti-aliased edge and round caps (see {@link WorldLineRenderer}).
 */
final class SdfLineRenderTypes {
    private SdfLineRenderTypes() {}

    private static boolean shaderUnavailable;
    /** Set once the pipeline compiled: some devices (VulkanMod) recompile on every precompile call. */
    private static boolean shaderReady;
    private static boolean outlineUnavailable;
    private static boolean outlineReady;

    /** Clears cached readiness after a shader/resource reload so pipelines re-verify cleanly. */
    public static void invalidate() {
        shaderReady = false;
        shaderUnavailable = false;
        outlineReady = false;
        outlineUnavailable = false;
    }

    /** The SDF line type, or null when its shader cannot be used this session. */
    static RenderType linesOrNull() {
        if (shaderReady) return Holder.TYPE;
        if (shaderUnavailable || !com.aurora.client.ui.util.ShaderLoad.settled()) return null;
        if (!compiles(Holder.PIPELINE, "SDF line shader", "vanilla lines")) {
            shaderUnavailable = true;
            return null;
        }
        shaderReady = true;
        return Holder.TYPE;
    }

    /**
     * The block outline's SDF type: the same shader built with {@code AURORA_BLOCK_OUTLINE},
     * which pulls each line toward the eye by its own pixel width (see {@code sdf_lines.vsh}).
     * Falls back to {@link #linesOrNull()} when only that variant fails.
     */
    static RenderType blockOutlineOrNull() {
        RenderType lines = linesOrNull();
        if (lines == null || outlineUnavailable) return lines;
        if (outlineReady) return OutlineHolder.TYPE;
        if (!compiles(OutlineHolder.PIPELINE, "SDF block outline shader", "plain SDF lines")) {
            outlineUnavailable = true;
            return lines;
        }
        outlineReady = true;
        return OutlineHolder.TYPE;
    }

    private static boolean compiles(RenderPipeline pipeline, String name, String fallback) {
        try {
            var compiled = RenderSystem.getDevice().precompilePipeline(pipeline);
            if (compiled != null && compiled.isValid()) return true;
            com.aurora.client.AuroraClient.LOGGER.warn("{} unavailable; using {} for this session", name, fallback);
        } catch (RuntimeException | LinkageError failure) {
            com.aurora.client.AuroraClient.LOGGER.warn(name + " failed; using " + fallback + " for this session", failure);
        }
        return false;
    }

    private static final class Holder {
        static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("aurora", "pipeline/sdf_lines"))
                .withVertexShader(Identifier.fromNamespaceAndPath("aurora", "core/sdf_lines"))
                .withFragmentShader(Identifier.fromNamespaceAndPath("aurora", "core/sdf_lines"))
                .withDepthTestFunction(RenderPipelines.LINES_TRANSLUCENT.getDepthTestFunction())
                .withDepthWrite(RenderPipelines.LINES_TRANSLUCENT.isWriteDepth())
                .withBlend(RenderPipelines.LINES_TRANSLUCENT.getBlendFunction().orElseThrow())
                .build();
        static final RenderType TYPE = RenderType.create("aurora_sdf_lines", RenderSetup.builder(PIPELINE)
                .setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
                .setOutputTarget(OutputTarget.ITEM_ENTITY_TARGET)
                .createRenderSetup());
    }

    private static final class OutlineHolder {
        static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("aurora", "pipeline/sdf_block_outline"))
                .withVertexShader(Identifier.fromNamespaceAndPath("aurora", "core/sdf_lines"))
                .withFragmentShader(Identifier.fromNamespaceAndPath("aurora", "core/sdf_lines"))
                .withShaderDefine("AURORA_BLOCK_OUTLINE")
                .withDepthTestFunction(RenderPipelines.LINES_TRANSLUCENT.getDepthTestFunction())
                .withDepthWrite(RenderPipelines.LINES_TRANSLUCENT.isWriteDepth())
                .withBlend(RenderPipelines.LINES_TRANSLUCENT.getBlendFunction().orElseThrow())
                .build();
        static final RenderType TYPE = RenderType.create("aurora_sdf_block_outline", RenderSetup.builder(PIPELINE)
                .setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
                .setOutputTarget(OutputTarget.ITEM_ENTITY_TARGET)
                .createRenderSetup());
    }
}
