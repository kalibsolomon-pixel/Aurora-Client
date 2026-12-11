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

/** Clips and recordings in {@code <game dir>/memories/} (ADR 0012): saving, listing, renaming and deleting. */
public final class MemoryClips {
    /** One file in the library. */
    public record Entry(Path file, String name, MemoryClipFile.Meta meta, long bytes, long modified,
                        long editsModified, int markerCount) implements MemoryLibrary.Item {
        public Entry(Path file, String name, MemoryClipFile.Meta meta, long bytes, long modified) {
            this(file, name, meta, bytes, modified, 0L, meta.markers().size());
        }
    }

    /** {@code meta.json} per file, kept while the file is unchanged. */
    private static final Map<Path, Entry> CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.regex.Pattern BAD_NAME = java.util.regex.Pattern.compile("[\\\\/:*?\"<>|]|^\\.|\\.$");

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

    /**
     * Every clip and recording, newest first. Reads each new or changed file's
     * {@code meta.json} only, so call it off the client thread.
     */
    public static java.util.List<Entry> list() {
        java.util.List<Entry> entries = new java.util.ArrayList<>();
        java.util.Set<Path> seen = new java.util.HashSet<>();
        try (var files = java.nio.file.Files.list(directory())) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String fileName = file.getFileName().toString();
                if (!fileName.endsWith(MemoryClipFile.EXTENSION)) continue;
                seen.add(file);
                long modified = file.toFile().lastModified();
                Path editsPath = MemoryEdits.pathFor(file);
                long editsModified = java.nio.file.Files.isRegularFile(editsPath) ? editsPath.toFile().lastModified() : 0L;
                Entry cached = CACHE.get(file);
                if (cached != null && cached.modified() == modified && cached.editsModified() == editsModified) {
                    entries.add(cached);
                    continue;
                }
                try {
                    MemoryClipFile.Meta meta = MemoryClipFile.readMeta(file);
                    int markers = meta.markers().size() + (editsModified != 0L ? MemoryEdits.load(file).markers.size() : 0);
                    Entry entry = new Entry(file, fileName.substring(0, fileName.length() - MemoryClipFile.EXTENSION.length()),
                            meta, java.nio.file.Files.size(file), modified, editsModified, markers);
                    CACHE.put(file, entry);
                    entries.add(entry);
                } catch (IOException | RuntimeException e) {
                    AuroraClient.LOGGER.debug("Memory skipped {} in the library", file, e);
                }
            }
        } catch (IOException e) {
            return java.util.List.of();
        }
        CACHE.keySet().retainAll(seen);
        entries.sort(java.util.Comparator.comparing((Entry e) -> e.meta().recordedAt()).reversed());
        return entries;
    }

    /** Lists the library on Memory's worker and hands the entries to {@code done} on the client thread. */
    public static void listLater(Minecraft mc, java.util.function.Consumer<java.util.List<Entry>> done) {
        java.util.concurrent.CompletableFuture.supplyAsync(MemoryClips::list, MemoryRecorder.WORKER)
                .exceptionally(e -> java.util.List.of())
                .thenAcceptAsync(done, mc);
    }

    /**
     * Renames a clip's file; returns the new path, or null with a reason in a
     * toast when the name cannot be a file name or is taken.
     */
    public static Path rename(Path file, String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty() || trimmed.length() > 120 || BAD_NAME.matcher(trimmed).find()) {
            MemoryNotices.record("That name can't be used for a file");
            return null;
        }
        Path target = file.resolveSibling(trimmed + MemoryClipFile.EXTENSION);
        if (target.equals(file)) return file;
        try {
            Path moved = java.nio.file.Files.move(file, target);
            Path edits = MemoryEdits.pathFor(file);
            if (java.nio.file.Files.exists(edits)) java.nio.file.Files.move(edits, MemoryEdits.pathFor(moved));
            Path thumb = MemoryLibrary.thumbnailPath(file);
            if (java.nio.file.Files.exists(thumb)) {
                java.nio.file.Files.move(thumb, MemoryLibrary.thumbnailPath(moved),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            CACHE.remove(file);
            MemoryThumbnails.invalidate(file);
            MemoryThumbnails.notifyWritten(moved);
            return moved;
        } catch (java.nio.file.FileAlreadyExistsException taken) {
            MemoryNotices.record("A clip with that name already exists");
        } catch (IOException e) {
            AuroraClient.LOGGER.warn("Memory could not rename {}", file, e);
            MemoryNotices.record("Couldn't rename the clip");
        }
        return null;
    }

    public static boolean delete(Path file) {
        try {
            java.nio.file.Files.deleteIfExists(file);
            java.nio.file.Files.deleteIfExists(MemoryEdits.pathFor(file));
            java.nio.file.Files.deleteIfExists(MemoryLibrary.thumbnailPath(file));
            CACHE.remove(file);
            MemoryThumbnails.invalidate(file);
            return true;
        } catch (IOException e) {
            AuroraClient.LOGGER.warn("Memory could not delete {}", file, e);
            MemoryNotices.record("Couldn't delete the clip");
            return false;
        }
    }

    /** What a clip saved now from this session says about itself. */
    static MemoryClipFile.Meta meta(Minecraft client) {
        ServerData server = client.getCurrentServer();
        boolean multiplayer = server != null && !client.isLocalServer();
        // Streamer Mode keeps the address out of the file as well as off the screen.
        String address = multiplayer && !AuroraConfig.get().streamerModeEnabled ? server.ip : null;
        return new MemoryClipFile.Meta(SharedConstants.getCurrentVersion().name(),
                SharedConstants.getCurrentVersion().protocolVersion(), Instant.now(), 0, multiplayer, address);
    }

    /**
     * A clip cut now with everything that describes this moment (its time, thumbnail and the
     * session's codecs), kept to be saved later or released. Its segments stay in memory while held.
     */
    public static final class Held {
        private final MemoryBuffer.Clip clip;
        private final MemoryClipFile.Meta meta;
        private final ProtocolInfo<?> configuration, play;
        private final MemoryThumbnails.CaptureHandle thumbnail;
        /** The last recorded time kept; records after it are left out when saved. */
        private final long untilMs;

        private Held(MemoryBuffer.Clip clip, MemoryClipFile.Meta meta, ProtocolInfo<?> configuration,
                     ProtocolInfo<?> play, MemoryThumbnails.CaptureHandle thumbnail, long untilMs) {
            this.clip = clip;
            this.meta = meta;
            this.configuration = configuration;
            this.play = play;
            this.thumbnail = thumbnail;
            this.untilMs = untilMs;
        }

        public long durationMs() { return Math.max(0, Math.min(clip.endMs(), untilMs) - clip.startMs()); }
    }

    /** Cuts the last {@code lengthMs} now and holds it, or returns null when there is no complete keyframe yet. */
    public static Held hold(Minecraft client, long lengthMs) {
        return hold(client, lengthMs, 0);
    }

    /**
     * As {@link #hold(Minecraft, long)}, ending the clip {@code endEarlyMs} before now: the records
     * after that are left out and its time moves back to match, so it still ends when it says.
     */
    public static Held hold(Minecraft client, long lengthMs, long endEarlyMs) {
        MemoryBuffer.Clip clip = MemoryRecorder.clip(lengthMs);
        if (clip == null) return null;
        long early = Math.max(0, Math.min(endEarlyMs, clip.durationMs()));
        MemoryClipFile.Meta m = meta(client);
        MemoryClipFile.Meta meta = new MemoryClipFile.Meta(m.minecraftVersion(), m.protocolVersion(),
                m.recordedAt().minusMillis(early), m.durationMs(), m.multiplayer(), m.server(), m.kind(), m.part(),
                m.markers(), m.startMs());
        return new Held(clip, meta, MemoryRecorder.configurationProtocol(), MemoryRecorder.playProtocol(),
                MemoryThumbnails.requestCapture(false), early == 0 ? Long.MAX_VALUE : clip.endMs() - early);
    }

    /** Lets go of a held clip that will not be saved. */
    public static void release(Held held) {
        if (held != null) MemoryRecorder.WORKER.execute(held.thumbnail::discard);
    }

    /** Writes {@code clip} off the client thread and reports the result in a toast. */
    public static void save(Minecraft client, MemoryBuffer.Clip clip) {
        save(new Held(clip, meta(client), MemoryRecorder.configurationProtocol(), MemoryRecorder.playProtocol(),
                MemoryThumbnails.requestCapture(false), Long.MAX_VALUE), null);
    }

    /**
     * Writes a held clip off the client thread, named by its time and then {@code suffix} when given
     * (characters a file name cannot hold are dropped), and reports the result in a toast.
     */
    public static void save(Held held, String suffix) {
        MemoryBuffer.Clip clip = held.clip;
        MemoryClipFile.Meta meta = held.meta;
        ProtocolInfo<?> configuration = held.configuration;
        ProtocolInfo<?> play = held.play;
        MemoryThumbnails.CaptureHandle thumbnail = held.thumbnail;
        long untilMs = held.untilMs;
        long durationMs = held.durationMs();
        String extra = suffix == null ? "" : BAD_NAME.matcher(suffix.strip()).replaceAll("");
        String base = MemoryClipFile.baseName(meta) + (extra.isBlank() ? "" : " " + extra);
        MemoryRecorder.WORKER.execute(() -> {
            Path file = null;
            try {
                file = MemoryClipFile.write(directory(), base, clip.header(), clip, meta, untilMs);
                AuroraClient.LOGGER.info("Memory saved a {} clip to {}", MemoryNotices.duration(durationMs), file);
                MemoryNotices.record("Clip saved (" + MemoryNotices.duration(durationMs) + ")");
                if (MemoryRecorder.VERIFY) verify(file, configuration, play);
            } catch (IOException | RuntimeException e) {
                AuroraClient.LOGGER.warn("Memory could not save a clip", e);
                MemoryNotices.record("Couldn't save the clip");
            }
            thumbnail.bindOrDiscard(file);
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
            if (record.length() == 0 || record.kind() == MemoryRecordKind.MARKER) {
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
