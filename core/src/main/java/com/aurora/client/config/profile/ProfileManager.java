package com.aurora.client.config.profile;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import com.aurora.client.config.ConfigRecoveryNotices;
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
import java.util.function.Consumer;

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
 * <p><b>Persistence.</b> Every profile file write is atomic: serialize to a
 * sibling {@code .tmp} file on the calling thread, then {@code ATOMIC_MOVE}
 * it into place on a dedicated daemon thread. A crash mid-write therefore
 * can never corrupt or truncate an existing profile. This mirrors
 * {@code AuroraConfig.writeJsonAtomic}.
 *
 * <p><b>Threading.</b> Reflection capture happens on the calling thread (it
 * reads a consistent snapshot of the live config and is fast); only the
 * disk write is offloaded. Live-config mutation during {@link #applyProfile}
 * is synchronous so a runtime switch takes effect immediately.
 */
public class ProfileManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Logger LOGGER = LoggerFactory.getLogger("Aurora");

    private static Path profilesDir() { return ConfigDirectory.get().resolve("profiles"); }

    /** Factory-default snapshot built once from a fresh AuroraConfig instance. */
    private static final AuroraConfig DEFAULTS = new AuroraConfig();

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
    void setWriterForTest(com.aurora.client.config.AtomicJsonWriter testWriter) {
        this.writer = testWriter != null ? testWriter : DEFAULT_WRITER;
        backedUpCorrupt.clear();
        invalidateCache();
    }

    /** Flushes pending async profile writes (tests and shutdown). */
    public boolean flushPending(long timeoutMs) {
        return writer.flush(timeoutMs);
    }

    /** Name of the profile currently applied to the live config. */
    private String currentProfileName = "default";

    /** Cached profile-name list; invalidated on any mutating op or load. */
    private List<String> cachedNames = null;

    /** Cached name → hotkey for profiles that have one; invalidated with {@link #cachedNames}. */
    private Map<String, Integer> cachedHotkeys = null;

    /** Cached name → server patterns for profiles that bind servers; invalidated with {@link #cachedNames}. */
    private Map<String, List<String>> cachedServers = null;

    /** Profile active before the current per-server auto-switch (restored on disconnect). */
    private String autoSwitchPreviousProfile = null;
    /** Profile that per-server auto-switching activated; if user switches away manually, disconnect respects their choice. */
    private String autoSwitchedToProfile = null;

    /** Vanilla key bindings bridge, installed by the adapter; null in tests and before init. */
    private volatile ControlsBridge controlsBridge;

    /** Installs the adapter's vanilla controls bridge ({@link ControlsBridge}). */
    public void setControlsBridge(ControlsBridge bridge) {
        this.controlsBridge = bridge;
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
    public void load() {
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

        ensureDefaultProfileExists();
        snapshotLastGoodOnLaunch();

        String target = AuroraConfig.get().activeProfile;
        if (target == null || target.isEmpty() || !profileOrLastGoodExists(target)) {
            target = "default";
        }
        applyProfileOnStartup(target);
        invalidateCache();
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
                        writer.submit(file.resolveSibling(file.getFileName() + ".last-good"), clean);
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

    /** @return the display names of all profiles, sorted alphabetically. */
    public List<String> listProfileNames() {
        if (cachedNames == null) cachedNames = scanNames();
        return new ArrayList<>(cachedNames);
    }

    /** @return the name of the profile currently applied to the live config. */
    public String currentProfile() {
        return currentProfileName;
    }

    /** The folder profiles are stored in (for "Open folder"). */
    public Path profilesDirectory() {
        return profilesDir();
    }

    /** The profile's icon name ({@code IconCatalog}), or {@code ""} for the default. */
    public String icon(String name) {
        Profile p = readProfileReadable(name);
        return p == null || p.icon == null ? "" : p.icon;
    }

    /** The profile's hotkey (a {@code KeyCombo} binding), or -1. */
    public int hotkey(String name) {
        Integer key = hotkeys().get(name);
        return key == null ? -1 : key;
    }

    /** Every profile with a hotkey: name → binding. Cached; read every tick by the hotkey poller. */
    public Map<String, Integer> hotkeys() {
        Map<String, Integer> cache = cachedHotkeys;
        if (cache != null) return cache;
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String n : listProfileNames()) {
            Profile p = readProfileReadable(n);
            if (p != null && p.hotkey >= 0) out.put(n, p.hotkey);
        }
        cache = Collections.unmodifiableMap(out);
        cachedHotkeys = cache;
        return cache;
    }

    /** Sets the profile's card icon. @return false if the profile is missing. */
    public boolean setIcon(String name, String icon) {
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
    public boolean setHotkey(String name, int binding) {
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
        cachedHotkeys = null;
        return true;
    }

    /** Normalized server address patterns bound to {@code name} for auto-switching. */
    public List<String> servers(String name) {
        List<String> list = serverBindings().get(name);
        return list == null ? List.of() : list;
    }

    /** Every profile with at least one bound server pattern: name → normalized patterns. */
    public Map<String, List<String>> serverBindings() {
        Map<String, List<String>> cache = cachedServers;
        if (cache != null) return cache;
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (String n : listProfileNames()) {
            Profile p = readProfileReadable(n);
            if (p != null && p.servers != null && !p.servers.isEmpty()) {
                List<String> norm = ServerPatternMatcher.normalizeList(p.servers);
                if (!norm.isEmpty()) out.put(n, norm);
            }
        }
        cache = Collections.unmodifiableMap(out);
        cachedServers = cache;
        return cache;
    }

    /** Updates the server patterns bound to {@code name}. @return false if missing. */
    public boolean setServers(String name, List<String> patterns) {
        Profile p = readProfileFile(name);
        if (p == null) return false;
        p.servers = new ArrayList<>(ServerPatternMatcher.normalizeList(patterns));
        writeProfileFile(p);
        cachedServers = null;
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
    public String onServerJoin(String serverAddress) {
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
    public String onServerDisconnect() {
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
    public boolean create(String name) {
        if (ProfileNameValidator.problem(name, listProfileNames(), null) != null) return false;
        Profile p = captureCurrent();
        p.name = name;
        p.createdAtMs = System.currentTimeMillis();
        writeProfileFile(p);
        writeLastGoodFile(p);
        invalidateCache();
        return true;
    }

    /**
     * Rename a profile (keeping its contents). The old file is retained until
     * the replacement has been written durably, and the active-profile pointer
     * and auto-switch bookkeeping are updated only after the write succeeds.
     *
     * @return {@code true} if the rename was validated, serialized, and queued;
     *         {@code false} if {@code oldName} is missing, {@code newName} is
     *         taken/invalid, they are equal, or serialization fails.
     */
    public boolean rename(String oldName, String newName) {
        CompletableFuture<Boolean> future = renameAsync(oldName, newName);
        return !future.isDone() || Boolean.TRUE.equals(future.getNow(false));
    }

    /**
     * Asynchronous rename returning the durable write outcome. Keeps the old
     * file and active-profile pointer intact if writing the new file fails.
     */
    public CompletableFuture<Boolean> renameAsync(String oldName, String newName) {
        if (!isValidName(newName) || oldName == null || oldName.equals(newName)) {
            return CompletableFuture.completedFuture(false);
        }
        if (!nameExists(oldName) || ProfileNameValidator.problem(newName, listProfileNames(), oldName) != null) {
            return CompletableFuture.completedFuture(false);
        }
        Profile p = readProfileFile(oldName);
        if (p == null) return CompletableFuture.completedFuture(false);
        p.name = newName;
        String json = serializeProfile(p);
        if (json == null) return CompletableFuture.completedFuture(false);

        Path oldFile = pathFor(oldName);
        Path newFile = pathFor(newName);
        Path deleteAfter = oldFile.equals(newFile) ? null : oldFile;
        Path oldLastGood = lastGoodPathFor(oldName);
        Path newLastGood = lastGoodPathFor(newName);
        return writer.submitAndDelete(newFile, json, deleteAfter).thenApply(ok -> {
            if (Boolean.TRUE.equals(ok)) {
                if (deleteAfter != null) {
                    writer.submitAndDelete(newLastGood, json, oldLastGood);
                } else {
                    writer.submit(newLastGood, json);
                }
                if (currentProfileName.equals(oldName)) {
                    currentProfileName = newName;
                    AuroraConfig.get().activeProfile = newName;
                    AuroraConfig.save();
                }
                if (oldName.equals(autoSwitchPreviousProfile)) {
                    autoSwitchPreviousProfile = newName;
                }
                if (oldName.equals(autoSwitchedToProfile)) {
                    autoSwitchedToProfile = newName;
                }
                invalidateCache();
                return true;
            }
            LOGGER.error("ProfileManager: failed to rename profile '{}' to '{}'; keeping '{}'",
                    oldName, newName, oldName);
            invalidateCache();
            return false;
        });
    }

    /**
     * Delete a profile file. The {@code default} profile cannot be deleted
     * (it is the fallback). The active profile cannot be deleted either.
     *
     * @return {@code true} on success.
     */
    public boolean delete(String name) {
        if ("default".equals(name) || !nameExists(name)) return false;
        if (currentProfileName.equals(name)) return false; // never delete active
        // Ordered through the writer: a still-queued save for this profile can
        // no longer land after the delete and resurrect it.
        writer.delete(pathFor(name));
        writer.delete(lastGoodPathFor(name));
        backedUpCorrupt.remove(pathFor(name));
        if (name.equals(autoSwitchPreviousProfile)) {
            autoSwitchPreviousProfile = null;
            autoSwitchedToProfile = null;
        }
        invalidateCache();
        return true;
    }

    /**
     * Duplicate an existing profile under a new name.
     *
     * @return {@code true} on success; {@code false} if source is missing or
     *         the target name is taken/invalid.
     */
    public boolean duplicate(String sourceName, String newName) {
        if (ProfileNameValidator.problem(newName, listProfileNames(), null) != null) return false;
        Profile src = readProfileReadable(sourceName);
        if (src == null) return false;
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
    public boolean switchTo(String name) {
        return switchToInternal(name, true);
    }

    private boolean switchToInternal(String name, boolean userInitiated) {
        if (name == null || name.equals(currentProfileName) || !nameExists(name)) return false;
        // Validate / recover incoming profile BEFORE saving outgoing or changing
        // live state: an unreadable profile with no last-good snapshot is
        // refused so current settings stay completely untouched.
        LoadedProfile loaded = loadProfileWithRecovery(name);
        if (loaded == null) {
            LOGGER.error("ProfileManager: refusing to apply unreadable profile '{}' with no last-good snapshot; keeping current settings", name);
            ConfigRecoveryNotices.record("Profile '" + name + "' couldn't be read, kept current settings");
            return false;
        }
        // Persist outgoing state so the user doesn't lose edits.
        saveCurrent();
        // Apply incoming.
        applyProfile(loaded.profile);
        currentProfileName = name;
        if (loaded.restoredFromLastGood) {
            writeProfileFile(loaded.profile);
            String when = ConfigRecoveryNotices.formatTimestamp(loaded.lastGoodTime);
            LOGGER.warn("ProfileManager: restored profile '{}' from last-good snapshot (saved {})", name, when);
            ConfigRecoveryNotices.record("Profile '" + name + "' restored from " + when);
        } else if (!hasLastGood(name)) {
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
        AuroraConfig.get().activeProfile = currentProfileName;
        AuroraConfig.save();
        fireApplied(name);
        return true;
    }

    /**
     * Capture the current live config and persist it into the active
     * profile's file (async, atomic). Safe to call frequently (e.g. from the
     * config save path) — the reflection capture is on the calling thread
     * and the disk write is offloaded.
     */
    public void saveCurrent() {
        Profile p = captureCurrent();
        p.name = currentProfileName;
        // Preserve the stored createdAtMs and metadata if the file already exists.
        keepMetadata(p, readProfileFile(currentProfileName));
        writeProfileFile(p);
    }

    /** Carries the file's own metadata (created time, icon, hotkey, servers) into a fresh capture. */
    private static void keepMetadata(Profile fresh, Profile existing) {
        fresh.createdAtMs = existing != null ? existing.createdAtMs : System.currentTimeMillis();
        if (existing != null) {
            fresh.icon = existing.icon == null ? "" : existing.icon;
            fresh.hotkey = existing.hotkey;
            fresh.servers = existing.servers == null ? new ArrayList<>() : new ArrayList<>(existing.servers);
        }
    }

    /**
     * Blocking variant for use on JVM shutdown — the async save executor is a
     * daemon thread the JVM will not wait for on exit, so a final flush must
     * run inline to guarantee it lands on disk. Mirrors the rationale of
     * {@code AuroraConfig.saveBlocking()}.
     */
    public void saveCurrentBlocking() {
        Profile p = captureCurrent();
        p.name = currentProfileName;
        keepMetadata(p, readProfileFile(currentProfileName));
        writeProfileFile(p);
        // Through the SAME ordered writer as the async path, then a bounded
        // wait: the old inline write raced a queued async write for the same
        // fixed .tmp path, and that older snapshot could land afterwards.
        if (!writer.flush(com.aurora.client.config.AuroraConfig.SHUTDOWN_FLUSH_MS))
            LOGGER.error("ProfileManager: profile '{}' was NOT confirmed saved; the previous file is intact", p.name);
    }

    // ------------------------------------------------------------------
    //  Capture / restore (reflection)
    // ------------------------------------------------------------------

    /**
     * Snapshot every profile-scoped field of the live {@link AuroraConfig}
     * into a new {@link Profile}.
     */
    Profile captureCurrent() {
        Profile p = new Profile();
        p.name = currentProfileName;
        AuroraConfig live = AuroraConfig.get();
        for (Field f : profileFields()) {
            try {
                // A switch held off for this session is saved as the player set it.
                Object value = com.aurora.client.health.FeatureHealth.persistedValue(f.getName(), f.get(live));
                JsonElement el = GSON.toJsonTree(value, f.getGenericType());
                p.fields.put(f.getName(), el);
            } catch (Throwable t) {
                LOGGER.warn(
                        "ProfileManager: skipped field '{}' during capture", f.getName(), t);
            }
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
     * never throws. Synchronous so a runtime switch is immediately visible.
     */
    void applyProfile(Profile p) {
        AuroraConfig live = AuroraConfig.get();
        // Pre-pass: fold legacy themePrimary/themeSecondary entries into the
        // structured "theme" object so old profiles keep their customization.
        if (p != null) {
            ThemeMigrator.migrateProfileFields(p.fields, LOGGER);
            PlayerHealthMigrator.migrateProfileFields(p.fields, LOGGER);
            com.aurora.client.config.FireOverlayMigrator.migrateProfileFields(p.fields, LOGGER);
            com.aurora.client.config.KeybindMigrator.migrateProfileFields(p.fields, LOGGER);
            com.aurora.client.config.TextStyleMigrator.migrateProfileFields(p.fields, LOGGER);
        }
        // 1. Reset all profile-scoped fields to factory defaults so any
        //    setting absent from the profile (e.g. a newly-added setting)
        //    lands on its default value. Mutable collections are COPIED,
        //    not aliased — a profile saved before the field existed would
        //    otherwise hand the live config the DEFAULTS snapshot's Set/Map
        //    object and every later edit would mutate the factory default.
        boolean owned = controlsOwned();
        for (Field f : profileFields()) {
            if (!owned && isControlField(f.getName())) continue; // bindings stay global
            try {
                Object def = f.get(DEFAULTS);
                if (def instanceof java.util.Map<?,?> m) def = new java.util.HashMap<>(m);
                else if (def instanceof java.util.Set<?> s) def = new java.util.HashSet<>(s);
                else if (def instanceof java.util.List<?> l) def = new java.util.ArrayList<>(l);
                f.set(live, def);
            } catch (Throwable t) {
                LOGGER.warn(
                        "ProfileManager: could not reset field '{}' to default", f.getName(), t);
            }
        }
        // 2. Overlay the profile's captured values. Skip anything that no
        //    longer maps to a live field, with a warning.
        Set<String> liveNames = profileFieldNames();
        for (Map.Entry<String, JsonElement> e : p.fields.entrySet()) {
            String fieldName = e.getKey();
            if (!owned && isControlField(fieldName)) continue;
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
                Object value = GSON.fromJson(e.getValue(), t);
                f.set(live, value);
            } catch (NoSuchFieldException nsfe) {
                LOGGER.warn(
                        "ProfileManager: field '{}' removed since profile was saved; skipped", fieldName);
            } catch (Throwable t) {
                LOGGER.warn(
                        "ProfileManager: failed to restore field '{}'; skipped", fieldName, t);
            }
        }

        // The reset step above assigns DEFAULTS.theme by reference; give the
        // live config its own instance so profile edits can never leak into
        // the factory snapshot (or vice versa).
        live.pulsarSettings = live.pulsarSettings != null
                ? GSON.fromJson(GSON.toJson(live.pulsarSettings), dev.phenomena.config.Config.class)
                : new dev.phenomena.config.Config();
        live.pulsarSettings = com.aurora.client.pulsar.PulsarConfigBridge.validatedOrDefault(live.pulsarSettings);
        live.theme = live.theme != null
                ? ThemeDefinition.copyOf(live.theme)
                : ThemeDefinition.defaults();

        // Every profile-scoped value was just replaced: what FeatureHealth
        // remembered belongs to the previous profile. Re-apply its holds to
        // the new values straight away.
        for (Field f : profileFields()) com.aurora.client.health.FeatureHealth.forget(f.getName());
        com.aurora.client.health.FeatureHealth.enforce(live);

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
        applyProfile(loaded.profile);
        currentProfileName = name;
        if (loaded.restoredFromLastGood) {
            writeProfileFile(loaded.profile);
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
        PROFILE_FIELDS_CACHE = arr;
        PROFILE_FIELD_NAMES_CACHE = Collections.unmodifiableSet(
                new LinkedHashSet<>() {{ for (Field f : arr) add(f.getName()); }});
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
        if (p.fields == null) p.fields = new LinkedHashMap<>();
        if (p.name == null || p.name.isEmpty()) p.name = fallbackName;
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
        } catch (IOException | JsonParseException e) {
            if (logErrors) LOGGER.error("ProfileManager: failed to read profile '{}' from {}", name, file.getFileName(), e);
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
        backupCorruptProfile(primary, name);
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
                String fallbackName = stripJsonExt(p.getFileName().toString());
                try {
                    String json = Files.readString(p);
                    Profile prof = GSON.fromJson(json, Profile.class);
                    String n = (prof != null && prof.name != null && !prof.name.isEmpty())
                            ? prof.name
                            : fallbackName;
                    uniqueNames.add(n);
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
            uniqueNames.removeIf(n -> pathFor(n).getFileName().toString().equals(fileName));
            if (e.getValue() == com.aurora.client.config.AtomicJsonWriter.DELETED) continue;
            try {
                Profile prof = GSON.fromJson(e.getValue(), Profile.class);
                uniqueNames.add(prof != null && prof.name != null && !prof.name.isEmpty() ? prof.name : stripJsonExt(fileName));
            } catch (RuntimeException ignored) { }
        }
        List<String> names = new ArrayList<>(uniqueNames);
        Collections.sort(names);
        return names;
    }

    private void invalidateCache() { cachedNames = null; cachedHotkeys = null; cachedServers = null; }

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
