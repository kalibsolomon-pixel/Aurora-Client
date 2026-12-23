package com.aurora.client.memory;

/** The keyframed rows of the editor's timeline (ADR 0012). A row switched off keeps its keys but no longer drives the clip. */
public enum MemoryTrack {
    CAMERA("Camera"), FOV("FOV"), SPEED("Speed"), TIME("Time of Day"), SHAKE("Shake");

    public final String label;

    MemoryTrack(String label) { this.label = label; }
}
