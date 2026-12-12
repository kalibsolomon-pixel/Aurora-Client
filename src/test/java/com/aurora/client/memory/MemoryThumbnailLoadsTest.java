package com.aurora.client.memory;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class MemoryThumbnailLoadsTest {
    private final MemoryThumbnailLoads loads = new MemoryThumbnailLoads(2);
    private final Path a = Path.of("a"), b = Path.of("b"), c = Path.of("c");

    @Test void loadingAndReadyImagesShareOneBudget() {
        var one = loads.begin(a);
        assertNotNull(one);
        assertNull(loads.begin(a));
        assertNotNull(loads.begin(b));
        assertNull(loads.begin(c));
        assertTrue(loads.finish(one, true));
        assertNotNull(loads.begin(c));
    }

    @Test void aWriteDuringDecodeInvalidatesEitherOutcomeAndAllowsRetry() {
        for (boolean decoded : new boolean[] {false, true}) {
            var request = loads.begin(a);
            loads.invalidate(a);
            assertNull(loads.begin(a));
            assertFalse(loads.finish(request, decoded));
        }
        var missing = loads.begin(a);
        assertFalse(loads.finish(missing, false));
        assertNull(loads.begin(a));
        loads.invalidate(a);
        assertNotNull(loads.begin(a));
    }

    @Test void anOldScreenCannotFinishAnotherScreensRequest() {
        var first = loads.begin(a);
        loads.clear();
        var second = loads.begin(a);
        assertFalse(loads.current(first));
        assertFalse(loads.finish(first, true));
        assertTrue(loads.current(second));
        assertTrue(loads.finish(second, true));
    }
}
