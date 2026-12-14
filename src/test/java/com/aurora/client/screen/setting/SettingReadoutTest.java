package com.aurora.client.screen.setting;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SettingReadoutTest {
    @Test void hexKeepsLeadingZerosAndTrailingAlphaAcrossLiveEdits() {
        var row = new ColorSetting("Tint", () -> 0, ignored -> {});
        assertEquals("#00000000", row.readout(0));
        String translucent = row.readout(0x0100bcde);
        assertEquals("#00BCDE01", translucent);
        assertSame(translucent, row.readout(0x0100bcde));
        assertEquals("#00BCDE", row.readout(0xff00bcde));
        assertEquals("#00BCDFFE", row.readout(0xfe00bcdf));
    }

    @Test void sliderFormatsOncePerValueAndInvalidatesOnFormatChanges() {
        var row = SliderSetting.of("Opacity", () -> 0.25, ignored -> {}, 0, 1, 0.01);
        assertEquals("0.25", row.readout(0.25));
        assertEquals("25%", row.percent().readout(0.25));
        var calls = new AtomicInteger();
        row.valueFormatter(value -> {
            calls.incrementAndGet();
            return value.toString();
        });
        assertEquals("0.25", row.readout(0.25));
        assertEquals("0.25", row.readout(0.25));
        assertEquals(1, calls.get());
        assertEquals("0.251", row.readout(0.251));
        assertEquals(2, calls.get());
    }
}
