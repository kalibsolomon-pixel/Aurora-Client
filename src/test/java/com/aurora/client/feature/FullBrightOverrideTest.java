package com.aurora.client.feature;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FullBrightOverrideTest {
    @Test void sliderEditWinsEvenIfOptionsSaveOrDisableRunsBeforeTheNextTick() {
        var state = FullBrightOverride.update(null, 0.35, 500);
        assertEquals(5.0, state.applied());
        assertEquals(0.35, state.brightnessFor(5.0));
        assertEquals(0.73, state.brightnessFor(0.73));
        state = FullBrightOverride.update(state, 0.73, 500);
        assertEquals(0.73, state.brightnessFor(5.0));
        assertSame(state, FullBrightOverride.update(state, 5.0, 500));
    }

    @Test void changingTheOverrideNeverStoresThePreviousAppliedValue() {
        var state = FullBrightOverride.update(null, 0.17, 100);
        assertEquals(0.17, state.brightnessFor(1.0));
        state = FullBrightOverride.update(state, 1.0, 1500);
        assertEquals(15.0, state.applied());
        assertEquals(0.17, state.brightnessFor(15.0));
        assertEquals(0.0, state.brightnessFor(0.0));
        assertEquals(1.0, state.brightnessFor(1.0));
    }

    @Test void invalidExternalValuesDoNotReplaceSavedBrightness() {
        var state = FullBrightOverride.update(null, 0.6, Integer.MAX_VALUE);
        assertEquals(15.0, state.applied());
        assertEquals(0.6, state.brightnessFor(123.0));
        assertEquals(0.6, state.brightnessFor(Double.NaN));
        assertEquals(1.0, FullBrightOverride.update(state, -1, -100).applied());
    }
}
