package com.aurora.client.config.profile;

import com.aurora.client.config.CrosshairSettings;
import com.aurora.client.config.HitboxMigrator;
import com.aurora.client.config.HitboxSettings;
import com.aurora.client.config.IntSetting;
import com.aurora.client.config.MemorySettings;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.KeybindMigrator;
import com.aurora.client.util.GridDims;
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
    public static final int MAX_LENGTH = 131072;
    private static final java.util.Map<String, IntSetting> SLIDERS = java.util.stream.Stream.concat(
            CrosshairSettings.SLIDERS.stream(), MemorySettings.SLIDERS.stream())
            .collect(java.util.stream.Collectors.toUnmodifiableMap(IntSetting::field, s -> s));

    private static final String PREFIX = "Aurora-1:";
    private PortableProfile() {}

    private static void checkCanvas(JsonObject data, String name, int width, int height, boolean[] pixels) {
        if (!data.has(name + "Width") && !data.has(name + "Height") && !data.has(name + "Pixels")) return;
        if (width < 1 || width > GridDims.MAX_DIM || height < 1 || height > GridDims.MAX_DIM
                || !data.has(name + "Width") || !data.has(name + "Height")
                || !data.has(name + "Pixels") || pixels.length != width * height) {
            throw new IllegalArgumentException(name);
        }
    }

    private static boolean[] decodePixels(JsonElement value) {
        int limit = GridDims.MAX_DIM * GridDims.MAX_DIM;
        if (value.isJsonArray()) {
            var values = value.getAsJsonArray();
            if (values.size() > limit) throw new IllegalArgumentException("Canvas too large");
            for (var pixel : values) {
                if (!pixel.isJsonPrimitive() || !pixel.getAsJsonPrimitive().isBoolean())
                    throw new IllegalArgumentException("Invalid pixel");
            }
            return JSON.fromJson(values, boolean[].class);
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Invalid canvas");
        String bits = value.getAsString();
        if (bits.length() > limit) throw new IllegalArgumentException("Canvas too large");
        boolean[] pixels = new boolean[bits.length()];
        for (int i = 0; i < bits.length(); i++) {
            char bit = bits.charAt(i);
            if (bit != '0' && bit != '1') throw new IllegalArgumentException("Invalid pixel");
            pixels[i] = bit == '1';
        }
        return pixels;
    }

    // Portable scalar controls use the same closed intervals as the settings UI.
    private static boolean inRange(String key, double value) {
        return Double.isFinite(value) && switch (key) {
            case "worldMapCaptureBudget" -> value >= 1 && value <= 8;
            case "worldMapCacheRegions" -> value >= 8 && value <= 192;
            case "zoomLevel" -> value >= 1.5 && value <= 25.0;
            case "customSkyBrightness", "customSkySpeed", "zoomSmoothness", "colorSaturation", "itemPhysicsTumbleStrength", "viewBobAmplitude" -> value >= 0.0 && value <= 2.0;
            case "fullBrightGamma" -> value >= 100 && value <= 1500;
            case "fogDistanceMultiplier", "underwaterFogMultiplier" -> value >= 1.0 && value <= 20.0;
            case "fireOverlayHeight" -> value >= -0.50 && value <= 0.20;
            case "fireOverlayOpacity", "minimapTerrainAlpha", "animHandSway", "damageTiltStrength", "keystrokesBgOpacity", "tabListBgOpacity", "nametagStyleBgOpacity" -> value >= 0.0 && value <= 1.0;
            case "motionBlurStrength" -> value >= 0.0 && value <= 0.85;
            case "lavaFogMultiplier" -> value >= 1.0 && value <= 50.0;
            case "localTimeTicks" -> value >= 0 && value <= 23500;
            case "customSkyStarBrightness" -> value >= 0.0 && value <= 3.0;
            case "freeLookSensitivity" -> value >= 0.1 && value <= 3.0;
            case "blockOverlayLineWidth" -> value >= 1.0 && value <= 6.0;
            case "blockOverlayRainbowSpeed" -> value >= 0.25 && value <= 10.0;
            case "armorAlertThresholdPct" -> value >= 1 && value <= 100;
            case "effectExpiryThresholdSeconds" -> value >= 1 && value <= 60;
            case "crosshairAttackIndicatorSize" -> value >= 25 && value <= 300;
            case "hitColorFlashTicks", "totemTopOthers" -> value >= 1 && value <= 10;
            case "glintColorIntensity", "mediaLocalVolume" -> value >= 0 && value <= 100;
            case "potionMaxPerLine" -> value >= 1 && value <= 12;
            case "hitregDelayMs" -> value >= 0 && value <= 300;
            case "waypointBeamWidth" -> value >= 0.1 && value <= 1.0;
            case "waypointBlockRadius" -> value >= 0 && value <= 4;
            case "waypointLabelScale" -> value >= 0.5 && value <= 2.5;
            case "waypointMaxDistance" -> value >= 64 && value <= 30000;
            case "waypointMaxVisible" -> value >= 8 && value <= 128;
            case "waypointWorldMarkerLimit" -> value >= 1 && value <= 64;
            case "deathWaypointMaxCount" -> value >= 1 && value <= 20;
            case "minimapSize" -> value >= 64 && value <= 256;
            case "minimapZoom" -> value >= 16 && value <= 256;
            case "scoreboardScale" -> value >= 0.5 && value <= 3.0;
            case "mainHandDefaultScale", "offHandDefaultScale" -> value >= 0.5 && value <= 1.5;
            case "mediaHudMaxWidth" -> value >= 120 && value <= 280;
            case "chatCompactWindow" -> value >= 1 && value <= 50;
            case "chatHistoryLimit" -> value >= 100 && value <= 5000;
            case "nametagStyleScale" -> value >= 0.5 && value <= 2.0;
            case "memoryExportBitrate" -> value >= 0 && value <= com.aurora.client.memory.MemoryExportSettings.MAX_KBPS;
            case "memoryExportWidth", "memoryExportHeight" -> value >= com.aurora.client.memory.MemoryExportSettings.MIN_SIZE
                    && value <= com.aurora.client.memory.MemoryExportSettings.MAX_SIZE;
            case "memoryExportCustomFps" -> value >= 0 && value <= com.aurora.client.memory.MemoryExportSettings.MAX_FPS;
            case "memoryExportBlur" -> value >= 1 && value <= 16;
            case "memoryExportGameVolume" -> value >= 0 && value <= 200;
            case "memoryExportAudioBitrate" -> value >= 96 && value <= 320;
            case "heldItemInflation" -> value >= 1 && value <= 1.05;
            default -> true;
        };
    }

    private static boolean portable(Field field) {
        String key = field.getName();
        Class<?> type = field.getType();
        return !Modifier.isStatic(field.getModifiers()) && ProfileFieldSet.isProfileScoped(key)
                && !key.startsWith("streamer") && !key.equals("shareAuroraLogo")
                && !key.equals("memoryContinueAcrossServers") && !key.equals("memoryRecordingIndicator")
                && !key.equals("memoryExportAudio") && !key.equals("memoryExportHud")
                && !key.equals("memoryExportMicrophone") && !key.equals("memoryExportVoiceChat")
                && !key.equals("memoryExportSeparateTracks")
                && !key.equals("mediaControlsEnabled") && !key.equals("mediaNowPlayingHudEnabled")
                && !key.equals("mediaLocalMusic") && !key.equals("chatEnabled") && !key.startsWith("chatPerServer")
                && !key.equals("memoryEnabled") && !key.equals("memoryAutoRecord") && !key.equals("pulsarEnabled")
                && !KeybindMigrator.KEY_FIELDS.contains(key) && !key.equals("keybindVersion")
                && (type.isPrimitive() || type.isEnum() || type == Integer.class
                || type == HitboxSettings.class || key.equals("theme") || key.equals("moduleLayouts") || type == boolean[].class);
    }

    public enum Section {
        ALL("Everything portable"), HUD("HUD layouts"), APPEARANCE("Appearance"), GAMEPLAY("Gameplay");
        private final String label;
        Section(String label) { this.label = label; }
        public String label() { return label; }
        boolean includes(String field) {
            if (this == ALL) return true;
            if (field.equals("moduleLayouts") || field.equals("infoSplit")) return this == HUD;
            // Share whole feature families. A colour or background belongs with its feature.
            if (this == APPEARANCE) return matches(field, VISUAL);
            return this == GAMEPLAY && matches(field, PLAY);
        }

        private static final String[] VISUAL = {
                "theme", "activeFont", "text", "crosshair", "reducedMotion", "transitionSpeed", "anim", "smoothAnimations", "swing",
                "viewBob", "particle", "hitColor", "glintColor", "blockOverlay",
                "customTitle", "visualEffects", "motionBlur", "colorSaturation", "gradientDither", "smoothFog", "hudColor",
                "fixHeldItemSeams", "heldItemInflation", "itemPhysics", "itemScale", "mainHand", "offHand"
        };
        private static final String[] PLAY = {
                "zoom", "fullBright", "chat", "info", "showFps", "showCoords", "pingHud",
                "cps", "armor", "reach", "potion", "effectExpiry", "toolDurability", "freeLook",
                "saturationBar", "tab", "nametag", "toggleSprint", "sprintHud", "totem", "shield",
                "playerHealth", "customSky", "overlays", "noFog", "fogDistance", "underwater", "lava", "localTime", "localWeather",
                "fireOverlay", "keystrokes", "waypoint", "deathWaypoint", "minimap", "worldMap",
                "hitbox", "damageTilt", "hotbar", "containerPreview", "serverList",
                "soundVolumes", "scoreboard", "hitreg", "media", "memory", "inputSampling",
                "vanillaHud", "inventoryHud", "resourcepack"
        };

        private static boolean matches(String field, String[] prefixes) {
            for (String prefix : prefixes) if (field.startsWith(prefix)) return true;
            return false;
        }
    }

    public static String encode(Profile profile) { return encode(profile, Section.ALL); }

    public static String encode(Profile profile, Section section) {
        JsonObject out = new JsonObject();
        for (Field field : AuroraConfig.class.getFields()) {
            String name = field.getName();
            if (portable(field) && section.includes(name) && profile.fields.containsKey(name)) out.add(name, profile.fields.get(name));
        }
        if (section.includes("particleScale") && profile.fields.get("particleScale") instanceof JsonObject scales
                && scales.has(TOTEM)) out.add("particleTotemSize", scales.get(TOTEM));
        if (out.size() == 0) throw new IllegalArgumentException("No portable fields");
        String text = PREFIX + JSON.toJson(out);
        if (text.length() <= MAX_LENGTH) return text;
        // Two large canvases can exceed the clipboard budget as JSON boolean arrays.
        // Keep ordinary exports byte-compatible and compact only oversized shares.
        for (String name : java.util.List.of("crosshairCustomPixels", "crosshairIndicatorCustomPixels")) {
            if (!out.has(name)) continue;
            var bits = new StringBuilder();
            for (var pixel : out.getAsJsonArray(name)) bits.append(pixel.getAsBoolean() ? '1' : '0');
            out.addProperty(name, bits.toString());
        }
        return PREFIX + JSON.toJson(out);
    }

    private static final String TOTEM = "minecraft:totem_of_undying";

    // A clipboard overlay starts with a snapshot of the target. Derive missing switches
    // from the shared fields before that snapshot can mask a legacy value.
    private static void migrateShared(JsonObject data) {
        HitboxMigrator.migrate(data.asMap());
        com.aurora.client.config.DisplayMigrator.migrateMotionBlur(data.asMap());
        boolean hasOverlays = data.keySet().stream().anyMatch(k ->
                k.startsWith("customSky") || k.startsWith("fireOverlay") || k.startsWith("localWeather")
                || k.startsWith("localTime") || k.equals("noFogEnabled") || k.equals("shieldTweaksEnabled")
                || k.equals("shieldStatusEnabled") || k.equals("underwaterClarityEnabled") || k.equals("lavaClarityEnabled"));
        boolean hasEffects = data.has("motionBlurStrength") || data.has("colorSaturation");
        if (!hasOverlays && !hasEffects) return;
        var fields = data.deepCopy();
        // Totem scale is validated separately. Never import an arbitrary particle map.
        fields.remove("particleScale");
        fields.remove("totemTweaksEnabled");
        com.aurora.client.config.DisplayMigrator.migrate(fields.asMap());
        if (fields.has("shieldStatusShowOthers")) data.add("shieldStatusShowOthers", fields.get("shieldStatusShowOthers"));
        if (hasOverlays) data.add("overlaysEnabled", fields.get("overlaysEnabled"));
        if (fields.has("customSkyNightOnly")) data.add("customSkyNightOnly", fields.get("customSkyNightOnly"));
        if (hasEffects) data.add("visualEffectsEnabled", fields.get("visualEffectsEnabled"));
    }

    public static void overlay(String text, Profile copy) { overlay(text, copy, Section.ALL); }

    public static void overlay(String text, Profile copy, Section section) {
        if (text != null) text = text.strip();
        if (text == null || !text.startsWith(PREFIX) || text.length() > MAX_LENGTH)
            throw new IllegalArgumentException("Invalid profile");
        var data = JsonParser.parseString(text.substring(PREFIX.length())).getAsJsonObject();
        data.keySet().removeIf(key -> !section.includes(key));
        migrateShared(data);
        AuroraConfig checked = new AuroraConfig();
        var accepted = new JsonObject();
        boolean legacyTotem = data.has("totemTweaksEnabled") && data.get("totemTweaksEnabled").isJsonPrimitive()
                && data.getAsJsonPrimitive("totemTweaksEnabled").isBoolean() && data.get("totemTweaksEnabled").getAsBoolean();
        if (legacyTotem || data.has("particleTotemSize")) {
            var size = data.get(legacyTotem ? "totemParticleScale" : "particleTotemSize");
            if (size == null || !size.isJsonPrimitive() || !size.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException("Totem size");
            double scale = size.getAsDouble() / (legacyTotem ? 100 : 1);
            if (!(scale >= 0 && scale <= 1.5)) throw new IllegalArgumentException("Totem size");
            var scales = copy.fields.get("particleScale") instanceof JsonObject old ? old.deepCopy() : new JsonObject();
            scales.addProperty(TOTEM, scale);
            accepted.add("particleScale", scales);
        }
        for (Field field : AuroraConfig.class.getFields()) {
            String key = field.getName();
            if (!portable(field) || !data.has(key)) continue;
            JsonElement value = data.get(key);
            if (field.getType() == boolean.class && (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()))
                throw new IllegalArgumentException(key);
            IntSetting slider = SLIDERS.get(key);
            if (slider != null) {
                try {
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                            || !slider.accepts(value.getAsBigDecimal().intValueExact()))
                        throw new IllegalArgumentException(key);
                } catch (ArithmeticException e) {
                    throw new IllegalArgumentException(key, e);
                }
            }
            Object decoded = field.getType() == boolean[].class
                    ? decodePixels(value) : JSON.fromJson(value, field.getGenericType());
            if (decoded == null && field.getType() != Integer.class) throw new IllegalArgumentException(key);
            if (decoded instanceof HitboxSettings groups && (!groups.valid() || !JSON.toJsonTree(groups).equals(value)))
                throw new IllegalArgumentException(key);
            if (decoded instanceof Number && (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                    || !inRange(key, value.getAsDouble()))) throw new IllegalArgumentException(key);
            if (field.getType().isEnum() && (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()))
                throw new IllegalArgumentException(key);
            try {
                field.set(checked, decoded);
            } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            accepted.add(key, JSON.toJsonTree(decoded, field.getGenericType()));
        }
        // Dimensions and pixels can arrive in any order. Validate both canvases as units.
        checkCanvas(data, "crosshairCustom", checked.crosshairCustomWidth, checked.crosshairCustomHeight,
                checked.crosshairCustomPixels);
        checkCanvas(data, "crosshairIndicatorCustom", checked.crosshairIndicatorCustomWidth,
                checked.crosshairIndicatorCustomHeight, checked.crosshairIndicatorCustomPixels);
        if (accepted.size() == 0 || checked.theme.mode == null || checked.moduleLayouts.size() > 1024 || !Double.isFinite(checked.theme.backgroundOpacity)
                || checked.theme.backgroundOpacity < 0 || checked.theme.backgroundOpacity > 1
                || checked.theme.blurRadius < 0 || checked.theme.blurRadius > 10) throw new IllegalArgumentException();
        for (var layout : checked.moduleLayouts.values()) {
            if (layout == null || layout.anchor == null || !(layout.scale >= .5f && layout.scale <= 3f)
                    || Math.abs((long) layout.offsetX) > 65536 || Math.abs((long) layout.offsetY) > 65536)
                throw new IllegalArgumentException("Invalid layout");
        }
        copy.fields.putAll(accepted.asMap());
    }
}
