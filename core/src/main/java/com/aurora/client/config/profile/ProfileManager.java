package com.aurora.client.config.profile;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.config.ConfigRecoveryNotices;
import com.aurora.client.config.ConfigSnapshot;
import com.aurora.client.config.PlayerHealthMigrator;
import com.aurora.client.theme.ThemeDefinition;
import com.aurora.client.theme.ThemeMigrator;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Owns the lifecycle of configuration profiles.
 *
 * <p>A profile is a named, full snapshot of every profile-scoped field on
 * {@link AuroraConfig} (module enables + all setting values + keybinds +
 * theme + HUD positions + particle/item-scale/waypoint maps). Profiles are
 * stored as one JSON file each under {@code <config dir>/profiles/}.
 *
 * <p><b>Scope.</b> Per design, everything is profile-scoped except the small
 * exclusion set in {@link ProfileFieldSet} (the {@code activeProfile}
 * pointer and the playtime telemetry accumulators).
 *
 * <p><b>Capture / restore.</b> Reflection walks {@link AuroraConfig}'s
 * public, non-static, non-final instance fields — the same approach the
 * existing {@code resetByPrefix} uses. Capture serializes each value to a
 * {@link JsonElement} via Gson using the field's generic type (so maps and
 * nested POJOs round-trip correctly). Restore first resets every
 * profile-scoped field to its factory default (so a setting missing from
 * the profile falls back to default), then overlays the profile's values,
 * skipping any field that no longer exists or fails to deserialize with a
 * logged warning — never crashing.
 *
 * <p>Active saves detach settings, controls and pack order on the client thread. The
 * ordered writer encodes the snapshot and replaces the file atomically. An immediate
 * read may materialize a pending snapshot first. Applying a profile stays synchronous.
 */
public class ProfileManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Logger LOGGER = LoggerFactory.getLogger("Aurora");

    private static Path profilesDir() { return ConfigDirectory.get().resolve("profiles"); }

    /**
     * Dedicated single-thread daemon executor for profile disk writes.
     * Mirrors {@code AuroraConfig.WRITER}'s rationale: disk I/O is
     * slow/unpredictable and must not stall the client tick thread.
     */
    private static final com.aurora.client.config.AtomicJsonWriter DEFAULT_WRITER =
            new com.aurora.client.config.AtomicJsonWriter("Aurora-ProfileSave");

    private volatile com.aurora.client.config.AtomicJsonWriter writer = DEFAULT_WRITER;

    private static final ProfileManager INSTANCE = new ProfileManager();

    public static ProfileManager getInstance() { return INSTANCE; }

    /** Paths whose current unreadable on-disk content was already backed up this session. */
    private final Set<Path> backedUpCorrupt = ConcurrentHashMap.newKeySet();

    /** Replaces the writer for deterministic fault-injection tests; null restores the default writer. */
    synchronized void setWriterForTest(com.aurora.client.config.AtomicJsonWriter testWriter) {
        this.writer = testWriter != null ? testWriter : DEFAULT_WRITER;
        backedUpCorrupt.clear();
        reloadMetadata();
    }

    /** Flushes pending async profile writes (tests and shutdown). */
    public boolean flushPending(long timeoutMs) {
        return writer.flush(timeoutMs) && history.flush(timeoutMs);
    }

    /** Name of the profile currently applied to the live config. */
    private String currentProfileName = "default";

    /** Cached profile-name list; invalidated on any mutating op or load. */
    private List<String> cachedNames = null;

    /** Cached name → hotkey for profiles that have one; invalidated with {@link #cachedNames}. */
    private Map<String, Integer> cachedHotkeys = null;

    /** Cached name → server patterns for profiles that bind servers; invalidated with {@link #cachedNames}. */
    private Map<String, List<String>> cachedServers = null;

    private record Metadata(long createdAtMs, String icon, int hotkey, List<String> servers, boolean memoryEnabled) {}
    private final Map<String, Metadata> metadata = new TreeMap<>();
    // Keep listed but unreadable files eligible for recovery without rescanning on the client.
    private final Set<String> unreadable = new HashSet<>();

    private enum RenameStep { STAGE, REPLACE, POINTER }
    private record PendingRename(String oldName, String newName, String json, RenameStep step,
                                 CompletableFuture<Boolean> written, CompletableFuture<Boolean> result, Executor client) {
        String hiddenName() { return step == RenameStep.POINTER ? oldName : newName; }
        PendingRename next(String content, RenameStep phase, CompletableFuture<Boolean> write) {
            return new PendingRename(oldName, newName, content, phase, write, result, client);
        }
    }
    private final Map<String, PendingRename> pendingRenames = new HashMap<>();
    private volatile Executor renameCompletionExecutor = Runnable::run;

    /** Dispatches runtime rename completion to the client thread. */
    public void setRenameCompletionExecutor(Executor executor) {
        renameCompletionExecutor = Objects.requireNonNull(executor);
    }

    /** Profile active before the current per-server auto-switch (restored on disconnect). */
    private String autoSwitchPreviousProfile = null;
    /** Profile that per-server auto-switching activated; if user switches away manually, disconnect respects their choice. */
    private String autoSwitchedToProfile = null;

    /** Vanilla key bindings bridge, installed by the adapter; null in tests and before init. */
    public interface PackBridge {
        List<String> capture();
        void select(List<String> packs);
    }
    private volatile PackBridge packBridge;
    public void setPackBridge(PackBridge bridge) { packBridge = bridge; }

    public synchronized String exportActive() {
        return exportActive(PortableProfile.Section.ALL);
    }

    public synchronized String exportActive(PortableProfile.Section section) {
        return PortableProfile.encode(captureCurrent(), section);
    }

    /** Stage as a new profile. Never switch or replace an existing one on import. */
    public synchronized String importCopy(String text) {
        return importCopy(text, PortableProfile.Section.ALL);
    }

    public synchronized String importCopy(String text, PortableProfile.Section section) {
        Profile copy = captureCurrent();
        PortableProfile.overlay(text, copy, section);
        return createCopy(copy, "Imported");
    }

    public static final class ImportReview {
        private final Profile copy;
        private final List<String> changes;

        private ImportReview(Profile copy, List<String> changes) {
            this.copy = copy;
            this.changes = List.copyOf(changes);
        }

        public List<String> changes() { return changes; }
    }

    /** Freeze both local preferences and clipboard contents at preview time. */
    public synchronized ImportReview reviewImport(String text, PortableProfile.Section section) {
        Profile copy = captureCurrent();
        var before = new LinkedHashMap<>(copy.fields);
        PortableProfile.overlay(text, copy, section);
        List<String> changes = new java.util.ArrayList<>();
        copy.fields.forEach((key, value) -> {
            if (!java.util.Objects.equals(before.get(key), value))
                changes.add(key + " " + describe(before.get(key)) + " -> " + describe(value));
        });
        return new ImportReview(copy, changes);
    }

    private static String describe(com.google.gson.JsonElement value) {
        if (value == null || value.isJsonNull()) return "default";
        if (!value.isJsonPrimitive()) return "custom";
        String text = value.getAsString();
        return text.length() > 24 ? text.substring(0, 21) + "..." : text;
    }

    public synchronized String confirmImport(ImportReview review) {
        return createCopy(review.copy, "Imported");
    }

    /** Create an inactive copy, retaining current bindings and pack order even in separate mode. */
    public synchronized String createStarter(StarterProfile starter) {
        return createCopy(capture(starter.settings()), starter.label());
    }

    public synchronized String createGuided(boolean recording) {
        var settings = StarterProfile.MINIMAL.settings();
        settings.memoryEnabled = recording;
        settings.memoryAutoRecord = false;
        settings.memoryContinueAcrossServers = false;
        settings.showFps = !recording;
        settings.infoEnabled = !recording;
        settings.showCoords = false;
        settings.hitboxEnabled = false;
        settings.hitboxTargetEnabled = false;
        settings.worldMapEnabled = false;
        settings.deathWaypointEnabled = false;
        return createCopy(capture(settings), recording ? "Recording" : "Performance");
    }

    private String createCopy(Profile copy, String name) {
        List<String> names = namesForCreation();
        copy.name = ProfileNameValidator.problem(name, names, null) == null && !profileOrLastGoodExists(name)
                ? name : ProfileNameValidator.copyName(name, names, this::profileOrLastGoodExists);
        copy.createdAtMs = System.currentTimeMillis();
        if (ProfileNameValidator.problem(copy.name, names, null) != null || profileOrLastGoodExists(copy.name))
            throw new IllegalStateException("Cannot create profile");
        String json = serializeProfile(copy);
        if (json == null) throw new IllegalStateException("Cannot serialize profile");
        writer.submit(pathFor(copy.name), json);
        writer.submit(lastGoodPathFor(copy.name), json);
        cacheMetadata(copy);
        invalidateCache();
        return copy.name;
    }

    private volatile ControlsBridge controlsBridge;

    /** Installs the adapter's vanilla controls bridge ({@link ControlsBridge}). */
    public void setControlsBridge(ControlsBridge bridge) {
        this.controlsBridge = bridge;
    }

    private volatile List<String> registeredEffectIds = List.of();

    /** Supplies the adapter's effect registry for profiles written with exclusion lists. */
    public void setRegisteredEffectIds(Supplier<List<String>> effectIds) {
        registeredEffectIds = List.copyOf(effectIds.get());
    }

    /**
     * Listeners invoked on the calling thread after a profile is applied to
     * the live config (at load and on every {@link #switchTo}). Use these to
     * refresh any in-memory state derived from {@link AuroraConfig} fields —
     * notably {@code AuroraClient.applyLayouts} to reposition HUD modules
     * after a switch rewrites {@code moduleLayouts}.
     */
    private final List<Consumer<String>> switchListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    private ProfileManager() {}

    /**
     * Register a listener fired after a profile is applied. Receives the new
     * active profile name. Safe to call from any thread; listeners run on the
     * thread that triggered the switch.
     */
    public void onProfileApplied(Consumer<String> listener) {
        if (listener != null) switchListeners.add(listener);
    }

    /** Fire the switch listeners. */
    private void fireApplied(String name) {
        for (Consumer<String> l : switchListeners) {
            try { l.accept(name); }
            catch (Throwable t) {
                LOGGER.warn("ProfileManager: switch listener threw", t);
            }
        }
    }

    // ------------------------------------------------------------------
    //  Startup / load
    // ------------------------------------------------------------------

    /**
     * Initialize on client startup. Ensures the profiles directory exists,
     * creates a {@code default} profile from the current (just-loaded) live
     * config if none exist, then loads + applies the profile named by
     * {@code AuroraConfig.activeProfile} (falling back to {@code default}).
     *
     * <p>Must be called AFTER {@link AuroraConfig#load()}.
     */
    public synchronized void load() {
        switchSequence++;
        deferredDisconnect = false;
        autoSwitchPreviousProfile = autoSwitchedToProfile = null;
        try { Files.createDirectories(profilesDir()); }
        catch (IOException e) {
            LOGGER.error("ProfileManager: could not create profiles dir", e);
        }
        backedUpCorrupt.clear();
        // Temp files left by a crash mid-write never affect the real profile; tidy them.
        for (String name : scanNames()) {
            com.aurora.client.config.AtomicJsonWriter.deleteStaleTemps(pathFor(name));
            com.aurora.client.config.AtomicJsonWriter.deleteStaleTemps(lastGoodPathFor(name));
        }

        history.load(profilesDir().resolve(".history/revisions.json"));
        ensureDefaultProfileExists();
        snapshotLastGoodOnLaunch();

        String target = AuroraConfig.get().activeProfile;
        if (target == null || target.isEmpty() || !profileOrLastGoodExists(target)) {
            target = "default";
        }
        applyProfileOnStartup(target);
        reloadMetadata();
    }

    /**
     * If no profile files exist, capture the current live config (which, at
     * first run, is factory defaults) into a {@code default} profile so
     * there is always a fallback.
     */
    private void ensureDefaultProfileExists() {
        if (hasAnyProfileFile() || Files.exists(lastGoodPathFor("default"))) return;
        Profile p = captureCurrent();
        p.name = "default";
        p.createdAtMs = System.currentTimeMillis();
        writeProfileFile(p);
        writeLastGoodFile(p);
        LOGGER.info("ProfileManager: created default profile");
    }

    /**
     * Once per launch, refresh {@code <profile>.json.last-good} for every
     * profile whose primary JSON file parses cleanly. Unreadable profiles are
     * skipped so their existing {@code .last-good} snapshots stay intact.
     */
    private void snapshotLastGoodOnLaunch() {
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(profilesDir(), "*.json")) {
            for (Path file : ds) {
                try {
                    String json = Files.readString(file);
                    String fallbackName = stripJsonExt(file.getFileName().toString());
                    Profile parsed = parseProfile(json, fallbackName);
                    String clean = serializeProfile(parsed);
                    if (clean != null) {
                        Path backup = file.resolveSibling(file.getFileName() + ".last-good");
                        Profile prior = readProfilePath(backup, fallbackName, false);
                        if (prior != null && (!prior.fields.equals(parsed.fields)
                                || !Objects.equals(prior.packs, parsed.packs)
                                || !Objects.equals(prior.controls, parsed.controls))) {
                            history.archive(prior, Files.getLastModifiedTime(backup).toMillis());
                        }
                        writer.submit(backup, clean);
                    }
                } catch (Exception e) {
                    LOGGER.warn("ProfileManager: skipping last-good snapshot for unreadable profile {}",
                            file.getFileName(), e);
                }
            }
        } catch (IOException e) {
            LOGGER.error("ProfileManager: failed to scan profiles dir for last-good snapshots", e);
        }
    }

    private boolean hasAnyProfileFile() {
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(profilesDir(), "*.json")) {
            return ds.iterator().hasNext();
        } catch (IOException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    //  GUI hooks
    // ------------------------------------------------------------------

    /** Immutable, sorted snapshot shared by the grid and its search until membership changes. */
    public synchronized List<String> listProfileNames() {
        if (cachedNames == null) {
            var names = new java.util.TreeSet<>(metadata.keySet());
            names.addAll(unreadable);
            cachedNames = List.copyOf(names);
        }
        return cachedNames;
    }

    /** @return the name of the profile currently applied to the live config. */
    public synchronized String currentProfile() {
        return currentProfileName;
    }

    /** The folder profiles are stored in (for "Open folder"). */
    public Path profilesDirectory() {
        return profilesDir();
    }

    /** The profile's icon name ({@code IconCatalog}), or {@code ""} for the default. */
    public synchronized String icon(String name) {
        Metadata entry = metadata.get(name);
        return entry == null ? "" : entry.icon();
    }

    /** The profile's hotkey (a {@code KeyCombo} binding), or -1. */
    public int hotkey(String name) {
        Integer key = hotkeys().get(name);
        return key == null ? -1 : key;
    }

    /** Every profile with a hotkey: name → binding. Cached; read every tick by the hotkey poller. */
    public synchronized Map<String, Integer> hotkeys() {
        Map<String, Integer> cache = cachedHotkeys;
        if (cache != null) return cache;
        Map<String, Integer> out = new LinkedHashMap<>();
        metadata.forEach((name, entry) -> {
            if (entry.hotkey() >= 0) out.put(name, entry.hotkey());
        });
        cache = Collections.unmodifiableMap(out);
        cachedHotkeys = cache;
        return cache;
    }

    /** Sets the profile's card icon. @return false if the profile is missing. */
    public synchronized boolean setIcon(String name, String icon) {
        if (isRenameTarget(name)) return false;
        Profile p = readProfileFile(name);
        if (p == null) return false;
        p.icon = icon == null ? "" : icon;
        writeProfileFile(p);
        return true;
    }

    /**
     * Sets the profile's hotkey (a {@code KeyCombo} binding); -1 clears it. A
     * binding — key and modifiers — belongs to one profile at a time, so any
     * other profile holding the same one loses it; Ctrl + P and P can sit on
     * different profiles.
     *
     * @return false if the profile is missing.
     */
    public synchronized boolean setHotkey(String name, int binding) {
        if (isRenameTarget(name)) return false;
        Profile p = readProfileFile(name);
        if (p == null) return false;
        if (binding >= 0) {
            for (Map.Entry<String, Integer> e : hotkeys().entrySet()) {
                if (e.getValue() == binding && !e.getKey().equals(name)) {
                    Profile other = readProfileFile(e.getKey());
                    if (other != null) {
                        other.hotkey = -1;
                        writeProfileFile(other);
                    }
                }
            }
        }
        p.hotkey = binding < 0 ? -1 : binding;
        writeProfileFile(p);
        return true;
    }

    /** Normalized server address patterns bound to {@code name} for auto-switching. */
    public List<String> servers(String name) {
        List<String> list = serverBindings().get(name);
        return list == null ? List.of() : list;
    }

    /** Every profile with at least one bound server pattern: name → normalized patterns. */
    public synchronized Map<String, List<String>> serverBindings() {
        Map<String, List<String>> cache = cachedServers;
        if (cache != null) return cache;
        Map<String, List<String>> out = new LinkedHashMap<>();
        metadata.forEach((name, entry) -> {
            if (!entry.servers().isEmpty()) out.put(name, entry.servers());
        });
        cache = Collections.unmodifiableMap(out);
        cachedServers = cache;
        return cache;
    }

    /** Updates the server patterns bound to {@code name}. @return false if missing. */
    public synchronized boolean setServers(String name, List<String> patterns) {
        if (isRenameTarget(name)) return false;
        Profile p = readProfileFile(name);
        if (p == null) return false;
        p.servers = new ArrayList<>(ServerPatternMatcher.normalizeList(patterns));
        writeProfileFile(p);
        return true;
    }

    /**
     * Finds the best-matching profile for {@code serverAddress} by highest
     * pattern specificity (tie-breaking alphabetically by profile name), or
     * {@code null} when no profile matches.
     */
    public String matchProfileForServer(String serverAddress) {
        if (serverAddress == null || serverAddress.isBlank()) return null;
        String bestProfile = null;
        int bestScore = -1;
        for (Map.Entry<String, List<String>> entry : serverBindings().entrySet()) {
            for (String pattern : entry.getValue()) {
                if (ServerPatternMatcher.matches(pattern, serverAddress)) {
                    int score = ServerPatternMatcher.specificity(pattern);
                    if (score > bestScore) {
                        bestScore = score;
                        bestProfile = entry.getKey();
                    }
                }
            }
        }
        return bestProfile;
    }

    /**
     * Auto-switches to the best-matching profile for {@code serverAddress},
     * remembering the pre-server profile to restore on disconnect.
     *
     * @return the activated profile name, or {@code null} if no switch occurred.
     */
    public synchronized String onServerJoin(String serverAddress) {
        String target = matchProfileForServer(serverAddress);
        if (target == null || target.equals(currentProfileName)) return null;
        String prior = autoSwitchPreviousProfile == null ? currentProfileName : autoSwitchPreviousProfile;
        if (switchToInternal(target, false)) {
            autoSwitchPreviousProfile = prior;
            autoSwitchedToProfile = target;
            return target;
        }
        return null;
    }

    /**
     * Restores the pre-server profile after disconnecting from a server that
     * triggered an auto-switch, unless the player manually switched profiles
     * during the session.
     *
     * @return the restored profile name, or {@code null} if no restore occurred.
     */
    public synchronized String onServerDisconnect() {
        String restore = autoSwitchPreviousProfile;
        String expectedActive = autoSwitchedToProfile;
        autoSwitchPreviousProfile = null;
        autoSwitchedToProfile = null;
        if (restore == null || expectedActive == null) return null;
        if (!currentProfileName.equals(expectedActive)) return null;
        if (restore.equals(currentProfileName) || !nameExists(restore)) return null;
        return switchToInternal(restore, false) ? restore : null;
    }

    // ------------------------------------------------------------------
    //  CRUD
    // ------------------------------------------------------------------

    /**
     * Create a new profile from the current live config state.
     *
     * @return {@code true} if created; {@code false} if the name already
     *         exists or is invalid.
     */
    public synchronized boolean create(String name) {
        if (ProfileNameValidator.problem(name, namesForCreation(), null) != null || profileOrLastGoodExists(name)) return false;
        Profile p = captureCurrent();
        p.name = name;
        p.createdAtMs = System.currentTimeMillis();
        writeProfileFile(p);
        writeLastGoodFile(p);
        invalidateCache();
        return true;
    }

    /** Blocking rename for callers outside the client UI. */
    public boolean rename(String oldName, String newName) {
        return beginRename(oldName, newName, Runnable::run).join();
    }

    public CompletableFuture<Boolean> renameAsync(String oldName, String newName) {
        return beginRename(oldName, newName, renameCompletionExecutor);
    }

    private synchronized CompletableFuture<Boolean> beginRename(String oldName, String newName, Executor client) {
        if (!isValidName(newName) || oldName == null || oldName.equals(newName)
                || renameInProgress(oldName) || !nameExists(oldName) || profileOrLastGoodExists(newName)
                || ProfileNameValidator.problem(newName, namesForCreation(), oldName) != null) {
            return CompletableFuture.completedFuture(false);
        }
        String json = renameSnapshot(oldName, newName);
        if (json == null) return CompletableFuture.completedFuture(false);
        var result = new CompletableFuture<Boolean>();
        trackRename(new PendingRename(oldName, newName, json, RenameStep.STAGE,
                writer.submitWithResult(pathFor(newName), json), result, client));
        return result;
    }

    // Recheck ownership after every profile write. An inactive card may have been
    // selected, or the active profile edited or switched away, while the writer ran.
    private String renameSnapshot(String oldName, String newName) {
        Profile profile = readProfileFile(oldName);
        if (profile == null) return null;
        if (oldName.equals(currentProfileName)) {
            if (!AuroraConfig.canSaveConfig()) return null;
            long revision = AuroraConfig.get().checkpointRevision(oldName);
            if (revision >= profile.revision) {
                Profile live = captureCurrent();
                profile.fields = live.fields;
                profile.revision = revision;
                if (live.controls != null) profile.controls = live.controls;
                if (live.packs != null) profile.packs = live.packs;
            }
        }
        profile.name = newName;
        return serializeProfile(profile);
    }

    private void trackRename(PendingRename rename) {
        pendingRenames.put(rename.oldName, rename);
        rename.written.thenAcceptAsync(ok -> advanceRename(rename, ok), rename.client)
                .exceptionally(error -> {
                    LOGGER.error("ProfileManager: could not finish rename of '{}'", rename.oldName, error);
                    rename.result.completeExceptionally(error);
                    return null;
                });
    }

    private synchronized void advanceRename(PendingRename rename, boolean ok) {
        String oldName = rename.oldName;
        String newName = rename.newName;
        // Shutdown can finish a stage before its queued client callback gets a turn.
        if (pendingRenames.get(oldName) != rename) return;
        boolean staged = ok || rename.step != RenameStep.STAGE;
        if (ok && rename.step != RenameStep.POINTER) {
            String latest = renameSnapshot(oldName, newName);
            if (latest == null) {
                ok = false;
            } else if (!latest.equals(rename.json)) {
                // Never publish the name or its config pointer ahead of a replacement.
                trackRename(rename.next(latest, RenameStep.REPLACE, writer.submitWithResult(pathFor(newName), latest)));
                return;
            } else {
                moveProfileName(oldName, newName, parseProfile(latest, newName));
                if (newName.equals(currentProfileName)) {
                    trackRename(rename.next(latest, RenameStep.POINTER, AuroraConfig.persistRename()));
                    return;
                }
            }
        }
        pendingRenames.remove(oldName);
        if (ok) {
            writer.submitAndDelete(lastGoodPathFor(newName), rename.json, lastGoodPathFor(oldName));
            writer.delete(pathFor(oldName));
        } else {
            if (rename.step == RenameStep.POINTER) rollbackPointer(rename);
            if (staged) writer.delete(pathFor(newName));
            ConfigRecoveryNotices.record("Rename incomplete. Kept the original profile '" + oldName + "'.");
        }
        invalidateCache();
        rename.result.complete(ok);
    }

    private void moveProfileName(String from, String to, Profile profile) {
        backedUpCorrupt.remove(pathFor(from));
        backedUpCorrupt.remove(pathFor(to));
        history.rename(from, to);
        metadata.remove(from);
        unreadable.remove(from);
        profile.name = to;
        cacheMetadata(profile);
        if (currentProfileName.equals(from)) {
            currentProfileName = to;
            var live = AuroraConfig.get();
            live.bindProfile(to, live.checkpointRevision(from));
        }
        if (from.equals(autoSwitchPreviousProfile)) autoSwitchPreviousProfile = to;
        if (from.equals(autoSwitchedToProfile)) autoSwitchedToProfile = to;
        invalidateCache();
    }

    private void rollbackPointer(PendingRename rename) {
        Profile staged = parseProfile(rename.json, rename.newName);
        Profile latest = readProfileFile(rename.newName);
        // A switch away or metadata edit may have saved newer state under the temporary name.
        boolean changed = latest != null && !rename.json.equals(serializeProfile(latest));
        moveProfileName(rename.newName, rename.oldName, changed ? latest : staged);
        if (changed) writeProfileFile(latest);
        // An edit queued after the failed write may still reference the temporary name.
        if (rename.oldName.equals(currentProfileName)
                && AuroraConfig.get().checkpointRevision(rename.oldName) > staged.revision)
            AuroraConfig.saveProfilePointer();
        writer.delete(lastGoodPathFor(rename.newName));
    }

    private boolean renameInProgress(String name) {
        return pendingRenames.containsKey(name) || pendingRenames.values().stream().anyMatch(r -> r.newName.equals(name));
    }

    private boolean isRenameTarget(String name) {
        return pendingRenames.values().stream().anyMatch(r -> r.hiddenName().equals(name));
    }

    /** Reserve external files and orphan backups without parsing their contents. */
    private List<String> namesForCreation() {
        // Windows already folds case for each direct candidate lookup.
        if (java.io.File.separatorChar == '\\') return reservedAndExistingNames();
        List<String> names = new ArrayList<>(reservedAndExistingNames());
        try (DirectoryStream<Path> files = Files.newDirectoryStream(profilesDir(), "*.json*")) {
            for (Path file : files) {
                String filename = file.getFileName().toString();
                if (filename.endsWith(".json.last-good")) filename = filename.substring(0, filename.length() - 10);
                if (!filename.endsWith(".json")) continue;
                if (writer.latest(file) != com.aurora.client.config.AtomicJsonWriter.DELETED)
                    names.add(stripJsonExt(filename));
            }
        } catch (IOException e) { LOGGER.warn("Could not check external profile names", e); }
        return names;
    }

    private List<String> reservedAndExistingNames() {
        if (pendingRenames.isEmpty()) return listProfileNames();
        List<String> names = new ArrayList<>(listProfileNames());
        for (PendingRename rename : pendingRenames.values()) names.add(rename.hiddenName());
        return names;
    }

    /**
     * Delete a profile file. The {@code default} profile cannot be deleted
     * (it is the fallback). The active profile cannot be deleted either.
     *
     * @return {@code true} on success.
     */
    public synchronized boolean delete(String name) {
        if ("default".equals(name) || renameInProgress(name) || !nameExists(name)) return false;
        if (currentProfileName.equals(name)) return false; // never delete active
        // Ordered through the writer: a still-queued save for this profile can
        // no longer land after the delete and resurrect it.
        writer.delete(pathFor(name));
        writer.delete(lastGoodPathFor(name));
        backedUpCorrupt.remove(pathFor(name));
        history.rename(name, null);
        metadata.remove(name);
        unreadable.remove(name);
        if (name.equals(autoSwitchPreviousProfile)) {
            autoSwitchPreviousProfile = null;
            autoSwitchedToProfile = null;
        }
        invalidateCache();
        return true;
    }

    /** Pick and reserve a free copy name in the same operation as duplication. */
    public synchronized String duplicate(String sourceName) {
        String copy = ProfileNameValidator.copyName(sourceName, namesForCreation(), this::profileOrLastGoodExists);
        return duplicate(sourceName, copy) ? copy : null;
    }

    /**
     * Duplicate an existing profile under a new name.
     *
     * @return {@code true} on success; {@code false} if source is missing or
     *         the target name is taken/invalid.
     */
    public synchronized boolean duplicate(String sourceName, String newName) {
        if (ProfileNameValidator.problem(newName, namesForCreation(), null) != null || profileOrLastGoodExists(newName)) return false;
        if (isRenameTarget(sourceName)) return false;
        Profile src = readProfileReadable(sourceName);
        if (src == null) return false;
        if (sourceName.equals(currentProfileName)) {
            // Live edits can be newer than the last switch or shutdown snapshot.
            Profile live = captureCurrent();
            live.icon = src.icon;
            src = live;
        }
        src.name = newName;
        src.createdAtMs = System.currentTimeMillis();
        src.hotkey = -1; // one key, one profile
        src.servers = new ArrayList<>(); // avoid ambiguous duplicate server bindings
        writeProfileFile(src);
        writeLastGoodFile(src);
        invalidateCache();
        return true;
    }

    // ------------------------------------------------------------------
    //  Switch / save
    // ------------------------------------------------------------------

    /**
     * Switch the active profile at runtime, without restarting the client.
     *
     * <p>First persists the current live config back into the outgoing
     * profile (so changes aren't lost), then loads + applies the target
     * profile to the live config, updates the {@code activeProfile} pointer,
     * and persists the pointer.
     *
     * @return {@code true} on success; {@code false} if the target doesn't
     *         exist or equals the current profile.
     */
    public synchronized boolean switchTo(String name) {
        return switchToInternal(name, true);
    }

    private boolean switchToInternal(String name, boolean userInitiated) {
        switchSequence++;
        pendingManual = -1;
        boolean restore = userInitiated && deferredDisconnect;
        deferredDisconnect = false;
        boolean applied = name != null && !name.equals(currentProfileName) && nameExists(name)
                && activate(name, userInitiated, prepareSwitch(name, null));
        if (!applied && restore) onServerDisconnect();
        return applied;
    }

    private volatile long switchSequence;
    private long pendingManual = -1;
    private long appliedManual = -1;
    private CompletableFuture<Boolean> manualResult;

    /** Settle a join against the latest explicit choice, even if it supersedes the server rule. */
    public synchronized CompletableFuture<Boolean> joinServer(String address, Executor client) {
        String target = destination(address);
        long before = switchSequence;
        return serverChanged(address, client).thenCompose(ignored -> settleJoin(target, before));
    }

    private synchronized CompletableFuture<Boolean> settleJoin(String target, long before) {
        if (pendingManual == switchSequence && manualResult != null) {
            return manualResult.thenCompose(ignored -> settleJoin(target, before));
        }
        return CompletableFuture.completedFuture(target.equals(currentProfileName)
                || (appliedManual >= before && appliedManual == switchSequence));
    }
    private boolean deferredDisconnect;
    private final Executor reader = java.util.concurrent.Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Aurora-ProfileRead").factory());

    private final ProfileHistory history = new ProfileHistory(reader);

    /** Checkpoint once per committed edit. The history worker serializes detached values. */
    public synchronized void checkpointEdits() {
        checkpointEdits(new ConfigSnapshot(AuroraConfig.get()));
    }

    public synchronized void saveEdits() {
        checkpointEdits(AuroraConfig.profileSnapshot(true));
    }

    private void checkpointEdits(ConfigSnapshot snapshot) {
        if (!metadata.containsKey(currentProfileName) || !AuroraConfig.canSaveConfig()) return;
        var profile = captureBindings();
        history.checkpoint(profile, () -> {
            for (Field field : profileFields()) profile.fields.put(field.getName(), snapshot.field(field));
        });
    }

    public synchronized CompletableFuture<Revision> backup(String name) {
        if (!nameExists(name)) return CompletableFuture.completedFuture(null);
        return CompletableFuture.supplyAsync(() -> {
            var path = lastGoodPathFor(name);
            Profile p = readProfilePath(path, name, false);
            if (p == null) return null;
            long time;
            try { time = Files.getLastModifiedTime(path).toMillis(); }
            catch (IOException pending) { time = System.currentTimeMillis(); }
            return new Revision(new ProfileHistory.Entry(name, time, p.fields, p.packs, p.controls), true);
        }, reader);
    }

    public static final class Revision {
        private final ProfileHistory.Entry entry;
        private final boolean backup;
        private Revision(ProfileHistory.Entry entry) { this(entry, false); }
        private Revision(ProfileHistory.Entry entry, boolean backup) {
            this.entry = entry;
            this.backup = backup;
        }
        public String name() { return entry.name(); }
        public long time() { return entry.time(); }
        public boolean sameEntry(Revision other) { return other != null && entry == other.entry; }
    }

    public synchronized CompletableFuture<List<Revision>> revisions() {
        return history.revisions(currentProfileName).thenApply(list -> list.stream().map(Revision::new).toList());
    }

    public synchronized CompletableFuture<List<Revision>> earlierRevisions() {
        var baseline = new ConfigSnapshot(AuroraConfig.get());
        var current = captureBindings();
        return history.revisions(currentProfileName).thenApplyAsync(entries -> {
            for (Field field : profileFields()) current.fields.put(field.getName(), baseline.field(field));
            return entries.stream().filter(entry -> !ProfileHistory.sameSettings(entry, current))
                    .map(Revision::new).toList();
        }, reader);
    }

    /** Restoring always creates an inactive copy. Server assignments and hotkeys stay unique. */
    public synchronized String restoreCopy(Revision revision) {
        if (!currentProfileName.equals(revision.name()) && !revision.backup) throw new IllegalStateException("Profile changed");
        var copy = new Profile();
        copy.fields.putAll(revision.entry.fields());
        copy.controls = revision.entry.controls();
        copy.packs = revision.entry.packs();
        return createCopy(copy, "Restored");
    }

    private record PreviewSource(Metadata identity, String json, boolean controls, boolean packs,
                                 ConfigSnapshot baseline, Profile current, Map<String, JsonElement> incoming) {
        boolean stillCurrent(String outgoing, Profile bindings) {
            AuroraConfig live = AuroraConfig.get();
            if (!current.name.equals(outgoing) || controls != controlsOwned() || packs != live.profilesOwnPacks
                    || (controls && !Objects.equals(current.controls, bindings.controls))
                    || (packs && !Objects.equals(current.packs, bindings.packs))) return false;
            for (Field field : profileFields()) {
                if (!controls && isControlField(field.getName())) continue;
                if (!baseline.matches(live, field)) return false;
            }
            return true;
        }
    }

    public record Preview(String name, List<String> changed, List<String> packs,
                          Map<String, Integer> bindings, Map<String, String> controls, PreviewSource source) {}

    /** Compare effective settings, including defaults for fields omitted by older profiles. */
    public synchronized CompletableFuture<Preview> preview(String name) {
        Metadata identity = metadata.get(name);
        if (identity == null) return CompletableFuture.failedFuture(new IllegalArgumentException(name));
        var snapshot = new ConfigSnapshot(AuroraConfig.get());
        boolean controls = controlsOwned(), packs = AuroraConfig.get().profilesOwnPacks;
        Profile current = captureBindings();
        Field[] fields = profileFields();
        return CompletableFuture.supplyAsync(() -> {
            var loaded = readProfileReadable(name);
            if (loaded == null) throw new IllegalStateException("Unreadable profile");
            var incoming = new LinkedHashMap<String, JsonElement>();
            var source = new PreviewSource(identity, GSON.toJson(loaded), controls, packs, snapshot, current, incoming);
            var settings = decode(loaded);
            var changed = new ArrayList<String>();
            if (packs && loaded.packs != null && !loaded.packs.equals(current.packs)) changed.add("resourcePacks");
            if (controls && loaded.controls != null && loaded.controls.entrySet().stream().anyMatch(entry ->
                    current.controls == null || (current.controls.containsKey(entry.getKey())
                            && !Objects.equals(current.controls.get(entry.getKey()), entry.getValue()))))
                changed.add("gameControls");
            var bindings = new LinkedHashMap<String, Integer>();
            for (var field : fields) {
                String key = field.getName();
                if (!controls && isControlField(key)) continue;
                try {
                    Object value = field.get(settings);
                    var next = GSON.toJsonTree(value, field.getGenericType());
                    var before = snapshot.field(field);
                    current.fields.put(key, before);
                    if (!before.equals(next)) {
                        changed.add(key);
                        incoming.put(key, next);
                    }
                    if (isControlField(key) && value instanceof Integer binding && binding >= 0)
                        bindings.put(key, binding);
                } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            }
            return new Preview(name, List.copyOf(changed), packs && loaded.packs != null
                    ? List.copyOf(loaded.packs) : List.of(), java.util.Collections.unmodifiableMap(bindings),
                    controls && loaded.controls != null ? Map.copyOf(loaded.controls) : Map.of(), source);
        }, reader);
    }

    public String difference(Preview preview, String key) {
        var value = preview.source.incoming.get(key);
        String label = key.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT);
        if (value == null || (!value.isJsonNull() && !value.isJsonPrimitive())) return label;
        return label + " " + describe(preview.source.current.fields.get(key)) + " -> " + describe(value);
    }

    /** Apply only reviewed differences to a new profile. A pixel canvas is one indivisible edit. */
    public synchronized String combine(Preview preview, Set<String> keys) {
        var source = preview.source;
        if (keys.isEmpty() || !preview.changed.containsAll(keys)
                || metadata.get(preview.name) != source.identity || !source.stillCurrent(currentProfileName, captureBindings()))
            throw new IllegalStateException("Preview changed");
        Profile copy = captureBindings();
        copy.fields.putAll(source.current.fields);
        if (!source.controls) {
            for (Field field : profileFields()) {
                if (!isControlField(field.getName())) continue;
                try { copy.fields.put(field.getName(), GSON.toJsonTree(field.get(AuroraConfig.get()))); }
                catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            }
        }
        for (String key : keys) {
            if (key.equals("resourcePacks")) copy.packs = new ArrayList<>(preview.packs);
            else if (key.equals("gameControls")) {
                if (copy.controls == null) copy.controls = new LinkedHashMap<>();
                copy.controls.putAll(preview.controls);
            }
            else copy.fields.put(key, source.incoming.get(key));
            for (String prefix : List.of("crosshairCustom", "crosshairIndicatorCustom")) {
                if (key.startsWith(prefix)) source.incoming.forEach((field, value) -> {
                    if (field.startsWith(prefix)) copy.fields.put(field, value);
                });
            }
        }
        return createCopy(copy, "Combined");
    }

    /** Called from the client. A newer request supersedes a read still in progress. */
    public synchronized CompletableFuture<Boolean> switchAsync(String name, Executor client) {
        return requestSwitch(name, true, null, client, null);
    }

    /** Only activate the profile and ownership options that the player reviewed. */
    public synchronized CompletableFuture<Boolean> switchPreview(Preview preview, Executor client) {
        return requestSwitch(preview.name, true, null, client, preview.source);
    }

    public synchronized String destination(String address) {
        String match = matchProfileForServer(address);
        if (match != null) return match;
        return currentProfileName.equals(autoSwitchedToProfile) && autoSwitchPreviousProfile != null
                ? autoSwitchPreviousProfile : currentProfileName;
    }

    /** CONFIGURATION precedes JOIN. Never read a profile from disk on the network thread. */
    public synchronized boolean memoryForServer(String address) {
        if (com.aurora.client.health.FeatureHealth.blockedGates().contains("memoryEnabled")) return false;
        String target = destination(address);
        if (target.equals(currentProfileName)) return AuroraConfig.get().memoryEnabled;
        var incoming = metadata.get(target);
        return incoming != null && incoming.memoryEnabled;
    }

    /** A null address means disconnect. A connection change invalidates any unfinished join. */
    public synchronized CompletableFuture<Boolean> serverChanged(String address, Executor client) {
        String target = matchProfileForServer(address);
        if (target != null) {
            deferredDisconnect = false;
            String prior = autoSwitchPreviousProfile == null ? currentProfileName : autoSwitchPreviousProfile;
            return requestSwitch(target, false, prior, client, null);
        }
        // Leaving a world while an explicit choice loads must not discard the player's request.
        if (pendingManual == switchSequence) {
            deferredDisconnect = true;
            return CompletableFuture.completedFuture(false);
        }
        deferredDisconnect = false;
        String restore = currentProfileName.equals(autoSwitchedToProfile) ? autoSwitchPreviousProfile : null;
        return requestSwitch(restore, false, null, client, null);
    }

    private CompletableFuture<Boolean> requestSwitch(String name, boolean manual, String prior, Executor client, PreviewSource source) {
        long ticket = ++switchSequence;
        String outgoing = currentProfileName;
        Metadata expected = name == null ? null : metadata.get(name);
        pendingManual = manual ? ticket : -1;
        if (name == null || name.equals(outgoing) || (expected == null && !unreadable.contains(name))
                || (source != null && expected != source.identity)) {
            if (manual) finishManual(ticket, false, client);
            return CompletableFuture.completedFuture(false);
        }
        var result = CompletableFuture.supplyAsync(() -> ticket == switchSequence ? prepareSwitch(name, source) : null, reader)
                .handleAsync((prepared, error) -> {
                    synchronized (this) {
                        if (ticket != switchSequence || !outgoing.equals(currentProfileName)
                                || metadata.get(name) != expected || (expected == null && !unreadable.contains(name))) return false;
                        if (error != null) LOGGER.error("Could not prepare profile '{}'", name, error);
                        if (source != null && (prepared == null || !source.stillCurrent(outgoing, captureBindings())))
                            return false;
                        if (!activate(name, manual, prepared)) return false;
                        if (!manual) {
                            autoSwitchPreviousProfile = prior;
                            autoSwitchedToProfile = prior == null ? null : name;
                        }
                        return true;
                    }
                }, client);
        if (!manual) return result;
        manualResult = result.whenComplete((applied, error) -> finishManual(ticket, Boolean.TRUE.equals(applied), client));
        return manualResult;
    }

    private synchronized void finishManual(long ticket, boolean applied, Executor client) {
        if (ticket != switchSequence) return;
        pendingManual = -1;
        if (applied) appliedManual = ticket;
        if (!deferredDisconnect) return;
        deferredDisconnect = false;
        // A refused choice, including cancelling a pending switch, still owes the disconnect restore.
        if (!applied && currentProfileName.equals(autoSwitchedToProfile))
            requestSwitch(autoSwitchPreviousProfile, false, null, client, null);
    }

    private record Prepared(LoadedProfile loaded, AuroraConfig settings, boolean needsBackup) {}

    private Prepared prepareSwitch(String name, PreviewSource source) {
        LoadedProfile loaded = loadProfileWithRecovery(name);
        if (loaded == null || (source != null && !source.json.equals(GSON.toJson(loaded.profile)))) return null;
        return new Prepared(loaded, decode(loaded.profile), !hasLastGood(name));
    }

    private boolean activate(String name, boolean userInitiated, Prepared prepared) {
        LoadedProfile loaded = prepared == null ? null : prepared.loaded;
        if (loaded == null) {
            LOGGER.error("ProfileManager: refusing to apply unreadable profile '{}' with no last-good snapshot; keeping current settings", name);
            ConfigRecoveryNotices.record("Profile '" + name + "' couldn't be read, kept current settings");
            return false;
        }
        // Persist outgoing state so the user doesn't lose edits.
        saveCurrent();
        // Pack and controls callbacks can save synchronously during install.
        currentProfileName = name;
        AuroraConfig.get().bindProfile(name, loaded.profile.revision);
        install(loaded.profile, prepared.settings);
        history.remember(loaded.profile);
        if (loaded.restoredFromLastGood) {
            writeProfileFile(loaded.profile);
            String when = ConfigRecoveryNotices.formatTimestamp(loaded.lastGoodTime);
            LOGGER.warn("ProfileManager: restored profile '{}' from last-good snapshot (saved {})", name, when);
            ConfigRecoveryNotices.record("Profile '" + name + "' restored from " + when);
        } else if (prepared.needsBackup) {
            writeLastGoodFile(loaded.profile);
        }
        if (userInitiated) {
            // Any manual profile switch during a session cancels automatic
            // disconnect restoration, even if the user later switches back to
            // the profile that had been auto-selected.
            autoSwitchPreviousProfile = null;
            autoSwitchedToProfile = null;
        }
        // Persist the pointer.
        AuroraConfig.saveProfilePointer();
        fireApplied(name);
        return true;
    }

    public synchronized void saveCurrent() { saveActive(false); }

    /** Both files describe the same edit, even if the queues drain in opposite orders. */
    public synchronized void saveCurrentWithConfig() { saveActive(true); }

    private void saveActive(boolean includeConfig) {
        indexVersion++;
        var snapshot = AuroraConfig.profileSnapshot(includeConfig);
        Profile p = captureBindings();
        p.revision = snapshot.revision();
        Metadata entry = metadata.get(p.name);
        boolean enabled = Boolean.TRUE.equals(com.aurora.client.health.FeatureHealth.persistedValue(
                "memoryEnabled", AuroraConfig.get().memoryEnabled));
        if (entry != null) {
            if (entry.memoryEnabled != enabled)
                metadata.put(p.name, new Metadata(entry.createdAtMs, entry.icon, entry.hotkey, entry.servers, enabled));
            p.createdAtMs = entry.createdAtMs();
            p.icon = entry.icon();
            p.hotkey = entry.hotkey();
            p.servers = new ArrayList<>(entry.servers());
        } else {
            p.createdAtMs = System.currentTimeMillis();
            p.fields.put("memoryEnabled", new com.google.gson.JsonPrimitive(enabled));
            cacheMetadata(p);
        }
        Path target = pathFor(p.name);
        backedUpCorrupt.remove(target);
        Field[] fields = profileFields();
        writer.submitLazy(target, () -> {
            for (Field field : fields) p.fields.put(field.getName(), snapshot.field(field));
            return GSON.toJson(p);
        });
    }

    /**
     * Blocking variant for use on JVM shutdown — the async save executor is a
     * daemon thread the JVM will not wait for on exit, so a final flush must
     * run inline to guarantee it lands on disk. Mirrors the rationale of
     * {@code AuroraConfig.saveBlocking()}.
     */
    public void saveCurrentBlocking() {
        synchronized (this) { switchSequence++; }
        // The client executor may have stopped. Finish each durable stage inline,
        // outside the writer locks, before taking the final cleanup flush boundary.
        long deadline = System.nanoTime() + AuroraConfig.SHUTDOWN_FLUSH_MS * 1_000_000L;
        while (true) {
            PendingRename rename;
            synchronized (this) {
                if (pendingRenames.isEmpty()) break;
                rename = pendingRenames.values().iterator().next();
            }
            long left = (deadline - System.nanoTime()) / 1_000_000L;
            if (left <= 0) {
                LOGGER.error("ProfileManager: timed out finishing rename of '{}'", rename.oldName);
                break;
            }
            if (rename.step == RenameStep.POINTER) AuroraConfig.flushPending(left);
            else writer.flush(left);
            if (rename.written.isDone()) advanceRename(rename, rename.written.join());
        }
        saveCurrent();
        if (!flushPending(AuroraConfig.SHUTDOWN_FLUSH_MS))
            LOGGER.error("ProfileManager: profile '{}' was NOT confirmed saved; the previous file is intact", currentProfile());
    }

    // ------------------------------------------------------------------
    //  Capture / restore (reflection)
    // ------------------------------------------------------------------

    /**
     * Snapshot every profile-scoped field of the live {@link AuroraConfig}
     * into a new {@link Profile}.
     */
    synchronized Profile captureCurrent() {
        return capture(AuroraConfig.get());
    }

    private Profile capture(AuroraConfig settings) {
        Profile p = captureBindings();
        AuroraConfig live = AuroraConfig.get();
        for (Field f : profileFields()) {
            try {
                // Session holds describe the active profile only. Never leak them into a starter.
                Object value = settings == live
                        ? com.aurora.client.health.FeatureHealth.persistedValue(f.getName(), f.get(live))
                        : f.get(isControlField(f.getName()) ? live : settings);
                JsonElement el = GSON.toJsonTree(value, f.getGenericType());
                p.fields.put(f.getName(), el);
            } catch (Throwable t) {
                LOGGER.warn(
                        "ProfileManager: skipped field '{}' during capture", f.getName(), t);
            }
        }
        return p;
    }

    private Profile captureBindings() {
        Profile p = new Profile();
        p.name = currentProfileName;
        PackBridge packs = packBridge;
        if (packs != null) {
            List<String> selected = packs.capture();
            if (selected != null) p.packs = new ArrayList<>(selected);
        }
        // Vanilla bindings are captured whatever "Separate controls" says, so
        // turning it on later finds every profile holding its own keys.
        ControlsBridge bridge = controlsBridge;
        if (bridge != null) {
            try {
                p.controls = new LinkedHashMap<>(bridge.capture());
            } catch (Throwable t) {
                LOGGER.warn("ProfileManager: could not capture vanilla controls", t);
            }
        }
        return p;
    }

    /**
     * Whether profiles own key bindings ("Separate controls"). When false, a
     * switch leaves Aurora's and the game's bindings exactly as they are.
     */
    private static boolean controlsOwned() {
        return AuroraConfig.get().profilesOwnControls;
    }

    /** Aurora's key-binding fields: applied from a profile only while profiles own controls. */
    private static boolean isControlField(String name) {
        return com.aurora.client.config.KeybindMigrator.KEY_FIELDS.contains(name);
    }

    /**
     * Apply a profile to the live config: reset every profile-scoped field
     * to its factory default, then overlay the profile's values. Fields that
     * no longer exist or fail to deserialize are skipped with a warning —
     * never throws for a malformed field. Used for startup and direct application.
     */
    synchronized void applyProfile(Profile p) {
        install(p, decode(p));
    }

    /** Migrations, defaults and Gson operate exclusively on the incoming file. */
    private AuroraConfig decode(Profile p) {
        // Pre-pass: fold legacy themePrimary/themeSecondary entries into the
        // structured "theme" object so old profiles keep their customization.
        if (p != null) {
            ThemeMigrator.migrateProfileFields(p.fields, LOGGER);
            PlayerHealthMigrator.migrateProfileFields(p.fields, LOGGER);
            com.aurora.client.config.NametagMigrator.migrateProfile(p.fields);
            com.aurora.client.config.FireOverlayMigrator.migrateProfileFields(p.fields, LOGGER);
            com.aurora.client.config.KeybindMigrator.migrateProfileFields(p.fields, LOGGER);
            com.aurora.client.config.TextStyleMigrator.migrateProfileFields(p.fields, LOGGER);
            com.aurora.client.config.TitleBackdrop.migrate(p.fields);
            com.aurora.client.config.ResourcePackMigrator.migrateProfile(p.fields);
            migrateEffectExpiry(p);
        }
        AuroraConfig settings = new AuroraConfig();
        // Overlay the profile's captured values. Skip anything that no
        //    longer maps to a live field, with a warning.
        Set<String> liveNames = profileFieldNames();
        for (Map.Entry<String, JsonElement> e : p.fields.entrySet()) {
            String fieldName = e.getKey();
            if (ProfileFieldSet.isRetired(fieldName)) continue; // removed on purpose, not a damaged profile
            if (!liveNames.contains(fieldName) || !ProfileFieldSet.isProfileScoped(fieldName)) {
                LOGGER.warn(
                        "ProfileManager: profile '{}' references field '{}' which no longer exists; skipped",
                        p.name, fieldName);
                continue;
            }
            try {
                Field f = AuroraConfig.class.getField(fieldName);
                int mod = f.getModifiers();
                if (Modifier.isStatic(mod) || Modifier.isFinal(mod)) continue;
                Type t = f.getGenericType();
                JsonElement raw = e.getValue();
                if (f.getType() == boolean.class && (raw == null || !raw.isJsonPrimitive()
                        || !raw.getAsJsonPrimitive().isBoolean()))
                    throw new JsonParseException("Expected a boolean");
                Object value = GSON.fromJson(raw, t);
                if (value == null && raw != null && !raw.isJsonNull()
                        || value instanceof Float v && !Float.isFinite(v)
                        || value instanceof Double d && !Double.isFinite(d))
                    throw new JsonParseException("Invalid setting");
                f.set(settings, value);
            } catch (NoSuchFieldException nsfe) {
                LOGGER.warn(
                        "ProfileManager: field '{}' removed since profile was saved; skipped", fieldName);
            } catch (IllegalAccessException | RuntimeException t) {
                throw new JsonParseException("Invalid profile field " + fieldName, t);
            }
        }

        return settings;
    }

    /** Only this short commit touches live fields, native bindings and game callbacks. */
    private void install(Profile p, AuroraConfig settings) {
        AuroraConfig live = AuroraConfig.get();
        boolean owned = controlsOwned();
        for (Field field : profileFields()) {
            if (!owned && isControlField(field.getName())) continue;
            try { field.set(live, field.get(settings)); }
            catch (IllegalAccessException e) { throw new IllegalStateException(field.getName(), e); }
        }
        live.normalizeCollections();

        if (live.pulsarSettings == null) live.pulsarSettings = new dev.phenomena.config.Config();
        live.pulsarSettings = com.aurora.client.pulsar.PulsarConfigBridge.validatedOrDefault(live.pulsarSettings);
        if (live.theme == null) live.theme = ThemeDefinition.defaults();

        // Every profile-scoped value was just replaced: what FeatureHealth
        // remembered belongs to the previous profile. Re-apply its holds to
        // the new values straight away.
        for (Field f : profileFields()) com.aurora.client.health.FeatureHealth.forget(f.getName());
        com.aurora.client.health.FeatureHealth.enforce(live);

        if (packBridge != null) packBridge.select(live.profilesOwnPacks ? p.packs : null);
        // The game's own bindings follow the profile too, when profiles own
        // controls and this profile captured them.
        ControlsBridge bridge = controlsBridge;
        if (owned && bridge != null && p.controls != null && !p.controls.isEmpty()) {
            try {
                bridge.apply(p.controls);
            } catch (Throwable t) {
                LOGGER.warn("ProfileManager: could not apply vanilla controls for '{}'", p.name, t);
            }
        }

        // Profiles saved before the VANILLA-background restriction can carry
        // it for modules with no vanilla texture behind them; fold to SOLID.
        com.aurora.client.config.HudBackgroundPolicy.normalize(live);
    }

    private void migrateEffectExpiry(Profile profile) {
        String included = "effectExpiryIncludedEffects";
        JsonElement excluded = profile.fields.get("effectExpiryExcludedEffects");
        if (excluded == null || profile.fields.containsKey(included)) return;
        try {
            String[] ids = GSON.fromJson(excluded, String[].class);
            Set<String> exclusions = ids == null ? Set.of() : new HashSet<>(Arrays.asList(ids));
            List<String> inclusion = registeredEffectIds.stream().filter(id -> !exclusions.contains(id)).toList();
            profile.fields.put(included, GSON.toJsonTree(inclusion));
        } catch (RuntimeException e) {
            LOGGER.warn("ProfileManager: failed to migrate effect-expiry alerts for '{}'", profile.name, e);
        }
    }

    private void applyProfileOnStartup(String name) {
        LoadedProfile loaded = loadProfileWithRecovery(name);
        if (loaded == null) {
            // Refuse to apply an unreadable profile with no last-good snapshot:
            // keep the live AuroraConfig settings (from aurora.json / its
            // last-good copy) instead of resetting every profile-scoped field.
            LOGGER.error("ProfileManager: startup profile '{}' couldn't be read and has no last-good snapshot; keeping current settings", name);
            currentProfileName = name;
            ConfigRecoveryNotices.record("Profile '" + name + "' couldn't be read, kept current settings");
            fireApplied(name);
            return;
        }
        var live = AuroraConfig.get();
        long checkpoint = live.checkpointRevision(name);
        boolean recovered = checkpoint > loaded.profile.revision;
        if (recovered) {
            // Recover settings only. The profile still owns its metadata, packs and vanilla controls.
            // Never overlay the SDL format marker onto unconverted profile bindings.
            com.aurora.client.config.KeybindMigrator.migrateProfileFields(loaded.profile.fields, LOGGER);
            var snapshot = captureCurrent();
            if (!controlsOwned()) snapshot.fields.keySet().removeIf(ProfileManager::isControlField);
            loaded.profile.fields.putAll(snapshot.fields);
            loaded.profile.revision = checkpoint;
        }
        currentProfileName = name;
        live.bindProfile(name, loaded.profile.revision);
        applyProfile(loaded.profile);
        history.remember(loaded.profile);
        if (recovered || loaded.restoredFromLastGood) writeProfileFile(loaded.profile);
        if (loaded.restoredFromLastGood) {
            String when = ConfigRecoveryNotices.formatTimestamp(loaded.lastGoodTime);
            LOGGER.warn("ProfileManager: restored startup profile '{}' from last-good snapshot (saved {})", name, when);
            ConfigRecoveryNotices.record("Profile '" + name + "' restored from " + when);
        }
        // Notify listeners (e.g. HUD module re-layout) that the live config
        // was just rewritten from this profile.
        fireApplied(name);
    }

    // ------------------------------------------------------------------
    //  Reflection helpers (cached)
    // ------------------------------------------------------------------

    private static volatile Field[] PROFILE_FIELDS_CACHE;
    private static volatile Set<String> PROFILE_FIELD_NAMES_CACHE;

    private static Field[] profileFields() {
        Field[] cache = PROFILE_FIELDS_CACHE;
        if (cache != null) return cache;
        List<Field> out = new ArrayList<>();
        for (Field f : AuroraConfig.class.getFields()) {
            int mod = f.getModifiers();
            if (Modifier.isStatic(mod) || Modifier.isFinal(mod)) continue;
            if (!ProfileFieldSet.isProfileScoped(f.getName())) continue;
            f.setAccessible(true);
            out.add(f);
        }
        Field[] arr = out.toArray(new Field[0]);
        PROFILE_FIELD_NAMES_CACHE = Collections.unmodifiableSet(
                new LinkedHashSet<>() {{ for (Field f : arr) add(f.getName()); }});
        PROFILE_FIELDS_CACHE = arr;
        return arr;
    }

    private static Set<String> profileFieldNames() {
        if (PROFILE_FIELD_NAMES_CACHE == null) profileFields();
        return PROFILE_FIELD_NAMES_CACHE;
    }

    // ------------------------------------------------------------------
    //  File I/O
    // ------------------------------------------------------------------

    private record LoadedProfile(Profile profile, boolean restoredFromLastGood, Instant lastGoodTime) {}

    private Path pathFor(String name) {
        return profilesDir().resolve(ProfileNameValidator.sanitize(name) + ".json");
    }

    private Path lastGoodPathFor(String name) {
        return profilesDir().resolve(ProfileNameValidator.sanitize(name) + ".json.last-good");
    }

    private boolean hasLastGood(String name) {
        Path file = lastGoodPathFor(name);
        String pending = writer.latest(file);
        if (pending == com.aurora.client.config.AtomicJsonWriter.DELETED) return false;
        return pending != null || Files.exists(file);
    }

    private boolean profileOrLastGoodExists(String name) {
        Path primary = pathFor(name);
        String pending = writer.latest(primary);
        if (pending != null && pending != com.aurora.client.config.AtomicJsonWriter.DELETED) return true;
        if (pending == null && Files.exists(primary)) return true;
        return hasLastGood(name);
    }

    private Profile parseProfile(String json, String fallbackName) {
        Profile p = GSON.fromJson(json, Profile.class);
        if (p == null) throw new JsonParseException("Profile is null");
        if (p.fields == null || p.fields.entrySet().stream().noneMatch(entry ->
                profileFieldNames().contains(entry.getKey()) && entry.getValue() != null && !entry.getValue().isJsonNull()))
            throw new JsonParseException("Profile has no recognizable settings");
        // A recognized key alone is insufficient for recovery. Run migrations on
        // a detached copy so validation cannot rewrite the original history entry.
        Profile probe = new Profile(fallbackName);
        p.fields.forEach((key, value) -> probe.fields.put(key, value == null ? null : value.deepCopy()));
        try {
            decode(probe);
        } catch (RuntimeException invalid) {
            throw new JsonParseException("Unreadable profile settings", invalid);
        }
        // A file copied or renamed outside Aurora can still name its original.
        // Keep a display name like "Day/Night" only if it maps back to this file.
        if (p.name == null || p.name.isBlank()
                || !ProfileNameValidator.sanitize(p.name).equals(ProfileNameValidator.sanitize(fallbackName))) {
            p.name = fallbackName;
        }
        return p;
    }

    private Profile readProfilePath(Path file, String name, boolean logErrors) {
        // Read-your-writes: a queued/in-flight write (or delete) is newer than
        // the disk. Reading the disk here let create→switchTo fail (the new
        // file was not written yet) and could apply a stale profile.
        String pending = writer.latest(file);
        if (pending == com.aurora.client.config.AtomicJsonWriter.DELETED) return null;
        if (pending == null && !Files.exists(file)) return null;
        try {
            String json = pending != null ? pending : Files.readString(file);
            return parseProfile(json, name);
        } catch (java.nio.file.NoSuchFileException missing) {
            return null;
        } catch (IOException | JsonParseException e) {
            if (logErrors) {
                LOGGER.error("ProfileManager: failed to read profile '{}' from {}", name, file.getFileName(), e);
                if (pending == null && file.equals(pathFor(name))) backupCorruptProfile(file, name);
            }
            return null;
        }
    }

    private Profile readProfileFile(String name) {
        return readProfilePath(pathFor(name), name, true);
    }

    /** Read-only profile lookup (metadata like icons, hotkeys, server bindings) that falls back to {@code .last-good}. */
    private Profile readProfileReadable(String name) {
        Profile primary = readProfilePath(pathFor(name), name, false);
        if (primary != null) return primary;
        return readProfilePath(lastGoodPathFor(name), name, false);
    }

    /**
     * Loads {@code name} for application: tries the primary {@code .json} first;
     * if it fails or is missing, backs up any unreadable primary file and falls
     * back to {@code .json.last-good}. Returns {@code null} when neither can be
     * read so the caller refuses the apply and keeps current settings.
     */
    private LoadedProfile loadProfileWithRecovery(String name) {
        Path primary = pathFor(name);
        Profile direct = readProfilePath(primary, name, true);
        if (direct != null) {
            return new LoadedProfile(direct, false, null);
        }
        Path lastGood = lastGoodPathFor(name);
        Profile recovered = readProfilePath(lastGood, name, true);
        if (recovered == null) return null;
        Instant modified = null;
        if (Files.exists(lastGood)) {
            try { modified = Files.getLastModifiedTime(lastGood).toInstant(); }
            catch (IOException ignored) {}
        }
        return new LoadedProfile(recovered, true, modified);
    }

    private void backupCorruptProfile(Path primary, String name) {
        if (!Files.exists(primary) || !backedUpCorrupt.add(primary)) return;
        try {
            Path backup = primary.resolveSibling(primary.getFileName() + ".corrupt-" + UUID.randomUUID() + ".bak");
            Files.copy(primary, backup);
            LOGGER.info("ProfileManager: backed up unreadable profile '{}' to {}", name, backup.getFileName());
        } catch (IOException e) {
            LOGGER.error("ProfileManager: failed to back up unreadable profile '{}'", name, e);
        }
    }

    private String serializeProfile(Profile p) {
        try {
            return GSON.toJson(p);
        } catch (Throwable t) {
            LOGGER.error("ProfileManager: failed to serialize profile '{}'", p.name, t);
            return null;
        }
    }

    /**
     * Atomic <b>async</b> write: serialize on the calling thread, submit the
     * temp-file + {@code ATOMIC_MOVE} rename to the save executor.
     */
    private boolean writeProfileFile(Profile p) {
        String json = serializeProfile(p);
        if (json == null) return false;
        Path target = pathFor(p.name);
        backedUpCorrupt.remove(target);
        writer.submit(target, json);
        cacheMetadata(p);
        return true;
    }

    private boolean writeLastGoodFile(Profile p) {
        String json = serializeProfile(p);
        if (json == null) return false;
        writer.submit(lastGoodPathFor(p.name), json);
        return true;
    }

    // ------------------------------------------------------------------
    //  Name helpers
    // ------------------------------------------------------------------

    private List<String> scanNames() {
        // Snapshot the writer BEFORE reading the directory. Taken afterwards,
        // an operation the worker finished between the two reads was in
        // neither view: a just-created profile was missing and a just-deleted
        // one stayed listed. In this order anything absent from the snapshot
        // had already reached the disk when the directory was read.
        var pending = writer.latestAll();
        Set<String> uniqueNames = new LinkedHashSet<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(profilesDir(), "*.json")) {
            for (Path p : ds) {
                if (pending.containsKey(p)) continue; // the writer's snapshot below owns this path
                String fallbackName = stripJsonExt(p.getFileName().toString());
                try {
                    uniqueNames.add(parseProfile(Files.readString(p), fallbackName).name);
                } catch (Exception e) {
                    LOGGER.warn("ProfileManager: unreadable profile {}; keeping listed for recovery/refusal", p.getFileName(), e);
                    Profile lg = readProfilePath(p.resolveSibling(p.getFileName() + ".last-good"), fallbackName, false);
                    uniqueNames.add(lg != null && lg.name != null && !lg.name.isEmpty() ? lg.name : fallbackName);
                }
            }
        } catch (IOException e) {
            LOGGER.error("ProfileManager: failed to scan profiles dir", e);
        }
        // Overlay queued writes/deletes so a just-created profile exists and a
        // just-deleted one does not, before the disk catches up.
        for (var e : pending.entrySet()) {
            if (!profilesDir().equals(e.getKey().getParent())) continue;
            String fileName = e.getKey().getFileName().toString();
            if (!fileName.endsWith(".json")) continue; // ignore .json.last-good snapshots
            if (e.getValue() == com.aurora.client.config.AtomicJsonWriter.DELETED) continue;
            try {
                uniqueNames.add(parseProfile(e.getValue(), stripJsonExt(fileName)).name);
            } catch (JsonParseException ignored) {
                uniqueNames.add(stripJsonExt(fileName));
            }
        }

        List<String> names = new ArrayList<>(uniqueNames);
        Collections.sort(names);
        return names;
    }

    private void reloadMetadata() {
        invalidateCache();
        metadata.clear();
        unreadable.clear();
        for (String name : scanNames()) {
            if (isRenameTarget(name)) continue;
            Profile profile = readProfileReadable(name);
            if (profile != null) cacheMetadata(profile);
            else unreadable.add(name);
        }
    }

    private volatile long indexVersion;
    private static final Executor scanner = java.util.concurrent.Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("Aurora-ProfileIndex-", 0).factory());

    private Map<String, Metadata> scanIndex(long version) {
        Map<String, Metadata> found = new TreeMap<>();
        var pending = writer.latestAll();
        var paths = new LinkedHashSet<Path>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(profilesDir(), "*.json")) {
            for (var file : files) paths.add(file);
        } catch (IOException e) { throw new java.util.concurrent.CompletionException(e); }
        for (var path : pending.keySet()) {
            if (profilesDir().equals(path.getParent()) && path.getFileName().toString().endsWith(".json")) paths.add(path);
        }
        for (Path path : paths) {
            if (version != indexVersion) break;
            if (pending.get(path) == com.aurora.client.config.AtomicJsonWriter.DELETED) continue;
            String fallback = stripJsonExt(path.getFileName().toString());
            Profile profile = readProfilePath(path, fallback, false);
            if (profile == null) {
                if (!pending.containsKey(path) && Files.notExists(path)) continue;
                profile = readProfilePath(lastGoodPathFor(fallback), fallback, false);
            }
            if (profile == null) found.put(fallback, null);
            else found.put(profile.name, describeMetadata(profile));
        }
        return found;
    }

    /** Reconcile external edits on opening the manager. A concurrent local write wins. */
    public synchronized CompletableFuture<Boolean> refreshIndex(Executor client) {
        if (!pendingRenames.isEmpty()) return CompletableFuture.completedFuture(false);
        long version = ++indexVersion;
        return CompletableFuture.supplyAsync(() -> scanIndex(version), scanner).thenApplyAsync(found -> {
            synchronized (this) {
                if (version != indexVersion || !pendingRenames.isEmpty() || !found.containsKey(currentProfileName))
                    return false;
                if (autoSwitchPreviousProfile != null && !found.containsKey(autoSwitchPreviousProfile)) {
                    autoSwitchPreviousProfile = null;
                    autoSwitchedToProfile = null;
                }
                if (found.size() == metadata.size() + unreadable.size() && found.entrySet().stream().allMatch(e ->
                        e.getValue() == null ? unreadable.contains(e.getKey()) : e.getValue().equals(metadata.get(e.getKey()))))
                    return true;
                metadata.keySet().retainAll(found.keySet());
                unreadable.clear();
                found.forEach((name, value) -> {
                    if (value == null) {
                        unreadable.add(name);
                        metadata.remove(name);
                    } else if (!value.equals(metadata.get(name))) metadata.put(name, value);
                });
                invalidateCache();
                return true;
            }
        }, client);
    }

    private static Metadata describeMetadata(Profile profile) {
        return new Metadata(profile.createdAtMs, profile.icon == null ? "" : profile.icon,
                profile.hotkey, ServerPatternMatcher.normalizeList(profile.servers),
                new com.google.gson.JsonPrimitive(true).equals(profile.fields.get("memoryEnabled")));
    }

    private void cacheMetadata(Profile profile) {
        indexVersion++;
        unreadable.remove(profile.name);
        Metadata entry = describeMetadata(profile);
        Metadata previous = metadata.put(profile.name, entry);
        if (previous == null) cachedNames = null;
        if (!entry.equals(previous)) {
            cachedHotkeys = null;
            cachedServers = null;
        }
    }

    private void invalidateCache() { indexVersion++; cachedNames = null; cachedHotkeys = null; cachedServers = null; }

    private boolean nameExists(String name) {
        return listProfileNames().contains(name);
    }

    /**
     * Syntax gate, delegated to {@link ProfileNameValidator} so the CRUD rules
     * and the screens' refusal messages share one definition. Membership is
     * checked separately by {@link #nameExists}.
     */
    private static boolean isValidName(String name) {
        return ProfileNameValidator.problem(name, java.util.List.of(), name) == null;
    }

    private static String stripJsonExt(String fn) {
        return fn.endsWith(".json") ? fn.substring(0, fn.length() - 5) : fn;
    }
}
