package com.aurora.client.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.slf4j.Logger;

import java.util.Map;

/**
 * Retired families migrate to a bundled typeface. Inter Italic becomes Inter with the Italic
 * modifier. Runs on aurora.json and on every profile applied.
 */
public final class TextStyleMigrator {
    private TextStyleMigrator() {}

    static final String LEGACY_ITALIC = "INTER_ITALIC";

    /** Rewrites a config file's JSON; returns it unchanged when there is nothing to migrate or it does not parse. */
    public static String migrateConfigJson(String json, Logger log) {
        if (json == null || !json.contains("activeFont")) return json;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonObject()) return json;
            JsonObject obj = root.getAsJsonObject();
            if (!migrate(obj.get("activeFont"), obj::add)) return json;
            log.info("[TextStyle] Updated a retired font choice (aurora.json).");
            return obj.toString();
        } catch (RuntimeException e) {
            return json;
        }
    }

    /** Rewrites a profile's field map in place. */
    public static void migrateProfileFields(Map<String, JsonElement> fields, Logger log) {
        if (fields == null) return;
        if (migrate(fields.get("activeFont"), fields::put)) {
            log.info("[TextStyle] Updated a retired font choice (profile).");
        }
    }

    private static boolean migrate(JsonElement font, java.util.function.BiConsumer<String, JsonElement> put) {
        if (font == null || !font.isJsonPrimitive()) return false;
        String name = font.getAsString();
        if ("OSWALD".equals(name) || "QUICKSAND".equals(name) || "SANSSERIF".equals(name)) {
            put.accept("activeFont", new JsonPrimitive(switch (name) {
                case "OSWALD" -> "PUBLIC_SANS";
                case "QUICKSAND" -> "FIGTREE";
                default -> "FIRA_SANS";
            }));
            return true;
        }
        if (!LEGACY_ITALIC.equals(name)) return false;
        put.accept("activeFont", new JsonPrimitive("INTER"));
        put.accept("textItalic", new JsonPrimitive(true));
        return true;
    }
}
