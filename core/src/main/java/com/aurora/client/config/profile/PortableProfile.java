package com.aurora.client.config.profile;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.KeybindMigrator;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/** Sharing format deliberately excludes local strings, file names, world data and bindings. */
public final class PortableProfile {
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final String PREFIX = "Aurora-1:";
    private PortableProfile() {}

    private static boolean portable(Field field) {
        String key = field.getName();
        Class<?> type = field.getType();
        return !Modifier.isStatic(field.getModifiers()) && ProfileFieldSet.isProfileScoped(key)
                && !key.equals("memoryEnabled") && !key.equals("memoryAutoRecord") && !key.equals("pulsarEnabled")
                && !KeybindMigrator.KEY_FIELDS.contains(key) && !key.equals("keybindVersion")
                && (type.isPrimitive() || type.isEnum() || type == Integer.class
                || key.equals("theme") || key.equals("moduleLayouts") || type == boolean[].class);
    }

    public static String encode(Profile profile) {
        JsonObject out = new JsonObject();
        for (Field field : AuroraConfig.class.getFields()) {
            String name = field.getName();
            if (portable(field) && profile.fields.containsKey(name)) out.add(name, profile.fields.get(name));
        }
        return PREFIX + JSON.toJson(out);
    }

    public static void overlay(String text, Profile copy) {
        if (text != null) text = text.strip();
        if (text == null || !text.startsWith(PREFIX) || text.length() > 131072)
            throw new IllegalArgumentException("Invalid profile");
        var data = JsonParser.parseString(text.substring(PREFIX.length())).getAsJsonObject();
        AuroraConfig checked = new AuroraConfig();
        int count = 0;
        for (Field field : AuroraConfig.class.getFields()) {
            String key = field.getName();
            if (!portable(field) || !data.has(key)) continue;
            JsonElement value = data.get(key);
            if (field.getType() == boolean.class && (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()))
                throw new IllegalArgumentException(key);
            Object decoded = JSON.fromJson(value, field.getGenericType());
            if (decoded == null && field.getType() != Integer.class) throw new IllegalArgumentException(key);
            if (decoded instanceof Number n && !Double.isFinite(n.doubleValue())) throw new IllegalArgumentException(key);
            try {
                if (decoded instanceof boolean[] pixels && pixels.length != ((boolean[]) field.get(checked)).length)
                    throw new IllegalArgumentException(key);
                field.set(checked, decoded);
            } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            copy.fields.put(key, JSON.toJsonTree(decoded, field.getGenericType()));
            count++;
        }
        if (count == 0 || checked.theme.mode == null || checked.moduleLayouts.size() > 1024 || !Double.isFinite(checked.theme.backgroundOpacity)
                || checked.theme.backgroundOpacity < 0 || checked.theme.backgroundOpacity > 1
                || checked.theme.blurRadius < 0 || checked.theme.blurRadius > 10) throw new IllegalArgumentException();
        for (var layout : checked.moduleLayouts.values()) {
            if (layout == null || layout.anchor == null || !(layout.scale >= .5f && layout.scale <= 3f)
                    || Math.abs((long) layout.offsetX) > 65536 || Math.abs((long) layout.offsetY) > 65536)
                throw new IllegalArgumentException("Invalid layout");
        }
    }
}
