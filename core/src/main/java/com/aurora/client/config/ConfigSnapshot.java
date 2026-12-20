package com.aurora.client.config;

import com.aurora.client.health.FeatureHealth;
import com.aurora.client.theme.ThemeDefinition;
import com.google.gson.JsonElement;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Detached at the save boundary. Neither writer gets a live reference to mutable game state.
 * The shallow copy handles scalar settings and private checkpoint metadata without running
 * release-default loading. ConfigSnapshotTest guards the mutable part of the schema.
 */
public final class ConfigSnapshot {
    private final AuroraConfig values;

    public ConfigSnapshot(AuroraConfig source) {
        var copy = source.shallowCopy();
        copy.pulsarSettings = source.pulsarSettings == null ? null : source.pulsarSettings.snapshotCopy();
        copy.theme = copyTheme(source.theme);
        copy.crosshairCustomPixels = pixels(source.crosshairCustomPixels);
        copy.crosshairIndicatorCustomPixels = pixels(source.crosshairIndicatorCustomPixels);
        copy.favoriteFeatureIds = list(source.favoriteFeatureIds);
        copy.recentFeatureIds = list(source.recentFeatureIds);
        copy.moduleCardOrder = list(source.moduleCardOrder);
        copy.effectExpiryIncludedEffects = list(source.effectExpiryIncludedEffects);
        copy.keystrokesExtraKeys = list(source.keystrokesExtraKeys);
        copy.waypointHiddenGroups = source.waypointHiddenGroups == null ? null : new HashSet<>(source.waypointHiddenGroups);
        copy.effectExpiryExcludedEffects = source.effectExpiryExcludedEffects == null ? null : new HashSet<>(source.effectExpiryExcludedEffects);
        copy.vanillaKeyModifiers = map(source.vanillaKeyModifiers);
        copy.playtimePerWorld = map(source.playtimePerWorld);
        copy.waypointNavigationByWorld = map(source.waypointNavigationByWorld);
        copy.particleVisibility = map(source.particleVisibility);
        copy.particleScale = map(source.particleScale);
        copy.particleColor = map(source.particleColor);
        copy.soundVolumes = map(source.soundVolumes);
        copy.memoryPresets = map(source.memoryPresets); // immutable records
        copy.itemScales = map(source.itemScales, AuroraConfig.ItemScaleData::snapshotCopy);
        copy.moduleLayouts = map(source.moduleLayouts, AuroraConfig.ModuleLayout::snapshotCopy);
        copy.waypointsByWorld = map(source.waypointsByWorld, points -> {
            var result = new ArrayList<AuroraConfig.Waypoint>(points.size());
            for (var point : points) result.add(point == null ? null : point.snapshotCopy());
            return result;
        });
        // A session hold may be lifted or replaced before the writer runs.
        FeatureHealth.rememberedValues().forEach((name, value) -> {
            try { AuroraConfig.class.getField(name).setBoolean(copy, value); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(name, e); }
        });
        values = copy;
    }

    public long revision() { return values.revision(); }

    String json() { return AuroraConfig.GSON.toJson(values); }

    /** Cheap final check for edits made while a previewed profile was being read. */
    public boolean matchesScalar(AuroraConfig live, Field field) {
        Class<?> type = field.getType();
        if (!type.isPrimitive() && !type.isEnum() && type != Integer.class && type != String.class) return true;
        try {
            return java.util.Objects.equals(field.get(values),
                    FeatureHealth.persistedValue(field.getName(), field.get(live)));
        } catch (IllegalAccessException e) { throw new IllegalStateException(field.getName(), e); }
    }

    public JsonElement field(Field field) {
        try { return AuroraConfig.GSON.toJsonTree(field.get(values), field.getGenericType()); }
        catch (IllegalAccessException e) { throw new IllegalStateException(field.getName(), e); }
    }

    private static boolean[] pixels(boolean[] input) { return input == null ? null : input.clone(); }

    private static <T> List<T> list(List<T> input) { return input == null ? null : new ArrayList<>(input); }

    private static <T> Map<String, T> map(Map<String, T> input) {
        return input == null ? null : new LinkedHashMap<>(input);
    }

    private static <T> Map<String, T> map(Map<String, T> input, Function<T, T> detach) {
        var result = map(input);
        if (result != null) result.replaceAll((key, value) -> value == null ? null : detach.apply(value));
        return result;
    }

    private static ThemeDefinition copyTheme(ThemeDefinition theme) {
        if (theme == null) return null;
        // ThemeDefinition.copyOf normalizes values. Persistence must preserve the captured values.
        var result = new ThemeDefinition();
        result.mode = theme.mode;
        result.accent = theme.accent;
        result.background = theme.background;
        result.backgroundOpacity = theme.backgroundOpacity;
        result.blurRadius = theme.blurRadius;
        return result;
    }
}
