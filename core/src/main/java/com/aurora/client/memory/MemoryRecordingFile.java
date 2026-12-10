package com.aurora.client.memory;

import com.google.gson.Gson;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * A recording in progress (ADR 0012): an append-only file of chunks next to
 * the finished clips. Each chunk is written whole and forced to disk, so
 * after a crash every chunk but possibly the last can still be read.
 * {@link #finish} turns it into an ordinary clip file.
 *
 * <p>Layout: the magic {@code AMREC1}, then chunks of {@code type (1 byte) |
 * length (4 bytes, big-endian) | bytes}. Type {@code M} is the clip's
 * {@code meta.json}, {@code H} the session header, and {@code S} a deflated
 * run of records.
 */
public final class MemoryRecordingFile implements AutoCloseable {
    public static final String EXTENSION = ".recording";
    private static final byte[] MAGIC = "AMREC1".getBytes(StandardCharsets.US_ASCII);
    private static final Gson GSON = new Gson();

    private final Path file;
    private final FileChannel channel;

    private MemoryRecordingFile(Path file, FileChannel channel) {
        this.file = file;
        this.channel = channel;
    }

    public Path file() { return file; }

    /** Starts a recording file in {@code dir} with its meta and session header. */
    public static MemoryRecordingFile create(Path dir, MemoryClipFile.Meta meta, byte[] header) throws IOException {
        Files.createDirectories(dir);
        Path file = Files.createTempFile(dir, "recording-", EXTENSION);
        FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
        MemoryRecordingFile recording = new MemoryRecordingFile(file, channel);
        channel.write(ByteBuffer.wrap(MAGIC));
        recording.chunk((byte) 'M', MemoryClipFile.metaJson(meta).getBytes(StandardCharsets.UTF_8));
        recording.chunk((byte) 'H', header);
        return recording;
    }

    /** Appends a deflated run of records and forces it to disk. */
    public void appendDeflated(byte[] deflated) throws IOException {
        chunk((byte) 'S', deflated);
    }

    /** Appends raw records (a cut, say), deflating them first. */
    public void appendRecords(byte[] raw) throws IOException {
        appendDeflated(MemoryBuffer.deflate(raw));
    }

    private void chunk(byte type, byte[] bytes) throws IOException {
        ByteBuffer head = ByteBuffer.allocate(5).put(type).putInt(bytes.length).flip();
        channel.write(new ByteBuffer[]{head, ByteBuffer.wrap(bytes)});
        channel.force(false);
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }

    /**
     * Turns a recording file into a clip in {@code dir} and deletes it.
     * A truncated last chunk (a crash mid-write) is left out. Returns the
     * clip, or null when the recording never reached its first keyframe.
     */
    public static Path finish(Path recording, Path dir) throws IOException {
        MemoryClipFile.Meta meta = null;
        byte[] header = null;
        List<byte[]> segments = new ArrayList<>();
        try (InputStream raw = Files.newInputStream(recording); DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(raw))) {
            byte[] magic = new byte[MAGIC.length];
            in.readFully(magic);
            if (!java.util.Arrays.equals(magic, MAGIC)) throw new IOException("not a Memory recording: " + recording);
            while (true) {
                int type;
                byte[] bytes;
                try {
                    type = in.readUnsignedByte();
                    int length = in.readInt();
                    if (length < 0) break;
                    bytes = in.readNBytes(length);
                    if (bytes.length != length) break;
                } catch (EOFException end) {
                    break;
                }
                switch (type) {
                    case 'M' -> meta = MemoryClipFile.parseMetaJson(new String(bytes, StandardCharsets.UTF_8));
                    case 'H' -> header = bytes;
                    case 'S' -> segments.add(bytes);
                    default -> { }
                }
            }
        }
        if (meta == null || header == null || !hasKeyframe(segments)) {
            Files.deleteIfExists(recording);
            Files.deleteIfExists(MemoryLibrary.thumbnailPath(recording));
            return null;
        }
        Path clip = MemoryClipFile.write(dir, MemoryClipFile.baseName(meta), header, new MemoryClipFile.Segments() {
            @Override public int segmentCount() { return segments.size(); }
            @Override public byte[] segment(int i) { return MemoryBuffer.inflate(segments.get(i)); }
        }, meta);
        Path thumb = MemoryLibrary.thumbnailPath(recording);
        if (Files.isRegularFile(thumb)) {
            try {
                Files.move(thumb, MemoryLibrary.thumbnailPath(clip), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                Files.deleteIfExists(thumb);
            }
        }
        Files.deleteIfExists(recording);
        return clip;
    }

    private static boolean hasKeyframe(List<byte[]> segments) {
        for (byte[] deflated : segments) {
            MemoryRecords.Reader reader = new MemoryRecords.Reader(MemoryBuffer.inflate(deflated));
            while (reader.hasNext()) if (reader.next().kind() == MemoryRecordKind.KEYFRAME_END) return true;
        }
        return false;
    }

    /** Recordings left behind by a crash or a forced quit. */
    public static List<Path> unfinished(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(EXTENSION)).sorted().toList();
        }
    }
}
