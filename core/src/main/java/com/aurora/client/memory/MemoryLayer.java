package com.aurora.client.memory;

import java.util.Collection;

/** A part of the picture the viewer can leave out of a clip and its exports (ADR 0012). */
public enum MemoryLayer {
    CHAT("Chat"), BOSS_BAR("Boss Bar"), TITLES("Titles"), SCOREBOARD("Scoreboard"), ACTION_BAR("Action Bar"),
    BLOCKS("Blocks"), ENTITIES("Entities"), PLAYERS("Players"), PARTICLES("Particles"), SKY("Sky"), FOG("Fog");

    public final String label;

    MemoryLayer(String label) { this.label = label; }

    public int bit() { return 1 << ordinal(); }

    /** The layers as bits, for checks made for every entity drawn. */
    public static int mask(Collection<MemoryLayer> layers) {
        int mask = 0;
        for (MemoryLayer layer : layers) mask |= layer.bit();
        return mask;
    }
}
