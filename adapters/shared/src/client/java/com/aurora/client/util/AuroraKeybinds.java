package com.aurora.client.util;

import com.aurora.client.adapter.NativeKeyboard;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.KeybindCatalog;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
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
        final IntSupplier getter;
        final IntConsumer setter;
        int lastConfigBinding;
        int lastMappingBinding;

        Entry(KeyMapping mapping, IntSupplier getter, IntConsumer setter, int configBinding) {
            this.mapping = mapping;
            this.getter = getter;
            this.setter = setter;
            this.lastConfigBinding = configBinding;
            this.lastMappingBinding = currentScancode(mapping);
        }
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();
    /** Minecraft's own mappings get their saved modifiers once, after options.txt has loaded. */
    private static boolean vanillaModifiersLoaded;

    /** Toggle-style mapping actions consume queued presses so taps between client
     * ticks are retained. Call even while a screen is open to discard stale input. */
    public static boolean consumePress(String translationKey) {
        for (Entry entry : ENTRIES) {
            if (!entry.mapping.getName().equals(translationKey)) continue;
            boolean pressed = false;
            while (entry.mapping.consumeClick()) pressed = true;
            return pressed;
        }
        return false;
    }

    /** Vanilla Reset uses the release defaults, while initial bindings come from the active profile. */
    public static void registerAll() {
        AuroraConfig defaults = AuroraConfig.defaults();
        AuroraConfig live = AuroraConfig.get();
        for (var binding : KeybindCatalog.ALL) {
            int factoryKey = KeyCombo.key(binding.read().applyAsInt(defaults));
            KeyMapping mapping = new KeyMapping(binding.translationKey(), NativeKeyboard.type(),
                    NativeKeyboard.key(factoryKey).getValue(), CATEGORY);
            KeyMappingHelper.registerKeyMapping(mapping);

            int current = binding.read().applyAsInt(live);
            applyToMapping(mapping, current);
            ENTRIES.add(new Entry(mapping, () -> binding.read().applyAsInt(live),
                    value -> binding.write().accept(live, value), current));
        }
    }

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
        boolean anyMappingChange = false;
        boolean pushedFromConfig = false;
        for (Entry e : ENTRIES) {
            int mappingScancode = currentScancode(e.mapping);
            int cfgScancode = e.getter.getAsInt();

            if (mappingScancode != e.lastMappingBinding) {
                // Vanilla controls screen edited the binding → push it
                // into Aurora config. Note this also brings cfgScancode
                // back in line on the next read.
                e.setter.accept(mappingScancode);
                e.lastConfigBinding = mappingScancode;
                e.lastMappingBinding = mappingScancode;
            } else if (cfgScancode != e.lastConfigBinding) {
                // KeybindSetting (Aurora UI) edited the config → push
                // back into the KeyMapping so the vanilla UI shows the
                // same value.
                applyToMapping(e.mapping, cfgScancode);
                e.lastConfigBinding = cfgScancode;
                // The host may represent a valid saved key as unbound. Keep the saved value.
                e.lastMappingBinding = currentScancode(e.mapping);
                anyMappingChange = true;
                pushedFromConfig = true;
            }
        }
        if (anyMappingChange) {
            // Rebuild vanilla's key-by-keycode lookup table after any
            // programmatic setKey() — vanilla only does this when its
            // own controls screen closes.
            KeyMapping.resetMapping();
            KeybindConflictLookup.invalidate();
        }
        if (pushedFromConfig) {
            // Persist the vanilla side too. options.txt is loaded before this
            // reconciler runs at boot, so an Aurora-UI rebind that only
            // reached aurora.json was overwritten by the stale options.txt
            // binding on the next launch (found by the 2026-10-19 relaunch
            // acceptance; CONFIG_PERSISTENCE_RELIABILITY_REPORT.md). Vanilla's
            // own Controls screen saves options the same way.
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null && mc.options != null) mc.options.save();
        }
        // Rebuild the combo registry only when a binding, profile hotkey, or mixin state changed.
        rebuildComboRegistryIfChanged(anyMappingChange);
        // After every feature's tick has seen this tick's modifier taps.
        VanillaKeyCombos.endTick();
    }

    private static long lastRegistryFingerprint = Long.MIN_VALUE;

    private static void rebuildComboRegistryIfChanged(boolean force) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null || mc.options == null || mc.options.keyMappings == null) return;
        AuroraConfig cfg = AuroraConfig.get();
        var hotkeys = com.aurora.client.config.profile.ProfileManager.getInstance().hotkeys();
        long fp = 0x9E3779B97F4A7C15L;
        for (KeyMapping mapping : mc.options.keyMappings) {
            boolean active = mapping.getCategory() != CATEGORY
                    || KeybindCatalog.isActive(mapping.getName(), cfg);
            fp = fp * 31L + (active ? VanillaKeyCombos.binding(mapping) : KeyCombo.UNBOUND);
        }
        fp = fp * 31L + hotkeys.size();
        for (int hotkey : hotkeys.values()) {
            fp = fp * 31L + hotkey;
        }
        if (!force && fp == lastRegistryFingerprint) return;
        lastRegistryFingerprint = fp;
        VanillaKeyCombos.rebuildRegistry(hotkeys);
    }

    /** Visits every registered Aurora mapping alongside its live config binding. */
    public static void forEach(ObjIntConsumer<KeyMapping> visitor) {
        for (int i = 0; i < ENTRIES.size(); i++) {
            Entry e = ENTRIES.get(i);
            visitor.accept(e.mapping, e.getter.getAsInt());
        }
    }

    /** Allocation-free hash of every Aurora binding's live config value. */
    public static long fingerprint(long seed) {
        long h = seed * 31L + ENTRIES.size();
        for (int i = 0; i < ENTRIES.size(); i++) {
            h = h * 31L + ENTRIES.get(i).getter.getAsInt();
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
