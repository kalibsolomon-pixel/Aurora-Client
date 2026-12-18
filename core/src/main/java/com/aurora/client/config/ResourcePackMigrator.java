package com.aurora.client.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.Map;

/** Existing installs get local recovery. Only a boolean in the local config can grant network consent. */
public final class ResourcePackMigrator {
    private ResourcePackMigrator() {}

    public static JsonElement migrateConfig(String json) {
        var root = JsonParser.parseString(json);
        if (!root.isJsonObject()) return root;
        var fields = root.getAsJsonObject().asMap();
        var consent = fields.get("resourcepackAutoUpdate");
        if (!isBoolean(consent)) fields.put("resourcepackAutoUpdate", new JsonPrimitive(false));
        migrateRecovery(fields);
        return root;
    }

    public static void migrateProfile(Map<String, JsonElement> fields) {
        if (fields == null) return;
        fields.remove("resourcepackAutoUpdate");
        migrateRecovery(fields);
    }

    private static void migrateRecovery(Map<String, JsonElement> fields) {
        if (!isBoolean(fields.get("resourcepackRestore"))) fields.put("resourcepackRestore", new JsonPrimitive(true));
    }

    private static boolean isBoolean(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean();
    }
}
