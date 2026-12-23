package com.aurora.client.memory;

/** The audio codecs an export can be written with. The lossless ones have no bitrate. */
public enum MemoryAudioCodec {
    AAC("AAC", "aac"), OPUS("Opus", "libopus"), FLAC("FLAC", "flac"), PCM("PCM (WAV)", "pcm_s16le");

    public final String label;
    final String ffmpegName;

    MemoryAudioCodec(String label, String ffmpegName) {
        this.label = label;
        this.ffmpegName = ffmpegName;
    }

    public boolean hasBitrate() { return this == AAC || this == OPUS; }
}
