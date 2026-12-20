package com.aurora.client.config;

import java.util.function.ObjIntConsumer;
import java.util.function.ToIntFunction;

/** A profile slider. Its getter also reads the effective release default for reset. */
public record IntSetting(String field, String label, int min, int max, int step,
                         ToIntFunction<AuroraConfig> read, ObjIntConsumer<AuroraConfig> write) {
    public int get(AuroraConfig config) { return read.applyAsInt(config); }
    public void set(AuroraConfig config, int value) { write.accept(config, value); }

    public boolean accepts(int value) {
        return value >= min && value <= max && (value - min) % step == 0;
    }
}
