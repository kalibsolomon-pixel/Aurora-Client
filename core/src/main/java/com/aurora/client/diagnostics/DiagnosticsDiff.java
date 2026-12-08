package com.aurora.client.diagnostics;

import com.aurora.client.diagnostics.DiagnosticsSnapshot.Health;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/** Compares two completed runs in chronological order. Positive deltas mean higher cost. */
public record DiagnosticsDiff(DiagnosticsSnapshot previous, DiagnosticsSnapshot current,
                              double frameMeanDeltaMs, double frameP95DeltaMs,
                              double cpuMeanDeltaMs, double cpuP95DeltaMs,
                              double fillsDelta, List<Transition> transitions) {
    public enum Kind { REGRESSION, RECOVERY, CHANGED }

    /** A null state means the hook or feature did not have a recorded state in that run. */
    public record Transition(String category, String id, Health before, Health after, Kind kind) {}

    public DiagnosticsDiff {
        transitions = List.copyOf(transitions);
    }

    public static DiagnosticsDiff between(DiagnosticsSnapshot previous, DiagnosticsSnapshot current) {
        var before = previous.metrics();
        var after = current.metrics();
        List<Transition> transitions = new ArrayList<>();
        compare("Mixin", previous.mixins(), current.mixins(), transitions);
        compare("Feature", previous.features(), current.features(), transitions);
        transitions.sort(Comparator.comparing(Transition::kind));
        return new DiagnosticsDiff(previous, current,
                after.frameMeanMs() - before.frameMeanMs(), after.frameP95Ms() - before.frameP95Ms(),
                after.cpuMeanMs() - before.cpuMeanMs(), after.cpuP95Ms() - before.cpuP95Ms(),
                after.fillsPerFrame() - before.fillsPerFrame(), transitions);
    }

    private static void compare(String category, Map<String, Health> previous, Map<String, Health> current,
                                List<Transition> transitions) {
        var ids = new TreeSet<>(previous.keySet());
        ids.addAll(current.keySet());
        for (String id : ids) {
            Health before = previous.get(id);
            Health after = current.get(id);
            if (!Objects.equals(before, after)) {
                transitions.add(new Transition(category, id, before, after, classify(before, after)));
            }
        }
    }

    private static Kind classify(Health before, Health after) {
        if (before == null || after == null) return Kind.CHANGED;
        int severityChange = severity(after) - severity(before);
        if (severityChange > 0) return Kind.REGRESSION;
        return severityChange < 0 ? Kind.RECOVERY : Kind.CHANGED;
    }

    private static int severity(Health health) {
        return switch (health) {
            case APPLIED, STOOD_DOWN -> 0;
            case FAILED -> 1;
            case QUARANTINED -> 2;
        };
    }

    /** A bounded summary for the report, or the full list for the copy action. */
    public String format(int transitionLimit) {
        StringBuilder out = new StringBuilder("Changes since previous run\n");
        out.append("- Previous: ").append(describe(previous)).append('\n');
        out.append("- Current: ").append(describe(current)).append('\n');
        out.append(String.format(Locale.ROOT, "- Frame time: %+.2f ms mean, %+.2f ms p95\n",
                frameMeanDeltaMs, frameP95DeltaMs));
        out.append(String.format(Locale.ROOT, "- Aurora CPU per frame: %+.3f ms mean, %+.3f ms p95\n",
                cpuMeanDeltaMs, cpuP95DeltaMs));
        out.append(String.format(Locale.ROOT, "- UI fills per frame: %+.1f\n", fillsDelta));
        if (transitions.isEmpty()) out.append("- No mixin or feature health changes\n");
        int count = Math.min(transitionLimit, transitions.size());
        for (Transition change : transitions.subList(0, count)) {
            out.append("- ").append(change.kind()).append(": ").append(change.category()).append(' ')
                    .append(change.id()).append(' ').append(state(change.before())).append(" → ")
                    .append(state(change.after())).append('\n');
        }
        if (count < transitions.size()) {
            out.append("- ").append(transitions.size() - count).append(" more changes in Copy Diagnostics Diff\n");
        }
        return out.toString();
    }

    private static String describe(DiagnosticsSnapshot snapshot) {
        return "Minecraft " + snapshot.minecraft() + " | " + snapshot.backend() + " | Aurora " + snapshot.aurora()
                + " | " + snapshot.workload();
    }

    private static String state(Health health) {
        return health == null ? "unrecorded" : health.name();
    }
}
