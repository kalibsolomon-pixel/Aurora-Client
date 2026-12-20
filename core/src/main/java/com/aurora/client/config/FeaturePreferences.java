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

    public FeaturePreferences(String id, List<String> prefixes) {
        var gates = FeatureCatalog.gatesForFeature(id);
        fields = Arrays.stream(SCALARS).filter(f -> gates.contains(f.getName()) || matches(f.getName(), prefixes))
                .toArray(Field[]::new);
    }

    private static boolean matches(String name, List<String> prefixes) {
        for (String prefix : prefixes) if (!prefix.isEmpty() && name.startsWith(prefix)) return true;
        return false;
    }

    public Object[] snapshot(AuroraConfig cfg) {
        Object[] values = new Object[fields.length];
        try {
            for (int i = 0; i < fields.length; i++) values[i] = fields[i].get(cfg);
        } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        return values;
    }

    public boolean modified(AuroraConfig cfg) {
        try {
            for (Field field : fields) if (!Objects.equals(field.get(cfg), field.get(DEFAULTS))) return true;
        } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        return false;
    }

    public static void edited(AuroraConfig cfg, String id) {
        var recent = cfg.recentFeatureIds;
        recent.removeIf(id::equals);
        recent.addFirst(id);
        if (recent.size() > 10) recent.subList(10, recent.size()).clear();
    }

    public static boolean toggleFavorite(AuroraConfig cfg, String id) {
        if (cfg.favoriteFeatureIds.removeIf(id::equals)) return false;
        cfg.favoriteFeatureIds.add(id);
        return true;
    }
}
