package com.aurora.client.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.Map;

/** The old Use Panorama switch distinguished a resource pack from the gradient. */
public enum TitleBackdrop {
    ROTATION, RESOURCE_PACK, GRADIENT;

    public static String migrateConfig(String json) {
        if (!json.contains("customTitlePanorama")) return json;
        var root = JsonParser.parseString(json).getAsJsonObject();
        migrate(root.asMap());
        return root.toString();
    }

    public static void migrate(Map<String, JsonElement> fields) {
        if (fields == null) return;
        JsonElement old = fields.remove("customTitlePanorama");
        if (old != null && old.isJsonPrimitive() && old.getAsJsonPrimitive().isBoolean()) {
            fields.putIfAbsent("customTitleBackdrop",
                    new JsonPrimitive((old.getAsBoolean() ? RESOURCE_PACK : GRADIENT).name()));
        }
    }
}
