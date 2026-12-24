package com.aurora.client.screen.setting;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InfoOrderSettingTest {
    @Test void dropTargetsUseTheScrolledRowOriginAndExcludeTheHint() {
        for (int origin : new int[]{-56, 0, 177}) {
            assertEquals(0, InfoOrderSetting.dropIndex(origin - 42, origin, 6));
            for (int index = 0; index < 6; index++) {
                int top = origin + (index + 1) * 24;
                assertEquals(index, InfoOrderSetting.dropIndex(top, origin, 6));
                assertEquals(index, InfoOrderSetting.dropIndex(top + 23.99, origin, 6));
            }
            assertEquals(5, InfoOrderSetting.dropIndex(origin + 240, origin, 6));
        }
    }
}
