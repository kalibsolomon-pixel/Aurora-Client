package com.aurora.client.screen.setting;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SectionRevealTest {
    @Test void searchMeasuresTheExpandedSectionOnItsFirstFrame() {
        var header = new SectionHeaderSetting("Test section");
        var child = new BooleanSetting("Test setting", () -> false, value -> {});
        SectionHeaderSetting.bind(List.of(header, child), "reveal_test");
        header.toggle();
        assertFalse(child.isVisible());
        child.section().expandForReveal();
        assertTrue(child.isVisible());
        assertEquals(1f, header.expandProgress(System.nanoTime(), false));
        header.expandForReveal();
        assertTrue(header.expanded());
        header.toggle();
        assertFalse(header.expanded());
    }
}
