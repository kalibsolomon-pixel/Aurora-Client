package com.aurora.client.memory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Minimal RIFF/WAVE writer for 16-bit signed little-endian stereo PCM.
 *
 * <p>Writes a placeholder 44-byte header on open, streams PCM chunks
 * sequentially, and patches the RIFF and {@code data} chunk sizes on
 * {@link #close()}.
 */
public final class MemoryWavWriter implements AutoCloseable {
    public static final int HEADER_BYTES = 44;
    private static final long MAX_WAV_DATA_BYTES = 0xFFFF_FFFFL - 36L;

    private final FileChannel channel;
    private final int sampleRate;
    private final int channels;
    private final int bitsPerSample;
    private long dataBytes;
    private boolean closed;

    public MemoryWavWriter(Path path, int sampleRate, int channels, int bitsPerSample) throws IOException {
        if (sampleRate <= 0 || channels <= 0 || (bitsPerSample != 8 && bitsPerSample != 16)) {
            throw new IllegalArgumentException("Unsupported WAV format");
        }
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.bitsPerSample = bitsPerSample;
        this.channel = FileChannel.open(path,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        try {
            writeFully(headerBytes(0));
        } catch (IOException | RuntimeException e) {
            try {
                this.channel.close();
            } catch (IOException ignored) { }
            throw e;
        }
    }

    public MemoryWavWriter(Path path) throws IOException {
        this(path, MemoryExportAudioPlan.SAMPLE_RATE, MemoryExportAudioPlan.CHANNELS, MemoryExportAudioPlan.BITS_PER_SAMPLE);
    }

    /** Appends raw little-endian PCM bytes. */
    public void writePcm(byte[] pcm, int offset, int length) throws IOException {
        if (closed) throw new IOException("WAV writer is closed");
        if (length <= 0) return;
        writeFully(ByteBuffer.wrap(pcm, offset, length));
        dataBytes += length;
    }

    /** Packs interleaved 16-bit PCM samples into {@code dest} as little-endian bytes and returns the byte count. */
    public static int packShortSamplesLittleEndian(short[] samples, int sampleCount, byte[] dest) {
        int byteCount = sampleCount * 2;
        for (int i = 0; i < sampleCount; i++) {
            short s = samples[i];
            int o = i << 1;
            dest[o] = (byte) s;
            dest[o + 1] = (byte) (s >>> 8);
        }
        return byteCount;
    }

    public long dataBytes() { return dataBytes; }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            long clamped = Math.min(dataBytes, MAX_WAV_DATA_BYTES);
            channel.position(0);
            writeFully(headerBytes(clamped));
        } finally {
            channel.close();
        }
    }

    private ByteBuffer headerBytes(long payloadBytes) {
        int blockAlign = channels * (bitsPerSample / 8);
        int byteRate = sampleRate * blockAlign;
        ByteBuffer hdr = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        hdr.put((byte) 'R').put((byte) 'I').put((byte) 'F').put((byte) 'F');
        hdr.putInt((int) (36L + payloadBytes));
        hdr.put((byte) 'W').put((byte) 'A').put((byte) 'V').put((byte) 'E');
        hdr.put((byte) 'f').put((byte) 'm').put((byte) 't').put((byte) ' ');
        hdr.putInt(16);
        hdr.putShort((short) 1); // PCM
        hdr.putShort((short) channels);
        hdr.putInt(sampleRate);
        hdr.putInt(byteRate);
        hdr.putShort((short) blockAlign);
        hdr.putShort((short) bitsPerSample);
        hdr.put((byte) 'd').put((byte) 'a').put((byte) 't').put((byte) 'a');
        hdr.putInt((int) payloadBytes);
        hdr.flip();
        return hdr;
    }

    private void writeFully(ByteBuffer buf) throws IOException {
        while (buf.hasRemaining()) {
            channel.write(buf);
        }
    }
}
