package com.aurora.client.util;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BoundedScrollTest {
    @Test void wheelGlidesBeyondOneNotchAndSettlesExactly() {
        var scroll = new SmoothScroll(60).boundedMotion();
        scroll.advance(300,100);
        scroll.wheel(-1,30,300);
        double previous=0;
        for(int ms=110;ms<=450;ms+=10) {
            double position=scroll.advance(300,ms);
            assertTrue(position>=previous && position<=30);
            if (ms == 150) assertTrue(position > 5 && position < 25);
            if (ms == 200) assertTrue(position > previous && position < 30);
            previous=position;
        }
        assertEquals(30,scroll.current());
        assertEquals(30,scroll.advance(300,1000));
    }
    @Test void fractionalInputsCarryVelocityAndReverseImmediately() {
        var scroll = new SmoothScroll(20).boundedMotion();
        scroll.advance(300, 100);
        scroll.wheel(-1, 30, 300);
        double before = scroll.advance(300, 140);
        scroll.wheel(-0.25, 30, 300);
        assertEquals(37.5, scroll.target());
        double after = scroll.advance(300, 145);
        assertTrue(after - before > 1, "a new input must not restart from rest");
        scroll.wheel(0.25, 30, 300);
        assertTrue(scroll.advance(300, 155) < after);
        assertEquals(after - 7.5, scroll.target(), 0.001);
    }

    @Test void viewportShrinkAndReducedMotionCancelMomentum() {
        var scroll = new SmoothScroll(20).boundedMotion();
        scroll.advance(300, 100);
        scroll.wheel(-3, 30, 300);
        assertTrue(scroll.advance(300, 150) > 20);
        assertEquals(20, scroll.advance(20, 160));
        assertEquals(20, scroll.advance(300, 170));
        scroll.wheel(-2, 30, 300);
        assertEquals(80, scroll.reducedMotion(true).advance(300, 180));
        assertEquals(80, scroll.reducedMotion(false).advance(300, 190));
        scroll.wheel(3, 30, 300);
        double shrunk = scroll.advance(25, 200);
        assertTrue(shrunk <= 25);
        assertTrue(scroll.advance(300, 210) < shrunk, "restoring the viewport must not resurrect old motion");
    }

    @Test void sameElapsedTimeGivesTheSamePositionAtDifferentFrameRates() {
        var scroll = new SmoothScroll(20).boundedMotion();
        var fast = new SmoothScroll(20).boundedMotion();
        for (var s : new SmoothScroll[]{scroll, fast}) {
            s.advance(500, 100);
            s.wheel(-4, 30, 500);
        }
        for (int ms = 105; ms <= 340; ms += 5) {
            double position = fast.advance(500, ms);
            if (ms % 20 == 0) assertEquals(position, scroll.advance(500, ms), 0.001);
        }
    }
    @Test void thumbDragPinsAllRenderedGeometryImmediately() {
        var scroll=new SmoothScroll(60).boundedMotion();
        scroll.advance(300,100);scroll.wheel(-1,30,300);
        scroll.beginThumbDrag(0);
        scroll.dragThumb(75, 0, 300, 300, 14, false);
        assertEquals(150,scroll.advance(300,110));
        scroll.endThumbDrag();
        assertEquals(150,scroll.advance(300,120));
    }
}
