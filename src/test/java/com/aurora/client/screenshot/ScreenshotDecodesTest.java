package com.aurora.client.screenshot;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScreenshotDecodesTest {
    @Test void holdsSixImagesThroughUploadAndReservesOnePreview() {
        var closed = new ArrayList<String>();
        var queue = new ScreenshotDecodes<String>(closed::add);
        for (int i = 0; i < 6; i++) queue.complete(queue.request("t" + i, false), "image" + i);
        assertNull(queue.request("extra", false));
        queue.complete(queue.request("large", true), "preview");
        assertNull(queue.request("second", true));
        queue.finishFrame();
        assertEquals("preview", queue.poll());
        assertNull(queue.request("extra", false));
        assertEquals("image0", queue.poll());
        assertNotNull(queue.request("extra", false));
        queue.finishFrame();
        assertEquals(List.of("image1", "image2", "image3", "image4", "image5"), closed);
        assertNull(queue.poll());
    }

    @Test void lateWorkerCannotInvalidateReopenedPreview() {
        var closed = new ArrayList<String>();
        var queue = new ScreenshotDecodes<String>(closed::add);
        var old = queue.request("clip", true);
        queue.complete(queue.request("grid", false), "thumb");
        queue.invalidate(false);
        var current = queue.request("clip", true);
        assertFalse(queue.fail(old));
        queue.complete(old, "stale");
        assertTrue(queue.wanted(current));
        queue.complete(current, "current");
        assertEquals("current", queue.poll());
        assertEquals(List.of("thumb", "stale"), closed);
        assertTrue(queue.fail(queue.request("broken", true)));
        queue.invalidate(false);
        assertTrue(queue.failed("broken"));
        queue.invalidate(true);
        assertFalse(queue.failed("broken"));
    }
}
