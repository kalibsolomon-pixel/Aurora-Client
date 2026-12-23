package com.aurora.client.util;

import com.aurora.client.adapter.NativeKeyboard;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.KeybindCatalog;
import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.adapter.NativeFabric;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.ObjIntConsumer;

/**
 * Bridges Aurora's config-as-source-of-truth keybinds (raw SDL ints
 * stored on {@link com.aurora.client.config.AuroraConfig}) with vanilla
 * Minecraft {@link KeyMapping} entries shown in the vanilla controls
 * menu under category {@code "Aurora Client"}.
 *
 * <p>Held actions poll through {@link AuroraKey}. Toggle actions can consume
 * queued mapping presses through {@link #consumePress(String)}.
 *
 * <h2>Two-way sync</h2>
 * On every client tick {@link #tick()} reconciles the two sides:
 * <ul>
 *   <li>If the vanilla {@link KeyMapping}'s bound key has changed since
 *       last seen — i.e. the user rebound it in the vanilla controls
 *       screen — the new value is written into the Aurora config via
 *       the registered setter.</li>
 *   <li>Otherwise, if the Aurora config value has changed since last
 *       seen — i.e. the user rebound it via {@link
 *       com.aurora.client.screen.setting.KeybindSetting} inside the
 *       Aurora UI — the new value is pushed back into the
 *       {@link KeyMapping}.</li>
 * </ul>
 * Separate config and host watermarks prevent an oscillation
 * loop and disambiguates which side initiated the change.
 *
 * <h2>Category translation key</h2>
 * Vanilla looks up the category string as a translation key. We
 * register every Aurora binding under {@link #CATEGORY}, with the
 * "Aurora Client" display string supplied by
 * {@code assets/aurora/lang/en_us.json}.
 *
 * <h2>Combos</h2>
 * A config value is a {@link KeyCombo} binding (key plus Ctrl / Shift /
 * Alt). The {@link KeyMapping} holds the plain key and the modifiers ride on
 * it through {@link KeyComboHolder}, so both sides compare whole bindings and
 * a combo set in either UI syncs like a plain key.
 */
public final class AuroraKeybinds {

    /**
     * Custom controls-menu category for every Aurora binding. The
     * label is derived from the identifier by vanilla as
     * {@code "key.category." + namespace + "." + path}, so the lang
     * entry to localize is {@code key.category.aurora.client}.
     */
    public static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("aurora", "client"));

    private AuroraKeybinds() {}

    private static final class Entry {
        final KeyMapping mapping;
        final java.util.function.ToIntFunction<AuroraConfig> read;
        final ObjIntConsumer<AuroraConfig> write;
        final java.util.function.Predicate<AuroraConfig> active;
        int lastConfigBinding;
        int lastMappingBinding;

        Entry(KeyMapping mapping, java.util.function.ToIntFunction<AuroraConfig> read,
              ObjIntConsumer<AuroraConfig> write,
              java.util.function.Predicate<AuroraConfig> active, int configBinding) {
            this.mapping = mapping;
            this.read = read;
            this.write = write;
            this.active = active;
            this.lastConfigBinding = configBinding;
            this.lastMappingBinding = currentScancode(mapping);
        }
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static Entry[] entryArray = new Entry[0];
    private static final Map<String, Entry> BY_NAME = new HashMap<>();
    /** Minecraft's own mappings get their saved modifiers once, after options.txt has loaded. */
    private static boolean vanillaModifiersLoaded;

    /** Direct handle for hot-path features so per-tick polling skips the name HashMap. */
    public static KeyMapping mapping(String translationKey) {
        Entry entry = BY_NAME.get(translationKey);
        return entry == null ? null : entry.mapping;
    }

    public static boolean consumePress(KeyMapping mapping) {
        if (mapping == null) return false;
        boolean pressed = false;
        while (mapping.consumeClick()) pressed = true;
        return pressed;
    }

    /** Toggle-style mapping actions consume queued presses so taps between client
     * ticks are retained. Call even while a screen is open to discard stale input. */
    public static boolean consumePress(String translationKey) {
        Entry entry = BY_NAME.get(translationKey);
        if (entry == null) return false;
        boolean pressed = false;
        while (entry.mapping.consumeClick()) pressed = true;
        return pressed;
    }

    /** Vanilla Reset uses the release defaults, while initial bindings come from the active profile. */
    public static void registerAll() {
        AuroraConfig defaults = AuroraConfig.defaults();
        AuroraConfig live = AuroraConfig.get();
        for (var binding : KeybindCatalog.ALL) {
            int factoryKey = KeyCombo.key(binding.read().applyAsInt(defaults));
            KeyMapping mapping = new KeyMapping(binding.translationKey(), NativeKeyboard.type(),
                    NativeKeyboard.key(factoryKey).getValue(), CATEGORY);
            NativeFabric.registerKeyMapping(mapping);

            int current = binding.read().applyAsInt(live);
            applyToMapping(mapping, current);
            Entry entry = new Entry(mapping, binding.read(), binding.write(),
                    KeybindCatalog.activePredicate(binding.translationKey()), current);
            ENTRIES.add(entry);
            BY_NAME.put(binding.translationKey(), entry);
        }
        entryArray = ENTRIES.toArray(new Entry[0]);
    }

    /** Full-scan cadence (ticks) when no setKey/setModifiers/screen event fired — catches reflective mutations. */
    private static final int VERIFY_SWEEP_TICKS = 40;
    private static int lastMappingVersion = Integer.MIN_VALUE;
    private static boolean lastScreenOpen = true;
    private static int verifySweepCountdown;

    /**
     * Per-tick reconciler. Call from {@code ClientTickEvents.END_CLIENT_TICK}.
     * No allocation in the steady state; per-entry comparisons are
     * branch-only.
     */
    public static void tick() {
        if (!vanillaModifiersLoaded) {
            vanillaModifiersLoaded = true;
            VanillaKeyCombos.load();
        }
        AuroraConfig cfg = AuroraConfig.get();
        var mc = net.minecraft.client.Minecraft.getInstance();
        boolean screenOpen = mc != null && com.aurora.client.adapter.NativeUi.screen(mc) != null;
        int mapVer = VanillaKeyCombos.mappingVersion();
        boolean fullScan = screenOpen || lastScreenOpen || mapVer != lastMappingVersion
                || --verifySweepCountdown <= 0;
        lastScreenOpen = screenOpen;
        if (fullScan) {
            lastMappingVersion = mapVer;
            verifySweepCountdown = VERIFY_SWEEP_TICKS;
        }

        boolean anyMappingChange = false;
        boolean pushedFromConfig = false;
        long auroraFp = 0x9E3779B97F4A7C15L;
        Entry[] entries = entryArray;
        for (int i = 0, n = entries.length; i < n; i++) {
            Entry e = entries[i];
            int mappingScancode = fullScan ? currentScancode(e.mapping) : e.lastMappingBinding;
            int cfgScancode = e.read.applyAsInt(cfg);

            if (mappingScancode != e.lastMappingBinding) {
                // Vanilla controls screen edited the binding → push it
                // into Aurora config. Note this also brings cfgScancode
                // back in line on the next read.
                e.write.accept(cfg, mappingScancode);
                e.lastConfigBinding = mappingScancode;
                e.lastMappingBinding = mappingScancode;
            } else if (cfgScancode != e.lastConfigBinding) {
                // KeybindSetting (Aurora UI) edited the config → push
                // back into the KeyMapping so the vanilla UI shows the
                // same value.
                applyToMapping(e.mapping, cfgScancode);
                e.lastConfigBinding = cfgScancode;
                // The host may represent a valid saved key as unbound. Keep the saved value.
                mappingScancode = currentScancode(e.mapping);
                e.lastMappingBinding = mappingScancode;
                anyMappingChange = true;
                pushedFromConfig = true;
            }
            auroraFp = auroraFp * 31L + (e.active.test(cfg) ? mappingScancode : KeyCombo.UNBOUND);
        }
        if (anyMappingChange) {
            // Rebuild vanilla's key-by-keycode lookup table after any
            // programmatic setKey() — vanilla only does this when its
            // own controls screen closes.
            KeyMapping.resetMapping();
            KeybindConflictLookup.invalidate();
            lastMappingVersion = VanillaKeyCombos.mappingVersion();
        }
        if (pushedFromConfig) {
            // Persist the vanilla side too. options.txt is loaded before this
            // reconciler runs at boot, so an Aurora-UI rebind that only
            // reached aurora.json was overwritten by the stale options.txt
            // binding on the next launch (found by the 2026-10-19 relaunch
            // acceptance; CONFIG_PERSISTENCE_RELIABILITY_REPORT.md). Vanilla's
            // own Controls screen saves options the same way.
            if (mc != null && mc.options != null) mc.options.save();
        }
        // Rebuild the combo registry only when a binding, profile hotkey, or mixin state changed.
        rebuildComboRegistryIfChanged(anyMappingChange, auroraFp, fullScan, mc);
        // After every feature's tick has seen this tick's modifier taps.
        VanillaKeyCombos.endTick();
    }

    private static long lastRegistryFingerprint = Long.MIN_VALUE;
    private static long cachedOthersFp;
    private static boolean othersFpValid;
    private static KeyMapping[] cachedAllMappings;
    private static int cachedAllMappingsLen = -1;
    private static KeyMapping[] nonAuroraMappings = new KeyMapping[0];

    private static KeyMapping[] nonAuroraMappings(KeyMapping[] all) {
        if (all == cachedAllMappings && all.length == cachedAllMappingsLen) return nonAuroraMappings;
        int count = 0;
        for (KeyMapping m : all) {
            if (m.getCategory() != CATEGORY) count++;
        }
        KeyMapping[] filtered = new KeyMapping[count];
        int idx = 0;
        for (KeyMapping m : all) {
            if (m.getCategory() != CATEGORY) filtered[idx++] = m;
        }
        cachedAllMappings = all;
        cachedAllMappingsLen = all.length;
        nonAuroraMappings = filtered;
        othersFpValid = false;
        return filtered;
    }

    private static void rebuildComboRegistryIfChanged(boolean force, long auroraFp, boolean fullScan,
                                                      net.minecraft.client.Minecraft mc) {
        if (mc == null || mc.options == null || mc.options.keyMappings == null) return;
        var hotkeys = com.aurora.client.config.profile.ProfileManager.getInstance().hotkeys();
        KeyMapping[] others = nonAuroraMappings(mc.options.keyMappings);
        long othersFp;
        if (fullScan || !othersFpValid) {
            long h = 0x9E3779B97F4A7C15L;
            for (int i = 0; i < others.length; i++) {
                h = h * 31L + VanillaKeyCombos.binding(others[i]);
            }
            cachedOthersFp = h;
            othersFpValid = true;
            othersFp = h;
        } else {
            othersFp = cachedOthersFp;
        }
        long fp = auroraFp * 31L + othersFp;
        fp = fp * 31L + hotkeys.size();
        if (!hotkeys.isEmpty()) {
            for (int hotkey : hotkeys.values()) {
                fp = fp * 31L + hotkey;
            }
        }
        if (!force && fp == lastRegistryFingerprint) return;
        lastRegistryFingerprint = fp;
        VanillaKeyCombos.rebuildRegistry(hotkeys);
    }

    /** Visits every registered Aurora mapping alongside its live config binding. */
    public static void forEach(ObjIntConsumer<KeyMapping> visitor) {
        AuroraConfig cfg = AuroraConfig.get();
        Entry[] entries = entryArray;
        for (int i = 0; i < entries.length; i++) {
            Entry e = entries[i];
            visitor.accept(e.mapping, e.read.applyAsInt(cfg));
        }
    }

    /** Allocation-free hash of every Aurora binding's live config value. */
    public static long fingerprint(long seed) {
        AuroraConfig cfg = AuroraConfig.get();
        Entry[] entries = entryArray;
        long h = seed * 31L + entries.length;
        for (int i = 0; i < entries.length; i++) {
            h = h * 31L + entries[i].read.applyAsInt(cfg);
        }
        return h;
    }

    /**
     * Returns the binding currently on {@code mapping} — its SDL key code
     * with the mapping's modifiers ({@link KeyCombo}) — or
     * {@link AuroraKey#UNBOUND} if it's unbound. Mouse buttons have no
     * representation in Aurora today and also read as unbound.
     */
    private static int currentScancode(KeyMapping mapping) {
        return VanillaKeyCombos.binding(mapping);
    }

    /** Pushes a binding into the underlying {@link KeyMapping}: the plain key, then the modifiers. */
    private static void applyToMapping(KeyMapping mapping, int binding) {
        int scancode = KeyCombo.key(binding);
        InputConstants.Key key = (scancode == AuroraKey.UNBOUND)
                ? InputConstants.UNKNOWN
                : NativeKeyboard.key(scancode);
        mapping.setKey(key);
        VanillaKeyCombos.setModifiers(mapping, KeyCombo.modifiers(binding));
    }
}
