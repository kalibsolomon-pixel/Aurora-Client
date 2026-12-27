package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.FeaturePreferences;
import com.aurora.client.screen.setting.FeatureSetting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class FeatureMetadata {
    public final String id;
    public final String displayName;
    public final String description;
    public final BooleanSupplier getEnabled;
    public final Consumer<Boolean> setEnabled;
    public final List<FeatureSetting> settings;

    /**
     * Optional explicit list of {@link AuroraConfig} field name prefixes
     * to reset when the user picks "Reset" on this feature. If empty, the
     * heuristic in {@link #reset()} falls back to a single camelCase
     * prefix derived from {@link #id}.
     *
     * <p>Use this for combined features whose underlying fields don't
     * share an id-derived prefix (e.g. {@code item_scaling} which owns
     * both {@code offHandScale*} and {@code mainHandScale*}).
     */
    public final List<String> resetPrefixes;

    /**
     * Optional one-line credit/subtitle drawn by {@code FeatureDetailScreen}
     * under the title position. {@code null} (the default) draws nothing.
     * Set only by the Better Hitreg entry ("Original project by Jass").
     */
    public String subtitle;

    /** One-line summary under this entry's heading on a Settings page (2026-11-14); null for none. */
    public String pageSummary;

    public FeatureMetadata pageSummary(String summary) {
        this.pageSummary = summary;
        return this;
    }

    /**
     * When true, the Settings tab renders this entry as a header + toggle
     * (plus a click-to-open affordance) instead of inlining its settings
     * rows — the settings list lives on the entry's detail screen. For
     * combined entries whose merged row list would dominate the tab; it
     * has no registered user since Miscellaneous moved to the Modules
     * grid (2026-09-10). Inert on Modules-tab entries (the grid never
     * inlines settings rows), and the detail screen itself is unaffected.
     */
    public boolean settingsDetailOnly;

    /**
     * When true, the Settings tab renders this entry WITHOUT its master
     * toggle — just the header and the inline rows (owner ruling
     * 2026-10-30: Text & Fonts' enable state is meaningless next to its
     * Text Renderer dropdown, which already carries Off/Aurora UI Only/All
     * Text). The entry keeps a constant-true enable supplier for the
     * registry's shape; inert on Modules-tab entries.
     */
    public boolean noSettingsToggle;

    /** Fluent setter for {@link #noSettingsToggle}. */
    public FeatureMetadata noSettingsToggle(boolean v) {
        this.noSettingsToggle = v;
        return this;
    }

    /**
     * When true, the entry exists only as a group on a Settings-tab page
     * ({@code FeatureRegistry.settingsPages}): it is not a catalog feature
     * and has no detail screen, so its header never navigates.
     */
    public boolean pageGroup;

    /**
     * Optional reset for entries whose values are not whole config fields —
     * one particle's entries in the shared particle maps, say. When set,
     * {@link #reset()} runs it instead of resetting by prefix.
     */
    public Runnable resetAction;

    /** Fluent setter for {@link #resetAction}. */
    public FeatureMetadata resetWith(Runnable action) {
        this.resetAction = action;
        return this;
    }

    /** Fluent setter for {@link #pageGroup}. */
    public FeatureMetadata pageGroup(boolean v) {
        this.pageGroup = v;
        return this;
    }

    public FeatureMetadata(String id, String displayName, String description,
                           BooleanSupplier getEnabled, Consumer<Boolean> setEnabled) {
        this(id, displayName, description, getEnabled, setEnabled, new ArrayList<>(), Collections.emptyList());
    }

    public FeatureMetadata(String id, String displayName, String description,
                           BooleanSupplier getEnabled, Consumer<Boolean> setEnabled,
                           List<FeatureSetting> settings) {
        this(id, displayName, description, getEnabled, setEnabled, settings, Collections.emptyList());
    }

    public FeatureMetadata(String id, String displayName, String description,
                           BooleanSupplier getEnabled, Consumer<Boolean> setEnabled,
                           List<FeatureSetting> settings,
                           List<String> resetPrefixes) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.getEnabled = getEnabled;
        this.setEnabled = setEnabled;
        this.settings = settings;
        this.resetPrefixes = resetPrefixes;
    }

    /** Fluent setter for {@link #subtitle}. */
    public FeatureMetadata subtitle(String subtitle) {
        this.subtitle = subtitle;
        return this;
    }

    /** Fluent setter for {@link #settingsDetailOnly}. */
    public FeatureMetadata settingsDetailOnly(boolean v) {
        this.settingsDetailOnly = v;
        return this;
    }

    public boolean isEnabled() { return getEnabled.getAsBoolean(); }
    public void setEnabled(boolean v) { setEnabled(v, true); }

    void setEnabled(boolean v, boolean checkpoint) {
        boolean before = isEnabled();
        setEnabled.accept(v);
        // A switch held off because its mixin is not working goes straight
        // back off, in the same call, so the UI never shows it on for a tick.
        com.aurora.client.health.FeatureHealth.enforce(AuroraConfig.get());
        if (!pageGroup && before != isEnabled()) {
            FeaturePreferences.edited(AuroraConfig.get(), id);
            if (checkpoint) com.aurora.client.config.profile.ProfileManager.getInstance().checkpointEdits();
        }
    }

    private FeaturePreferences preferences;

    FeaturePreferences preferences() {
        if (preferences == null) preferences = FeaturePreferences.cached(id,
                resetPrefixes == null || resetPrefixes.isEmpty() ? List.of(toCamelCase(id)) : resetPrefixes);
        return preferences;
    }

    boolean modified() {
        if (preferences().modified(AuroraConfig.get())) return true;
        for (var row : settings) for (var part : row.rowParts()) if (part.isModified()) return true;
        return false;
    }

    /** Why this feature is not fully working in this session, or null when it is healthy. */
    public String healthNote() { return com.aurora.client.health.FeatureHealth.noteFor(id); }

    /**
     * The line under the feature's title on its detail screen: what is not
     * working in this session when a mixin failed, otherwise the credit
     * {@link #subtitle} (null for most features).
     */
    public String headerLine() {
        String broken = com.aurora.client.health.FeatureHealth.headlineFor(id);
        return broken != null ? broken : subtitle;
    }
    public boolean hasDetail() { return !pageGroup && !settings.isEmpty() && !List.of("text_fonts", "theme").contains(id); }

    /**
     * Reset this feature's config fields to their factory defaults.
     * Uses {@link #resetPrefixes} if specified, otherwise falls back to
     * one prefix derived from {@link #id} via snake_case → camelCase.
     */
    public void reset() {
        if (resetAction != null) {
            resetAction.run();
            return;
        }
        if (resetPrefixes != null && !resetPrefixes.isEmpty()) {
            AuroraConfig.resetByPrefixes(resetPrefixes);
        } else {
            AuroraConfig.resetByPrefix(toCamelCase(id));
        }
    }

    private static String toCamelCase(String snake) {
        if (snake == null || snake.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(snake.length());
        boolean upperNext = false;
        for (int i = 0; i < snake.length(); i++) {
            char c = snake.charAt(i);
            if (c == '_') { upperNext = true; continue; }
            sb.append(upperNext ? Character.toUpperCase(c) : c);
            upperNext = false;
        }
        return sb.toString();
    }
}
