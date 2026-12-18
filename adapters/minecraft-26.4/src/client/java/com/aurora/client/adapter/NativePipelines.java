package com.aurora.client.adapter;

import net.minecraft.client.gui.GuiPipeline;

public final class NativePipelines {
    private NativePipelines() {}

    public static final GuiPipeline GUI_TEXTURED = GuiPipeline.TEXTURED;
    public static final GuiPipeline GUI_INVERT = GuiPipeline.INVERT;
    public static final GuiPipeline CROSSHAIR = GuiPipeline.CROSSHAIR;
    public static final GuiPipeline GUI = GuiPipeline.DEFAULT;
    public static final GuiPipeline GUI_TEXT = GuiPipeline.TEXT;
    public static final GuiPipeline GUI_TEXTURED_PREMULTIPLIED_ALPHA = GuiPipeline.TEXTURED_PREMULTIPLIED_ALPHA;
}
