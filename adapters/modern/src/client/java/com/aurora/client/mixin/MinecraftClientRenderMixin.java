package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.FreeLookFeature;
import com.aurora.client.feature.impl.ZoomFeature;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies the MouseHandler's accumulated cursor delta at the very top of
 * each frame render — before the game-tick block — instead of vanilla's
 * own per-frame application point in MouseHandler.handleAccumulatedMovement
 * (runTick's render section, just before GameRenderer.render). On frames
 * that run a game tick, tick logic sees this frame's aim rather than the
 * previous one's. The batch is applied raw, bypassing vanilla's
 * cinematic-camera smoothing curve.
 *
 * <p>Network rate is unchanged: LocalPlayer.sendMovementPackets
 * runs at tick rate and only sends the latest yaw/pitch.
 */
@Mixin(value = Minecraft.class, priority = 10000)
public abstract class MinecraftClientRenderMixin {

    /** Loading and disconnect screens also render outside runTick. */
    @Inject(method = "renderFrame", at = @At("HEAD"))
    private void aurora$beginGlassFrame(boolean advanceGameTime, CallbackInfo ci) {
        com.aurora.client.adapter.NativePorts.refreshInput();
        // The staged overlay pools recycle at the frame boundary, not per overlay draw.
        if (com.aurora.client.hud.WorldGeometryBuffers.hasFrameEndWork()) {
            com.aurora.client.diagnostics.Timed.glass(com.aurora.client.hud.WorldGeometryBuffers::frameEnd);
        }
        com.aurora.client.render.ShaderPackState.beginFrame();
        com.aurora.client.ui.render.blur.BlurPanelRenderer.beginFrame();
        com.aurora.client.ui.component.GlassSurface.beginFrame();
    }

    @Inject(method = "runTick", at = @At("HEAD"))
    private void aurora$applyMouseDeltaPerFrame(boolean tick, CallbackInfo ci) {
        Minecraft self = (Minecraft) (Object) this;
        AuroraConfig cfg = AuroraConfig.get();
        // Diagnostics benchmark: one volatile read unless a run is in progress.
        com.aurora.client.diagnostics.FrameBenchmark.onFrame();
        com.aurora.client.diagnostics.HardwareMonitor.frame(com.aurora.client.hud.module.InfoModule.active(cfg) && cfg.infoPerformance && cfg.infoFrameGraph && self.level != null);

        // Keep hold-to-FreeLook and hold-to-Zoom responsive at frame rate rather than 20 Hz tick cadence.
        if (self.player != null) {
            if (cfg.freeLookEnabled || FreeLookFeature.isActive()) FreeLookFeature.syncHoldState(self);
            if (cfg.zoomEnabled || ZoomFeature.isActive()) ZoomFeature.syncHoldState(self);
        }

        if (!cfg.inputSamplingDecoupled) return;

        if (self.mouseHandler == null || self.player == null) return;
        if (!self.isWindowActive() || !self.mouseHandler.isMouseGrabbed()) return;
        // Let vanilla handle cinematic camera smoothing when toggled on.
        if (self.options.smoothCamera) return;

        // MouseAccessor is a separate mixin; if it could not be applied the
        // handler does not carry the interface (ADR 0004).
        if (!(self.mouseHandler instanceof MouseAccessor mouseAccess)) return;
        double dx = mouseAccess.aurora$getCursorDeltaX();
        double dy = mouseAccess.aurora$getCursorDeltaY();
        if (dx == 0.0 && dy == 0.0) return;
        if (com.aurora.client.compat.EphemeraBridge.ownsInputSampling()) return;

        // Notify vanilla's inactivity framerate limiter just like MouseHandler.handleAccumulatedMovement.
        self.getFramerateLimitTracker().onInputReceived();

        // Apply the same sensitivity scaling vanilla does in turnPlayer (including spyglass scoping).
        double sens = ZoomFeature.mouseSensitivity(self.options.sensitivity().get()) * 0.6 + 0.2;
        double sensCubed = sens * sens * sens;
        boolean scoping = self.options.getCameraType().isFirstPerson() && self.player.isScoping();
        double scale = scoping ? sensCubed : (sensCubed * 8.0);
        double xo = dx * scale;
        double yo = dy * scale;
        boolean invertX = self.options.invertMouseX().get();
        boolean invertY = self.options.invertMouseY().get();

        self.getTutorial().onMouse(xo, yo);
        self.player.turn(invertX ? -xo : xo, invertY ? -yo : yo);

        // Drain consumed delta so vanilla's turnPlayer won't double-apply it.
        mouseAccess.aurora$setCursorDeltaX(0.0);
        mouseAccess.aurora$setCursorDeltaY(0.0);
        com.aurora.client.compat.EphemeraBridge.notifyInputConsumed();
    }
}
