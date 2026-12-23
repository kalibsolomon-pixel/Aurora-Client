package com.aurora.client.memory;

/** The video codecs an export can be written with (ADR 0012); which encoder makes them depends on the FFmpeg build. */
public enum MemoryVideoCodec {
    H264("H.264"), HEVC("H.265 (HEVC)"), AV1("AV1"), VP9("VP9"), VP8("VP8"), PRORES("ProRes");

    public final String label;

    MemoryVideoCodec(String label) { this.label = label; }
}
