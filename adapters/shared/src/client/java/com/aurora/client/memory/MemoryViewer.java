package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGame;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.adapter.MemoryNative;
import com.aurora.client.mixin.memory.PlayerInfoUpdatePacketAccessor;
import com.aurora.client.util.AuroraKey;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.client.multiplayer.CommonListenerCookie;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTickingStatePacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.ServerLinks;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.GameType;

import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Plays a Memory clip back (ADR 0012). The clip's packets are handed to the
 * game's own packet listeners through a connection whose channel goes
 * nowhere: whatever the client tries to send is dropped, so watching a clip
 * talks to no server. The camera is a spectator of its own; the recorded
 * player is an ordinary player entity.
 *
 * <p>Only one world runs at a time, so watching starts by leaving the current
 * one. Seeking back restarts from the nearest keyframe before the target.
 */
public final class MemoryViewer {
    /** No server hands out this entity id, so the recorded player keeps theirs. */
    static final int CAMERA_ID = -1_746_000_000;
    /** About a quarter of a gigabyte of stream in memory; larger clips keep fewer keyframes. */
    private static final long MAX_STREAM_BYTES = 256L << 20;
    private static final long LOAD_BUDGET_NANOS = 25_000_000;
    static final long SEEK_STEP_MS = 5_000;
    /** A forward jump up to this far plays the packets in between; further, it restarts at a keyframe. */
    private static final long CATCH_UP_MS = 60_000;
    private static final float BASE_FLY_SPEED = 0.05f;

    /**
     * Packets the viewer never applies: they would move or reshape the camera
     * player, open menus, prompt downloads, leave the world, or change the
     * replay's own clock. By type id, the same on every supported version.
     */
    private static final Set<String> DROPPED = Set.of(
            "player_position", "player_rotation", "player_look_at", "player_abilities", "set_health",
            "set_experience", "set_held_slot", "set_camera", "container_set_content", "container_set_slot",
            "container_set_data", "container_close", "open_screen", "open_book", "open_sign_editor",
            "mount_screen_open", "merchant_offers", "set_cursor_item", "set_player_inventory", "cooldown",
            "player_combat_kill", "player_combat_enter", "player_combat_end", "update_advancements",
            "select_advancements_tab", "award_stats", "recipe_book_add", "recipe_book_remove",
            "recipe_book_settings", "place_ghost_recipe", "commands", "command_suggestions",
            "custom_chat_completions", "ticking_state", "ticking_step", "chunk_batch_start",
            "chunk_batch_finished", "start_configuration", "disconnect", "transfer", "store_cookie",
            "cookie_request", "resource_pack_push", "resource_pack_pop", "show_dialog", "clear_dialog",
            "code_of_conduct", "server_links", "custom_report_details", "delete_chat", "tag_query",
            "debug_sample", "game_test_highlight_pos", "test_instance_block_status", "low_disk_space_warning",
            "block_changed_ack", "keep_alive", "ping", "custom_payload");

    private static Session session;
    private static long openGeneration;
    private static boolean registered;
    private static final AuroraKey.EdgeDetector BACK = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector FORWARD = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector FASTER = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector SLOWER = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector PAUSE = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector SET_IN = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector SET_OUT = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector ADD_MARKER = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector PREVIOUS_MARKER = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector NEXT_MARKER = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector CAMERA = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector TARGET = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector KEYFRAME = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector REMOVE_KEYFRAME = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector HIDE = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector PLAYERS = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector UNDO = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector PREVIOUS_KEY = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector NEXT_KEY = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector REDO = new AuroraKey.EdgeDetector();
    /** Changes Undo can step back through. */
    private static final int UNDO_DEPTH = 50;
    private static final AuroraKey.EdgeDetector ZOOM_IN = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector ZOOM_OUT = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector ROLL_LEFT = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector ROLL_RIGHT = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector LENS_RESET = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector STEP_BACK = new AuroraKey.EdgeDetector();
    private static final AuroraKey.EdgeDetector STEP_FORWARD = new AuroraKey.EdgeDetector();
    // SDL scancodes.
    private static final int KEY_RIGHT = 79, KEY_LEFT = 80, KEY_DOWN = 81, KEY_UP = 82, KEY_ENTER = 40;
    private static final int KEY_I = 12, KEY_O = 18, KEY_M = 16, KEY_LEFT_BRACKET = 47, KEY_RIGHT_BRACKET = 48;
    private static final int KEY_C = 6, KEY_T = 23, KEY_K = 14, KEY_H = 11, KEY_P = 19, KEY_DELETE = 76;
    private static final int KEY_Y = 28, KEY_Z = 29, KEY_X = 27, KEY_R = 21, KEY_MINUS = 45, KEY_EQUALS = 46, KEY_COMMA = 54, KEY_PERIOD = 55;
    /** One game tick of recorded time: the frame-step size. */
    static final long STEP_MS = 50;

    private MemoryViewer() {}

    public static void register() {
        if (registered) return;
        registered = true;
        // The crosshair stays out of exports that record the interface.
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.replaceElement(
                net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.CROSSHAIR,
                com.aurora.client.adapter.NativeGui::exportCrosshair);
        layer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.CHAT, MemoryLayer.CHAT);
        layer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.BOSS_BAR, MemoryLayer.BOSS_BAR);
        layer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.TITLE_AND_SUBTITLE, MemoryLayer.TITLES);
        layer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.SCOREBOARD, MemoryLayer.SCOREBOARD);
        layer(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.OVERLAY_MESSAGE, MemoryLayer.ACTION_BAR);
    }

    private static void layer(net.minecraft.resources.Identifier element, MemoryLayer layer) {
        final java.util.function.BooleanSupplier hidden = () -> MemoryVisuals.hides(layer);
        final net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement[] cache =
                new net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement[2];
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.replaceElement(element, original -> {
            if (cache[0] == original && cache[1] != null) return cache[1];
            var wrapped = com.aurora.client.adapter.NativeGui.hideable(original, hidden);
            cache[0] = original;
            cache[1] = wrapped;
            return wrapped;
        });
    }

    public static boolean watching() { return session != null; }

    static Session session() { return session; }

    /** The viewer's connection; Memory's recorder leaves it alone. */
    public static boolean owns(Connection c) {
        Session s = session;
        return s != null && s.connection == c;
    }

    /** From Memory's settings: watch the newest saved clip, asking first when a world is open. */
    public static void watchLatest(Minecraft mc, Screen parent) {
        MemoryClips.scanLater(mc, scan -> {
            var entries = scan.entries();
            if (NativeUi.screen(mc) != parent) return;
            int protocol = SharedConstants.getCurrentVersion().protocolVersion();
            var latest = entries.stream().filter(e -> e.meta().protocolVersion() == protocol)
                    .max(java.util.Comparator.comparingLong(MemoryClips.Entry::modified));
            if (latest.isPresent()) watchEntry(mc, parent, latest.get());
            else if (scan.incomplete()) MemoryNotices.record(scan.problem() + ". Retry in Memory Library.");
            else MemoryNotices.record(entries.isEmpty() ? "No saved clips yet" : "No clips for this Minecraft version");
        });
    }

    /** Opening a fight from the library follows the player just like watching it from Pulsar. */
    static void watchEntry(Minecraft mc, Screen parent, MemoryClips.Entry entry) {
        watchEntry(mc, parent, entry, 0, null);
    }

    public record Review(MemoryClipFile.Meta expected, Supplier<List<MemoryTimeline.Marker>> cues, boolean highlights) {
        public Review(MemoryClipFile.Meta expected, Supplier<List<MemoryTimeline.Marker>> cues) {
            this(expected, cues, false);
        }
    }

    /** A marker seeks by recorded time. Its optional display offset is -1 until the clip clock is known. */
    record Start(long offsetMs, MemoryCamera.Mode camera, MemoryLibrary.NamedMarker marker, Review review,
                 MemoryProjects.Visit visit) {
        Start(long offsetMs, MemoryCamera.Mode camera, MemoryLibrary.NamedMarker marker, Review review) {
            this(offsetMs, camera, marker, review, null);
        }

        Start(long offsetMs, MemoryCamera.Mode camera, MemoryLibrary.NamedMarker marker) {
            this(offsetMs, camera, marker, null);
        }
    }

    public static void watchReview(Minecraft mc, Screen parent, Path file, long offsetMs, Review review) {
        watch(mc, parent, file, new Start(offsetMs, MemoryCamera.Mode.FOLLOW, null, review));
    }

    static void watchEntry(Minecraft mc, Screen parent, MemoryClips.Entry entry, long offsetMs, MemoryLibrary.NamedMarker marker) {
        var camera = entry.meta().fightId() == null ? MemoryCamera.Mode.FREE : MemoryCamera.Mode.FOLLOW;
        watch(mc, parent, entry.file(), new Start(offsetMs, camera, marker));
    }

    /** Only retain navigation data during playback. The previous screen may own a disconnected world. */
    public interface ReviewSource {
        Destination returnTo(Path file);
    }

    public record Destination(String name, Supplier<Screen> screen) {
        private static final Destination TITLE = new Destination("the title screen", TitleScreen::new);
    }

    /** Plays {@code file}, asking first when a world (other than a clip) is open. */
    public static void watch(Minecraft mc, Screen parent, Path file) {
        watch(mc, parent, file, 0);
    }

    /** As {@link #watch(Minecraft, Screen, Path)}, starting {@code offsetMs} into the clip. */
    public static void watch(Minecraft mc, Screen parent, Path file, long offsetMs) {
        watch(mc, parent, file, offsetMs, MemoryCamera.Mode.FREE);
    }

    /** As {@link #watch(Minecraft, Screen, Path, long)}, starting with the {@code camera} mode. */
    public static void watch(Minecraft mc, Screen parent, Path file, long offsetMs, MemoryCamera.Mode camera) {
        watch(mc, parent, file, new Start(offsetMs, camera, null));
    }

    static void watch(Minecraft mc, Screen parent, Path file, Start start) {
        Destination back = parent instanceof ReviewSource source ? source.returnTo(file) : Destination.TITLE;
        if (mc.level != null && session == null)
            NativeUi.setScreen(mc, new MemoryConfirmScreen(parent, file, start,
                    () -> open(mc, file, start, back, parent)));
        else open(mc, file, start, back, null);
    }

    /** Leaves the current world, if any, and plays {@code file}. */
    public static void open(Minecraft mc, Path file) {
        open(mc, file, 0);
    }

    /** As {@link #open(Minecraft, Path)}, starting {@code offsetMs} into the clip. */
    public static void open(Minecraft mc, Path file, long offsetMs) {
        open(mc, file, offsetMs, MemoryCamera.Mode.FREE);
    }

    /**
     * As {@link #open(Minecraft, Path, long)}, starting with the {@code camera} mode. Camera Path
     * needs keyframes the clip may not have, so it starts as Free Camera.
     */
    public static void open(Minecraft mc, Path file, long offsetMs, MemoryCamera.Mode camera) {
        open(mc, file, new Start(offsetMs, camera, null), Destination.TITLE, null);
    }

    static void openProject(Minecraft mc, MemoryProjects.Visit visit, Destination back) {
        open(mc, visit.cut().source(MemoryClips.directory()),
                new Start(0, MemoryCamera.Mode.FREE, null, null, visit), back, null);
    }

    private static void open(Minecraft mc, Path file, Start start,
                             Destination back, Screen inWorldParent) {
        Screen opening = new MemoryLoadingScreen("Opening clip…");
        if (session != null) stop(mc, opening);
        else NativeUi.setScreen(mc, opening);

        // A missing, unreadable or incompatible file must not cost the player their current world.
        // Do not switch worlds if another screen or a disconnect supersedes this request.
        var world = mc.level;
        long gen = ++openGeneration;
        CompletableFuture.supplyAsync(() -> load(file, start.marker(), start.review(), start.visit()), MemoryRecorder.IO_WORKER).thenAcceptAsync(result -> {
            if (gen != openGeneration) return;
            if (NativeUi.screen(mc) != opening || mc.level != world) {
                if (start.visit() != null) MemoryExportAudio.releaseRetained(mc);
                return;
            }
            Session loaded = result.session();
            if (loaded == null) {
                if (start.visit() != null) MemoryExportAudio.releaseRetained(mc);
                MemoryClips.changed();
                Screen parent = world == null ? back.screen().get() : inWorldParent;
                NativeUi.setScreen(mc, MemoryConfirmScreen.failed(parent, file, result.problem(), world != null,
                        () -> {
                            if (world == null) open(mc, file, start, back, null);
                            else watch(mc, parent, file, start);
                        }));
                return;
            }
            if (world != null) {
                world.disconnect(Component.literal("Watching a Memory clip"));
                mc.disconnect(opening, false);
            }
            loaded.back = back;
            session = loaded;
            if (loaded.visit == null && start.camera() != MemoryCamera.Mode.PATH) loaded.mode = start.camera();
            MemoryTimeline t = loaded.timeline;
            if (loaded.visit != null) {
                boolean editing = loaded.visit.action() == MemoryProjects.Action.EDIT;
                loaded.playback.setPaused(true);
                loaded.restoreControls = editing;
                loaded.beginProject = !editing;
                start(mc, loaded, editing ? t.startMs() + Math.min(t.durationMs(), loaded.visit.cut().position())
                        : loaded.outputRange().inMs());
            } else if (loaded.openHighlights) {
                loaded.playback.setPaused(true);
                loaded.restoreControls = true;
                start(mc, loaded, loaded.reel.range().inMs());
            } else if (start.marker() != null) {
                loaded.playback.setPaused(true);
                loaded.restoreControls = true;
                loaded.openMarker = start.marker();
                start(mc, loaded, start.marker().timeMs());
            } else start(mc, loaded, t.startMs() + Math.clamp(start.offsetMs(), 0, t.durationMs()));
        }, mc);
    }

    private record OpenResult(Session session, String problem) {}

    private static OpenResult load(Path file, MemoryLibrary.NamedMarker marker, Review review, MemoryProjects.Visit visit) {
        try {
            if (visit != null && java.nio.file.Files.isSymbolicLink(file))
                return new OpenResult(null, "Restore the original project clip in Memories.");
            int protocol = SharedConstants.getCurrentVersion().protocolVersion();
            var contents = MemoryClipFile.readForPlayback(file, MAX_STREAM_BYTES, protocol,
                    review == null ? null : review.expected());
            MemoryTimeline timeline = MemoryTimeline.index(contents.stream(), contents.meta().startMs());
            if (visit != null && !visit.cut().matches(contents.meta()))
                return new OpenResult(null, "This project clip has changed. Restore the original recording.");
            var opened = visit == null ? MemoryEditStore.open(file) : MemoryEditStore.detached(file, visit.cut().edits());
            if (marker != null && !marker.available(timeline, opened.edits()))
                return new OpenResult(null, "This marker changed or was removed. Return to Memories and search again.");
            if (review != null) timeline = timeline.withReviewMarkers(review.cues().get());
            Session loaded = new Session(file, contents, timeline, opened);
            if (visit != null) {
                var cut = visit.cut();
                loaded.visit = visit;
                loaded.projectBaseline = cut;
                loaded.mode = MemoryCamera.Mode.valueOf(cut.camera());
                loaded.playback.setPercent(cut.speed());
                loaded.lensFov = cut.fov();
                loaded.lensRoll = cut.roll();
                loaded.targetId = cut.target();
                loaded.reel.restore(cut.scenes(), timeline);
                if (visit.action() != MemoryProjects.Action.EDIT && loaded.outputRange() == null) return new OpenResult(null, "No playable footage in this shot.");
            }
            if (review != null && review.highlights()) {
                loaded.reel.selectAll(timeline.gaps());
                if (loaded.reel.range() == null)
                    return new OpenResult(null, "No confirmed hits are playable in this clip. Choose another recording.");
                loaded.openHighlights = true;
            }
            return new OpenResult(loaded, null);
        } catch (MemoryClipFile.Unavailable unavailable) {
            return new OpenResult(null, unavailable.getMessage());
        } catch (java.nio.file.NoSuchFileException missing) {
            return new OpenResult(null, "The file was moved or deleted. Restore it to the memories folder and try again.");
        } catch (IOException | RuntimeException e) {
            AuroraClient.LOGGER.warn("Memory could not open {}", file, e);
            return new OpenResult(null, "The file could not be read. Check that the clip is complete and try again.");
        }
    }

    /** Returns to a fresh instance of the screen that launched the review. */
    public static void leave(Minecraft mc) {
        Session s = session;
        if (s != null && !s.loading && !MemoryExport.active())
            MemoryClips.PROGRESS.remember(s.file, s.meta, s.positionFromStart(), s.timeline.durationMs());
        Destination back = s == null ? Destination.TITLE : s.back;
        stop(mc, back.screen().get());
    }

    private static void stop(Minecraft mc, Screen next) {
        openGeneration++;
        MemoryExport.cancel();
        Session s = session;
        session = null;
        MemoryNotices.editorStatus(null);
        MemoryViewerHud.clearCache();
        MemoryPathPreview.clearCache();
        if (s != null && mc.level != null) mc.disconnect(next, false);
        else NativeUi.setScreen(mc, next);
    }

    /** The world went away without the viewer asking (a crash screen, another mod). */
    public static void onDisconnect() {
        Session s = session;
        if (s != null && !s.restarting) {
            openGeneration++;
            MemoryExport.cancel();
            session = null;
            MemoryNotices.editorStatus(null);
            MemoryViewerHud.clearCache();
            MemoryPathPreview.clearCache();
        }
    }

    // ---- Starting and seeking ----

    private static void start(Minecraft mc, Session s, long targetMs) {
        targetMs = s.timeline.playableTime(targetMs, true);
        s.keyframe = s.timeline.keyframeFor(targetMs);
        s.next = s.keyframe.beginIndex() + 1;
        s.targetMs = Math.max(targetMs, s.keyframe.endMs());
        s.playback.setPositionMs(s.targetMs);
        s.loading = true;
        s.cameraPlaced = false;
        s.listener = null;
        s.playCodec = null;
        s.recordedPlayerId = Integer.MIN_VALUE;
        s.clocks.clear();
        s.recordedRaining = false;
        s.recordedRain = s.recordedThunder = 0;

        Connection connection = new Connection(PacketFlow.CLIENTBOUND);
        s.connection = connection;
        new EmbeddedChannel(new Sink(), connection);
        GameProfile camera = new GameProfile(s.cameraId, "Memory");
        CommonListenerCookie cookie = com.aurora.client.adapter.NativeGui.viewerCookie(camera);
        connection.setupInboundProtocol(ConfigurationProtocols.CLIENTBOUND, new ClientConfigurationPacketListenerImpl(mc, connection, cookie));

        StreamCodec<ByteBuf, Packet<?>> configuration = codec(ConfigurationProtocols.CLIENTBOUND);
        MemoryRecords.Reader header = new MemoryRecords.Reader(s.header);
        while (header.hasNext()) {
            MemoryRecords.Record r = header.next();
            Packet<?> packet = decode(configuration, r.array(), r.offset(), r.length());
            if (packet != null && !DROPPED.contains(packet.type().id().getPath())) handle(connection.getPacketListener(), packet);
        }
        if (connection.getPacketListener() instanceof ClientPacketListener play) {
            s.listener = play;
            s.playCodec = codec(GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(play.registryAccess())));
        } else {
            AuroraClient.LOGGER.warn("Memory clip {} did not finish its configuration", s.file);
            MemoryNotices.record("Couldn't open the clip");
            leave(mc);
        }
    }

    /** Jumps to {@code ms} into the clip. */
    public static void seekFromStart(Minecraft mc, long ms) {
        Session s = session;
        if (s != null) seek(mc, s.timeline.startMs() + ms);
    }

    /** Height at the bottom of the screen the viewer's bar or controls cover, so toasts sit above them. */
    public static int bottomReserve(Minecraft mc, int screenH) {
        // An export recording the interface hides the bar, so the clip's chat sits where it was recorded.
        if (session == null || MemoryExport.interfaceExport()) return 0;
        Screen screen = NativeUi.screen(mc);
        if (screen == null) return MemoryViewerHud.height(session) + 2 * MemoryViewerHud.PAD;
        int top;
        if (screen instanceof MemoryViewerScreen controls) top = controls.overlayTop();
        else if (screen instanceof MemoryPlayersScreen players) top = players.overlayTop();
        else if (screen instanceof MemoryValueScreen value) top = value.overlayTop();
        else if (screen instanceof MemoryInputScreen editor) top = editor.overlayTop();
        else if (screen instanceof MemoryExportScreen) return 0;
        else return 0;
        // Chat and notices draw in GUI units. Round the occupied fraction up, including partial pixels.
        return screenH - Math.clamp((long) top * screenH / Math.max(1, screen.height), 0, screenH);
    }

    /** Screen tips are extracted before toasts. Convert their top edge back to GUI units. */
    public static int noticeReserve(Minecraft mc, int screenH) {
        if (NativeUi.screen(mc) instanceof MemoryViewerScreen controls) {
            int top = Math.clamp((long) controls.noticeTop() * screenH / Math.max(1, controls.height), 0, screenH);
            if (top >= 32) return screenH - top;
        }
        return bottomReserve(mc, screenH);
    }

    /** One line about the clip being watched, for logs and the acceptance probe. */
    public static String describe(Minecraft mc) {
        Session s = session;
        if (s == null) return "not watching";
        Entity recorded = mc.level == null ? null : mc.level.getEntity(s.recordedPlayerId);
        return "position=" + s.positionFromStart() + "ms duration=" + s.timeline.durationMs() + "ms keyframes="
                + s.timeline.keyframes().size() + " loading=" + s.loading + " paused=" + s.playback.paused()
                + " speed=" + s.playback.speedLabel() + " camera=" + s.mode
                + " gameTime=" + (mc.level == null ? -1 : mc.level.getGameTime())
                + " sky=" + (mc.level == null ? -1 : NativeGame.dayTime(mc.level))
                + " nextTimeKey=" + MemoryVisuals.shownDayTime(s)
                + " entities=" + (mc.level == null ? 0 : mc.level.getEntityCount())
                + " recordedPlayer=" + (recorded == null ? "absent" : recorded.blockPosition().toShortString())
                + " view=" + (mc.getCameraEntity() == null ? "none" : mc.getCameraEntity().position().toString())
                + " camera=" + (mc.player == null ? "none" : mc.player.blockPosition().toShortString()
                + " spectator=" + mc.player.isSpectator());
    }

    /** Jumps to recorded time {@code targetMs}: forward in place, back by restarting at a keyframe. */
    static void seek(Minecraft mc, long targetMs) {
        Session s = session;
        if (s == null || s.loading) return;
        s.playingProject = false;
        s.preview = null;
        seek(mc, s, targetMs);
    }

    private static void seek(Minecraft mc, Session s, long targetMs) {
        long position = s.playback.positionMs();
        long clamped = s.timeline.playableTime(targetMs, targetMs >= position);
        s.timelineView.reveal(clamped - s.timeline.startMs());
        MemoryTimeline.Keyframe target = s.timeline.keyframeFor(clamped);
        if (clamped >= position && (clamped - position <= CATCH_UP_MS || target.beginIndex() < s.next)) {
            // Forward: play the packets in between, a budget's worth per tick.
            s.targetMs = clamped;
            s.playback.setPositionMs(clamped);
            s.loading = true;
            return;
        }
        restart(mc, s, clamped);
    }

    /** Leaves the replay world and starts it again at the keyframe in place by {@code targetMs}. */
    private static void restart(Minecraft mc, Session s, long targetMs) {
        // Backward seeks and cuts rebuild the world. Restore only an already open control strip.
        if (NativeUi.screen(mc) instanceof MemoryViewerScreen) s.restoreControls = true;
        s.restarting = true;
        try {
            mc.disconnect(new MemoryLoadingScreen("Seeking…"), false);
        } finally {
            s.restarting = false;
        }
        start(mc, s, targetMs);
    }

    /**
     * Playback reached a cut (a recording paused there): the world after it
     * is only known from the next keyframe, so restart there, or at the
     * target if a seek was already past it. Returns false at the clip's end.
     */
    private static boolean jumpPastCut(Minecraft mc, Session s, long targetMs) {
        var next = s.timeline.keyframeAfter(s.next);
        if (next != null) {
            MemoryExport.beforeCut();
            restart(mc, s, Math.max(next.endMs(), targetMs));
            return true;
        }
        s.next = s.timeline.size();
        return false;
    }

    /** Pauses or resumes playback (video export). */
    static void setPaused(boolean paused) {
        Session s = session;
        if (s == null || s.playback.paused() == paused) return;
        s.playback.setPaused(paused);
        applyClock(s);
    }

    public static void togglePause() {
        Session s = session;
        if (s == null) return;
        s.playback.setPaused(!s.playback.paused());
        applyClock(s);
    }

    public static void faster() {
        Session s = session;
        if (s == null) return;
        if (!s.playback.faster()) return;
        if (s.playback.keyed()) MemoryNotices.editorStatus("Next speed key: " + stepLabel(s) + " (speed keys play the rest)");
        else applyClock(s);
    }

    public static void slower() {
        Session s = session;
        if (s == null) return;
        if (!s.playback.slower()) return;
        if (s.playback.keyed()) MemoryNotices.editorStatus("Next speed key: " + stepLabel(s) + " (speed keys play the rest)");
        else applyClock(s);
    }

    private static String stepLabel(Session s) {
        double v = s.playback.selectedSpeed();
        return (v == Math.rint(v) ? String.valueOf((int) v) : String.valueOf(v)) + "×";
    }


    // ---- Each tick ----

    public static void tick(Minecraft mc) {
        Session s = session;
        if (s == null || s.listener == null) return;
        if (s.connection.getPacketListener() != s.listener) return;

        if (s.loading) {
            long deadline = System.nanoTime() + LOAD_BUDGET_NANOS;
            // A recording that began as the player joined has an empty first keyframe: the world
            // arrives as ordinary packets just after it. Loading runs on until it has, or a paused
            // start at that keyframe would wait on a world that never comes.
            while (s.next < s.timeline.size() && (s.timeline.due(s.next, s.targetMs) || mc.level == null)
                    && System.nanoTime() < deadline) {
                if (s.timeline.kind(s.next) == MemoryRecordKind.CUT && s.cameraPlaced) {
                    jumpPastCut(mc, s, s.targetMs);
                    return;
                }
                if (s.timeline.time(s.next) > s.targetMs) {
                    s.targetMs = s.timeline.time(s.next);
                    s.playback.setPositionMs(s.targetMs);
                }
                feed(mc, s, s.next++);
            }
            if (s.next >= s.timeline.size() || (!s.timeline.due(s.next, s.targetMs) && mc.level != null)) {
                s.loading = false;
                // Establish the rate at the seek destination before the first frame after a cut.
                s.playback.sampleSpeed(s.edits.active(MemoryTrack.SPEED));
                if (!s.cameraPlaced) ready(mc, s);
                else {
                    applyClock(s);
                    MemoryVisuals.applyTime(s);
                }
                MemoryCamera.place(mc, s, true);
            }
            return;
        }

        if (s.beginProject) {
            Screen open = NativeUi.screen(mc);
            if (open != null && open != s.loadingScreen) {
                s.beginProject = false;
                s.loadingScreen = null;
                MemoryExportAudio.releaseRetained(mc);
                MemoryNotices.record("Reel stopped");
                return;
            }
            if (NativeUi.overlay(mc) != null || open != null) return;
            s.beginProject = false;
            s.loadingScreen = null;
            if (s.visit.action() == MemoryProjects.Action.EXPORT) MemoryExport.startProject(mc, s.visit);
            else {
                s.playingProject = true;
                s.preview = s.outputRange();
                setPaused(false);
            }
            return;
        }
        if (s.restoreControls && NativeUi.overlay(mc) == null) {
            Screen open = NativeUi.screen(mc);
            if (open == null || open != s.loadingScreen || MemoryExport.active()) {
                s.restoreControls = false;
                s.loadingScreen = null;
                if (open == null && !MemoryExport.active()) {
                    boolean marker = s.openMarker != null;
                    NativeUi.setScreen(mc, s.visit != null ? MemoryViewerScreen.projects() : s.openHighlights ? MemoryViewerScreen.onTab("Export")
                            : marker ? MemoryViewerScreen.edit() : new MemoryViewerScreen());
                }
                s.openHighlights = false;
                s.openMarker = null;
            }
        }

        if (s.queue.tick(mc) || session != s || s.loading) return;
        // An export plays the clip through on its own; the keys would change what it records.
        if (!MemoryExport.active() && !s.queue.running()) controls(mc);
        if (s.loading || session != s) return;
        MemoryKeys.tick(s);
        long limit = s.preview == null ? s.timeline.endMs() : s.preview.outMs();
        long position = s.playback.tick(MemoryExport.playbackLimit(limit));
        if (s.reel.range() != null && (s.preview != null || MemoryExport.active()) && !s.playback.paused()) {
            long jump = s.reel.jump(position);
            if (jump >= 0) {
                MemoryExport.beforeCut();
                seek(mc, s, jump);
                return;
            }
        }
        while (s.next < s.timeline.size() && s.timeline.due(s.next, position)) {
            if (s.timeline.kind(s.next) == MemoryRecordKind.CUT) {
                if (jumpPastCut(mc, s, position)) return;
                break;
            }
            feed(mc, s, s.next++);
        }
        MemoryVisuals.applyTime(s);
        if (position >= limit && (s.preview != null || !s.playback.paused())) {
            s.preview = null;
            setPaused(true);
            if (s.playingProject) {
                s.playingProject = false;
                s.visit.advance(mc, s);
                return;
            }
        }
        if (s.placeCamera && placeCamera(mc, s)) s.placeCamera = false;
        MemoryCamera.tick(mc, s);
    }

    private static void controls(Minecraft mc) {
        if (BACK.justPressed(KEY_LEFT)) seek(mc, session.playback.positionMs() - SEEK_STEP_MS);
        if (FORWARD.justPressed(KEY_RIGHT)) seek(mc, session.playback.positionMs() + SEEK_STEP_MS);
        if (FASTER.justPressed(KEY_UP)) faster();
        if (SLOWER.justPressed(KEY_DOWN)) slower();
        if (PAUSE.justPressed(KEY_ENTER)) togglePause();
        if (SET_IN.justPressed(KEY_I)) setIn();
        if (SET_OUT.justPressed(KEY_O)) setOut();
        if (ADD_MARKER.justPressed(KEY_M)) addMarker();
        // Shift with [ or ] jumps between keyframes of any kind instead of markers.
        int previousKey = com.aurora.client.util.KeyCombo.of(KEY_LEFT_BRACKET, com.aurora.client.util.KeyCombo.SHIFT);
        int nextKey = com.aurora.client.util.KeyCombo.of(KEY_RIGHT_BRACKET, com.aurora.client.util.KeyCombo.SHIFT);
        boolean shifted = AuroraKey.isDown(previousKey) || AuroraKey.isDown(nextKey);
        if (PREVIOUS_KEY.justPressed(previousKey)) jumpKey(mc, false);
        if (NEXT_KEY.justPressed(nextKey)) jumpKey(mc, true);
        if (PREVIOUS_MARKER.justPressed(KEY_LEFT_BRACKET) && !shifted) jumpMarker(mc, false);
        if (NEXT_MARKER.justPressed(KEY_RIGHT_BRACKET) && !shifted) jumpMarker(mc, true);
        if (CAMERA.justPressed(KEY_C)) MemoryCamera.cycle(mc);
        if (TARGET.justPressed(KEY_T)) MemoryCamera.pickTarget(mc);
        if (KEYFRAME.justPressed(KEY_K)) MemoryCamera.addKeyframe(mc);
        if (REMOVE_KEYFRAME.justPressed(KEY_DELETE)) MemoryCamera.removeKeyframe();
        if (HIDE.justPressed(KEY_H)) MemoryVisuals.toggleTargetHidden(mc);
        if (ZOOM_IN.justPressed(KEY_MINUS)) MemoryCamera.zoom(mc, -1);
        if (ZOOM_OUT.justPressed(KEY_EQUALS)) MemoryCamera.zoom(mc, 1);
        int undoCombo = com.aurora.client.util.KeyCombo.of(KEY_Z, com.aurora.client.util.KeyCombo.CTRL);
        boolean ctrlZ = AuroraKey.isDown(undoCombo);
        if (UNDO.justPressed(undoCombo)) undo(true);
        if (REDO.justPressed(com.aurora.client.util.KeyCombo.of(KEY_Y, com.aurora.client.util.KeyCombo.CTRL))) undo(false);
        if (ROLL_LEFT.justPressed(KEY_Z) && !ctrlZ) MemoryCamera.tilt(-1);
        if (ROLL_RIGHT.justPressed(KEY_X)) MemoryCamera.tilt(1);
        if (LENS_RESET.justPressed(KEY_R)) MemoryCamera.resetLens();
        // Frame steps, while paused: one tick back (which may reload from a keyframe) or forward.
        if (STEP_BACK.justPressed(KEY_COMMA) && session.playback.paused()) seek(mc, session.playback.positionMs() - STEP_MS);
        if (STEP_FORWARD.justPressed(KEY_PERIOD) && session.playback.paused()) seek(mc, session.playback.positionMs() + STEP_MS);
        if (PLAYERS.justPressed(KEY_P) && NativeUi.screen(mc) == null) {
            NativeUi.setScreen(mc, new MemoryPlayersScreen(new MemoryViewerScreen()));
        }
    }

    // ---- Editing ----

    /** How close counts as "on" a marker when jumping, so a jump never lands where it started. */
    private static final long MARKER_SLACK_MS = 400;

    public static void setIn() {
        Session s = session;
        if (s == null) return;
        s.edits.setIn(s.playback.positionMs());
        editsChanged(s, "In point set at " + MemoryTimelineView.formatPrecise(s.positionFromStart()));
    }

    public static void setOut() {
        Session s = session;
        if (s == null) return;
        s.edits.setOut(s.playback.positionMs());
        editsChanged(s, "Out point set at " + MemoryTimelineView.formatPrecise(s.positionFromStart()));
    }

    public static void clearRange() {
        Session s = session;
        if (s == null) return;
        s.edits.clearRange();
        editsChanged(s, "In and out points cleared");
    }

    public static void addMarker() {
        Session s = session;
        if (s == null) return;
        s.edits.addMarker(s.playback.positionMs(), "Marker");
        editsChanged(s, "Marker added at " + MemoryTimelineView.formatPrecise(s.positionFromStart()));
    }

    /** Moves the in handle on the timeline without clearing an existing out point. */
    static void moveIn(long recordedMs) {
        Session s = session;
        if (s == null) return;
        long clamped = Math.max(s.timeline.startMs(), Math.min(s.timeline.endMs(), recordedMs));
        s.edits.moveIn(clamped, STEP_MS);
        editsChanged(s, "In point moved to " + MemoryTimelineView.formatPrecise(s.edits.inMs - s.timeline.startMs()));
    }

    /** Moves the out handle on the timeline without clearing an existing in point. */
    static void moveOut(long recordedMs) {
        Session s = session;
        if (s == null) return;
        long clamped = Math.max(s.timeline.startMs(), Math.min(s.timeline.endMs(), recordedMs));
        s.edits.moveOut(clamped, STEP_MS);
        editsChanged(s, "Out point moved to " + MemoryTimelineView.formatPrecise(s.edits.outMs - s.timeline.startMs()));
    }

    /** Moves viewer-added marker {@code index} to {@code recordedMs} and re-sorts. */
    static void moveMarker(int index, long recordedMs) {
        Session s = session;
        if (s == null) return;
        long clamped = Math.max(s.timeline.startMs(), Math.min(s.timeline.endMs(), recordedMs));
        if (s.edits.moveMarker(index, clamped) >= 0) {
            editsChanged(s, "Marker moved to " + MemoryTimelineView.formatPrecise(clamped - s.timeline.startMs()));
        }
    }

    /** Removes viewer-added marker {@code index}. */
    static void removeMarker(int index) {
        Session s = session;
        if (s == null) return;
        if (s.edits.removeMarker(index)) {
            editsChanged(s, "Marker removed");
        }
    }

    public static void jumpMarker(Minecraft mc, boolean forward) {
        Session s = session;
        if (s == null) return;
        long here = s.playback.positionMs();
        long slack = s.playback.paused() ? 0 : MARKER_SLACK_MS;
        long to = forward ? MemoryEdits.next(s.markerTimes, here, slack)
                : MemoryEdits.previous(s.markerTimes, here, slack);
        if (to < 0) MemoryNotices.editorStatus(forward ? "No marker after this" : "No marker before this");
        else seek(mc, to);
    }

    /** Jumps to the previous or next keyframe of any kind: camera, speed or time (Shift+[ and Shift+]). */
    public static void jumpKey(Minecraft mc, boolean forward) {
        Session s = session;
        if (s == null) return;
        long to = s.edits.jumpTarget(List.of(), s.playback.positionMs(), MARKER_SLACK_MS, forward);
        if (to < 0) MemoryNotices.editorStatus(forward ? "No keyframe after this" : "No keyframe before this");
        else seek(mc, to);
    }

    /** Jumps to the previous or next marker or keyframe of any kind (the controls' Previous and Next). */
    public static void jumpMoment(Minecraft mc, boolean forward) {
        Session s = session;
        if (s == null) return;
        long to = s.edits.jumpTarget(s.markerTimes, s.playback.positionMs(), s.playback.paused() ? 0 : MARKER_SLACK_MS, forward);
        if (to < 0) MemoryNotices.editorStatus(forward ? "No marker or keyframe after this" : "No marker or keyframe before this");
        else seek(mc, to);
    }

    /** Whether Save Range has a range to save. */
    public static boolean hasRange() {
        Session s = session;
        return s != null && (s.edits.inMs >= 0 || s.edits.outMs >= 0);
    }

    /** Plays the selection once. World rebuilds at recording cuts keep the bound, manual seeks clear it. */
    static void previewRange(Minecraft mc) {
        Session s = session;
        if (s == null || s.loading || MemoryExport.active()) return;
        if (s.preview != null) {
            s.playingProject = false;
            s.preview = null;
            setPaused(true);
            return;
        }
        var range = s.outputRange();
        if (range == null) {
            MemoryNotices.editorStatus("Select a range with recorded footage");
            return;
        }
        MemoryNotices.editorStatus(null);
        s.preview = range;
        s.playback.setPaused(false);
        seek(mc, s, range.inMs());
    }

    /** Saves the in-to-out range (either end defaulting to the clip's) as a new clip, off the client thread. */
    public static void saveRange() {
        Session s = session;
        if (s == null || !hasRange()) {
            MemoryNotices.editorStatus("Set an in or out point first (I and O)");
            return;
        }
        var range = s.timeline.range(s.edits.inMs, s.edits.outMs);
        if (range == null) {
            MemoryNotices.editorStatus("Select a range with recorded footage");
            return;
        }
        var saving = s.savingRange;
        if (!saving.compareAndSet(false, true)) return;
        long in = range.inMs(), out = range.outMs();
        String name = s.file.getFileName().toString();
        String base = name.substring(0, name.length() - MemoryClipFile.EXTENSION.length()) + " trimmed";
        MemoryNotices.editorStatus(null);
        long footage = s.timeline.footageMs(in, out);
        String snapshot = s.editsJson;
        // Keep only the immutable playback inputs on the worker, never the replay world or listener.
        var timeline = s.timeline;
        var meta = s.meta;
        byte[] header = s.header;
        MemoryThumbnails.CaptureHandle thumbnail = MemoryThumbnails.requestCapture(false);
        int limit = com.aurora.client.config.AuroraConfig.get().memoryStorageGiB;
        MemoryRecorder.IO_WORKER.execute(() -> {
            Path trimmed = null;
            try {
                if (!MemoryStorage.canStart(MemoryClips.directory(), limit)) {
                    MemoryNotices.record("Check free space and the Memory storage budget");
                    return;
                }
                trimmed = MemoryClipFile.trim(meta, header, timeline, range, MemoryClips.directory(), base,
                        MemoryEdits.fromJson(snapshot));
                MemoryClips.changed();
                AuroraClient.LOGGER.info("Memory saved a trimmed clip to {}", trimmed);
                MemoryNotices.record("Saved " + MemoryTimelineView.formatPrecise(footage) + " as a new clip");
            } catch (IOException | RuntimeException e) {
                AuroraClient.LOGGER.warn("Memory could not save a trimmed clip", e);
                MemoryNotices.record("Couldn't save the range");
            } finally {
                saving.set(false);
                Path output = trimmed;
                MemoryRecorder.WORKER.execute(() -> thumbnail.bindOrDiscard(output));
            }
        });
    }

    /** Something in the clip's edits changed: tell the player, refresh the markers, save beside the clip. */
    static void editsChanged(Session s, String notice) {
        String now = s.edits.toJson();
        if (now.equals(s.editsJson)) {
            MemoryNotices.editorStatus(notice);
            return;
        }
        s.undo.push(s.editsJson);
        s.redo.clear();
        s.editsJson = now;
        // Keep the normal 50-step history without holding hundreds of MiB for a large imported path.
        long chars = 0;
        for (String state : s.undo) chars += state.length();
        while (s.undo.size() > UNDO_DEPTH || (s.undo.size() > 1 && chars > 8 * 1024 * 1024))
            chars -= s.undo.removeLast().length();
        saveEdits(s, notice);
    }

    /** Steps the clip's edits back one change (Ctrl+Z), or forward again after an undo (Ctrl+Y). */
    public static void undo(boolean back) {
        Session s = session;
        if (s == null) return;
        java.util.ArrayDeque<String> from = back ? s.undo : s.redo;
        if (from.isEmpty()) {
            MemoryNotices.editorStatus(back ? "Nothing to undo" : "Nothing to redo");
            return;
        }
        (back ? s.redo : s.undo).push(s.editsJson);
        s.editsJson = from.pop();
        s.edits = MemoryEdits.fromJson(s.editsJson);
        MemoryVisuals.apply(s);
        saveEdits(s, back ? "Undone" : "Redone");
    }

    /** Refreshes what depends on the edits and writes them beside the clip. */
    private static void saveEdits(Session s, String notice) {
        if (s.preview != null && !s.preview.equals(s.outputRange())) {
            s.playingProject = false;
            s.preview = null;
            setPaused(true);
        }
        MemoryNotices.editorStatus(notice);
        s.markerTimes = s.edits.allMarkerTimes(s.timeline.markers());
        s.syncHiddenEntities();
        // Fewer than two active keys leave no path to fly.
        if (s.mode == MemoryCamera.Mode.PATH && !MemoryCamera.pathReady(s)) s.mode = MemoryCamera.Mode.FREE;
        writeEdits(s, false);
    }

    static void writeEdits(Session s, boolean backup) {
        if (s.visit != null) {
            s.playingProject = false;
            return;
        }
        Path file = s.file;
        String snapshot = s.edits.isEmpty() ? null : s.editsJson;
        java.util.function.Consumer<Exception> failed = e -> {
            AuroraClient.LOGGER.warn("Memory could not save edits for {}", file, e);
            MemoryNotices.record("Edits not saved. Retry in the clip controls.");
        };
        if (backup) s.editStore.saveWithBackup(snapshot, MemoryRecorder.IO_WORKER, failed);
        else s.editStore.save(snapshot, MemoryRecorder.IO_WORKER, failed);
    }

    /** The world is in place: put the camera where the recorded player is and start the clock. */
    private static void ready(Minecraft mc, Session s) {
        handle(s.listener, new ClientboundGameEventPacket(ClientboundGameEventPacket.LEVEL_CHUNKS_LOAD_START, 0));
        becomeSpectator(mc, s);
        s.placeCamera = !placeCamera(mc, s);
        s.cameraPlaced = true;
        if (s.restoreControls || s.beginProject) s.loadingScreen = NativeUi.screen(mc);
        applyClock(s);
        MemoryVisuals.apply(s);
    }

    /** Moves the camera to the recorded player, if they are in the world yet. */
    private static boolean placeCamera(Minecraft mc, Session s) {
        LocalPlayer camera = mc.player;
        Entity recorded = mc.level == null ? null : mc.level.getEntity(s.recordedPlayerId);
        if (camera == null || recorded == null) return false;
        // Behind and above them, looking their way: from their own eyes the camera would sit inside their head.
        var pose = MemoryCamera.opening(mc, recorded);
        camera.snapTo(pose.x(), pose.y() - camera.getEyeHeight(), pose.z(), pose.yaw(), pose.pitch());
        return true;
    }

    /** Applies a packet the viewer made itself (an override, the camera's spectator entry). */
    static void handleLocal(Session s, Packet<?> packet) {
        if (s.listener != null) handle(s.listener, packet);
    }

    /** The replay world's tick rate and freeze, and a camera that flies at its usual pace in slow motion. */
    static void applyClock(Session s) {
        if (s.listener == null || s.loading) return;
        handle(s.listener, new ClientboundTickingStatePacket(s.playback.tickRate(), s.playback.paused()));
        LocalPlayer camera = Minecraft.getInstance().player;
        if (camera != null) camera.getAbilities().setFlyingSpeed(BASE_FLY_SPEED * s.playback.flySpeedScale());
    }

    /** A spectator nobody else sees: its tab-list entry makes the game treat it as one (no collisions). */
    private static void becomeSpectator(Minecraft mc, Session s) {
        if (mc.gameMode == null || mc.player == null) return;
        ClientboundPlayerInfoUpdatePacket info = new ClientboundPlayerInfoUpdatePacket(
                EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER, ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE),
                List.of());
        if ((Object) info instanceof PlayerInfoUpdatePacketAccessor accessor) {
            accessor.aurora$setEntries(List.of(new ClientboundPlayerInfoUpdatePacket.Entry(s.cameraId, mc.player.getGameProfile(),
                    false, 0, GameType.SPECTATOR, null, true, 0, null)));
            handle(s.listener, info);
        }
        mc.gameMode.setLocalMode(GameType.SPECTATOR);
        applyClock(s);
    }

    // ---- Packets ----

    private static void feed(Minecraft mc, Session s, int i) {
        if (!s.timeline.applies(i, s.keyframe)) return;
        Packet<?> packet = decode(s.playCodec, s.timeline.array(), s.timeline.offset(i), s.timeline.length(i));
        if (packet == null || DROPPED.contains(packet.type().id().getPath())) return;
        if (packet instanceof ClientboundGameEventPacket event && dropEvent(event)) return;
        if (packet instanceof ClientboundLoginPacket login) {
            s.recordedPlayerId = login.playerId();
            packet = MemoryNative.viewerLogin(login, CAMERA_ID);
        } else if (packet instanceof ClientboundPlayerChatPacket chat) {
            // Signed chat cannot be checked offline; show it as the plain line it read as.
            packet = new ClientboundSystemChatPacket(chat.chatType().decorate(Component.literal(chat.body().content())), false);
        }
        if (!MemoryVisuals.pass(s, packet)) return;
        handle(s.listener, packet);
        if (s.cameraPlaced && (packet instanceof ClientboundRespawnPacket || packet instanceof ClientboundLoginPacket)) {
            // A new dimension makes a new camera player, in the recorded game mode.
            becomeSpectator(mc, s);
            s.placeCamera = true;
        }
    }

    private static boolean dropEvent(ClientboundGameEventPacket event) {
        ClientboundGameEventPacket.Type type = event.getEvent();
        return type == ClientboundGameEventPacket.CHANGE_GAME_MODE
                || type == ClientboundGameEventPacket.WIN_GAME
                || type == ClientboundGameEventPacket.DEMO_EVENT;
    }

    @SuppressWarnings("unchecked")
    private static <T extends PacketListener> void handle(PacketListener listener, Packet<?> packet) {
        try {
            ((Packet<T>) packet).handle((T) listener);
        } catch (RuntimeException e) {
            AuroraClient.LOGGER.debug("Memory skipped a {} the client would not apply", packet.type(), e);
        }
    }

    private static Packet<?> decode(StreamCodec<ByteBuf, Packet<?>> codec, byte[] array, int offset, int length) {
        if (length == 0) return null;
        try {
            return codec.decode(Unpooled.wrappedBuffer(array, offset, length));
        } catch (RuntimeException e) {
            AuroraClient.LOGGER.debug("Memory skipped a record it could not read", e);
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static StreamCodec<ByteBuf, Packet<?>> codec(ProtocolInfo<?> info) {
        return (StreamCodec<ByteBuf, Packet<?>>) (Object) info.codec();
    }

    /** Drops everything the client writes: a clip has no server to answer. */
    private static final class Sink extends ChannelOutboundHandlerAdapter {
        @Override
        public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
            ReferenceCountUtil.release(msg);
            promise.trySuccess();
        }
    }

    /** One clip being watched. */
    static final class Session {
        MemoryProjects.Visit visit;
        boolean beginProject, playingProject;
        MemoryProject.Cut projectBaseline;
        Destination back = Destination.TITLE;
        final Path file;
        final MemoryClipFile.Meta meta;
        final byte[] header;
        final MemoryTimeline timeline;
        final MemoryPlayback playback = new MemoryPlayback();
        /** The clip's recorded microphone and voice chat. */
        final MemoryVoiceTracks voice;
        final MemoryExportQueue queue = new MemoryExportQueue(this);
        /** The camera's own profile id, so the recorded player (the same account) can spawn too. */
        final UUID cameraId = UUID.randomUUID();
        Connection connection;
        ClientPacketListener listener;
        StreamCodec<ByteBuf, Packet<?>> playCodec;
        MemoryTimeline.Keyframe keyframe;
        int next;
        long targetMs;
        int recordedPlayerId;
        boolean loading;
        boolean cameraPlaced;
        boolean placeCamera;
        boolean restarting;
        boolean restoreControls;
        boolean openHighlights;
        MemoryTimeline.Range preview;
        final HighlightReel reel;
        final List<MemoryTimeline.Marker> attacks;
        int presetSlot = 1;
        boolean showStats = true;

        MemoryTimeline.Range outputRange() {
            return reel.range() != null ? reel.range() : timeline.range(edits.inMs, edits.outMs);
        }

        List<MemoryTimeline.Gap> outputGaps() {
            return reel.range() != null ? reel.skips() : timeline.gaps();
        }

        String reviewAt(long now) {
            int lo = 0, hi = attacks.size();
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (attacks.get(mid).timeMs() <= now) lo = mid + 1;
                else hi = mid;
            }
            if (lo == 0) return "";
            var last = attacks.get(lo - 1);
            return now - last.timeMs() <= 1800 ? last.label() : "";
        }
        final java.util.concurrent.atomic.AtomicBoolean savingRange = new java.util.concurrent.atomic.AtomicBoolean();
        MemoryLibrary.NamedMarker openMarker;
        Screen loadingScreen;
        MemoryCamera.Mode mode = MemoryCamera.Mode.FREE;
        /** Recorded time the Camera Path last placed the camera at, or -1; a cut since then snaps it. */
        long pathMs = -1;
        /** The entity Follow, Orbit and Their View look at; MIN_VALUE for the recorded player. */
        int targetId = Integer.MIN_VALUE;
        MemoryCameraPath.Interpolation interpolation = MemoryCameraPath.Interpolation.SMOOTH;
        /** The lens set by hand for Free, Follow and Orbit: field of view (0 = the game's) and roll in degrees. */
        float lensFov;
        float lensRoll;
        Long skyPreview;
        /** The field of view being tried out in its key's screen, or 0. */
        float fovPreview;
        final MemoryWorldClocks clocks = new MemoryWorldClocks();
        /** The newest recorded weather, for turning an override off again. */
        boolean recordedRaining;
        float recordedRain;
        float recordedThunder;
        /** Replaced whole by Undo and Redo. */
        final MemoryEditStore editStore;
        MemoryEdits edits;
        /** The edits as last saved, and the states before (undo) and after (redo) it, newest first. */
        String editsJson;
        final java.util.ArrayDeque<String> undo = new java.util.ArrayDeque<>();
        /** The keys picked on the timeline. An edit made anywhere else can renumber keys, so it drops them. */
        private final java.util.LinkedHashSet<MemoryEdits.KeyRef> selection = new java.util.LinkedHashSet<>();
        private String selectionEdits;
        int selectionVersion;

        java.util.Set<MemoryEdits.KeyRef> selection() {
            if (selectionEdits != editsJson && !selection.isEmpty()) select(List.of());
            return selection;
        }

        void select(java.util.Collection<MemoryEdits.KeyRef> keys) {
            var next = List.copyOf(keys);
            selection.clear();
            selection.addAll(next);
            selectionEdits = editsJson;
            selectionVersion++;
        }

        final java.util.ArrayDeque<String> redo = new java.util.ArrayDeque<>();
        /** Recorded and added marker times, in order; rebuilt when a marker is added. */
        List<Long> markerTimes;
        private long labelTime = -1;
        private String labelEdits, pausedLabel;

        String pausedMarker() {
            if (loading || !playback.paused()) return "";
            long at = playback.positionMs();
            if (labelTime != at || labelEdits != editsJson) {
                pausedLabel = edits.markerLabelAt(timeline.markers(), at);
                labelTime = at;
                labelEdits = editsJson;
            }
            return pausedLabel;
        }

        /** Unboxed O(1) lookup mirror of {@code edits.hiddenEntities} for per-frame entity rendering. */
        final it.unimi.dsi.fastutil.ints.IntOpenHashSet hiddenEntityIds = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
        /** Editor timeline zoom and pan state, preserved while this clip stays open. */
        final MemoryTimelineView timelineView;

        Session(Path file, MemoryClipFile.Contents contents, MemoryTimeline timeline, MemoryEditStore.Opened opened) {
            this.file = file;
            this.meta = contents.meta();
            this.header = contents.header();
            this.timeline = timeline;
            voice = MemoryVoiceTracks.index(timeline);
            reel = new HighlightReel(timeline);
            attacks = timeline.markers().stream().filter(m -> m.cue() != MemoryTimeline.Cue.RECORDED).toList();
            this.editStore = opened.store();
            this.edits = opened.edits();
            this.editsJson = edits.toJson();
            this.markerTimes = edits.allMarkerTimes(timeline.markers());
            this.timelineView = new MemoryTimelineView(timeline.durationMs());
            syncHiddenEntities();
        }

        /** The layers left out of the picture, as {@link MemoryLayer} bits. */
        int hiddenLayers;

        void syncHiddenEntities() {
            hiddenLayers = MemoryLayer.mask(edits.hiddenLayers);
            hiddenEntityIds.clear();
            for (int i = 0; i < edits.hiddenEntities.size(); i++) {
                hiddenEntityIds.add(edits.hiddenEntities.get(i).intValue());
            }
        }

        /** Puts back the edits, camera and speed of {@code cut}, a snapshot of this same clip. Nothing is saved. */
        void show(MemoryProject.Cut cut) {
            edits = MemoryEdits.fromJson(cut.edits());
            editsJson = edits.toJson();
            mode = MemoryCamera.Mode.valueOf(cut.camera());
            playback.setPercent(cut.speed());
            lensFov = cut.fov();
            lensRoll = cut.roll();
            targetId = cut.target();
            reel.restore(cut.scenes(), timeline);
            markerTimes = edits.allMarkerTimes(timeline.markers());
            syncHiddenEntities();
            MemoryVisuals.apply(this);
        }

        long positionFromStart() { return playback.positionMs() - timeline.startMs(); }

        /** {@code recordedMs} as a fraction of the timeline, clamped. */
        float fraction(long recordedMs) {
            long duration = timeline.durationMs();
            if (duration <= 0) return 1f;
            return Math.max(0f, Math.min(1f, (float) (recordedMs - timeline.startMs()) / duration));
        }
    }
}
