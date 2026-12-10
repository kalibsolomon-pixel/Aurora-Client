package com.aurora.client.memory;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Writes an opaque 24-bit RGB PNG directly from a bottom-to-top 32-bit RGBA
 * framebuffer copy. Flips rows on the fly and drops the framebuffer's unused
 * alpha byte so the PNG is always opaque, using standard zlib ({@link Deflater})
 * with PNG Sub filtering and reusable per-worker buffers (no per-frame
 * allocation growth).
 */
public final class MemoryPngWriter {
    private static final byte[] SIGNATURE = {
            (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'
    };
    private static final byte[] IHDR_TYPE = {'I', 'H', 'D', 'R'};
    private static final byte[] IDAT_TYPE = {'I', 'D', 'A', 'T'};
    private static final byte[] IEND_TYPE = {'I', 'E', 'N', 'D'};
    /** Sub filter (1) is fast and compresses smooth 3D gradients well. */
    private static final byte FILTER_SUB = 1;
    private static final int BYTES_PER_PIXEL_RGB = 3;

    private MemoryPngWriter() {}

    /**
     * Reusable per-worker scratch buffers and zlib compressor. Not thread-safe;
     * borrow one per concurrent frame write and close it when the export ends.
     */
    public static final class Scratch implements AutoCloseable {
        final Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        final CRC32 crc = new CRC32();
        final byte[] ihdr = new byte[13];
        final byte[] header = new byte[8];
        final byte[] trailer = new byte[4];
        final byte[] deflateChunk = new byte[16 * 1024];
        byte[] filteredRow = new byte[0];
        byte[] compressed = new byte[64 * 1024];
        int compressedLen;
        private boolean closed;

        void ensureRowCapacity(int length) {
            if (filteredRow.length < length) filteredRow = new byte[length];
        }

        void appendCompressed(byte[] chunk, int len) {
            int needed = compressedLen + len;
            if (needed > compressed.length) {
                int next = compressed.length;
                while (next < needed) next = Math.max(needed, next + (next >>> 1));
                compressed = Arrays.copyOf(compressed, next);
            }
            System.arraycopy(chunk, 0, compressed, compressedLen, len);
            compressedLen = needed;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            deflater.end();
        }
    }

    /** Encodes {@code bottomUpRgba} ({@code width * height * 4} bytes) as an opaque PNG at {@code path}. */
    public static void writeOpaqueBottomUp(Path path, byte[] bottomUpRgba, int width, int height, Scratch scratch)
            throws IOException {
        try (OutputStream out = Files.newOutputStream(path)) {
            writeOpaqueBottomUp(out, bottomUpRgba, width, height, scratch);
        }
    }

    /** Encodes {@code bottomUpRgba} ({@code width * height * 4} bytes) as an opaque PNG to {@code out}. */
    public static void writeOpaqueBottomUp(OutputStream out, byte[] bottomUpRgba, int width, int height, Scratch scratch)
            throws IOException {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("dimensions must be positive");
        int rgbaStride = width * 4;
        if (bottomUpRgba.length < rgbaStride * height) {
            throw new IllegalArgumentException("framebuffer shorter than width * height * 4");
        }
        int rowBytes = 1 + width * BYTES_PER_PIXEL_RGB;
        scratch.ensureRowCapacity(rowBytes);
        byte[] row = scratch.filteredRow;

        Deflater deflater = scratch.deflater;
        deflater.reset();
        scratch.compressedLen = 0;
        byte[] deflateBuf = scratch.deflateChunk;

        for (int y = height - 1; y >= 0; y--) {
            int src = y * rgbaStride;
            row[0] = FILTER_SUB;
            int prevR = 0, prevG = 0, prevB = 0;
            int dst = 1;
            for (int x = 0; x < width; x++) {
                int r = bottomUpRgba[src] & 0xFF;
                int g = bottomUpRgba[src + 1] & 0xFF;
                int b = bottomUpRgba[src + 2] & 0xFF;
                src += 4;
                row[dst] = (byte) (r - prevR);
                row[dst + 1] = (byte) (g - prevG);
                row[dst + 2] = (byte) (b - prevB);
                dst += 3;
                prevR = r;
                prevG = g;
                prevB = b;
            }
            deflater.setInput(row, 0, rowBytes);
            while (!deflater.needsInput()) {
                int n = deflater.deflate(deflateBuf, 0, deflateBuf.length);
                if (n > 0) scratch.appendCompressed(deflateBuf, n);
            }
        }
        deflater.finish();
        while (!deflater.finished()) {
            int n = deflater.deflate(deflateBuf, 0, deflateBuf.length);
            if (n > 0) scratch.appendCompressed(deflateBuf, n);
        }

        out.write(SIGNATURE);

        byte[] ihdr = scratch.ihdr;
        putInt(ihdr, 0, width);
        putInt(ihdr, 4, height);
        ihdr[8] = 8;  // bit depth
        ihdr[9] = 2;  // color type: truecolor RGB (opaque)
        ihdr[10] = 0; // compression: deflate
        ihdr[11] = 0; // filter: adaptive
        ihdr[12] = 0; // interlace: none
        writeChunk(out, IHDR_TYPE, ihdr, 0, ihdr.length, scratch);
        writeChunk(out, IDAT_TYPE, scratch.compressed, 0, scratch.compressedLen, scratch);
        writeChunk(out, IEND_TYPE, ihdr, 0, 0, scratch);
    }

    private static void writeChunk(OutputStream out, byte[] type, byte[] data, int off, int len, Scratch scratch)
            throws IOException {
        byte[] h = scratch.header;
        putInt(h, 0, len);
        h[4] = type[0];
        h[5] = type[1];
        h[6] = type[2];
        h[7] = type[3];
        out.write(h, 0, 8);
        if (len > 0) out.write(data, off, len);

        CRC32 crc = scratch.crc;
        crc.reset();
        crc.update(type, 0, 4);
        if (len > 0) crc.update(data, off, len);
        putInt(scratch.trailer, 0, (int) crc.getValue());
        out.write(scratch.trailer, 0, 4);
    }

    private static void putInt(byte[] buf, int off, int v) {
        buf[off] = (byte) (v >>> 24);
        buf[off + 1] = (byte) (v >>> 16);
        buf[off + 2] = (byte) (v >>> 8);
        buf[off + 3] = (byte) v;
    }
}
