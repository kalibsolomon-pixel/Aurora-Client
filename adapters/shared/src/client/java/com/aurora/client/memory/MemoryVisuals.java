package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGame;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** Visual overrides affect only the replay world (ADR 0012). */
public final class MemoryVisuals {
    /** Times of day the Time button steps through, in ticks; -1 is the recorded time. */
    static final long[] TIMES = {-1, 0, 6_000, 12_000, 18_000};
    static final String[] TIME_LABELS = {"Recorded", "Sunrise", "Noon", "Sunset", "Midnight"};
    static final String[] WEATHERS = {"RECORDED", "CLEAR", "RAIN", "THUNDER"};
    static final String[] WEATHER_LABELS = {"Recorded", "Clear", "Rain", "Thunder"};

    private MemoryVisuals() {}

    // ---- Time ----

    public static void cycleTime() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        int i = indexOf(TIMES, s.edits.timeOfDay);
        setTime(s, TIMES[(i + 1) % TIMES.length]);
    }

    static void setTime(MemoryViewer.Session s, long ticks) {
        s.edits.timeOfDay = ticks;
        applyTime(s);
        // With time keys the sky follows them; Time chooses what the next key keeps.
        MemoryViewer.editsChanged(s, s.edits.active(MemoryTrack.TIME).isEmpty() ? "Time: " + timeLabel(s)
                : "Next time key: " + (s.edits.timeOfDay < 0 ? "the recorded time" : dayTimeLabel(s.edits.timeOfDay)));
    }

    static String timeLabel(MemoryViewer.Session s) {
        if (!s.edits.active(MemoryTrack.TIME).isEmpty()) return "Keyed";
        int i = indexOf(TIMES, s.edits.timeOfDay);
        return i < 0 ? dayTimeLabel(s.edits.timeOfDay) : TIME_LABELS[i];
    }

    public static void cycleWeather() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        int i = indexOf(WEATHERS, s.edits.weather);
        s.edits.weather = WEATHERS[(Math.max(0, i) + 1) % WEATHERS.length];
        apply(s);
        MemoryViewer.editsChanged(s, "Weather: " + weatherLabel(s));
    }

    static void setWeather(MemoryViewer.Session s, int index) {
        s.edits.weather = WEATHERS[index];
        apply(s);
        MemoryViewer.editsChanged(s, "Weather: " + weatherLabel(s));
    }

    static String weatherLabel(MemoryViewer.Session s) {
        int i = indexOf(WEATHERS, s.edits.weather);
        return WEATHER_LABELS[Math.max(0, i)];
    }

    /** Pass time syncs intact. Only weather events are held back during an override. */
    static boolean pass(MemoryViewer.Session s, Packet<?> packet) {
        if (packet instanceof ClientboundSetTimePacket time) s.clocks.sync(time);
        if (packet instanceof ClientboundGameEventPacket event && isWeather(event)) {
            ClientboundGameEventPacket.Type type = event.getEvent();
            if (type == ClientboundGameEventPacket.START_RAINING) s.recordedRaining = true;
            else if (type == ClientboundGameEventPacket.STOP_RAINING) s.recordedRaining = false;
            else if (type == ClientboundGameEventPacket.RAIN_LEVEL_CHANGE) s.recordedRain = event.getParam();
            else if (type == ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE) s.recordedThunder = event.getParam();
            return "RECORDED".equals(s.edits.weather);
        }
        return true;
    }

    private static boolean isWeather(ClientboundGameEventPacket event) {
        ClientboundGameEventPacket.Type type = event.getEvent();
        return type == ClientboundGameEventPacket.START_RAINING || type == ClientboundGameEventPacket.STOP_RAINING
                || type == ClientboundGameEventPacket.RAIN_LEVEL_CHANGE || type == ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE;
    }

    /** Brings the replay world's time and weather in line with the overrides (or back to the recording). */
    static void apply(MemoryViewer.Session s) {
        if (s.listener == null || s.loading) return;
        applyTime(s);
        boolean raining;
        float rain;
        float thunder;
        switch (s.edits.weather) {
            case "CLEAR" -> { raining = false; rain = 0; thunder = 0; }
            case "RAIN" -> { raining = true; rain = 1; thunder = 0; }
            case "THUNDER" -> { raining = true; rain = 1; thunder = 1; }
            default -> { raining = s.recordedRaining; rain = s.recordedRain; thunder = s.recordedThunder; }
        }
        MemoryViewer.handleLocal(s, new ClientboundGameEventPacket(
                raining ? ClientboundGameEventPacket.START_RAINING : ClientboundGameEventPacket.STOP_RAINING, 0));
        MemoryViewer.handleLocal(s, new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, rain));
        MemoryViewer.handleLocal(s, new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, thunder));
    }

    /** The sky must match the current playhead on the first frame after a seek, including exports. */
    static void applyTime(MemoryViewer.Session s) {
        var mc = Minecraft.getInstance();
        var level = mc.level;
        if (s.listener == null || s.loading || level == null || mc.getConnection() != s.listener) return;
        var keys = s.edits.active(MemoryTrack.TIME);
        long desired = s.skyPreview != null ? s.skyPreview : keys.isEmpty() ? s.edits.timeOfDay
                : MemoryKeyTrack.sampleDayTime(keys, s.playback.positionMs());
        s.clocks.show(level, desired);
    }

    /** A deliberate preset wins. Otherwise read the visible sky, including ticks since the last update. */
    static long shownDayTime(MemoryViewer.Session s) {
        return s.edits.timeOfDay >= 0 ? s.edits.timeOfDay : visibleTicks(s);
    }

    static long visibleTicks(MemoryViewer.Session s) {
        var mc = Minecraft.getInstance();
        var level = mc.level;
        if (level == null || mc.getConnection() != s.listener) return 0;
        return Math.floorMod(NativeGame.dayTime(level), MemoryKeyTrack.DAY);
    }

    /** {@code "Noon"} for the named times, else {@code "14:30"} on a 24-hour clock where 0 ticks is 06:00. */
    static String dayTimeLabel(long ticks) {
        int i = indexOf(TIMES, ticks);
        if (i > 0) return TIME_LABELS[i];
        return clockLabel(dayMinute(ticks));
    }

    static long dayMinute(long ticks) {
        return MemoryKeyTrack.dayMinute(ticks);
    }

    static String clockLabel(long minutes) {
        return String.format(java.util.Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
    }

    // ---- Night vision and guides ----

    /** Drawn over the clip while watching, never in exports or saved with the clip. */
    enum Guide {
        THIRDS("Rule of Thirds", "Lines a third of the way in, for framing. Never in exports."),
        CENTER("Center", "A mark at the middle of the picture. Never in exports."),
        CAMERA_PATH("Camera Path", "The path through the world, with a frame at each camera key. Never in exports."),
        EXPORT_FRAME("Export Frame", "Shades what falls outside the picture at the export's resolution.");

        final String label, tip;
        Guide(String label, String tip) { this.label = label; this.tip = tip; }
    }

    private static final java.util.EnumSet<Guide> GUIDES = java.util.EnumSet.of(Guide.CAMERA_PATH);

    static boolean shows(Guide guide) { return GUIDES.contains(guide); }

    static void toggle(Guide guide) {
        if (!GUIDES.remove(guide)) GUIDES.add(guide);
    }

    public static void toggleNightVision(Minecraft mc) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        s.edits.nightVision = !s.edits.nightVision;
        if (!s.edits.nightVision && mc.player != null) mc.player.removeEffect(MobEffects.NIGHT_VISION);
        tick(mc, s);
        MemoryViewer.editsChanged(s, s.edits.nightVision ? "Night vision on" : "Night vision off");
    }

    /** Keeps night vision on the camera player, which is made anew on every seek and dimension change. */
    static void tick(Minecraft mc, MemoryViewer.Session s) {
        if (s.edits.nightVision && mc.player != null && !mc.player.hasEffect(MobEffects.NIGHT_VISION)) {
            mc.player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, MobEffectInstance.INFINITE_DURATION, 0, false, false, false));
        }
    }

    public static void toggleOverlays() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        s.edits.showOverlays = !s.edits.showOverlays;
        MemoryViewer.editsChanged(s, s.edits.showOverlays ? "Aurora overlays shown" : "Aurora overlays hidden");
    }

    /** True while a clip plays that hides Aurora's hitboxes and waypoints (the default for clips). */
    public static boolean hidesOverlays() {
        MemoryViewer.Session s = MemoryViewer.session();
        return s != null && !s.edits.showOverlays;
    }

    public static void toggleGuides() {
        toggle(Guide.THIRDS);
        MemoryNotices.record(shows(Guide.THIRDS) ? "Guides on" : "Guides off");
    }

    // ---- Hiding ----

    public static void toggleNametags() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        s.edits.hideNametags = !s.edits.hideNametags;
        MemoryViewer.editsChanged(s, s.edits.hideNametags ? "Nametags hidden" : "Nametags shown");
    }

    public static void toggleOtherPlayers() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        s.edits.hideOtherPlayers = !s.edits.hideOtherPlayers;
        MemoryViewer.editsChanged(s, s.edits.hideOtherPlayers ? "Other players hidden" : "Other players shown");
    }

    /** Hides the picked target, or shows it again; with no target picked, shows everything hidden one by one. */
    public static void toggleTargetHidden(Minecraft mc) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        if (s.targetId == Integer.MIN_VALUE) {
            if (s.edits.hiddenEntities.isEmpty()) {
                MemoryNotices.record("Pick a target first (T)");
                return;
            }
            s.edits.hiddenEntities.clear();
            MemoryViewer.editsChanged(s, "Hidden entities shown again");
            return;
        }
        Integer id = s.targetId;
        boolean hidden = s.edits.hiddenEntities.remove(id);
        if (!hidden) s.edits.hiddenEntities.add(id);
        MemoryViewer.editsChanged(s, hidden ? "Target shown" : "Target hidden");
    }

    /** Whether the replay should not draw {@code entity}. Called for every entity drawn while a clip plays. */
    public static boolean hidden(Entity entity) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return false;
        int id = entity.getId();
        // The camera rig, and the free camera's own spectator body, which shows as a stray hitbox from the rig.
        if (MemoryCamera.isRig(entity) || id == MemoryViewer.CAMERA_ID) return true;
        if (!s.hiddenEntityIds.isEmpty() && s.hiddenEntityIds.contains(id)) return true;
        if (entity instanceof Player)
            return (s.hiddenLayers & MemoryLayer.PLAYERS.bit()) != 0 || s.edits.hideOtherPlayers && id != s.recordedPlayerId;
        return (s.hiddenLayers & MemoryLayer.ENTITIES.bit()) != 0;
    }

    /** Whether the clip being watched leaves {@code layer} out of the picture. */
    public static boolean hides(MemoryLayer layer) {
        MemoryViewer.Session s = MemoryViewer.session();
        return s != null && (s.hiddenLayers & layer.bit()) != 0;
    }

    public static void toggle(MemoryLayer layer) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        s.edits.toggle(layer);
        MemoryViewer.editsChanged(s, layer.label + (s.edits.hides(layer) ? " hidden" : " shown"));
    }

    public static boolean hideNametags() {
        MemoryViewer.Session s = MemoryViewer.session();
        return s != null && s.edits.hideNametags;
    }

    private static int indexOf(long[] values, long value) {
        for (int i = 0; i < values.length; i++) if (values[i] == value) return i;
        return -1;
    }

    private static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(value)) return i;
        return -1;
    }
}
