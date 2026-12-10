package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

/** Saving clips to {@code <game dir>/memories/} (ADR 0012). */
public final class MemoryClips {
    private MemoryClips() {}

    public static Path directory() {
        return FabricLoader.getInstance().getGameDir().resolve("memories");
    }

    /** The most recently saved clip, or null. */
    public static Path latest() {
        try (var files = java.nio.file.Files.list(directory())) {
            return files.filter(p -> p.getFileName().toString().endsWith(MemoryClipFile.EXTENSION))
                    .max(java.util.Comparator.comparingLong(p -> p.toFile().lastModified())).orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    /** Writes {@code clip} off the client thread and reports the result in a toast. */
    public static void save(Minecraft client, MemoryBuffer.Clip clip) {
        ServerData server = client.getCurrentServer();
        boolean multiplayer = server != null && !client.isLocalServer();
        // Streamer Mode keeps the address out of the file as well as off the screen.
        String address = multiplayer && !AuroraConfig.get().streamerModeEnabled ? server.ip : null;
        MemoryClipFile.Meta meta = new MemoryClipFile.Meta(
                SharedConstants.getCurrentVersion().name(), SharedConstants.getCurrentVersion().protocolVersion(),
                Instant.now(), clip.durationMs(), multiplayer, address);
        ProtocolInfo<?> configuration = MemoryRecorder.configurationProtocol();
        ProtocolInfo<?> play = MemoryRecorder.playProtocol();
        MemoryRecorder.WORKER.execute(() -> {
            try {
                Path file = MemoryClipFile.write(directory(), clip, meta);
                AuroraClient.LOGGER.info("Memory saved a {} clip to {}", MemoryNotices.duration(clip.durationMs()), file);
                MemoryNotices.record("Clip saved (" + MemoryNotices.duration(clip.durationMs()) + ")");
                if (MemoryRecorder.VERIFY) verify(file, configuration, play);
            } catch (IOException | RuntimeException e) {
                AuroraClient.LOGGER.warn("Memory could not save a clip", e);
                MemoryNotices.record("Couldn't save the clip");
            }
        });
    }

    /** Verify mode: reads a saved clip back with the session's codecs and logs what it holds. */
    private static void verify(Path file, ProtocolInfo<?> configuration, ProtocolInfo<?> play) throws IOException {
        MemoryClipFile.Contents contents = MemoryClipFile.read(file);
        Map<String, Integer> counts = new TreeMap<>();
        int unreadable = read(contents.header(), configuration, counts, "config ")
                + read(contents.stream(), play, counts, "");
        MemoryRecords.Reader reader = new MemoryRecords.Reader(contents.stream());
        MemoryRecords.Record first = reader.hasNext() ? reader.next() : null;
        boolean startsAtKeyframe = first != null && first.kind() == MemoryRecordKind.KEYFRAME_BEGIN;
        AuroraClient.LOGGER.info("Memory verify: {} starts at a keyframe: {}, unreadable records: {}, records failing at capture: {}",
                file.getFileName(), startsAtKeyframe, unreadable, MemoryRecorder.verifyFailures());
        counts.forEach((type, n) -> AuroraClient.LOGGER.info("Memory verify:   {} x{}", type, n));
    }

    private static int read(byte[] records, ProtocolInfo<?> info, Map<String, Integer> counts, String prefix) {
        int unreadable = 0;
        MemoryRecords.Reader reader = new MemoryRecords.Reader(records);
        while (reader.hasNext()) {
            MemoryRecords.Record record = reader.next();
            String kind = MemoryRecordKind.name(record.kind());
            if (record.length() == 0) {
                counts.merge(prefix + kind, 1, Integer::sum);
                continue;
            }
            ByteBuf buf = Unpooled.wrappedBuffer(record.array(), record.offset(), record.length());
            try {
                Packet<?> packet = MemoryRecorder.codecOf(info).decode(buf);
                counts.merge(prefix + kind + " " + packet.type(), 1, Integer::sum);
            } catch (RuntimeException e) {
                unreadable++;
            }
        }
        return unreadable;
    }
}
