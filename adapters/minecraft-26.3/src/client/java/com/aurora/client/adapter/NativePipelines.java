package com.aurora.client.adapter;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;

public final class NativePipelines {
    private NativePipelines() {}

    public static final RenderPipeline GUI_TEXTURED = RenderPipelines.GUI_TEXTURED;
    public static final RenderPipeline GUI_INVERT = RenderPipelines.GUI_INVERT;
    public static final RenderPipeline CROSSHAIR = RenderPipelines.CROSSHAIR;
    public static final RenderPipeline GUI = RenderPipelines.GUI;
    public static final RenderPipeline GUI_TEXT = RenderPipelines.GUI_TEXT;
    public static final RenderPipeline GUI_TEXTURED_PREMULTIPLIED_ALPHA = RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA;
}
