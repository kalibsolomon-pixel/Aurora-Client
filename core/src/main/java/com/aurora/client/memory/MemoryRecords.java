package com.aurora.client.memory;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * The byte layout of Memory records: {@code kind (1 byte) | time ms (varlong) |
 * payload length (varint) | payload}. Times are milliseconds since the
 * recording session started.
 */
public final class MemoryRecords {
    private MemoryRecords() {}

    /** Verify the configuration framing before leaving a live world. Native decoders run later. */
    public static void checkConfiguration(byte[] header) {
        if (header.length == 0) throw new IllegalStateException("missing configuration");
        Cursor cursor = new Cursor(header);
        while (cursor.next()) {
            if (cursor.kind() != MemoryRecordKind.PACKET || cursor.length() == 0)
                throw new IllegalStateException("invalid configuration record");
        }
    }

    /** A growable byte array that records are appended to. Not thread-safe. */
    public static final class Bytes {
        private byte[] data;
        private int size;

        public Bytes(int initialCapacity) {
            data = new byte[Math.max(16, initialCapacity)];
        }

        /** Wraps a recycled backing buffer; callers must not retain external references to {@code buffer}. */
        Bytes(byte[] buffer) {
            data = buffer != null && buffer.length >= 16 ? buffer : new byte[64 * 1024];
        }

        public int size() { return size; }

        public byte[] toByteArray() { return Arrays.copyOf(data, size); }

        /** Direct access to the backing array for zero-copy handoff (valid up to {@link #size()}). */
        byte[] backingArray() { return data; }

        public void clear() { size = 0; }

        /** Clears and releases oversized backing storage so memory is freed promptly when Memory stops. */
        public void reset() {
            size = 0;
            if (data.length > 64) data = new byte[0];
        }

        /** Shrinks the backing array to its exact written size (e.g. session header once play begins). */
        public void trimToSize() {
            if (data.length != size) data = Arrays.copyOf(data, size);
        }

        public void writeRecord(byte kind, long timeMs, byte[] payload, int offset, int length) {
            ensure(1 + 10 + 5 + length);
            data[size++] = kind;
            writeVarLong(timeMs);
            writeVarInt(length);
            if (length > 0) {
                System.arraycopy(payload, offset, data, size, length);
                size += length;
            }
        }

        /** Writes only the record header (kind, time, payload length) and returns the offset to copy payload into. */
        int beginPayload(byte kind, long timeMs, int length) {
            ensure(1 + varLongSize(timeMs) + varIntSize(length) + length);
            data[size++] = kind;
            writeVarLong(timeMs);
            writeVarInt(length);
            int start = size;
            size += length;
            return start;
        }

        /** Stream kept records directly into the output, growing only as the payload arrives. */
        void readRecord(InputStream in, byte kind, long timeMs, int length) throws IOException {
            if (length < 0 || length > Integer.MAX_VALUE - 64 - size) throw new IOException("Memory stream too large");
            ensure(16);
            data[size++] = kind;
            writeVarLong(timeMs);
            writeVarInt(length);
            while (length > 0) {
                int chunk = Math.min(length, 1 << 16);
                ensure(chunk);
                if (in.readNBytes(data, size, chunk) != chunk) throw new IOException("truncated Memory stream");
                size += chunk;
                length -= chunk;
            }
        }

        private static int varIntSize(int value) {
            int n = 1;
            while ((value & ~0x7F) != 0) { n++; value >>>= 7; }
            return n;
        }

        private static int varLongSize(long value) {
            int n = 1;
            while ((value & ~0x7FL) != 0) { n++; value >>>= 7; }
            return n;
        }

        public void writeRecordExact(byte kind, long timeMs, byte[] payload, int offset, int length) {
            ensure(1 + varLongSize(timeMs) + varIntSize(length) + length);
            data[size++] = kind;
            writeVarLong(timeMs);
            writeVarInt(length);
            if (length > 0) {
                System.arraycopy(payload, offset, data, size, length);
                size += length;
            }
        }

        private void writeVarInt(int value) {
            while ((value & ~0x7F) != 0) {
                data[size++] = (byte) ((value & 0x7F) | 0x80);
                value >>>= 7;
            }
            data[size++] = (byte) value;
        }

        private void writeVarLong(long value) {
            while ((value & ~0x7FL) != 0) {
                data[size++] = (byte) ((value & 0x7F) | 0x80);
                value >>>= 7;
            }
            data[size++] = (byte) value;
        }

        private void ensure(int extra) {
            if (size + extra <= data.length) return;
            int next = Math.max(data.length == 0 ? 64 : data.length * 2, size + extra);
            data = Arrays.copyOf(data, next);
        }
    }

    /** Zero-allocation cursor over records written by {@link Bytes}. */
    public static final class Cursor {
        private final byte[] data;
        private int pos;
        private final int end;
        private byte kind;
        private long timeMs;
        private int offset;
        private int length;

        public Cursor(byte[] data) { this(data, 0, data.length); }

        public Cursor(byte[] data, int offset, int length) {
            java.util.Objects.checkFromIndexSize(offset, length, data.length);
            this.data = data;
            this.pos = offset;
            this.end = offset + length;
        }

        public boolean next() {
            if (pos >= end) return false;
            kind = data[pos++];
            timeMs = readVarLong();
            int len = readVarInt();
            if (len < 0 || len > end - pos) throw new IllegalStateException("truncated record");
            offset = pos;
            length = len;
            pos += len;
            return true;
        }

        /** Where the record after the current one starts. */
        public int position() { return pos; }

        public byte kind() { return kind; }
        public long timeMs() { return timeMs; }
        public byte[] array() { return data; }
        public int offset() { return offset; }
        public int length() { return length; }

        private int readVarInt() {
            int value = 0;
            for (int shift = 0; shift < 35; shift += 7) {
                if (pos >= end) throw new IllegalStateException("truncated varint");
                byte b = data[pos++];
                if (shift == 28 && (b & 0xF8) != 0) throw new IllegalStateException("record length overflow");
                value |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return value;
            }
            throw new IllegalStateException("varint too long");
        }

        private long readVarLong() {
            long value = 0;
            for (int shift = 0; shift < 70; shift += 7) {
                if (pos >= end) throw new IllegalStateException("truncated varlong");
                byte b = data[pos++];
                if (shift == 63 && (b & 0xFE) != 0) throw new IllegalStateException("record time overflow");
                value |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return value;
            }
            throw new IllegalStateException("varlong too long");
        }
    }

    /** One decoded record; {@code payload} is a view into the reader's array. */
    public record Record(byte kind, long timeMs, byte[] array, int offset, int length) {
        public byte[] payload() { return Arrays.copyOfRange(array, offset, offset + length); }
    }

    /** Reads records back from a byte array written by {@link Bytes}. */
    public static final class Reader {
        private final Cursor cursor;

        public Reader(byte[] data) { this(data, 0, data.length); }

        public Reader(byte[] data, int offset, int length) {
            cursor = new Cursor(data, offset, length);
        }

        public boolean hasNext() { return cursor.position() < cursor.end; }

        public Record next() {
            if (!cursor.next()) throw new IllegalStateException("no more records");
            return new Record(cursor.kind(), cursor.timeMs(), cursor.array(), cursor.offset(), cursor.length());
        }
    }
}
