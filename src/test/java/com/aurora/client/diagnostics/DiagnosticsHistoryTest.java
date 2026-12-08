package com.aurora.client.diagnostics;

import com.aurora.client.diagnostics.DiagnosticsDiff.Kind;
import com.aurora.client.diagnostics.DiagnosticsDiff.Transition;
import com.aurora.client.diagnostics.DiagnosticsSnapshot.Metrics;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.aurora.client.diagnostics.DiagnosticsSnapshot.Health.*;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticsHistoryTest {
    @Test
    void comparesBothHealthMapsAndSignedMeasurementDeltas() {
        var before = new DiagnosticsSnapshot("26.2", "OpenGL", "3.11.0", "in a menu",
                new Metrics(12, 18, 0.3, 0.5, 70),
                Map.of("Degraded", APPLIED, "Fixed", FAILED, "Yielded", APPLIED, "Retired", APPLIED),
                Map.of("zoom", FAILED, "chat", APPLIED));
        var after = new DiagnosticsSnapshot("26.3", "Vulkan", "3.12.0", "in a menu",
                new Metrics(10, 20, 0.2, 0.7, 75),
                Map.of("Degraded", FAILED, "Fixed", APPLIED, "Yielded", STOOD_DOWN, "New", APPLIED),
                Map.of("zoom", STOOD_DOWN, "chat", QUARANTINED));
        var diff = DiagnosticsDiff.between(before, after);
        assertEquals(-2, diff.frameMeanDeltaMs(), 1e-9);
        assertEquals(2, diff.frameP95DeltaMs(), 1e-9);
        assertEquals(-0.1, diff.cpuMeanDeltaMs(), 1e-9);
        assertEquals(0.2, diff.cpuP95DeltaMs(), 1e-9);
        assertEquals(5, diff.fillsDelta(), 1e-9);
        assertEquals(7, diff.transitions().size());
        assertEquals(Kind.REGRESSION, diff.transitions().getFirst().kind());
        assertTrue(diff.transitions().contains(new Transition("Mixin", "Degraded", APPLIED, FAILED, Kind.REGRESSION)));
        assertTrue(diff.transitions().contains(new Transition("Mixin", "Fixed", FAILED, APPLIED, Kind.RECOVERY)));
        assertTrue(diff.transitions().contains(new Transition("Mixin", "Yielded", APPLIED, STOOD_DOWN, Kind.CHANGED)));
        assertTrue(diff.transitions().contains(new Transition("Mixin", "Retired", APPLIED, null, Kind.CHANGED)));
        assertTrue(diff.transitions().contains(new Transition("Mixin", "New", null, APPLIED, Kind.CHANGED)));
        assertTrue(diff.transitions().contains(new Transition("Feature", "zoom", FAILED, STOOD_DOWN, Kind.RECOVERY)));
        assertTrue(diff.transitions().contains(new Transition("Feature", "chat", APPLIED, QUARANTINED, Kind.REGRESSION)));
        String summary = diff.format(2);
        assertTrue(summary.contains("Minecraft 26.2 | OpenGL"));
        assertTrue(summary.contains("Minecraft 26.3 | Vulkan"));
        assertTrue(summary.contains("-0.100 ms mean, +0.200 ms p95"));
        assertTrue(summary.contains("5 more changes"));
        assertTrue(DiagnosticsDiff.between(after, after).format(12).contains("No mixin or feature health changes"));
    }

    @Test
    void keepsFiveRunsAndReadsThemBackAcrossStoreInstances(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("aurora-diagnostics-history.json");
        var history = new DiagnosticsHistory(path);
        assertTrue(history.latestComparison().get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(history.record(snapshot(1)).get(5, TimeUnit.SECONDS).isEmpty());
        for (int i = 2; i <= 7; i++) history.record(snapshot(i));
        assertEquals(snapshot(6), history.latestComparison().get(5, TimeUnit.SECONDS).orElseThrow().previous());
        assertTrue(history.flush(5000));

        var data = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        assertEquals(1, data.get("version").getAsInt());
        var runs = data.getAsJsonArray("runs");
        assertEquals(5, runs.size());
        assertEquals("3.11.3", runs.get(0).getAsJsonObject().get("aurora").getAsString());
        var reopened = new DiagnosticsHistory(path);
        var comparison = reopened.latestComparison().get(5, TimeUnit.SECONDS).orElseThrow();
        assertEquals(snapshot(6), comparison.previous());
        assertEquals(snapshot(7), comparison.current());
        assertEquals(snapshot(7), reopened.record(snapshot(8)).get(5, TimeUnit.SECONDS).orElseThrow().previous());
        assertTrue(reopened.flush(5000));
    }

    @Test
    void leavesNewerSchemaIntactAndRecoversFromMalformedHistory(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("history.json");
        String futureVersion = "{\"version\":2,\"runs\":[]}";
        Files.writeString(path, futureVersion);
        var olderClient = new DiagnosticsHistory(path);
        assertTrue(olderClient.record(snapshot(1)).get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(olderClient.flush(5000));
        assertEquals(futureVersion, Files.readString(path));

        Files.writeString(path, "{incomplete");
        var recovered = new DiagnosticsHistory(path);
        assertTrue(recovered.record(snapshot(2)).get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(recovered.flush(5000));
        assertEquals(1, JsonParser.parseString(Files.readString(path)).getAsJsonObject().getAsJsonArray("runs").size());
    }

    private static DiagnosticsSnapshot snapshot(int run) {
        return new DiagnosticsSnapshot("26.3", "Vulkan", "3.11." + run, "in a menu",
                new Metrics(10, 20, 0.21, 0.41, run), Map.of("WorldMixin", STOOD_DOWN), Map.of("zoom", APPLIED));
    }
}
