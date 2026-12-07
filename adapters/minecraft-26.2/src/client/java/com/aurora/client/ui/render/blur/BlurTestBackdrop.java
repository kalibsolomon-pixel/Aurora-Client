package com.aurora.client.ui.render.blur;

import net.minecraft.client.Minecraft;

/** Per-adapter synthetic backdrop for {@link BlurTestScreen} (26.2: Blaze3D portable). */
final class BlurTestBackdrop {

    private final PortableBlurRenderer.SyntheticBackdrop portable = new PortableBlurRenderer.SyntheticBackdrop();

    BlurPanelRenderer.CaptureSource render(boolean stripes, float patternScale, float slideAccum, float slideDetailAmp) {
        Minecraft mc = Minecraft.getInstance();
        var main = com.aurora.client.adapter.NativeUi.mainTarget(mc);
        float scale = patternScale > 0 ? patternScale : (float) mc.getWindow().getGuiScale();
        return portable.render(main.width, main.height, scale, stripes, slideAccum, slideDetailAmp);
    }

    void close() {
        portable.close();
    }
}
