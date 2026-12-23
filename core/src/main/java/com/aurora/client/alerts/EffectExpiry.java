package com.aurora.client.alerts;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One alert per continuous stay inside the configured expiry window. */
public final class EffectExpiry {
    public record Row(String id, String translationKey, int secondsLeft) {}

    private final Map<String, Row> active = new HashMap<>();
    private final Set<String> observed = new HashSet<>();
    private List<Row> rows = List.of();
    private boolean changed;

    /** Partial seconds remain visible until the last game tick has elapsed. */
    public static int secondsLeft(int ticks) {
        return ticks <= 0 ? 0 : Math.ceilDiv(ticks, 20);
    }

    /** Call for each included effect this tick. True means the alert sound should play. */
    public boolean observe(String id, String translationKey, int ticks, int thresholdSeconds) {
        int seconds = secondsLeft(ticks);
        if (seconds == 0 || seconds > Math.max(1, thresholdSeconds)) return false;
        observed.add(id);
        Row old = active.get(id);
        if (old == null || old.secondsLeft() != seconds || !old.translationKey().equals(translationKey)) {
            active.put(id, new Row(id, translationKey, seconds));
            changed = true;
        }
        return old == null;
    }

    /** Expired, refreshed and excluded effects all leave the window and can alert again. */
    public List<Row> finishTick() {
        if (!active.isEmpty() && active.keySet().retainAll(observed)) changed = true;
        if (!observed.isEmpty()) observed.clear();
        if (changed) {
            rows = active.isEmpty() ? List.of() : active.values().stream()
                    .sorted(Comparator.comparingInt(Row::secondsLeft).thenComparing(Row::id)).toList();
            changed = false;
        }
        return rows;
    }

    public void clear() {
        if (active.isEmpty() && observed.isEmpty() && rows.isEmpty() && !changed) return;
        active.clear();
        observed.clear();
        rows = List.of();
        changed = false;
    }
}
