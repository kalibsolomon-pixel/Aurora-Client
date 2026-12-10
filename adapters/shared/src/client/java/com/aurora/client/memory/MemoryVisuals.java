package com.aurora.client.memory;

import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.world.clock.ClockNetworkState;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.HashMap;
import java.util.Map;

/**
 * What the viewer changes about how a clip looks (ADR 0012): time of day and
 * weather overrides, and nametags and entities hidden. Overrides replace the
 * recorded time and weather packets while they are on and give the recorded
 * ones back when turned off. Everything here touches only the replay world.
 */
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
        s.edits.timeOfDay = TIMES[(i + 1) % TIMES.length];
        apply(s);
        MemoryViewer.editsChanged(s, "Time: " + timeLabel(s));
    }

    static String timeLabel(MemoryViewer.Session s) {
        int i = indexOf(TIMES, s.edits.timeOfDay);
        return i < 0 ? (s.edits.timeOfDay + " ticks") : TIME_LABELS[i];
    }

    public static void cycleWeather() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        int i = java.util.Arrays.asList(WEATHERS).indexOf(s.edits.weather);
        s.edits.weather = WEATHERS[(Math.max(0, i) + 1) % WEATHERS.length];
        apply(s);
        MemoryViewer.editsChanged(s, "Weather: " + weatherLabel(s));
    }

    static String weatherLabel(MemoryViewer.Session s) {
        int i = java.util.Arrays.asList(WEATHERS).indexOf(s.edits.weather);
        return WEATHER_LABELS[Math.max(0, i)];
    }

    /**
     * A recorded packet on its way to the client: remembers the newest recorded
     * time and weather, and holds them back while an override is on.
     * Returns false to drop the packet.
     */
    static boolean pass(MemoryViewer.Session s, Packet<?> packet) {
        if (packet instanceof ClientboundSetTimePacket time) {
            s.recordedTime = time;
            return s.edits.timeOfDay < 0;
        }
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
        ClientboundSetTimePacket recorded = s.recordedTime;
        if (recorded != null) {
            if (s.edits.timeOfDay < 0) {
                MemoryViewer.handleLocal(s, recorded);
            } else {
                Map<Holder<WorldClock>, ClockNetworkState> frozen = new HashMap<>();
                for (Map.Entry<Holder<WorldClock>, ClockNetworkState> e : recorded.clockUpdates().entrySet()) {
                    long day = Math.floorDiv(e.getValue().totalTicks(), 24_000L) * 24_000L;
                    frozen.put(e.getKey(), new ClockNetworkState(day + s.edits.timeOfDay, 0f, 0f));
                }
                MemoryViewer.handleLocal(s, new ClientboundSetTimePacket(recorded.gameTime(), frozen));
            }
        }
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

    // ---- Night vision and guides ----

    /** Composition guides over the clip while watching (never in exports or saved with the clip). */
    private static boolean guides;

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
        guides = !guides;
        MemoryNotices.record(guides ? "Guides on" : "Guides off");
    }

    public static boolean guides() {
        return guides && MemoryViewer.watching();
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
        // The camera rig, and the free camera's own spectator body, which shows as a stray hitbox from the rig.
        if (MemoryCamera.isRig(entity) || entity.getId() == MemoryViewer.CAMERA_ID) return true;
        if (s.edits.hiddenEntities.contains(entity.getId())) return true;
        return s.edits.hideOtherPlayers && entity instanceof Player && entity.getId() != s.recordedPlayerId;
    }

    public static boolean hideNametags() {
        MemoryViewer.Session s = MemoryViewer.session();
        return s != null && s.edits.hideNametags;
    }

    private static int indexOf(long[] values, long value) {
        for (int i = 0; i < values.length; i++) if (values[i] == value) return i;
        return -1;
    }
}
