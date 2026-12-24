package com.aurora.client.screen.setting;

import com.aurora.client.config.AuroraConfig.ItemScaleData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ItemGroupResetTest {
    @Test void resettingAGroupKeepsScaleAndTheOtherTransform() {
        var item = new ItemScaleData();
        item.translationX = 1;
        item.translationY = -2;
        item.pitch = 15;
        item.yaw = 45;
        item.roll = -60;
        item.scale = .7f;
        var factory = new ItemScaleData();
        factory.translationZ = .5f;
        factory.pitch = 90;
        ItemScaleSetting.resetRotation(item, factory);
        assertEquals(90, item.pitch);
        assertEquals(0, item.yaw);
        assertEquals(0, item.roll);
        assertEquals(1, item.translationX);
        assertEquals(-2, item.translationY);
        item.roll = 30;
        ItemScaleSetting.resetPosition(item, factory);
        assertEquals(0, item.translationX);
        assertEquals(0, item.translationY);
        assertEquals(.5f, item.translationZ);
        assertEquals(90, item.pitch);
        assertEquals(30, item.roll);
        assertEquals(.7f, item.scale);
    }
}
