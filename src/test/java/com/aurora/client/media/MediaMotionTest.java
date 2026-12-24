package com.aurora.client.media;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MediaMotionTest {
    @Test void titleDwellsMovesAtBodyTextSpeedAndRepeatsAcrossGap() {
        // 90 pixels of text, 25 pixels of clear space and a 10-pixel body.
        assertEquals(0f, MediaMotion.offset(1_200_000_000L, 115, 10));
        assertEquals(23f, MediaMotion.offset(2_200_000_000L, 115, 10), .001f);
        assertEquals(0f, MediaMotion.offset(6_300_000_000L, 115, 10));
        assertEquals(23f, MediaMotion.offset(8_400_000_000L, 115, 10), .001f);
    }

    @Test void steadySamplesDoNotRestartTheFiftyMillisecondAttackOrThe150MillisecondRelease() {
        var band = new MediaMotion.Band();
        assertEquals(0f, band.level(15, 0, false));
        assertEquals(.5f, band.level(15, 25_000_000L, false));
        assertEquals(1f, band.level(0, 50_000_000L, false));
        assertEquals(.5f, band.level(0, 125_000_000L, false));
        assertEquals(0f, band.level(0, 200_000_000L, false));
        band.level(15, 220_000_000L, true);
        assertEquals(.4f, band.level(15, 270_000_000L, true), .001f);
    }
}
