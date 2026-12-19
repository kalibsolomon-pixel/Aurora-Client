package com.aurora.client.hud.module;

import com.aurora.client.AuroraClient;
import com.aurora.client.diagnostics.CallbackFailures;
import com.aurora.client.config.AuroraConfig.ModuleLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Registry + renderer for {@link HudModule}s.
 *
 * <p>The singleton is held on {@link AuroraClient}; the main HUD layer
 * delegates to {@link #renderAll}.
 */
public class HudModuleManager {
    private final CallbackFailures failures = new CallbackFailures();
    private final Map<String, HudModule> modules = new LinkedHashMap<>();
    private final Collection<HudModule> view = Collections.unmodifiableCollection(modules.values());
    private HudModule[] ordered = new HudModule[0];

    public void register(HudModule m) {
        m.captureDefaultLayout(); // before AuroraClient applies saved layouts
        if (modules.put(m.id(), m) != null) {
            AuroraClient.LOGGER.warn("HUD module {} registered twice", m.id());
        }
        ordered = modules.values().toArray(new HudModule[0]);
    }

    public HudModule get(String id) { return modules.get(id); }

    private int layoutWidth, layoutHeight;
    private String prefix = "";

    public String layoutPrefix() { return prefix; }

    public void applyLayouts(Map<String, ModuleLayout> layouts) {
        layoutWidth = layoutHeight = 0;
        prefix = "";
        restore(layouts);
    }

    public void viewport(int width, int height) {
        if (width == layoutWidth && height == layoutHeight) return;
        layoutWidth = width;
        layoutHeight = height;
        var layouts = com.aurora.client.config.AuroraConfig.get().moduleLayouts;
        String key = width + "x" + height + "/";
        String next = layouts.containsKey(key + "info") ? key : "";
        if (prefix.equals(next)) return;
        prefix = next;
        restore(layouts);
    }

    public void toggleViewport(int width, int height) {
        var layouts = com.aurora.client.config.AuroraConfig.get().moduleLayouts;
        if (prefix.isEmpty()) {
            AuroraClient.captureLayouts(this);
            prefix = width + "x" + height + "/";
            AuroraClient.captureLayouts(this);
        } else {
            layouts.keySet().removeIf(key -> key.startsWith(prefix));
            prefix = "";
            restore(layouts);
        }
    }

    private void restore(Map<String, ModuleLayout> layouts) {
        for (HudModule module : ordered) {
            ModuleLayout layout = layouts.get(prefix.isEmpty() ? module.id() : prefix + module.id());
            if (layout == null) {
                module.restoreRegisteredLayout();
                continue;
            }
            module.anchor = layout.anchor;
            module.offsetX = layout.offsetX;
            module.offsetY = layout.offsetY;
            module.enabled = layout.enabled;
            module.scale = layout.scale;
            module.locked = layout.locked;
        }
    }

    /**
     * Live, unmodifiable view of registered modules in registration
     * order. Returning a view (instead of {@code new ArrayList<>(...)})
     * is critical because {@link com.aurora.client.screen.HudEditorScreen}'s
     * render loop calls this every frame — each frame's ArrayList copy
     * was visible GC pressure when the editor is open.
     */
    public Collection<HudModule> all() { return view; }

    public void renderAll(GuiGraphicsExtractor ctx) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        // Hide entire HUD while the F3 *text overlay* is up. We can't use
        // DebugScreenOverlay.showDebugScreen() here: in 1.21.11 it returns
        // true whenever ANY debug-screen entry is currently enabled — so
        // toggling F3+B (which enables ENTITY_HITBOXES alone) would also
        // make it true and would hide every Aurora HUD module. Check the
        // overlay-visible flag directly instead, which is exactly the F3
        // master toggle.
        if (client.debugEntries != null && client.debugEntries.isOverlayVisible()) return;

        int sw = ctx.guiWidth();
        int sh = ctx.guiHeight();
        viewport(sw, sh);

        // HUD modules draw as the in-world HUD wherever renderAll runs: the
        // HUD layer and the HUD editor's previews, which must look the way
        // they will in game — unstyled in AURORA_ONLY, regular size (owner
        // ruling 2026-11-17). Save/restore so an outer HUD pass
        // (HudRenderer) keeps the flag for its own remaining draws.
        boolean wasDrawingHud = com.aurora.client.ui.util.AuroraFontRenderer.isDrawingHud();
        com.aurora.client.ui.util.AuroraFontRenderer.setDrawingHud(true);
        try {
            HudModule[] list = ordered;
            for (int i = 0; i < list.length; i++) {
                HudModule m = list[i];
                try {
                    m.render(ctx, client, sw, sh);
                } catch (Exception e) {
                    String suffix = failures.report(m.id(), e, System.nanoTime());
                    if (suffix != null) AuroraClient.LOGGER.error("HUD module {} crashed{}", m.id(), suffix, e);
                }
            }
        } finally {
            com.aurora.client.ui.util.AuroraFontRenderer.setDrawingHud(wasDrawingHud);
        }
    }
}
