package com.aurora.client.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;

/** Expand the old shared styles once, including the projectile override on targets. */
public final class HitboxMigrator {
    private HitboxMigrator() {}

    private static final class Legacy {
        boolean hitboxEnabled = true;
        boolean hitboxTargetEnabled = true;
        int hitboxColor = -2783;
        int hitboxTargetColor = -6291456;
        boolean hitboxEyeLine, hitboxTargetEyeLine;
        boolean hitboxLookDirection, hitboxTargetLookDirection;
        double hitboxLookLength = 0.1;
        double hitboxLineWidth = 2;
        boolean hitboxProjectileColorEnabled = true;
        int hitboxProjectileColor = 0xFFFFFF00;
        double hitboxProjectileLineWidth = 2;

        void apply(HitboxSettings.Style style, boolean target, boolean projectile) {
            style.color = projectile ? hitboxProjectileColor : target ? hitboxTargetColor : hitboxColor;
            style.width = projectile ? hitboxProjectileLineWidth : hitboxLineWidth;
            style.eyeLine = target ? hitboxTargetEyeLine : hitboxEyeLine;
            style.lookDirection = target ? hitboxTargetLookDirection : hitboxLookDirection;
            style.lookLength = hitboxLookLength;
        }
    }

    public static void migrate(Map<String, JsonElement> fields) {
        if (fields.containsKey("hitboxGroups")) return;
        var legacy = new JsonObject();
        for (var field : Legacy.class.getDeclaredFields()) {
            String key = field.getName();
            if (fields.containsKey(key)) legacy.add(key, fields.get(key));
        }
        if (legacy.size() == 0 || (legacy.size() == 1 && legacy.has("hitboxEnabled"))) return;
        Legacy old = AuroraConfig.GSON.fromJson(legacy, Legacy.class);
        var groups = new HitboxSettings();
        boolean on = old.hitboxEnabled || old.hitboxTargetEnabled;
        for (var type : HitboxSettings.Type.values()) {
            var group = groups.group(type);
            // With both switches off the old key restored both.
            group.showNormal = !on || old.hitboxEnabled;
            if (on && !old.hitboxTargetEnabled) group.target = HitboxSettings.Target.HIDDEN;
            boolean projectile = type == HitboxSettings.Type.PROJECTILES && old.hitboxProjectileColorEnabled;
            old.apply(group.normal, false, projectile);
            old.apply(group.targeted, true, projectile);
        }
        legacy.keySet().forEach(fields::remove);
        fields.put("hitboxEnabled", new JsonPrimitive(on));
        fields.put("hitboxGroups", AuroraConfig.GSON.toJsonTree(groups));
    }
}
