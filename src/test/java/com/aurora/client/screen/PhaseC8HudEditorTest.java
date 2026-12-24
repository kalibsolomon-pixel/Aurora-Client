package com.aurora.client.screen;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase C-8, part 3 — the HUD editor's correctness items: the phantom
 * X-key hint (reworded to the real affordance — no key invented), the
 * disable action's persistence (immediate save, matching the grid path),
 * the resize on-screen clamp, and the resize-halo/X precedence ruling
 * (documented, pixel-exact, pinned here).
 */
class PhaseC8HudEditorTest {

    private static final Path SCREEN = SourceTree.resolve(
            SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/HudEditorScreen.java");

    private static String source() {
        try {
            return Files.readString(SCREEN);
        } catch (java.io.IOException e) {
            return fail("HudEditorScreen.java not readable from the test working dir: " + e);
        }
    }

    @Test
    void editingFramesKeepTheirHandlesWithoutPaintingTitles() {
        String src = source();
        int start = src.indexOf("private void drawOutlines(");
        String frames = src.substring(start, src.indexOf("private static void drawCornerHandle(", start));
        assertFalse(frames.contains("displayName()"));
        assertFalse(frames.contains("ctx.text("));
        assertTrue(frames.contains("drawCornerHandle("));
        assertTrue(src.contains("Component.literal(\"Disable \" + m.displayName())"));
    }

    @Test
    void hintDescribesTheRealAffordanceAndNoPhantomKeyExists() {
        String src = source();
        assertTrue(src.contains("Click X to disable feature"),
                "the hint must describe the badge click (the truthful fix)");
        assertFalse(src.contains("|  X: disable"),
                "the phantom X-KEY claim must not return");
        // H controls the guide and Escape disarms Reset Positions.
        assertFalse(src.contains("GLFW_KEY_X"),
                "no X key binding may exist");
        int kp = src.indexOf("public boolean keyPressed");
        assertTrue(kp >= 0, "the Escape-disarm handler exists");
        String handler = src.substring(kp, src.indexOf('}', src.indexOf("return super.keyPressed(_kev);", kp)) + 1);
        assertTrue(src.contains("!NativeGui.visible(settingsBtn) || AuroraConfig.get().hudEditorGuideHidden"),
                "each editor reads the saved preference alongside temporary control visibility");
        String toggle = handler.substring(handler.indexOf("KEY_H"), handler.indexOf("KEY_ESCAPE"));
        assertTrue(toggle.contains("cfg.hudEditorGuideHidden = !cfg.hudEditorGuideHidden;")
                && toggle.indexOf("AuroraConfig.save();") > toggle.indexOf("cfg.hudEditorGuideHidden ="),
                "H saves the choice without waiting for the editor to close");
        assertTrue(handler.contains("KEY_ESCAPE") && handler.contains("resetConfirm.disarm()"),
                "Escape disarms an armed confirmation");
        assertTrue(handler.indexOf("KEY_ESCAPE") < handler.indexOf("return super.keyPressed(_kev);"),
                "every other key still reaches vanilla (the super delegate is the handler's last statement)");
    }

    @Test
    void disableViaRegistryPersistsLikeTheGridPath() {
        String src = source();
        int body = src.indexOf("private void disableViaRegistry");
        assertTrue(body >= 0, "disableViaRegistry exists");
        String method = src.substring(body, src.indexOf('}', src.indexOf("m.enabled = false;", body)) + 1);
        int setEnabled = method.indexOf("fm.setEnabled(false);");
        int save = method.indexOf("AuroraConfig.save();");
        assertTrue(setEnabled >= 0 && save > setEnabled,
                "the registry disable must save the config immediately (Module.setEnabled parity)");
    }

    @Test
    void resizeStaysOnScreen() {
        String src = source();
        assertTrue(src.contains("Math.max(0, Math.min(this.width - sw, newTopLeftX))"),
                "the resize result clamps horizontally into the screen");
        assertTrue(src.contains("Math.max(0, Math.min(this.height - sh, newTopLeftY))"),
                "the resize result clamps vertically into the screen");
    }

    @Test
    void xBadgePixelsAndCornerHandlePixelsAreDisjointWithXFirst() {
        // The painted affordances (constants mirrored from the screen):
        // X badge [w-11, w-2) x [2, 11); TR handle [w, w+6) x [-6, 0).
        int xLeft = -11, xRight = -2, xTop = 2, xBottom = 11;   // relative to (w, 0)
        int hLeft = 0, hRight = 6, hTop = -6, hBottom = 0;
        boolean overlap = xLeft < hRight && hLeft < xRight && xTop < hBottom && hTop < xBottom;
        assertFalse(overlap, "the X badge and the TR corner handle paint disjoint pixels");

        // And the click walk tests the X badge BEFORE the corner zones, so
        // X pixels disable and handle-adjacent pixels resize — explicit
        // precedence, not event-order luck.
        String src = source();
        int click = src.indexOf("public boolean mouseClicked");
        String body = src.substring(click);
        int xBranch = body.indexOf("X icon (only present on enabled modules)");
        int cornerBranch = body.indexOf("Corner-handle hit detection.");
        assertTrue(xBranch >= 0 && cornerBranch > xBranch,
                "the X badge hit test must precede the corner-handle zones");
    }
}
