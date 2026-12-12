package com.aurora.client.screen.setting;

import com.aurora.client.config.AuroraConfig.CrosshairStyle;
import com.aurora.client.hud.CrosshairGeometry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CrosshairPreviewSettingTest {
    @Test void largestShapeSetsOneScaleWithPaddingForEveryStyle() {
        for (var style : CrosshairStyle.values()) {
            for (int size = 1; size <= 20; size++) {
                for (int thickness = 1; thickness <= 6; thickness++) {
                    for (int gap = 0; gap <= 10; gap++) {
                        int span = CrosshairGeometry.span(style, size, thickness, gap);
                        float zoom = CrosshairPreviewSetting.zoomFor(span);
                        assertTrue(zoom > 0 && zoom <= 8);
                        assertTrue(span * zoom <= 28.001f);
                    }
                }
            }
        }
        assertEquals(8, CrosshairPreviewSetting.zoomFor(2));
        assertEquals(25, CrosshairGeometry.span(CrosshairStyle.DOT, 20, 6, 10));
        assertEquals(41, CrosshairGeometry.span(CrosshairStyle.CIRCLE, 20, 6, 10));
        assertEquals(61, CrosshairGeometry.span(CrosshairStyle.CROSS, 20, 1, 10));
        assertEquals(60, CrosshairGeometry.span(CrosshairStyle.CUSTOM, 20, 1, 10));
    }
}
