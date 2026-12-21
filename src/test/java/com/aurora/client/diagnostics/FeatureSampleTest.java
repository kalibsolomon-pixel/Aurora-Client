package com.aurora.client.diagnostics;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FeatureSampleTest {
    @Test void boundedAndSortedWithIdleFastPath() {
        FeatureSample.start();
        FeatureSample.record(FeatureSample.Stage.MENU, 9000);
        FeatureSample.begin(1, true);
        FeatureSample.record(FeatureSample.Stage.MENU, 9000);
        for (int tick = 0; tick < 200; tick++) {
            FeatureSample.begin(4, true);
            for (int i = 0; i < 4; i++) FeatureSample.record(i, "test" + i, i * 1500);
            FeatureSample.record(FeatureSample.Stage.HUD, 2000);
            FeatureSample.record(FeatureSample.Stage.HUD, 1000);
            FeatureSample.record(FeatureSample.Stage.WORLD, 3000);
            FeatureSample.end();
        }
        assertFalse(FeatureSample.sampling());
        assertEquals("1.5 / 3.0 / -", FeatureSample.rendering());
        assertEquals("test3 4.5 / test2 3.0 / test1 1.5", FeatureSample.result());
        FeatureSample.start();
        FeatureSample.begin(4, false);
        assertFalse(FeatureSample.sampling());
    }
}
