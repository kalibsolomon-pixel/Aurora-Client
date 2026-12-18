package com.aurora.client.diagnostics;

import com.aurora.client.feature.FeatureCatalog;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class OptimizationOwnersTest {
    @Test void everyPerformanceSwitchHasExactlyOneRow() {
        var gates = OptimizationOwners.ALL.stream().map(OptimizationOwners.Entry::gate).toList();
        assertEquals(Set.copyOf(FeatureCatalog.gatesForFeature("performance")), Set.copyOf(gates));
        assertEquals(gates.size(), Set.copyOf(gates).size());
    }

    @Test void ownershipUsesActualStartupDecisionsAndFailureOverridesThem() {
        var skipped = Map.of("DebugScreenEntryCacheMixin", "handled by ephemera");
        String gate = "perfDebugEntryCache";
        assertEquals("Aurora", OptimizationOwners.owner(gate, Map.of(), Set.of()));
        assertEquals("Ephemera", OptimizationOwners.owner(gate, skipped, Set.of()));
        assertEquals("Unavailable this session", OptimizationOwners.owner(gate, skipped, Set.of(gate)));
        assertEquals("Unavailable on this version", OptimizationOwners.owner("missing", skipped, Set.of()));
        assertTrue(OptimizationOwners.overlaps(skipped).isEmpty());
    }

    @Test void duplicateHooksProduceOnlyOneNoticePerMod() {
        var result = OptimizationOwners.overlaps(Map.of(
                "ThirdPersonPoseMixin", "handled by notenoughanimations",
                "AvatarMotionMixin", "handled by notenoughanimations",
                "BackgroundReloadMixin", "handled by rrls"));
        assertEquals(2, result.size());
        assertTrue(result.contains(new OptimizationOwners.Overlap("Not Enough Animations", "Third-person poses")));
        assertTrue(result.contains(new OptimizationOwners.Overlap("RRLS", "Background reloads")));
    }
}
