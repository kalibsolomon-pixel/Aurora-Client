package com.aurora.client.diagnostics;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Limits repeated stack traces on the client thread. Only consulted on failure. */
public final class CallbackFailures {
    private static final long INTERVAL_NS = TimeUnit.SECONDS.toNanos(10);
    private final Map<String, Window> windows = new HashMap<>();

    private static final class Window {
        Class<?> type;
        long reportedAt;
        int repeats;
    }

    /** One entry per registered callback. Never retain a throwable or its captured game state. */
    public String report(String id, Exception failure, long nowNs) {
        Window window = windows.computeIfAbsent(id, ignored -> new Window());
        if (window.type == failure.getClass() && nowNs - window.reportedAt < INTERVAL_NS) {
            window.repeats++;
            return null;
        }
        int repeats = window.repeats;
        window.type = failure.getClass();
        window.reportedAt = nowNs;
        window.repeats = 0;
        return repeats == 0 ? "" : " (" + repeats + " previous repeats suppressed)";
    }
}
