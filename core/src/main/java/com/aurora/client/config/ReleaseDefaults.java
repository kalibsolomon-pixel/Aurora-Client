package com.aurora.client.config;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Modifier;

/** Portable, reviewed factory settings. Existing JSON overlays these defaults via Gson. */
public final class ReleaseDefaults {
    private static final Gson GSON = new Gson();
    private static final JsonObject VALUES = read();

    private ReleaseDefaults() {}

    private static JsonObject read() {
        try (var stream = ReleaseDefaults.class.getResourceAsStream("/assets/aurora/defaults/3.2.0.json")) {
            if (stream == null) throw new IllegalStateException("Missing Aurora release defaults");
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Unreadable Aurora release defaults", e);
        }
    }

    private record Setting(java.lang.reflect.Field field, Object scalar, com.google.gson.JsonElement mutable) {}

    // Resolve the schema once. Reuse only immutable values across configurations.
    private static final java.util.List<Setting> SETTINGS = VALUES.entrySet().stream().map(entry -> {
        try {
            var field = AuroraConfig.class.getField(entry.getKey());
            if (Modifier.isStatic(field.getModifiers()) || Modifier.isFinal(field.getModifiers()))
                throw new IllegalStateException("Invalid default field: " + entry.getKey());
            var type = field.getType();
            if (type.isPrimitive() || type.isEnum() || type == String.class || type == Integer.class)
                return new Setting(field, GSON.fromJson(entry.getValue(), type), null);
            return new Setting(field, null, entry.getValue());
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("Invalid Aurora release default: " + entry.getKey(), e);
        }
    }).toList();

    static void apply(AuroraConfig config) {
        for (var setting : SETTINGS) {
            try {
                setting.field.set(config, setting.mutable == null ? setting.scalar
                        : GSON.fromJson(setting.mutable, setting.field.getGenericType()));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Invalid Aurora release default: " + setting.field.getName(), e);
            }
        }
    }

    /** Independent copy for position resets, without reading a user's live config. */
    public static AuroraConfig.ModuleLayout layout(String id) {
        var layouts = VALUES.getAsJsonObject("moduleLayouts");
        return layouts.has(id) ? GSON.fromJson(layouts.get(id), AuroraConfig.ModuleLayout.class) : null;
    }
}
