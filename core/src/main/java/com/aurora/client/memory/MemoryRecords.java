package com.aurora.client.memory;

import java.util.Arrays;

/**
 * The byte layout of Memory records: {@code kind (1 byte) | time ms (varlong) |
 * payload length (varint) | payload}. Times are milliseconds since the
 * recording session started.
 */
public final class MemoryRecords {
    private MemoryRecords() {}

    /** A growable byte array that records are appended to. Not thread-safe. */
    public static final class Bytes {
        private byte[] data;
        private int size;

        public Bytes(int initialCapacity) {
            data = new byte[Math.max(16, initialCapacity)];
        }

        public int size() { return size; }

        public byte[] toByteArray() { return Arrays.copyOf(data, size); }

        public void clear() { size = 0; }

        public void writeRecord(byte kind, long timeMs, byte[] payload, int offset, int length) {
            ensure(1 + 10 + 5 + length);
            data[size++] = kind;
            writeVarLong(timeMs);
            writeVarInt(length);
            System.arraycopy(payload, offset, data, size, length);
            size += length;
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
            data = Arrays.copyOf(data, Math.max(data.length * 2, size + extra));
        }
    }

    /** One decoded record; {@code payload} is a view into the reader's array. */
    public record Record(byte kind, long timeMs, byte[] array, int offset, int length) {
        public byte[] payload() { return Arrays.copyOfRange(array, offset, offset + length); }
    }

    /** Reads records back from a byte array written by {@link Bytes}. */
    public static final class Reader {
        private final byte[] data;
        private int pos;
        private final int end;

        public Reader(byte[] data) { this(data, 0, data.length); }

        public Reader(byte[] data, int offset, int length) {
            this.data = data;
            this.pos = offset;
            this.end = offset + length;
        }

        public boolean hasNext() { return pos < end; }

        public Record next() {
            if (pos >= end) throw new IllegalStateException("no more records");
            byte kind = data[pos++];
            long time = readVarLong();
            int length = readVarInt();
            if (length < 0 || pos + length > end) throw new IllegalStateException("truncated record");
            Record record = new Record(kind, time, data, pos, length);
            pos += length;
            return record;
        }

        private int readVarInt() {
            int value = 0;
            for (int shift = 0; shift < 35; shift += 7) {
                byte b = data[pos++];
                value |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return value;
            }
            throw new IllegalStateException("varint too long");
        }

        private long readVarLong() {
            long value = 0;
            for (int shift = 0; shift < 70; shift += 7) {
                byte b = data[pos++];
                value |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return value;
            }
            throw new IllegalStateException("varlong too long");
        }
    }
}
