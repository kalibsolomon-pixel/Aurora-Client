package com.aurora.client.config;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Queue of short, player-facing recovery notices produced when Aurora restores
 * {@code aurora.json} or a profile from a {@code .last-good} snapshot, or when
 * a corrupt profile without a snapshot is refused to protect current settings.
 *
 * <p>Lives in {@code core} (ADR 0003) so {@link AuroraConfig} and
 * {@link com.aurora.client.config.profile.ProfileManager} can post notices
 * without depending on Minecraft UI classes; the client adapter drains this
 * queue into Aurora's transient {@code Toast} pill.
 */
public final class ConfigRecoveryNotices {
    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH);

    private static final Queue<String> PENDING = new ConcurrentLinkedQueue<>();

    private ConfigRecoveryNotices() {}

    /** Enqueues a recovery notice to be shown once on the client UI. */
    public static void record(String message) {
        if (message == null || message.isBlank()) return;
        PENDING.add(message);
    }

    /** Removes and returns the next pending notice, or {@code null} when empty. */
    public static String poll() {
        return PENDING.poll();
    }

    /** {@code true} when no recovery notice is waiting to be shown. */
    public static boolean isEmpty() {
        return PENDING.isEmpty();
    }

    /** Unmodifiable snapshot of currently queued notices (tests and diagnostics). */
    public static List<String> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(PENDING));
    }

    /** Clears all queued notices (tests). */
    public static void clear() {
        PENDING.clear();
    }

    /** Formats a snapshot timestamp in the local time zone, e.g. {@code "Dec 5, 14:32"}. */
    public static String formatTimestamp(Instant instant) {
        return formatTimestamp(instant, ZoneId.systemDefault());
    }

    /** Formats a snapshot timestamp in {@code zone}, e.g. {@code "Dec 5, 14:32"}. */
    public static String formatTimestamp(Instant instant, ZoneId zone) {
        Instant target = instant != null ? instant : Instant.now();
        ZoneId resolved = zone != null ? zone : ZoneId.systemDefault();
        return TIMESTAMP_FORMAT.format(target.atZone(resolved));
    }
}
