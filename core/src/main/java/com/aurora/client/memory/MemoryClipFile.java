package com.aurora.client.memory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * A saved clip (ADR 0012): a zip holding {@code meta.json}, {@code config.bin}
 * (the session header: configuration-phase packets) and {@code stream.bin}
 * (play records from the starting keyframe on), both in
 * {@link MemoryRecords} layout. Clips only play on the Minecraft version and
 * protocol in {@code meta.json}.
 */
public final class MemoryClipFile {
    public static final int FORMAT = 1;
    // Applies to the JSON index only. Recordings may have many gigabytes of packet data.
    static final int MAX_METADATA_BYTES = 16 << 20;
    public static final String EXTENSION = ".aurora-memory";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss");

    private MemoryClipFile() {}

    public static final String KIND_CLIP = "clip";
    public static final String KIND_RECORDING = "recording";

    /** A playable interval relative to the first record. Pauses and keyframe assembly leave gaps. */
    public record Span(long fromMs, long toMs) {}

    /**
     * What {@code meta.json} says about a clip. {@code server} is null in singleplayer
     * and in Streamer Mode. {@code kind} is {@link #KIND_CLIP} (saved from the buffer)
     * or {@link #KIND_RECORDING}; a recording that switched servers continues in
     * numbered {@code part}s. {@code markers} are recorded times in ms.
     */
    public record Meta(String minecraftVersion, int protocolVersion, Instant recordedAt,
                       long durationMs, boolean multiplayer, String server,
                       String kind, int part, List<Long> markers, long startMs, List<Span> playable, String fightId,
                       boolean bufferWindow, boolean trimmed) {
        public Meta(String minecraftVersion, int protocolVersion, Instant recordedAt, long durationMs, boolean multiplayer,
                    String server, String kind, int part, List<Long> markers, long startMs, List<Span> playable,
                    String fightId, boolean bufferWindow) {
            this(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, kind, part, markers,
                    startMs, playable, fightId, bufferWindow, false);
        }

        public Meta(String minecraftVersion, int protocolVersion, Instant recordedAt, long durationMs, boolean multiplayer,
                    String server, String kind, int part, List<Long> markers, long startMs, List<Span> playable, String fightId) {
            this(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, kind, part, markers,
                    startMs, playable, fightId, false);
        }

        public Meta(String minecraftVersion, int protocolVersion, Instant recordedAt, long durationMs, boolean multiplayer,
                    String server, String kind, int part, List<Long> markers, long startMs, List<Span> playable) {
            this(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, kind, part, markers,
                    startMs, playable, null);
        }

        public Meta(String minecraftVersion, int protocolVersion, Instant recordedAt, long durationMs, boolean multiplayer,
                    String server, String kind, int part, List<Long> markers, long startMs) {
            this(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, kind, part, markers,
                    startMs, List.of());
        }

        public Meta(String minecraftVersion, int protocolVersion, Instant recordedAt,
                    long durationMs, boolean multiplayer, String server) {
            this(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, KIND_CLIP, 1, List.of(), 0);
        }

        public Meta(String minecraftVersion, int protocolVersion, Instant recordedAt, long durationMs, boolean multiplayer,
                    String server, String kind, int part, List<Long> markers) {
            this(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, kind, part, markers, 0);
        }

        public Meta {
            // Older files had only the in point. New ranges also identify a trim starting at zero.
            trimmed |= startMs > 0 && fightId == null && !bufferWindow;
            markers = List.copyOf(markers);
            playable = List.copyOf(playable);
            long previous = 0;
            for (Span span : playable) {
                if (span.fromMs() < previous || span.toMs() < span.fromMs() || span.toMs() > durationMs)
                    throw new IllegalArgumentException("Invalid playable interval");
                previous = span.toMs();
            }
        }

        /** The viewer clock starts after the first keyframe and jumps across later cuts. */
        public long timelineMs() {
            return playable.isEmpty() ? durationMs : durationMs - playable.getFirst().fromMs();
        }

        /** Watching time at normal speed. The editor keeps the original positions across pauses. */
        public long footageMs() {
            if (playable.isEmpty()) return durationMs;
            long total = 0;
            for (Span span : playable) total += span.toMs() - span.fromMs();
            return total;
        }

        public Meta at(Instant time) {
            return new Meta(minecraftVersion, protocolVersion, time, durationMs, multiplayer, server, kind, part,
                    markers, startMs, playable, fightId, bufferWindow, trimmed);
        }

        /** A fixed-length save has a known end time, unlike an editor trim of an older clip. */
        public Meta forWindow(long fromMs) {
            return new Meta(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, KIND_CLIP,
                    1, markers, fromMs, List.of(), null, true);
        }

        /** A buffer highlight retains the actual end time, unlike a range copied in the editor. */
        public Meta forFight(String id, long fromMs) {
            return new Meta(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, KIND_CLIP,
                    1, markers, fromMs, List.of(), java.util.Objects.requireNonNull(id));
        }

        public Meta withContent(long durationMs, List<Long> markers) {
            return new Meta(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, kind, part,
                    markers, startMs, List.of(), fightId, bufferWindow, trimmed);
        }

        public Meta asRecording(int part) {
            return new Meta(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, KIND_RECORDING, part, markers, startMs);
        }

        /** A clip cut from this one, playing from recorded time {@code startMs}. */
        public Meta asTrim(long startMs) {
            return new Meta(minecraftVersion, protocolVersion, recordedAt, durationMs, multiplayer, server, KIND_CLIP, 1,
                    markers, startMs, List.of(), null, false, true);
        }
    }

    /** Raw record runs to write, in order. */
    public interface Segments {
        int segmentCount();
        byte[] segment(int i);
        default int offset(int i) { return 0; }
    }

    /** A clip read back from disk. */
    public record Contents(int format, Meta meta, byte[] header, byte[] stream) {}

    /**
     * Writes {@code clip} into {@code dir} under a new name and returns it.
     * The file appears whole or not at all: it is written beside its final
     * name and moved into place, never over an existing file.
     */
    public static Path write(Path dir, MemoryBuffer.Clip clip, Meta meta) throws IOException {
        return write(dir, baseName(meta), clip.header(), clip, meta);
    }

    /** The default file name for a clip or recording, from its time (and part). */
    public static String baseName(Meta meta) {
        String time = NAME.format(LocalDateTime.ofInstant(meta.recordedAt(), ZoneId.systemDefault()));
        if (!KIND_RECORDING.equals(meta.kind())) return time;
        return time + " recording" + (meta.part() > 1 ? " part " + meta.part() : "");
    }

    /**
     * Writes a clip named {@code base} (or {@code base_2}, …) from a header and
     * record runs. Its duration and markers are read from the records.
     */
    public static Path write(Path dir, String base, byte[] header, Segments segments, Meta meta) throws IOException {
        return write(dir, base, header, segments, meta, Long.MAX_VALUE);
    }

    /**
     * As {@link #write(Path, String, byte[], Segments, Meta)}, keeping only records recorded at or
     * before {@code untilMs}, the same end cut {@link #trim} makes.
     */
    public static Path write(Path dir, String base, byte[] header, Segments segments, Meta meta, long untilMs)
            throws IOException {
        return write(dir, base, header, segments, meta, untilMs, false);
    }

    /** A marker placed inside a paused menu belongs on the last visible frame of this save. */
    static Path write(Path dir, String base, byte[] header, Segments segments, Meta meta, long untilMs, boolean markEnd)
            throws IOException {
        return write(dir, base, header, segments, meta, untilMs, markEnd, null);
    }

    private static Path write(Path dir, String base, byte[] header, Segments segments, Meta meta, long untilMs,
                              boolean markEnd, String markerSnapshot) throws IOException {
        Files.createDirectories(dir);
        Path part = Files.createTempFile(dir, "memory", ".part");
        try {
            long first = -1;
            long ready = -1;
            int markersBeforeSetup = 0;
            List<Span> playable = new ArrayList<>();
            long last = 0;
            List<Long> markers = new ArrayList<>();
            try (OutputStream file = Files.newOutputStream(part);
                 ZipOutputStream zip = new ZipOutputStream(file)) {
                zip.setLevel(Deflater.DEFAULT_COMPRESSION);
                zip.putNextEntry(new ZipEntry("config.bin"));
                zip.write(header);
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("stream.bin"));
                boolean ended = false;
                for (int i = 0; i < segments.segmentCount() && !ended; i++) {
                    byte[] raw = segments.segment(i);
                    int offset = segments.offset(i);
                    MemoryRecords.Cursor cursor = new MemoryRecords.Cursor(raw, offset, raw.length - offset);
                    int keep = offset;
                    while (cursor.next()) {
                        long t = cursor.timeMs();
                        if (t > untilMs) {
                            ended = true;
                            break;
                        }
                        if (first < 0) first = t;
                        if (cursor.kind() == MemoryRecordKind.CUT) {
                            if (ready >= 0) {
                                playable.add(new Span(ready - first, last - first));
                                markersBeforeSetup = markers.size();
                            }
                            ready = -1;
                        } else if (cursor.kind() == MemoryRecordKind.KEYFRAME_END && ready < 0) {
                            ready = t;
                            markers.subList(markersBeforeSetup, markers.size()).removeIf(time -> time < t);
                        }
                        if (t > last) last = t;
                        if (cursor.kind() == MemoryRecordKind.MARKER && t >= meta.startMs()) markers.add(t);
                        keep = cursor.position();
                    }
                    zip.write(raw, offset, keep - offset);
                }
                if (meta.trimmed() && ready >= 0 && untilMs != Long.MAX_VALUE && last < untilMs) {
                    var end = new MemoryRecords.Bytes(16);
                    end.writeRecord(MemoryRecordKind.END, untilMs, null, 0, 0);
                    zip.write(end.toByteArray());
                    last = untilMs;
                }
                if (markEnd && ready >= 0 && (markers.isEmpty() || markers.getLast() != last)) {
                    var marker = new MemoryRecords.Bytes(24);
                    byte[] label = "Marker".getBytes(StandardCharsets.UTF_8);
                    marker.writeRecord(MemoryRecordKind.MARKER, last, label, 0, label.length);
                    zip.write(marker.toByteArray());
                    markers.add(last);
                }
                zip.closeEntry();
                // Last, once the records have been read for it; readers find entries by name.
                zip.putNextEntry(new ZipEntry("meta.json"));
                if (ready < 0 && !playable.isEmpty()) {
                    last = first + playable.getLast().toMs();
                    markers.subList(markersBeforeSetup, markers.size()).clear();
                }
                long from = first < 0 ? 0 : Math.max(first, meta.startMs());
                if (ready >= 0 && (ready > first || !playable.isEmpty())) {
                    playable.add(new Span(ready - first, last - first));
                }
                // Hidden setup precedes the in point. Keep pauses on the new clip's own clock.
                if (meta.trimmed() && !playable.isEmpty()) {
                    long skip = from - first;
                    playable.removeIf(span -> span.toMs() < skip);
                    playable.replaceAll(span -> new Span(Math.max(0, span.fromMs() - skip), span.toMs() - skip));
                } else if (meta.fightId() != null || meta.bufferWindow()) playable.clear();
                Instant at = meta.recordedAt();
                if (meta.fightId() != null || meta.bufferWindow()) {
                    if (last <= from) throw new IOException("No playable footage in the clip window");
                    // The cutoff can fall between packets. Anchor playback to the last packet actually kept.
                    if (untilMs != Long.MAX_VALUE) at = at.minusMillis(untilMs - last);
                }
                Meta saved = new Meta(meta.minecraftVersion(), meta.protocolVersion(), at,
                        first < 0 ? 0 : Math.max(0, last - from), meta.multiplayer(), meta.server(),
                        meta.kind(), meta.part(), markers, meta.startMs(), playable, meta.fightId(), meta.bufferWindow(), meta.trimmed());
                byte[] metadata = metaJson(saved).getBytes(StandardCharsets.UTF_8);
                if (metadata.length > MAX_METADATA_BYTES) throw new IOException("Memory clip metadata is too large");
                zip.write(metadata);
                zip.closeEntry();
            }
            return publish(dir, base, part, markerSnapshot);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    /** Publish the clip last, without replacing or adopting another file's edits or thumbnail. */
    private static Path publish(Path dir, String base, Path part, String markerSnapshot) throws IOException {
        Path staged = markerSnapshot == null ? null : Files.createTempFile(dir, "markers", ".part");
        try {
            if (staged != null) Files.writeString(staged, markerSnapshot, StandardCharsets.UTF_8);
            for (int n = 1; n <= 100; n++) {
                Path target = dir.resolve(base + (n == 1 ? "" : "_" + n) + EXTENSION);
                Path sidecar = MemoryEdits.pathFor(target);
                if (Files.exists(target) || Files.exists(sidecar) || Files.exists(MemoryLibrary.thumbnailPath(target))) continue;
                // A plain move in one directory. ATOMIC_MOVE may replace an existing file on Windows.
                if (staged != null) Files.move(staged, sidecar);
                try {
                    Files.move(part, target);
                    return target;
                } catch (IOException failure) {
                    if (staged != null) Files.move(sidecar, staged);
                    if (!(failure instanceof FileAlreadyExistsException)) throw failure;
                }
            }
            throw new FileAlreadyExistsException(base + EXTENSION);
        } finally {
            if (staged != null) Files.deleteIfExists(staged);
        }
    }

    public static Contents read(Path file) throws IOException {
        return readForPlayback(file, Long.MAX_VALUE);
    }

    /** A compatibility problem with an actionable message for the viewer. */
    public static final class Unavailable extends IOException {
        private Unavailable(String message) { super(message); }
    }

    /**
     * Reads a clip for playback with its stream held to about {@code maxStreamBytes}.
     * Keyframes are most of a clip, and the viewer only needs some of them to seek;
     * when the stream is larger, only every n-th keyframe stays a keyframe (the first
     * always does) and the others' state is left out. Live packets are all kept.
     */
    public static Contents readForPlayback(Path file, long maxStreamBytes) throws IOException {
        return readForPlayback(file, maxStreamBytes, -1, null);
    }

    /** Check identity and compatibility on the same open archive used to read the packets. */
    public static Contents readForPlayback(Path file, long maxStreamBytes, int protocol, Meta expected) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ParsedMeta parsed = metadata(zip);
            Meta meta = parsed.meta();
            if (protocol >= 0 && meta.protocolVersion() != protocol)
                throw new Unavailable("This clip needs Minecraft " + meta.minecraftVersion() + ".");
            if (expected != null && !expected.equals(meta))
                throw new Unavailable("This clip changed. Return to Pulsar and select the recording again.");
            byte[] header = readEntry(zip, zip.getEntry("config.bin"));
            if (protocol >= 0) MemoryRecords.checkConfiguration(header);
            ZipEntry packets = zip.getEntry("stream.bin");
            long size = packets.getSize();
            byte[] stream;
            if (maxStreamBytes > 0 && size > maxStreamBytes) {
                int keepEvery = (int) Math.ceil((double) size / maxStreamBytes);
                var checked = new PacketStream(zip.getInputStream(packets), packets);
                try (var in = new BufferedInputStream(checked, 1 << 16)) {
                    stream = thinKeyframes(in, keepEvery, maxStreamBytes);
                }
                verify(packets, checked.count, checked.getChecksum().getValue());
            } else {
                stream = readEntry(zip, packets);
            }
            return new Contents(parsed.format(), meta, header, stream);
        }
    }

    /** Copies records, keeping only every {@code keepEvery}-th keyframe's markers and state. */
    static byte[] thinKeyframes(InputStream in, int keepEvery, long sizeHint) throws IOException {
        MemoryRecords.Bytes out = new MemoryRecords.Bytes((int) Math.min(8 << 20, Math.max(1 << 16, sizeHint)));
        int keyframe = -1;
        // The first complete snapshot and every resume are mandatory, even after an abandoned begin.
        boolean dropping = false, needSnapshot = true, open = false;
        for (int kind; (kind = in.read()) != -1; ) {
            long time = readVarLong(in);
            long encodedLength = readVarLong(in);
            if (encodedLength < 0 || encodedLength > Integer.MAX_VALUE) throw new IOException("invalid record length");
            int length = (int) encodedLength;
            boolean skip = false;
            if (kind == MemoryRecordKind.CUT) {
                needSnapshot = true;
                open = dropping = false;
            }
            if (kind == MemoryRecordKind.KEYFRAME_BEGIN) {
                keyframe++;
                open = true;
                dropping = !needSnapshot && keyframe % keepEvery != 0;
                skip = dropping;
            } else if (kind == MemoryRecordKind.KEYFRAME_END && open) {
                open = false;
                skip = dropping;
                dropping = false;
                needSnapshot = false;
            } else if (kind == MemoryRecordKind.STATE) {
                skip = dropping;
            }
            if (skip) in.skipNBytes(length);
            else out.readRecord(in, (byte) kind, time, length);
        }
        return out.toByteArray();
    }

    private static long readVarLong(InputStream in) throws IOException {
        long value = 0;
        for (int shift = 0; shift < 70; shift += 7) {
            int b = in.read();
            if (b < 0) throw new IOException("truncated Memory stream");
            if (shift == 63 && (b & 0xFE) != 0) throw new IOException("invalid Memory stream varint");
            value |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return value;
        }
        throw new IOException("varint too long in Memory stream");
    }

    private record ParsedMeta(int format, Meta meta) {}

    /**
     * Find zero on the editor clock for a marker picker. Most files need just the first
     * timestamp. For older files without intervals, bound the first snapshot scan and
     * fall back to numbered markers if it would delay playback on the worker.
     */
    public static long markerClockStart(Path file, Meta meta) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry entry = zip.getEntry("stream.bin");
            if (entry == null) return -1;
            try (InputStream in = new java.io.BufferedInputStream(zip.getInputStream(entry))) {
                long budget = 8L << 20;
                boolean snapshot = false;
                for (int kind; budget > 0 && (kind = in.read()) != -1; ) {
                    long time = readVarLong(in);
                    if (time < 0) return -1;
                    if (!meta.playable().isEmpty()) {
                        long base = Math.max(time, meta.startMs());
                        long setup = meta.playable().getFirst().fromMs();
                        return setup > Long.MAX_VALUE - base ? -1 : base + setup;
                    }
                    if (kind == MemoryRecordKind.KEYFRAME_BEGIN) snapshot = true;
                    if (kind == MemoryRecordKind.CUT) snapshot = false;
                    if (snapshot && kind == MemoryRecordKind.KEYFRAME_END) return Math.max(time, meta.startMs());
                    long size = readVarLong(in);
                    if (size < 0 || size > budget) return -1;
                    in.skipNBytes(size);
                    budget -= size + 3;
                }
                return -1;
            }
        }
    }

    /** Only {@code meta.json}: what the clip library lists, without reading the stream. */
    public static Meta readMeta(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            return metadata(zip).meta();
        }
    }

    private static ParsedMeta metadata(ZipFile zip) throws IOException {
        ZipEntry entry = zip.getEntry("meta.json");
        // Never decompress packets while listing files.
        if (entry == null || zip.getEntry("config.bin") == null || zip.getEntry("stream.bin") == null)
            throw new IOException("Incomplete Memory clip");
        if (entry.getSize() > MAX_METADATA_BYTES) throw new IOException("Memory clip metadata is too large");
        var parsed = parseMeta(new String(readEntry(zip, entry), StandardCharsets.UTF_8));
        if (parsed.format() != FORMAT) throw new Unavailable("This version of Aurora cannot play this clip format.");
        return parsed;
    }

    /**
     * Saves the part of {@code source} between recorded times {@code inMs} and
     * {@code outMs} as a new clip. It starts at the keyframe in place by
     * {@code inMs} (playback starts at {@code inMs}) and keeps that range's
     * later keyframes for seeking. Returns the new file.
     */
    public static Path trim(Path source, long inMs, long outMs, Path dir, String base) throws IOException {
        Contents contents = readForPlayback(source, Long.MAX_VALUE);
        MemoryTimeline timeline = MemoryTimeline.index(contents.stream(), contents.meta().startMs());
        return trim(contents.meta(), contents.header(), timeline, timeline.range(inMs, outMs), dir, base, MemoryEdits.load(source));
    }

    /** Save from the exact stream being watched. No second decompression, index or source file access. */
    static Path trim(Meta meta, byte[] header, MemoryTimeline timeline, MemoryTimeline.Range range,
                     Path dir, String base, MemoryEdits edits) throws IOException {
        if (range == null || !range.equals(timeline.range(range.inMs(), range.outMs())))
            throw new IOException("No playable footage in the selected range");
        long start = range.inMs(), end = range.outMs();
        int offset = timeline.recordStart(timeline.keyframeFor(start).beginIndex());
        var copy = edits.markersIn(timeline, start, end);
        // Review cues are overlays. Only the original packets and recorded flags are in the array.
        return write(dir, base, header, new Segments() {
            @Override public int segmentCount() { return 1; }
            @Override public byte[] segment(int i) { return timeline.array(); }
            @Override public int offset(int i) { return offset; }
        }, meta.asTrim(start), end, false, copy.isEmpty() ? null : copy.toJson());
    }

    static Meta parseMetaJson(String metaJson) {
        return parseMeta(metaJson).meta();
    }

    private static ParsedMeta parseMeta(String metaJson) {
        JsonObject o = GSON.fromJson(metaJson, JsonObject.class);
        List<Long> markers = new ArrayList<>();
        if (o.has("markers")) o.getAsJsonArray("markers").forEach(e -> markers.add(e.getAsLong()));
        List<Span> playable = new ArrayList<>();
        if (o.has("playable")) o.getAsJsonArray("playable").forEach(e -> playable.add(GSON.fromJson(e, Span.class)));
        return new ParsedMeta(o.get("format").getAsInt(), new Meta(o.get("minecraftVersion").getAsString(),
                o.get("protocolVersion").getAsInt(), Instant.parse(o.get("recordedAt").getAsString()),
                o.get("durationMs").getAsLong(), o.get("multiplayer").getAsBoolean(),
                o.has("server") ? o.get("server").getAsString() : null,
                o.has("kind") ? o.get("kind").getAsString() : KIND_CLIP,
                o.has("part") ? o.get("part").getAsInt() : 1, markers,
                o.has("startMs") ? o.get("startMs").getAsLong() : 0, playable,
                o.has("fightId") ? o.get("fightId").getAsString() : null,
                o.has("bufferWindow") && o.get("bufferWindow").getAsBoolean(),
                o.has("trimmed") && o.get("trimmed").getAsBoolean()));
    }

    static String metaJson(Meta meta) {
        JsonObject o = new JsonObject();
        o.addProperty("format", FORMAT);
        o.addProperty("minecraftVersion", meta.minecraftVersion());
        o.addProperty("protocolVersion", meta.protocolVersion());
        o.addProperty("recordedAt", meta.recordedAt().toString());
        o.addProperty("durationMs", meta.durationMs());
        o.addProperty("multiplayer", meta.multiplayer());
        if (meta.server() != null) o.addProperty("server", meta.server());
        o.addProperty("kind", meta.kind());
        o.addProperty("part", meta.part());
        com.google.gson.JsonArray markers = new com.google.gson.JsonArray();
        meta.markers().forEach(markers::add);
        o.add("markers", markers);
        if (meta.startMs() > 0) o.addProperty("startMs", meta.startMs());
        if (meta.fightId() != null) o.addProperty("fightId", meta.fightId());
        if (meta.bufferWindow()) o.addProperty("bufferWindow", true);
        if (meta.trimmed()) o.addProperty("trimmed", true);
        if (!meta.playable().isEmpty()) o.add("playable", GSON.toJsonTree(meta.playable()));
        return GSON.toJson(o);
    }

    /** ZipFile streams do not check the size or CRC on our behalf. */
    private static byte[] readEntry(ZipFile zip, ZipEntry entry) throws IOException {
        long size = entry.getSize();
        if (size < 0 || size > Integer.MAX_VALUE - 64) throw new IOException("Invalid size for " + entry.getName());
        try (var in = zip.getInputStream(entry)) {
            // A configuration may be large. Grow it from real bytes instead of trusting the directory.
            byte[] bytes;
            if ("config.bin".equals(entry.getName()) && size > 1 << 20) {
                bytes = in.readNBytes((int) size);
            } else {
                bytes = new byte[(int) size];
                if (in.readNBytes(bytes, 0, bytes.length) != size) throw new IOException("Truncated " + entry.getName());
            }
            if (bytes.length != size || in.read() != -1) throw new IOException("Size mismatch for " + entry.getName());
            var checksum = new CRC32();
            checksum.update(bytes);
            verify(entry, bytes.length, checksum.getValue());
            return bytes;
        }
    }

    /** Count skipped snapshot bytes too. CheckedInputStream.skip drains through read. */
    private static final class PacketStream extends CheckedInputStream {
        private final long expected;
        private long count;

        PacketStream(InputStream in, ZipEntry entry) {
            super(in, new CRC32());
            expected = entry.getSize();
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            int n = super.read(bytes, offset, length);
            if (n > 0 && (count += n) > expected) throw new IOException("Excess Memory packet data");
            return n;
        }

        @Override public int read() throws IOException {
            int value = super.read();
            if (value >= 0 && ++count > expected) throw new IOException("Excess Memory packet data");
            return value;
        }
    }

    private static void verify(ZipEntry entry, long bytes, long checksum) throws IOException {
        if (entry.getSize() != bytes || entry.getCrc() != checksum)
            throw new Unavailable("This clip is damaged. Restore a working copy and try again.");
    }
}
