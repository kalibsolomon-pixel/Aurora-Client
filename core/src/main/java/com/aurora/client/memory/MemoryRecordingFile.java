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
 * {@code meta.json}, optional {@code T} the request time in capture milliseconds,
 * {@code H} the session header, and {@code S} a deflated run of records.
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
        return create(dir, meta, header, -1);
    }

    /** Remember the request time so a delayed first keyframe gets its actual wall-clock time. */
    public static MemoryRecordingFile create(Path dir, MemoryClipFile.Meta meta, byte[] header, long requestedMs)
            throws IOException {
        Files.createDirectories(dir);
        Path file = Files.createTempFile(dir, "recording-", EXTENSION);
        FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
        MemoryRecordingFile recording = new MemoryRecordingFile(file, channel);
        try {
            ByteBuffer magic = ByteBuffer.wrap(MAGIC);
            while (magic.hasRemaining()) channel.write(magic);
            recording.chunk((byte) 'M', MemoryClipFile.metaJson(meta).getBytes(StandardCharsets.UTF_8));
            if (requestedMs >= 0) recording.chunk((byte) 'T', ByteBuffer.allocate(8).putLong(requestedMs).array());
            recording.chunk((byte) 'H', header);
            return recording;
        } catch (IOException | RuntimeException failure) {
            try { channel.close(); } catch (IOException e) { failure.addSuppressed(e); }
            try { Files.deleteIfExists(file); } catch (IOException e) { failure.addSuppressed(e); }
            throw failure;
        }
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
        ByteBuffer[] buffers = {head, ByteBuffer.wrap(bytes)};
        while (head.hasRemaining() || buffers[1].hasRemaining()) channel.write(buffers);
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
     * Segments stream one at a time from disk instead of holding the full
     * recording in heap.
     */
    public static Path finish(Path recording, Path dir) throws IOException {
        MemoryClipFile.Meta meta = null;
        byte[] header = null;
        List<long[]> spans = new ArrayList<>();
        boolean keyframeFound = false;
        long requestedMs = -1, firstMs = -1;
        try (FileChannel ch = FileChannel.open(recording, StandardOpenOption.READ)) {
            long fileSize = ch.size();
            if (fileSize < MAGIC.length) throw new IOException("not a Memory recording: " + recording);
            ByteBuffer magicBuf = ByteBuffer.allocate(MAGIC.length);
            readFully(ch, magicBuf, 0);
            if (!java.util.Arrays.equals(magicBuf.array(), MAGIC)) {
                throw new IOException("not a Memory recording: " + recording);
            }
            long pos = MAGIC.length;
            ByteBuffer headBuf = ByteBuffer.allocate(5);
            while (pos + 5 <= fileSize) {
                headBuf.clear();
                readFully(ch, headBuf, pos);
                headBuf.flip();
                int type = headBuf.get() & 0xFF;
                int length = headBuf.getInt();
                pos += 5;
                if (length < 0 || pos + length > fileSize) break;
                switch (type) {
                    case 'M' -> {
                        byte[] bytes = readBytes(ch, pos, length);
                        meta = MemoryClipFile.parseMetaJson(new String(bytes, StandardCharsets.UTF_8));
                    }
                    case 'T' -> {
                        if (length == 8) requestedMs = ByteBuffer.wrap(readBytes(ch, pos, length)).getLong();
                    }
                    case 'H' -> header = readBytes(ch, pos, length);
                    case 'S' -> {
                        spans.add(new long[]{pos, length});
                        if (!keyframeFound) {
                            byte[] inflated = MemoryBuffer.inflate(readBytes(ch, pos, length));
                            MemoryRecords.Cursor cursor = new MemoryRecords.Cursor(inflated);
                            while (cursor.next()) {
                                if (firstMs < 0) firstMs = cursor.timeMs();
                                if (cursor.kind() == MemoryRecordKind.KEYFRAME_END) {
                                    keyframeFound = true;
                                    break;
                                }
                            }
                        }
                    }
                    default -> { }
                }
                pos += length;
            }
            if (meta == null || header == null || !keyframeFound) {
                ch.close();
                Files.deleteIfExists(recording);
                Files.deleteIfExists(MemoryLibrary.thumbnailPath(recording));
                return null;
            }
            if (requestedMs >= 0 && firstMs > requestedMs)
                meta = meta.at(meta.recordedAt().plusMillis(firstMs - requestedMs));
            Path clip = MemoryClipFile.write(dir, MemoryClipFile.baseName(meta), header, new MemoryClipFile.Segments() {
                @Override public int segmentCount() { return spans.size(); }
                @Override public byte[] segment(int i) {
                    long[] span = spans.get(i);
                    try {
                        return MemoryBuffer.inflate(readBytes(ch, span[0], (int) span[1]));
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }
            }, meta);
            ch.close();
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
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static void readFully(FileChannel ch, ByteBuffer dst, long pos) throws IOException {
        long p = pos;
        while (dst.hasRemaining()) {
            int n = ch.read(dst, p);
            if (n < 0) throw new EOFException("truncated Memory recording");
            p += n;
        }
    }

    private static byte[] readBytes(FileChannel ch, long pos, int length) throws IOException {
        byte[] bytes = new byte[length];
        readFully(ch, ByteBuffer.wrap(bytes), pos);
        return bytes;
    }

    /** Recordings left behind by a crash or a forced quit. */
    public static List<Path> unfinished(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(EXTENSION)).sorted().toList();
        }
    }
}
