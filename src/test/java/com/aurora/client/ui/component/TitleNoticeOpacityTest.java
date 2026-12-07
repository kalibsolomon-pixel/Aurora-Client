package com.aurora.client.ui.component;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The crash notice and restore toast show over the title screen, where no world (and so no glass)
 * is behind them: both must be opaque, or the menu reads through their text (3.11.0 release check).
 */
class TitleNoticeOpacityTest {
    @Test void crashNoticeHasAnOpaquePanelUnderItsFaceAndSharedControls() {
        String src = SourceTree.read("ui/component/CrashNoticeOverlay.java");
        int base = src.indexOf("ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.MATERIAL_PANEL), 255)");
        int face = src.indexOf("MaterialSurface.overlayFace(");
        assertTrue(base >= 0 && face > base, "opaque panel drawn before the window face");
        assertTrue(src.contains("MaterialSurface.control(ctx, btn.x(), btn.y(), btn.w(), btn.h(), radius,"));
        assertFalse(src.contains("ThemeToken.BORDER_ACCENT_HOVER"), "hover is the control face, not a tint ring");
    }

    @Test void toastHoldsFullyOpaque() {
        String src = SourceTree.read("ui/component/Toast.java");
        assertTrue(src.contains("private static final int BASE_ALPHA = 255;"));
        assertTrue(src.contains("private static final int BG_ALPHA = 255;"));
    }
}
