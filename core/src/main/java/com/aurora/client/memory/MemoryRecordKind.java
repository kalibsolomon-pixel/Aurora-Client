package com.aurora.client.memory;

/**
 * What a record in a Memory stream is (ADR 0012).
 *
 * <p>A payload is one clientbound packet as the game's own codec writes it
 * (packet id first). Keyframe, bundle and cut markers have an empty payload.
 */
public final class MemoryRecordKind {
    /** A packet the server sent, in the order the client received it. */
    public static final byte PACKET = 0;
    /**
     * A packet built from the client's state for the keyframe it follows.
     * Playback applies it only when it starts at that keyframe; otherwise it
     * would reload the world mid-clip.
     */
    public static final byte STATE = 1;
    /** A packet built for the local player, whom the server sends nothing about. */
    public static final byte LOCAL = 2;
    /** The packets between this and {@link #BUNDLE_END} arrived as one bundle. */
    public static final byte BUNDLE_BEGIN = 3;
    public static final byte BUNDLE_END = 4;
    /** Starts a keyframe; playback can start here once its {@link #KEYFRAME_END} is in the clip. */
    public static final byte KEYFRAME_BEGIN = 5;
    public static final byte KEYFRAME_END = 6;
    /** A marker the player placed; the payload is its label in UTF-8. */
    public static final byte MARKER = 7;
    /**
     * Recording paused here and resumed at the keyframe that follows: the
     * world between them is unknown, so playback jumps to that keyframe.
     */
    public static final byte CUT = 8;

    /** A trim ends between packets. Keep the final frame until this time without sending a packet. */
    public static final byte END = 9;

    /** Recorded speech, microphone or voice chat ({@link MemoryVoice}). Players without it skip the kind. */
    public static final byte VOICE = 10;

    private MemoryRecordKind() {}

    public static String name(byte kind) {
        return switch (kind) {
            case PACKET -> "packet";
            case STATE -> "state";
            case LOCAL -> "local";
            case BUNDLE_BEGIN -> "bundle_begin";
            case BUNDLE_END -> "bundle_end";
            case KEYFRAME_BEGIN -> "keyframe_begin";
            case KEYFRAME_END -> "keyframe_end";
            case MARKER -> "marker";
            case CUT -> "cut";
            case END -> "end";
            case VOICE -> "voice";
            default -> "unknown_" + kind;
        };
    }
}
