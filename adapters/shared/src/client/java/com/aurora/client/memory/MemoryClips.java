package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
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
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Clips and recordings in {@code <game dir>/memories/} (ADR 0012): saving, listing, renaming and deleting. */
public final class MemoryClips {
    /** One file in the library. */
    public record Entry(Path file, String name, MemoryClipFile.Meta meta, long bytes, long modified,
                        long editsModified, int markerCount, List<MemoryLibrary.NamedMarker> namedMarkers,
                        MemoryTitle.Labels labels) implements MemoryLibrary.Item {
        // Parse once on the library worker. A privacy change just selects another label.
        public Entry(Path file, String name, MemoryClipFile.Meta meta, long bytes, long modified,
                     long editsModified, int markerCount, List<MemoryLibrary.NamedMarker> namedMarkers) {
            this(file, name, meta, bytes, modified, editsModified, markerCount, namedMarkers,
                    MemoryTitle.labels(name));
        }

        public Entry(Path file, String name, MemoryClipFile.Meta meta, long bytes, long modified) {
            this(file, name, meta, bytes, modified, 0L, meta.markers().size(), List.of());
        }

        @Override public String displayName() {
            return displayName(com.aurora.client.util.StreamerMode.hideOtherNames());
        }

        @Override public MemoryTitle title() {
            return title(com.aurora.client.util.StreamerMode.hideOtherNames());
        }

        public String displayName(boolean hidden) { return hidden ? labels.maskedName() : name; }
        public MemoryTitle title(boolean hidden) { return hidden ? labels.maskedTitle() : labels.original(); }

        // One row per file. Frame-time widget and glass lookups mustn't walk the entire marker list.
        @Override public int hashCode() { return file.hashCode(); }
    }

    /** {@code meta.json} per file, kept while the file is unchanged. */
    private static final Map<Path, Entry> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    // Published after each completed library change. No polling the filesystem from a dashboard tick.
    private static final java.util.concurrent.atomic.AtomicLong REVISION = new java.util.concurrent.atomic.AtomicLong();
    static final MemoryProgress PROGRESS = new MemoryProgress();

    public static long revision() { return REVISION.get(); }

    /** Both worker writes and failed playback reads invalidate the dashboard's file list. */
    static void changed() { REVISION.incrementAndGet(); }

    private MemoryClips() {}

    public static Path directory() {
        return FabricLoader.getInstance().getGameDir().resolve("memories");
    }

    /** Create the requested folder on the storage worker. Ignore late replies after leaving the screen. */
    static void openFolder(net.minecraft.client.gui.screens.Screen owner, Path folder, Runnable failed) {
        Minecraft mc = Minecraft.getInstance();
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try { return java.nio.file.Files.createDirectories(folder); }
            catch (IOException e) { throw new java.util.concurrent.CompletionException(e); }
        }, MemoryRecorder.IO_WORKER).whenCompleteAsync((path, error) -> {
            if (NativeUi.screen(mc) != owner) return;
            if (error != null) failed.run();
            else NativeUi.openPath(path);
        }, mc);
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

    /** Keep playable entries available even when a sibling file is unreadable. */
    public record Scan(List<Entry> entries, int skipped, boolean failed) {
        public Scan { entries = List.copyOf(entries); }
        public boolean incomplete() { return failed || skipped > 0; }
        public String problem() {
            if (failed) return "Couldn’t read the Memories folder";
            if (skipped == 0) return "";
            return skipped == 1 ? "1 file couldn’t be read" : skipped + " files couldn’t be read";
        }
    }

    /** Reads only metadata and marker sidecars for new or changed files, on the Memory worker. */
    static Scan scan(Path folder) {
        return scan(folder, false);
    }

    private static Scan scan(Path folder, boolean trash) {
        List<Entry> entries = new java.util.ArrayList<>();
        java.util.Set<Path> seen = new java.util.HashSet<>();
        int skipped = 0;
        try (var files = trash ? MemoryStorage.deleted(folder).stream() : java.nio.file.Files.list(folder)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String fileName = file.getFileName().toString();
                if (!fileName.endsWith(MemoryClipFile.EXTENSION)) continue;
                seen.add(file);
                try {
                    var attrs = java.nio.file.Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class);
                    long modified = attrs.lastModifiedTime().toMillis();
                    Path editsPath = MemoryEdits.pathFor(file);
                    long editsModified = java.nio.file.Files.isRegularFile(editsPath)
                            ? java.nio.file.Files.getLastModifiedTime(editsPath).toMillis() : 0L;
                    if (!attrs.isRegularFile()) throw new IOException("Expected a Memory file");
                    Entry cached = trash ? null : CACHE.get(file);
                    if (cached != null && cached.modified() == modified && cached.bytes() == attrs.size()
                            && cached.editsModified() == editsModified) {
                        entries.add(cached);
                        continue;
                    }
                    MemoryClipFile.Meta meta = MemoryClipFile.readMeta(file);
                    MemoryEdits edits = editsModified == 0L ? null : MemoryEdits.load(file);
                    int added = edits == null ? 0 : edits.markers.size();
                    List<MemoryLibrary.NamedMarker> names = edits == null ? List.of() : edits.namedMarkers(meta.markers());
                    Entry entry = new Entry(file, fileName.substring(0, fileName.length() - MemoryClipFile.EXTENSION.length()),
                            meta, attrs.size(), modified, editsModified, meta.markers().size() + added, names);
                    if (!trash) CACHE.put(file, entry);
                    entries.add(entry);
                } catch (IOException | RuntimeException e) {
                    CACHE.remove(file);
                    skipped++;
                    AuroraClient.LOGGER.debug("Memory skipped {} in the library", file, e);
                }
            }
        } catch (java.nio.file.NoSuchFileException empty) {
            // The directory is created by the first save.
        } catch (IOException | java.io.UncheckedIOException | SecurityException e) {
            AuroraClient.LOGGER.warn("Memory could not list the library", e);
            return new Scan(entries, skipped, true);
        }
        if (!trash) CACHE.keySet().retainAll(seen);
        entries.sort(java.util.Comparator.comparing((Entry e) -> e.meta().recordedAt()).reversed());
        return new Scan(entries, skipped, false);
    }

    public static void scanLater(Minecraft mc, java.util.function.Consumer<Scan> done) {
        scanLater(mc, java.util.function.Function.identity(), done);
    }

    static void scanLibrary(Minecraft mc, boolean trash, java.util.function.Consumer<Scan> done) {
        if (!trash) { scanLater(mc, done); return; }
        java.util.concurrent.CompletableFuture.supplyAsync(() -> scan(directory(), true), MemoryRecorder.IO_WORKER)
                .exceptionally(error -> new Scan(List.of(), 0, true)).thenAcceptAsync(done, mc);
    }

    /** Build an immutable lookup on the I/O worker as the scan runs, keeping live compression unblocked. */
    public static <T> void scanLater(Minecraft mc, java.util.function.Function<Scan, T> prepare,
                                    java.util.function.Consumer<T> done) {
        java.util.concurrent.CompletableFuture.supplyAsync(() -> prepare.apply(scan(directory())), MemoryRecorder.IO_WORKER)
                .exceptionally(e -> {
                    AuroraClient.LOGGER.warn("Memory could not prepare the library", e);
                    return prepare.apply(new Scan(List.of(), 0, true));
                })
                .thenAcceptAsync(done, mc);
    }

    /**
     * Renames a clip's file; returns the new path, or null with a reason in a
     * toast when the name cannot be a file name or is taken.
     */
    public static Path rename(Path file, String name) {
        String trimmed = name == null ? "" : name.strip();
        String problem = MemoryLibrary.nameProblem(trimmed);
        if (problem != null) {
            MemoryNotices.record(problem);
            return null;
        }
        Path target = file.resolveSibling(trimmed + MemoryClipFile.EXTENSION);
        if (target.equals(file)) return file;
        try {
            Path moved = MemoryLibrary.moveClip(file, target);
            PROGRESS.renamed(file, moved);
            CACHE.remove(file);
            changed();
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
        return moveToTrash(file) != null;
    }

    static Path moveToTrash(Path file) {
        try {
            var moved = MemoryStorage.trash(file);
            PROGRESS.forget(file);
            CACHE.remove(file);
            changed();
            MemoryThumbnails.invalidate(file);
            return moved;
        } catch (IOException e) {
            AuroraClient.LOGGER.warn("Memory could not delete {}", file, e);
            MemoryNotices.record("Couldn't delete the clip");
            return null;
        }
    }

    static Path restore(Path file, String name) throws IOException {
        var restored = MemoryStorage.restore(directory(), file, name);
        MemoryThumbnails.notifyWritten(restored);
        changed();
        return restored;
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
     * A clip cut now with everything that describes this moment (its time, optional thumbnail and the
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

        public long durationMs() { return Math.max(0, Math.min(clip.endMs(), untilMs) - Math.max(meta.startMs(), clip.playableMs())); }
    }

    /** Hold a fight with its own playback in point, keeping the earlier keyframe for reconstruction. */
    public static Held holdFight(Minecraft client, String fightId, long lengthMs, long endEarlyMs) {
        long now = MemoryRecorder.now();
        MemoryBuffer.Clip clip = MemoryRecorder.clip(lengthMs);
        if (clip == null) return null;
        var window = clip.window(now, lengthMs, endEarlyMs);
        if (window == null) return null;
        var base = meta(client);
        var meta = base.at(base.recordedAt().minusMillis(now - window.untilMs())).forFight(fightId, window.fromMs());
        // No speculative readback. The offer can outlive this world, so a later Save must
        // keep the clip icon to avoid capturing an unrelated scene.
        return new Held(clip, meta, MemoryRecorder.configurationProtocol(), MemoryRecorder.playProtocol(),
                null, window.untilMs());
    }

    /** Lets go of a held clip that will not be saved. */
    public static void release(Held held) {
        if (held != null && held.thumbnail != null) MemoryRecorder.WORKER.execute(held.thumbnail::discard);
    }

    /** Save through the pause boundary. Default retains the full keyframe lead-in, presets hide it. */
    static void saveWindow(Minecraft client, long lengthMs, boolean fixedLength, boolean fromMarker,
                           long throughMs, boolean markedAtPause, java.util.function.Consumer<Boolean> done) {
        var selection = MemoryRecorder.BUFFER.selectWindow(lengthMs, fromMarker, throughMs);
        if (selection == null) {
            MemoryNotices.record(fromMarker ? "No footage after a buffered marker" : "Nothing to clip yet");
            done.accept(false);
            return;
        }
        var window = selection.window();
        var clip = selection.clip();
        var base = meta(client);
        var end = base.recordedAt().minusMillis(Math.max(0, MemoryRecorder.now() - window.untilMs()));
        var timed = base.at(end);
        var meta = fixedLength ? timed.forWindow(window.fromMs()) : timed;
        save(new Held(clip, meta, MemoryRecorder.configurationProtocol(),
                MemoryRecorder.playProtocol(), MemoryThumbnails.requestCapture(false), window.untilMs()), null, done,
                markedAtPause && throughMs != Long.MAX_VALUE);
    }

    /** Writes {@code clip} off the client thread and reports the result in a toast. */
    public static void save(Minecraft client, MemoryBuffer.Clip clip) {
        save(new Held(clip, meta(client), MemoryRecorder.configurationProtocol(), MemoryRecorder.playProtocol(),
                MemoryThumbnails.requestCapture(false), Long.MAX_VALUE), null, null);
    }

    /**
     * Writes a held clip off the client thread, named by its time and then {@code suffix} when given
     * (characters a file name cannot hold are dropped), and reports the result in a toast.
     */
    public static void save(Held held, String suffix, java.util.function.Consumer<Boolean> done) {
        save(held, suffix, done, false);
    }

    private static void save(Held held, String suffix, java.util.function.Consumer<Boolean> done, boolean markEnd) {
        MemoryBuffer.Clip clip = held.clip;
        MemoryClipFile.Meta meta = held.meta;
        ProtocolInfo<?> configuration = held.configuration;
        ProtocolInfo<?> play = held.play;
        MemoryThumbnails.CaptureHandle thumbnail = held.thumbnail;
        long untilMs = held.untilMs;
        long durationMs = held.durationMs();
        String extra = MemoryLibrary.cleanSuffix(suffix);
        String base = MemoryClipFile.baseName(meta) + (extra.isBlank() ? "" : " " + extra);
        int limit = AuroraConfig.get().memoryStorageGiB;
        MemoryRecorder.IO_WORKER.execute(() -> {
            Path file;
            try {
                if (!MemoryStorage.canStart(directory(), limit)) {
                    MemoryNotices.record("Check free space and the Memory storage budget");
                    release(held);
                    if (done != null) Minecraft.getInstance().execute(() -> done.accept(false));
                    return;
                }
                file = MemoryClipFile.write(directory(), base, clip.header(), clip, meta, untilMs, markEnd);
            } catch (IOException | RuntimeException e) {
                AuroraClient.LOGGER.warn("Memory could not save a clip", e);
                MemoryNotices.record("Couldn't save the clip");
                release(held);
                if (done != null) Minecraft.getInstance().execute(() -> done.accept(false));
                return;
            }
            changed();
            if (done != null) Minecraft.getInstance().execute(() -> done.accept(true));
            AuroraClient.LOGGER.info("Memory saved a {} clip to {}", MemoryNotices.duration(durationMs), file);
            MemoryNotices.record("Clip saved (" + MemoryNotices.duration(durationMs) + ")");
            // CaptureHandle state is confined to MemoryRecorder.WORKER.
            if (thumbnail != null) MemoryRecorder.WORKER.execute(() -> thumbnail.bindOrDiscard(file));
            if (MemoryRecorder.VERIFY) {
                try { verify(file, configuration, play); }
                catch (IOException | RuntimeException e) {
                    AuroraClient.LOGGER.warn("Memory could not verify the saved clip {}", file, e);
                }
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
