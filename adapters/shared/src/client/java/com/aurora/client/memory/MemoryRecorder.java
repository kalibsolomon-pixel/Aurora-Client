package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.network.protocol.game.ClientboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.network.protocol.game.ClientboundSetDefaultSpawnPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSetSimulationDistancePacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.world.scores.PlayerTeam;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Records the client connection's packets into the Memory buffer (ADR 0012).
 *
 * <p>A packet the client queues for its own thread is recorded when that
 * thread handles it; the few it handles on arrival are recorded then. So
 * the stream is in the order the client applied it, and a keyframe built on
 * the client thread sits exactly between the packets before and after it.
 * Each packet is written with the connection's own codec. Nothing here
 * sends, cancels, changes or delays a packet.
 *
 * <p>A session starts with the configuration phase; a capture that missed
 * it (Memory turned on mid-session) waits for the next world.
 */
public final class MemoryRecorder {
    /**
     * Segment compression and streaming full recordings, single-threaded FIFO so recording file
     * creation, segments, and finalization remain strictly ordered. Runs just below normal priority
     * so segment compression never starves behind disk scans or clips.
     */
    static final ExecutorService WORKER = createWorker("Aurora-Memory-Compress", Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
    /** Independent background I/O worker for library scans, clip writes, thumbnails, and recovery. */
    static final ExecutorService IO_WORKER = createWorker("Aurora-Memory-IO", Thread.MIN_PRIORITY);

    static ExecutorService createWorker(String name, int priority) {
        ThreadPoolExecutor exec = new ThreadPoolExecutor(1, 1, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            t.setPriority(priority);
            return t;
        });
        exec.allowCoreThreadTimeOut(true);
        return exec;
    }
    static final MemoryBuffer BUFFER = new MemoryBuffer(WORKER);

    /** {@code -Daurora.memory.verify=true}: decode every record again and log any that do not read back. */
    static final boolean VERIFY = Boolean.getBoolean("aurora.memory.verify");

    private static final byte[] EMPTY = new byte[0];
    private static final int SCRATCH_KEEP = 2 << 20;
    private static final ThreadLocal<ByteBuf> SCRATCH = ThreadLocal.withInitial(() -> Unpooled.buffer(256 * 1024));
    /** Per network thread: 0 outside a client read, 1 inside one, 2 once the packet was queued. */
    private static final ThreadLocal<int[]> READ = ThreadLocal.withInitial(() -> new int[1]);

    private static final Map<ConnectionProtocol, ProtocolInfo<?>> PROTOCOLS = new ConcurrentHashMap<>();
    /** The newest copy of each piece of world state a keyframe repeats, by key; guarded by itself. */
    private static final Map<String, byte[]> RETAINED = new LinkedHashMap<>();
    /** Guarded by RETAINED. A routine time packet carries no sky updates. */
    private static final MemoryWorldClocks CLOCKS = new MemoryWorldClocks();
    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();
    private static final AtomicLong VERIFY_FAILURES = new AtomicLong();
    private static final AtomicLong SESSION_GEN = new AtomicLong();
    // A protocol switch can arrive on a network thread. Replace the cache instead
    // of clearing an instance that may still be encoding on the client thread.
    private static volatile MemoryTeamCache teamCache = new MemoryTeamCache();

    private static volatile Connection connection;
    private static volatile boolean capturing;
    private static volatile boolean playing;
    private static volatile boolean awaitingProfile;

    public static boolean awaitingProfile() { return awaitingProfile; }

    /** A cancelled handshake has no PLAY disconnect. Proxies may reuse a live connection. */
    public static void abortConfiguration(Connection c) {
        if (c != connection) return;
        MemoryRecording.onSessionEnd();
        stop();
    }

    public static void profileReady(net.minecraft.client.Minecraft mc, boolean ready) {
        if (!awaitingProfile) return;
        awaitingProfile = false;
        if (!ready || !com.aurora.client.config.AuroraConfig.get().memoryEnabled) {
            MemoryRecording.onSessionEnd();
            stop();
        } else if (playing()) MemoryRecording.onPlayStarted(mc);
    }
    private static volatile long sessionStartNanos;

    private MemoryRecorder() {}

    /** Monotonic session counter incremented on every server switch, stop, or disconnect. */
    public static long sessionGeneration() { return SESSION_GEN.get(); }

    /** Clears world clock cache on dimension changes without dropping login/world packets. */
    static void clearClocks() {
        synchronized (RETAINED) { CLOCKS.clear(); }
    }

    /** A session is being recorded and is in the play phase. */
    public static boolean playing() { return capturing && playing; }

    /** Memory is on but joined this session too late to record it. */
    public static boolean waitingForNextSession() { return !capturing; }

    static long now() { return (System.nanoTime() - sessionStartNanos) / 1_000_000L; }

    /** Keeps the last {@code lengthMs} within {@code maxBytes}; see {@link MemoryBuffer#trim}. */
    public static int trim(long lengthMs, long maxBytes) { return BUFFER.trim(lengthMs, maxBytes); }

    /** The last {@code lengthMs}, from the keyframe before it, or null before the first keyframe. */
    public static MemoryBuffer.Clip clip(long lengthMs) { return BUFFER.clip(lengthMs); }

    /** Stops capturing and frees the buffer, retained packets, protocol codecs and capture state. */
    public static void stop() {
        SESSION_GEN.incrementAndGet();
        teamCache = new MemoryTeamCache();
        awaitingProfile = false;
        capturing = false;
        playing = false;
        connection = null;
        BUFFER.clear();
        synchronized (RETAINED) {
            RETAINED.clear();
            CLOCKS.clear();
        }
        PROTOCOLS.clear();
        MemoryCapture.stopAndClear();
        SCRATCH.remove();
        READ.remove();
    }

    /** The world was left; the buffer stays until the next session so a late clip still has it. */
    public static void onDisconnect() {
        SESSION_GEN.incrementAndGet();
        teamCache = new MemoryTeamCache();
        MemoryRecording.onSessionEnd();
        awaitingProfile = false;
        capturing = false;
        playing = false;
        connection = null;
        synchronized (RETAINED) {
            RETAINED.clear();
            CLOCKS.clear();
        }
        if (!VERIFY) PROTOCOLS.clear();
        MemoryCapture.onDisconnect();
        SCRATCH.remove();
    }

    /** Places a marker in the stream (and so in clips and recordings). */
    public static boolean marker(String label) {
        if (!playing()) return false;
        BUFFER.append(MemoryRecordKind.MARKER, now(), label.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return true;
    }

    /** Adds one {@link MemoryVoice} record as it arrives. Any thread. */
    static void voice(byte[] record) {
        if (playing()) BUFFER.append(MemoryRecordKind.VOICE, now(), record);
    }

    public static void onInboundProtocol(Connection c, ProtocolInfo<?> info) {
        if (c.getReceiving() != PacketFlow.CLIENTBOUND || MemoryViewer.owns(c)) return;
        ConnectionProtocol id = info.id();
        if (id == ConnectionProtocol.CONFIGURATION) {
            // A new session, or a reconfiguration (a proxy moving you between
            // servers): clips never cross one, as the registries may change.
            if (c == connection && playing) MemoryRecording.onSessionSwitch();
            stop();
            PROTOCOLS.put(id, info);
            sessionStartNanos = System.nanoTime();
            connection = c;
            awaitingProfile = true;
            capturing = true;
            MemoryCapture.reset();
        } else if (id == ConnectionProtocol.PLAY && capturing && c == connection) {
            PROTOCOLS.put(id, info);
            BUFFER.trimHeader();
            playing = true;
            // The session start is a keyframe of its own: everything from
            // the login packet on is in the stream.
            long t = now();
            BUFFER.beginKeyframe(t);
            BUFFER.endKeyframe(t);
            MemoryCapture.reset();
        }
    }

    public static void beginRead(Connection c) {
        if (!capturing) return;
        READ.get()[0] = c == connection ? 1 : 0;
    }

    public static void markQueued() {
        if (!capturing) return;
        int[] state = READ.get();
        if (state[0] == 1) state[0] = 2;
    }

    /** A packet the network thread handled itself (it was never queued) is recorded now. */
    public static void endRead(Connection c, Packet<?> packet) {
        if (!capturing) return;
        int[] state = READ.get();
        int was = state[0];
        state[0] = 0;
        if (was == 1 && c == connection) record(c.getPacketListener(), packet);
    }

    /** A queued packet, as the client thread handles it. */
    public static void onHandled(PacketListener listener, Packet<?> packet) {
        Connection c = connection;
        if (capturing && c != null && c.getPacketListener() == listener && listener.flow() == PacketFlow.CLIENTBOUND) {
            record(listener, packet);
        }
    }

    private static void record(PacketListener listener, Packet<?> packet) {
        if (listener == null || ignored(packet)) return;
        if (packet instanceof ClientboundTransferPacket) {
            MemoryRecording.onTransferInitiated();
            return;
        }
        ConnectionProtocol phase = listener.protocol();
        if (phase == ConnectionProtocol.CONFIGURATION) {
            write(MemoryRecordKind.PACKET, phase, packet, true);
        } else if (phase == ConnectionProtocol.PLAY && playing) {
            if (packet instanceof BundlePacket<?> bundle) {
                Iterable<? extends Packet<?>> subs = bundle.subPackets();
                // Skip unknown non-Collection iterables before emitting a bundle marker so
                // single-use subpacket streams are never exhausted ahead of vanilla's handler.
                if (!(subs instanceof java.util.Collection<?>)) return;
                long t = now();
                BUFFER.append(MemoryRecordKind.BUNDLE_BEGIN, t, EMPTY);
                for (Packet<?> sub : subs) {
                    if (sub instanceof ClientboundTransferPacket) {
                        MemoryRecording.onTransferInitiated();
                    } else if (!ignored(sub)) {
                        write(MemoryRecordKind.PACKET, phase, sub, false);
                    }
                }
                BUFFER.append(MemoryRecordKind.BUNDLE_END, now(), EMPTY);
            } else {
                write(MemoryRecordKind.PACKET, phase, packet, false);
            }
        }
    }

    /** Writes a packet Aurora built (a keyframe's state, or the local player) into the stream. */
    static void emit(byte kind, Packet<?> packet) {
        if (playing) write(kind, ConnectionProtocol.PLAY, packet, false);
    }

    static void emitTeam(PlayerTeam team) {
        if (!playing) return;
        write(MemoryRecordKind.STATE, ConnectionProtocol.PLAY,
                ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(team, true), false, team);
    }

    /** Writes the newest copy of each retained packet, for a keyframe. Login first, then respawn. */
    static void emitRetained(net.minecraft.client.multiplayer.ClientLevel level) {
        ClientboundSetTimePacket time;
        List<byte[]> copies;
        synchronized (RETAINED) {
            byte[] login = RETAINED.get("login");
            if (login == null) return;
            copies = new ArrayList<>(RETAINED.size());
            copies.add(login);
            time = CLOCKS.snapshot(level);
            byte[] respawn = RETAINED.get("respawn");
            if (respawn != null) copies.add(respawn);
            for (Map.Entry<String, byte[]> e : RETAINED.entrySet()) {
                if (!e.getKey().equals("login") && !e.getKey().equals("respawn")) copies.add(e.getValue());
            }
        }
        long t = now();
        for (byte[] copy : copies) BUFFER.append(MemoryRecordKind.STATE, t, copy);
        emit(MemoryRecordKind.STATE, time);
    }

    static boolean hasLogin() {
        synchronized (RETAINED) { return RETAINED.containsKey("login"); }
    }

    private static void write(byte kind, ConnectionProtocol phase, Packet<?> packet, boolean header) {
        write(kind, phase, packet, header, null);
    }

    private static void write(byte kind, ConnectionProtocol phase, Packet<?> packet, boolean header, PlayerTeam team) {
        long writeGen = SESSION_GEN.get();
        ProtocolInfo<?> info = PROTOCOLS.get(phase);
        if (info == null) return;
        ByteBuf buf = SCRATCH.get();
        buf.clear();
        try {
            if (team != null && !VERIFY && packet instanceof ClientboundSetPlayerTeamPacket definition) {
                teamCache.encode(team, codec(info), buf, definition);
            } else {
                codec(info).encode(buf, packet);
            }
        } catch (Throwable t) {
            String type = packet.getClass().getName();
            if (FAILED.add(type)) AuroraClient.LOGGER.warn("Memory could not record {}; it is left out of clips", type, t);
            return;
        }
        // Reject stale packets if stop()/onDisconnect() raced with encoding.
        if (SESSION_GEN.get() != writeGen || !capturing || (!header && !playing)) return;
        byte[] array = buf.array();
        int offset = buf.arrayOffset() + buf.readerIndex();
        int length = buf.readableBytes();
        long t = now();
        if (header) BUFFER.appendHeader(kind, t, array, offset, length);
        else BUFFER.append(kind, t, array, offset, length);
        if (!header && kind == MemoryRecordKind.PACKET) retain(packet, array, offset, length);
        if (VERIFY) verify(info, packet, buf);
        if (buf.capacity() > SCRATCH_KEEP) SCRATCH.set(Unpooled.buffer(256 * 1024));
    }

    private static void retain(Packet<?> packet, byte[] array, int offset, int length) {
        if (packet instanceof ClientboundSetTimePacket time) {
            synchronized (RETAINED) { CLOCKS.sync(time); }
            return;
        }
        String key = retainKey(packet);
        if (key == null) return;
        byte[] copy = Arrays.copyOfRange(array, offset, offset + length);
        synchronized (RETAINED) {
            if (key.equals("login")) {
                RETAINED.clear();
                CLOCKS.clear();
            }
            RETAINED.put(key, copy);
        }
    }

    /**
     * World state the server sends once and a keyframe must repeat. Entities,
     * chunks, the tab list and weather are rebuilt from the client instead
     * ({@link MemoryCapture}).
     */
    private static String retainKey(Packet<?> packet) {
        if (packet instanceof ClientboundLoginPacket) return "login";
        if (packet instanceof ClientboundRespawnPacket) return "respawn";
        if (packet instanceof ClientboundSetChunkCacheCenterPacket) return "chunk_center";
        if (packet instanceof ClientboundSetChunkCacheRadiusPacket) return "chunk_radius";
        if (packet instanceof ClientboundSetSimulationDistancePacket) return "simulation_distance";
        if (packet instanceof ClientboundInitializeBorderPacket) return "border";
        if (packet instanceof ClientboundSetDefaultSpawnPositionPacket) return "spawn";
        if (packet instanceof ClientboundChangeDifficultyPacket) return "difficulty";
        if (packet instanceof ClientboundPlayerAbilitiesPacket) return "abilities";
        if (packet instanceof ClientboundSetHealthPacket) return "health";
        if (packet instanceof ClientboundSetExperiencePacket) return "experience";
        return null;
    }

    /** Connection upkeep and mod channels: nothing a replay shows, and nothing it may answer. */
    private static boolean ignored(Packet<?> packet) {
        return packet instanceof ClientboundKeepAlivePacket
                || packet instanceof ClientboundPingPacket
                || packet instanceof ClientboundCustomPayloadPacket;
    }

    @SuppressWarnings("unchecked")
    private static StreamCodec<ByteBuf, Packet<?>> codec(ProtocolInfo<?> info) {
        return (StreamCodec<ByteBuf, Packet<?>>) (Object) info.codec();
    }

    private static void verify(ProtocolInfo<?> info, Packet<?> packet, ByteBuf written) {
        ByteBuf copy = written.duplicate();
        try {
            Packet<?> decoded = codec(info).decode(copy);
            if (copy.isReadable()) throw new IllegalStateException(copy.readableBytes() + " bytes left over");
            if (decoded.getClass() != packet.getClass()) throw new IllegalStateException("read back as " + decoded.getClass().getName());
        } catch (Throwable t) {
            VERIFY_FAILURES.incrementAndGet();
            String type = "verify:" + packet.getClass().getName();
            if (FAILED.add(type)) AuroraClient.LOGGER.warn("Memory verify: {} does not read back", packet.getClass().getName(), t);
        }
    }

    static long verifyFailures() { return VERIFY_FAILURES.get(); }

    /** The decoded play codec, for reading a clip back in verify mode. */
    static ProtocolInfo<?> playProtocol() { return PROTOCOLS.get(ConnectionProtocol.PLAY); }

    static ProtocolInfo<?> configurationProtocol() { return PROTOCOLS.get(ConnectionProtocol.CONFIGURATION); }

    static StreamCodec<ByteBuf, Packet<?>> codecOf(ProtocolInfo<?> info) { return codec(info); }
}
