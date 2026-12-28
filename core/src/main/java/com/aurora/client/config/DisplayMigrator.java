package com.aurora.client.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Map;

/** Preserve active effects when the old combined card is split. Runs before field filtering. */
public final class DisplayMigrator {
    private DisplayMigrator() {}

    static java.util.List<String> destinations(java.util.List<String> ids) {
        if (ids == null) return new java.util.ArrayList<>();
        if (!ids.contains("pack_tweaks") && !ids.contains("no_fog")) return ids;
        var result = new java.util.LinkedHashSet<String>();
        for (var id : ids) {
            if ("pack_tweaks".equals(id) || "no_fog".equals(id)) result.add("overlays");
            else result.add(id);
        }
        return new java.util.ArrayList<>(result);
    }

    public static void migrate(Map<String, JsonElement> fields) {
        migrateMotionBlur(fields);
        // Legacy profiles tinted every shield green. They never opted into tracking players.
        if (fields.containsKey("shieldStatusEnabled")) {
            fields.putIfAbsent("shieldStatusShowOthers", new JsonPrimitive(false));
        }
        boolean active = false;
        for (String key : new String[]{"noFogEnabled", "underwaterClarityEnabled", "lavaClarityEnabled",
                "shieldTweaksEnabled", "shieldStatusEnabled", "fireOverlayHide", "localTimeEnabled",
                "localWeatherEnabled", "customSkyHideVoid"}) {
            active |= flag(fields, key, false);
        }
        var sky = fields.get("customSkyMode");
        // The original Aurora Night preset forced a night sky around the clock.
        if (sky != null && sky.isJsonPrimitive() && "AURORA_NIGHT".equals(sky.getAsString())) {
            fields.putIfAbsent("customSkyNightOnly", new JsonPrimitive(false));
        }
        active |= sky != null && sky.isJsonPrimitive() && !"VANILLA".equals(sky.getAsString());
        active |= !flag(fields, "customSkyShowSun", true) || !flag(fields, "customSkyShowMoon", true)
                || !flag(fields, "customSkyShowStars", true) || number(fields, "customSkyStarBrightness", 1) != 1
                || number(fields, "fireOverlayHeight", 0) != 0 || number(fields, "fireOverlayOpacity", .9) != .9;
        fields.putIfAbsent("overlaysEnabled", new JsonPrimitive(active));
        fields.putIfAbsent("visualEffectsEnabled", new JsonPrimitive(
                number(fields, "motionBlurStrength", 0) > .001 || number(fields, "colorSaturation", 1) != 1));

        if (flag(fields, "totemTweaksEnabled", false)) {
            var old = fields.get("particleScale");
            var scales = old != null && old.isJsonObject() ? old.getAsJsonObject() : new JsonObject();
            String id = "minecraft:totem_of_undying";
            double factor = Math.clamp(number(fields, "totemParticleScale", 56), 25, 100) / 100;
            // Keep Particles off when the user disabled it. Never enable unrelated overrides.
            double previous = flag(fields, "particleControlsEnabled", true) ? number(scales.asMap(), id, 1) : 1;
            scales.addProperty(id, Math.clamp(previous * factor, 0, 1.5));
            fields.put("particleScale", scales);
        }
        fields.remove("totemTweaksEnabled");
        fields.remove("totemParticleScale");
    }

    public static void migrateMotionBlur(Map<String, JsonElement> fields) {
        var old = fields.remove("motionBlurDirectional");
        if (old != null && old.isJsonPrimitive() && old.getAsJsonPrimitive().isBoolean()) {
            fields.putIfAbsent("motionBlurType", new JsonPrimitive(old.getAsBoolean() ? "DIRECTIONAL" : "CLASSIC"));
        }
    }

    private static boolean flag(Map<String, JsonElement> fields, String key, boolean fallback) {
        var v = fields.get(key);
        return v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isBoolean() ? v.getAsBoolean() : fallback;
    }

    private static double number(Map<String, JsonElement> fields, String key, double fallback) {
        var v = fields.get(key);
        return v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber()
                && Double.isFinite(v.getAsDouble()) ? v.getAsDouble() : fallback;
    }
}
