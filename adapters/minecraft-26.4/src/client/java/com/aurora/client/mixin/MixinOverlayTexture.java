/*
 * Ported from harimasa/HitColor (MIT licensed).
 * https://github.com/harimasa/HitColor
 */
package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.OverlayReloadListener;
import net.minecraft.client.renderer.texture.OverlayTexture;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.util.ARGB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(OverlayTexture.class)
public abstract class MixinOverlayTexture implements OverlayReloadListener {

    @Shadow
    @Final
    private GpuTextureView textureView;

    /**
     * Hash of everything the overlay rows depend on (color and enabled) —
     * sentinel value guarantees the first call always applies.
     * Storing on the mixin (per-instance) is fine because vanilla constructs
     * OverlayTexture once and keeps it for the session.
     */
    @Unique private int aurora$lastSignature = Integer.MIN_VALUE;

    /**
     * The exact pixel vanilla writes into the top 8 rows of the overlay atlas
     * (0xB2FF0000 ARGB — red at alpha 178, OverlayTexture's constructor).
     * Restores the vanilla red flash bit-for-bit when hit color is off.
     */
    @Unique private static final int AURORA_DISABLED_PIXEL = -1291911168;

    // Vanilla closes the texture as soon as the view is created. Keep it writable
    // for live color changes, then close it with the owning OverlayTexture.
    @org.spongepowered.asm.mixin.injection.Redirect(method = "<init>", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/textures/GpuTexture;close()V"))
    private void aurora$retainTexture(com.mojang.renderpearl.api.textures.GpuTexture texture) {}

    @Inject(method = "close", at = @At("HEAD"))
    private void aurora$releaseTexture(CallbackInfo ci) {
        textureView.texture().close();
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    public void modifyHitColor(CallbackInfo ci) {
        this.reloadOverlay();
        OverlayReloadListener.register(this);
    }

    public void aurora$onOverlayReload() {
        this.reloadOverlay();
    }

    @Unique
    private static int getColorInt(int argbColor) {
        // Use Mojang's ARGB utility (same approach as Animatium). Decompose
        // the user's ARGB picker color via the float helpers and recompose
        // with colorFromFloat -- this produces the exact pixel-int format
        // expected by NativeImage.setPixel.
        //
        // CRITICAL: invert alpha. The vanilla entity shader uses
        //     color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
        // i.e. overlayColor.a is the weight of the ORIGINAL color, not the
        // overlay. So storing alpha=255 makes the overlay invisible, and
        // storing alpha=0 makes the overlay fully replace the diffuse.
        // To make the picker behave intuitively (high picker alpha = strong
        // visible tint), we feed (1 - picker_alpha) into the texture.
        float pickerA = ((argbColor >>> 24) & 0xFF) / 255.0f;
        float a = 1.0f - pickerA;
        float r = ((argbColor >>> 16) & 0xFF) / 255.0f;
        float g = ((argbColor >>>  8) & 0xFF) / 255.0f;
        float b = ( argbColor         & 0xFF) / 255.0f;
        return ARGB.colorFromFloat(a, r, g, b);
    }

    /**
     * Rewrites the top-half rows (the hit-flash strip) of the 16x16 overlay
     * atlas with the picker color, or vanilla's red when hit color is off,
     * only when their signature changed since the last apply.
     */
    @Unique
    public void reloadOverlay() {
        AuroraConfig cfg = AuroraConfig.get();
        int signature = aurora$signature(cfg);
        if (signature == aurora$lastSignature) {
            return; // no change since last apply — skip GPU work entirely
        }

        try (NativeImage rows = new NativeImage(16, 8, false)) {
            aurora$fillRows(rows, cfg.hitColorEnabled ? getColorInt(cfg.hitColor) : AURORA_DISABLED_PIXEL);
            rows.writeToGpuTexture(com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder(),
                    textureView.texture(), 0, 0, 0, 0);
        }

        aurora$lastSignature = signature;
    }

    @Unique
    private static void aurora$fillRows(NativeImage image, int packed) {
        for (int y = 0; y < 8; ++y) {
            for (int x = 0; x < 16; ++x) {
                image.setPixel(x, y, packed);
            }
        }
    }

    /** Cheap change detector over every config input the rows depend on. Allocation-free. */
    @Unique
    private static int aurora$signature(AuroraConfig cfg) {
        return 31 * cfg.hitColor + (cfg.hitColorEnabled ? 1 : 0);
    }
}
