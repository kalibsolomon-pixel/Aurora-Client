package com.aurora.client.config;

import com.aurora.client.feature.FeatureCatalog;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Menu preferences stay on this installation. Inspect settings only on navigation or explicit search. */
public final class FeaturePreferences {
    private static final AuroraConfig DEFAULTS = AuroraConfig.defaults();
    private static final Field[] SCALARS = Arrays.stream(AuroraConfig.class.getFields())
            .filter(f -> !Modifier.isStatic(f.getModifiers()) && !Modifier.isTransient(f.getModifiers()))
            .filter(f -> f.getType().isPrimitive() || f.getType() == Integer.class
                    || f.getType().isEnum() || f.getType() == String.class)
            .toArray(Field[]::new);
    private final Field[] fields;
    private final String id;

    private record Transform(float scale, float x, float y, float z, float pitch, float yaw, float roll) {
        Transform(AuroraConfig.ItemScaleData data) {
            this(data.scale, data.translationX, data.translationY, data.translationZ, data.pitch, data.yaw, data.roll);
        }
    }

    // Snapshot values, never the mutable model objects. Called on navigation and filter changes.
    private Object overrides(AuroraConfig cfg) {
        return switch (id) {
            case "particles" -> List.of(nonDefault(cfg.particleVisibility, true),
                    nonDefault(cfg.particleScale, 1f), nonDefault(cfg.particleColor, 0));
            case "item_scale" -> {
                var items = new java.util.HashMap<String, Transform>();
                cfg.itemScales.forEach((key, value) -> {
                    if (value != null) items.put(key, new Transform(value));
                });
                yield items;
            }
            case "alerts" -> new java.util.HashSet<>(cfg.effectExpiryIncludedEffects);
            case "keystrokes" -> new java.util.ArrayList<>(cfg.keystrokesExtraKeys);
            default -> null;
        };
    }

    private static <T> java.util.Map<String, T> nonDefault(java.util.Map<String, T> values, T fallback) {
        var result = new java.util.HashMap<>(values);
        result.values().removeIf(v -> v == null || v.equals(fallback));
        return result;
    }

    public FeaturePreferences(String id, List<String> prefixes) {
        this.id = id;
        var gates = FeatureCatalog.gatesForFeature(id);
        fields = Arrays.stream(SCALARS).filter(f -> gates.contains(f.getName()) || matches(f.getName(), prefixes))
                .toArray(Field[]::new);
    }

    private static boolean matches(String name, List<String> prefixes) {
        for (String prefix : prefixes) if (!prefix.isEmpty() && name.startsWith(prefix)) return true;
        return false;
    }

    public Object[] snapshot(AuroraConfig cfg) {
        Object[] values = new Object[fields.length + 1];
        values[fields.length] = overrides(cfg);
        try {
            for (int i = 0; i < fields.length; i++) values[i] = fields[i].get(cfg);
        } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        return values;
    }

    public boolean modified(AuroraConfig cfg) {
        try {
            for (Field field : fields) if (!Objects.equals(field.get(cfg), field.get(DEFAULTS))) return true;
        } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        return !Objects.equals(overrides(cfg), overrides(DEFAULTS));
    }

    public static void edited(AuroraConfig cfg, String id) {
        var recent = cfg.recentFeatureIds;
        recent.removeIf(id::equals);
        recent.addFirst(id);
        if (recent.size() > 10) recent.subList(10, recent.size()).clear();
    }
}
