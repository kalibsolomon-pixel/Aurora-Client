package com.aurora.client.util;

import com.aurora.client.ui.util.MenuScaleContext;
import org.joml.Matrix3x2f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ScrollFadeTest {
    @Test void gradientsReachBothRoundedClipEdgesDuringMenuScaling() {
        // Appearance at 1040 x 900, Menu 1.75, GUI 3. A logical top of 147 leaves
        // two device pixels of bright text above an unsnapped gradient.
        for (float menu : new float[]{1.5f, 1.75f, 2f, 2.75f, 4f}) {
            for (int gui = 1; gui <= 6; gui++) {
                var pose = new Matrix3x2f().scale(menu / gui);
                for (int frame = 0; frame < 2; frame++) {
                    var clip = MenuScaleContext.scissorBounds(pose, 103, 147, 515, 363);
                    var top = ScrollFade.fadeBounds(pose, 103, 412, 147, ScrollFade.FADE_PX, true);
                    var bottom = ScrollFade.fadeBounds(pose, 103, 412, 363, ScrollFade.BOTTOM_FADE_PX, false);
                    assertEquals(clip.top(), top.top());
                    assertEquals(clip.bottom(), bottom.bottom());
                    assertEquals(clip.left(), top.left());
                    assertEquals(clip.right(), bottom.right());
                    pose.translate(3.5f, 2.25f).scale(.96f);
                }
            }
        }
    }
}
