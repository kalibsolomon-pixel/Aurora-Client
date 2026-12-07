package com.aurora.client.health;

import com.aurora.client.config.AtomicJsonWriter;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.feature.FeatureCatalog;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Machine-level crash quarantine and next-launch crash notice persistence
 * (2026-12-06).
 *
 * <p>Stored in {@code <config dir>/aurora-crash-state.json}, strictly outside
 * {@code aurora.json} and {@code profiles/} so switching profiles or joining a
 * server bound to a profile never re-enables a quarantined feature. A
 * quarantined feature counts as off everywhere (enforced by
 * {@link FeatureHealth}) until the player explicitly turns it back on.
 */
public final class CrashQuarantine {
    private static final Logger LOGGER = LoggerFactory.getLogger("Aurora");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final AtomicJsonWriter WRITER = new AtomicJsonWriter("Aurora-CrashStateSave");

    private static final Map<String, QuarantineEntry> QUARANTINED = new ConcurrentHashMap<>();
    private static volatile boolean hasQuarantined;
    private static volatile SuspectRecord pendingNotice;
    private static final AtomicLong GENERATION = new AtomicLong();

    private CrashQuarantine() {}

    /** Machine-level quarantine entry for one feature disabled after a crash. */
    public record QuarantineEntry(
            String featureId,
            String exceptionName,
            String hookReason,
            long timestampMs
    ) {}

    /** Next-launch title-screen notice describing the most recent Aurora-involved crash. */
    public record SuspectRecord(
            String featureId,
            String featureName,
            String exceptionName,
            String hookReason,
            String crashReportPath,
            long timestampMs
    ) {
        public boolean isPinned() {
            return featureId != null && !featureId.isEmpty();
        }
    }

    private static final class PersistedState {
        Map<String, QuarantineEntry> quarantined = new LinkedHashMap<>();
        SuspectRecord pendingNotice;
    }

    public static Path statePath() {
        return ConfigDirectory.get().resolve("aurora-crash-state.json");
    }

    /** Changes whenever the quarantined set changes; {@link FeatureHealth} caches against it. */
    public static long generation() {
        return GENERATION.get();
    }

    /** Fast check: true when at least one feature is currently quarantined. */
    public static boolean anyQuarantined() {
        return hasQuarantined;
    }

    /** Fast check: true when {@code featureId} is currently quarantined. */
    public static boolean isQuarantined(String featureId) {
        return hasQuarantined && featureId != null && QUARANTINED.containsKey(featureId);
    }

    /** Quarantine details for {@code featureId}, or {@code null} when not quarantined. */
    public static QuarantineEntry quarantineEntry(String featureId) {
        return featureId == null ? null : QUARANTINED.get(featureId);
    }

    /** Unmodifiable view of currently quarantined feature IDs. */
    public static Set<String> quarantinedFeatures() {
        return QUARANTINED.isEmpty() ? Set.of() : Collections.unmodifiableSet(QUARANTINED.keySet());
    }

    /** The pending crash notice to show on the title screen, or {@code null} if none. */
    public static SuspectRecord pendingNotice() {
        return pendingNotice;
    }

    /**
     * Loads crash quarantine state on startup. Never throws; a corrupt or
     * unreadable file is logged and ignored so startup is never blocked.
     */
    public static synchronized void load() {
        Path path = statePath();
        AtomicJsonWriter.deleteStaleTemps(path);
        QUARANTINED.clear();
        hasQuarantined = false;
        pendingNotice = null;
        try {
            String pending = WRITER.latest(path);
            String json = null;
            if (pending != null && pending != AtomicJsonWriter.DELETED) {
                json = pending;
            } else if (pending == null && Files.exists(path)) {
                json = Files.readString(path, StandardCharsets.UTF_8);
            }
            if (json != null && !json.isBlank()) {
                PersistedState state = GSON.fromJson(json, PersistedState.class);
                if (state != null) {
                    if (state.quarantined != null) {
                        for (Map.Entry<String, QuarantineEntry> e : state.quarantined.entrySet()) {
                            String id = e.getKey();
                            QuarantineEntry entry = e.getValue();
                            if (id == null || entry == null || FeatureCatalog.feature(id) == null) continue;
                            QUARANTINED.put(id, entry);
                        }
                    }
                    hasQuarantined = !QUARANTINED.isEmpty();
                    if (state.pendingNotice != null) {
                        SuspectRecord rec = state.pendingNotice;
                        if (!rec.isPinned() || FeatureCatalog.feature(rec.featureId()) != null) {
                            pendingNotice = rec;
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("CrashQuarantine: could not read {}; starting with empty quarantine", path.getFileName(), e);
        }
        GENERATION.incrementAndGet();
    }

    /**
     * Records an Aurora-involved crash synchronously during crash report save
     * (the JVM is exiting, so an async daemon thread cannot be relied on).
     * Never throws.
     */
    public static synchronized void recordCrash(CrashAttribution.Result result, Path crashReportFile) {
        if (result == null || !result.involved()) return;
        try {
            long now = System.currentTimeMillis();
            String reportPath = crashReportFile != null ? crashReportFile.toAbsolutePath().toString() : null;
            if (result.pinned()) {
                String id = result.pinnedFeatureId();
                QUARANTINED.put(id, new QuarantineEntry(id, result.exceptionName(), result.hookReason(), now));
                hasQuarantined = true;
                pendingNotice = new SuspectRecord(
                        id, result.pinnedFeatureName(), result.exceptionName(), result.hookReason(), reportPath, now);
                LOGGER.warn("CrashQuarantine: quarantined '{}' after {} in {}",
                        id, result.exceptionName(), result.hookReason());
            } else {
                pendingNotice = new SuspectRecord(
                        null, null, result.exceptionName(), result.hookReason(), reportPath, now);
                LOGGER.warn("CrashQuarantine: Aurora involved in crash ({}); multiple features or shared code, nothing quarantined",
                        result.exceptionName());
            }
            GENERATION.incrementAndGet();
            writeSync(statePath(), serialize());
        } catch (Throwable t) {
            LOGGER.error("CrashQuarantine: failed to record crash state", t);
        }
    }

    /**
     * Removes {@code featureId} from crash quarantine, clears any matching
     * pending notice, persists asynchronously, and re-enforces
     * {@link FeatureHealth} so the player's saved config values return at once.
     */
    public static synchronized boolean unquarantine(String featureId, Object config) {
        if (featureId == null) return false;
        boolean removed = QUARANTINED.remove(featureId) != null;
        hasQuarantined = !QUARANTINED.isEmpty();
        SuspectRecord notice = pendingNotice;
        if (notice != null && featureId.equals(notice.featureId())) {
            pendingNotice = null;
        }
        if (removed || (notice != null && featureId.equals(notice.featureId()))) {
            GENERATION.incrementAndGet();
            saveAsync();
            if (config != null) FeatureHealth.enforce(config);
            LOGGER.info("CrashQuarantine: removed '{}' from crash quarantine", featureId);
        }
        return removed;
    }

    /** Dismisses the title-screen crash notice without changing quarantine state. */
    public static synchronized void dismissNotice() {
        if (pendingNotice == null) return;
        pendingNotice = null;
        saveAsync();
    }

    /** Flushes pending async crash-state writes (tests / shutdown). */
    public static boolean flushPending(long timeoutMs) {
        return WRITER.flush(timeoutMs);
    }

    /** Test hook: clears all in-memory state. */
    public static synchronized void resetForTests() {
        QUARANTINED.clear();
        hasQuarantined = false;
        pendingNotice = null;
        GENERATION.incrementAndGet();
    }

    private static String serialize() {
        PersistedState state = new PersistedState();
        state.quarantined = new LinkedHashMap<>(QUARANTINED);
        state.pendingNotice = pendingNotice;
        return GSON.toJson(state);
    }

    private static void saveAsync() {
        Path path = statePath();
        if (QUARANTINED.isEmpty() && pendingNotice == null) {
            WRITER.delete(path);
        } else {
            WRITER.submit(path, serialize());
        }
    }

    private static void writeSync(Path target, String json) throws IOException {
        Path parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = target.resolveSibling(target.getFileName() + ".crash.tmp");
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
