package com.aurora.client.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.Map;

/** Older configs and profiles get the logo even when other nametag decorations were disabled. */
public final class NametagMigrator {
    private NametagMigrator() {}

    public static void migrateConfig(Map<String, JsonElement> fields) {
        migrateDisplay(fields);
        var share = fields.get("shareAuroraLogo");
        if (share == null) fields.put("shareAuroraLogo", new JsonPrimitive(true));
        else if (!share.isJsonPrimitive() || !share.getAsJsonPrimitive().isBoolean()) {
            fields.put("shareAuroraLogo", new JsonPrimitive(false));
        }
    }

    public static void migrateProfile(Map<String, JsonElement> fields) {
        if (fields == null) return;
        fields.remove("shareAuroraLogo");
        migrateDisplay(fields);
    }

    private static void migrateDisplay(Map<String, JsonElement> fields) {
        // Older profiles already apply their individual nametag preferences.
        fields.putIfAbsent("nametagsEnabled", new JsonPrimitive(true));
        var logo = fields.get("nametagAuroraLogo");
        if (logo == null || !logo.isJsonPrimitive() || !logo.getAsJsonPrimitive().isBoolean()) {
            fields.put("nametagAuroraLogo", new JsonPrimitive(true));
        }
    }
}
