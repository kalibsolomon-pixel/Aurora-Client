package com.aurora.client.screen.setting;

import com.aurora.client.SourceTree;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.KeyEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** The paired row (compact Crosshair page, 2026-12-06): two halves that keep their own row contract. */
class PairSettingTest {
    @TempDir Path temporary;

    @BeforeEach void configDirectory() { ConfigDirectory.set(temporary); }
    @AfterEach void flush() { AuroraConfig.saveBlocking(); FeatureSetting.clearFocus(); }

    private final AtomicInteger size = new AtomicInteger(4);
    private final AtomicBoolean on = new AtomicBoolean(false);
    private final AtomicBoolean showSize = new AtomicBoolean(true);

    private BooleanSetting toggle() {
        return new BooleanSetting("Attack Indicator", on::get, on::set).resetDefault(() -> true);
    }

    private SliderSetting slider() {
        var row = SliderSetting.ofInt("Attack Indicator Size", size::get, size::set, 1, 6).resetDefault(() -> 2);
        row.visibleWhen(showSize::get);
        return row;
    }

    @Test void controlsAreBothHalvesInVisualOrderEachWithItsOwnReset() {
        var left = toggle();
        var right = slider();
        var pair = new PairSetting(left, right);
        var expected = new ArrayList<SemanticActionControl>(left.controlsWithReset());
        expected.addAll(right.controlsWithReset());
        assertEquals(expected, pair.controlsWithReset());
        assertSame(pair.controlsWithReset(), pair.controlsWithReset(), "unchanged halves keep one list");
        assertFalse(pair.hasResetDefault(), "the pair has no value of its own");
        assertEquals(List.of(left, right), pair.rowParts());
        assertSame(pair, left.row());
        assertSame(pair, right.row());
        assertEquals(List.of(left), left.rowParts());
    }

    @Test void aResetKeyReachesOnlyItsHalf() {
        var left = toggle();
        var right = slider();
        var pair = new PairSetting(left, right);
        SemanticActionControl rightReset = right.controlsWithReset().getLast();
        rightReset.setAvailable(true);
        rightReset.setFocused(true);
        assertTrue(pair.resetKeyPressed(rightReset, new KeyEvent(InputConstants.KEY_RETURN, 0, 0)));
        assertEquals(2, size.get());
        assertFalse(on.get(), "the other half keeps its value");
        assertFalse(right.isModified());
        assertTrue(left.isModified());
    }

    @Test void aHiddenHalfLeavesTraversalAndBothHiddenHideTheRow() {
        var left = toggle();
        var right = slider();
        var pair = new PairSetting(left, right);
        SemanticActionControl sliderControl = right.controlsWithReset().getFirst();
        assertTrue(pair.isVisible());
        showSize.set(false);
        assertTrue(pair.isVisible(), "the switch keeps the row");
        assertFalse(pair.controlVisible(sliderControl));
        assertFalse(pair.controlVisible(right.controlsWithReset().getLast()));
        left.visibleWhen(() -> false);
        assertFalse(pair.isVisible());
        assertFalse(pair.controlVisible(toggle().interactionControl()), "a foreign control is not the pair's");
    }

    @Test void aPairHoldsOnlySimpleRowsAndEachSettingJoinsOnePair() {
        var left = toggle();
        new PairSetting(left, slider());
        assertThrows(IllegalStateException.class, () -> new PairSetting(left, slider()));
        enum Choice { A, B }
        var choice = new AtomicReference<>(Choice.A);
        assertThrows(IllegalArgumentException.class, () -> new PairSetting(toggle(),
                new EnumSetting<>("Choice", Choice.class, choice::get, choice::set).resetDefault(() -> Choice.A)));
        assertThrows(UnsupportedOperationException.class, () -> new PairSetting(toggle(), slider()).visibleWhen(() -> true));
    }

    @Test void hostsReachPairedHalvesForSearchRevealPopupsAndFocus() throws Exception {
        String screen = Files.readString(SourceTree.resolve(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/AuroraScreen.java"));
        assertTrue(screen.contains("for (FeatureSetting setting : fm.settings) for (FeatureSetting part : setting.rowParts()) {"),
                "search indexes each half's label");
        assertTrue(screen.contains("for (FeatureSetting part : setting.rowParts()) if (label.equals(part.label)) return setting;"),
                "reveal lands on the pair holding the matched half");
        String detail = Files.readString(SourceTree.resolve(SourceTree.ADAPTER + "/src/client/java/com/aurora/client/screen/FeatureDetailScreen.java"));
        assertTrue(detail.contains("pendingReveal = setting.row();"));
        assertTrue(detail.contains("FeatureSetting row = owner.row();"), "an open half's popup is routed through its pair");
        assertTrue(detail.contains("if (part instanceof com.aurora.client.screen.setting.ColorSetting row) row.renderFloatingEditor(ctx);"));
    }

    @Test void hidingPartnerKeepsVisibleHalfInItsColumnSoTogglesStayAligned() {
        var left = toggle();
        var right = slider();
        var pair = new PairSetting(left, right);
        int rowX = 24;
        int rowW = 420;
        int halfW = PairSetting.half(rowW);

        assertEquals(halfW, pair.widthOf(rowW));
        assertEquals(rowX, pair.xOf(left, rowX, rowW));
        assertEquals(rowX + rowW - halfW, pair.xOf(right, rowX, rowW));
        assertSame(left, pair.partAt(rowX + 40, 10, rowX, 0, rowW));
        assertSame(right, pair.partAt(rowX + rowW - 40, 10, rowX, 0, rowW));

        showSize.set(false);
        assertEquals(halfW, pair.widthOf(rowW), "lone switch keeps half-column width so it aligns with neighboring pairs");
        assertEquals(rowX, pair.xOf(left, rowX, rowW));
        assertSame(left, pair.partAt(rowX + 40, 10, rowX, 0, rowW));
        assertNull(pair.partAt(rowX + rowW - 40, 10, rowX, 0, rowW), "empty right column ignores clicks while partner is hidden");
    }
}
