package parityprobe;

import com.aurora.client.hud.module.HudModule;
import com.aurora.client.hud.module.HudModuleManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2f;

/** Exercise the real renderer in isolation without registering anything in the player's layout. */
final class HudFailureProbe {
    private final HudModuleManager modules = new HudModuleManager();
    private final Matrix3x2f start = new Matrix3x2f();
    private int failures, following, leaks;

    HudFailureProbe() {
        HudModule fault = new Sample("probe_fault") {
            @Override protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
                if (++failures <= 3) throw new IllegalStateException("Intentional parity probe failure");
            }
        };
        fault.scale = 1.5f;
        fault.offsetX = 19;
        modules.register(fault);
        modules.register(new Sample("probe_next") {
            @Override protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
                following++;
                if (!start.equals(ctx.pose(), 0f)) {
                    leaks++;
                    ctx.pose().popMatrix(); // Repair the one leaked probe transform on an affected build.
                }
            }
        });
    }

    void run(GuiGraphicsExtractor ctx) {
        start.set(ctx.pose());
        for (int i = 0; i < 4; i++) modules.renderAll(ctx);
        System.out.println("[parity-probe] HUD isolation attempts=" + failures + " following=" + following + " leaks=" + leaks);
    }

    private abstract static class Sample extends HudModule {
        Sample(String id) { super(id); }
        @Override public int getWidth() { return 20; }
        @Override public int getHeight() { return 10; }
    }
}
