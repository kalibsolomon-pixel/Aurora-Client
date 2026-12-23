package com.aurora.client.hud;

/**
 * Two-phase sequential index-buffer resolution shared with version adapters that batch multiple
 * draw slots sharing {@code RenderSystem.AutoStorageIndexBuffer} instances.
 *
 * <p>Phase 1 grows every shared buffer to its frame maximum before Phase 2 captures the final
 * buffer handles and index types. Without two phases, a larger later slot with the same primitive
 * topology can reallocate and close the buffer already stored for an earlier slot.
 */
final class SequentialIndexBuffers {
    interface Source<T, B, K> {
        void ensureCapacity(T topology, int indexCount);
        B currentBuffer(T topology, int indexCount);
        K currentType(T topology);
    }

    static <T, B, K> void resolve(T[] topologies, int[] counts, int used,
                                  Source<T, B, K> source, B[] outBuffers, K[] outTypes) {
        for (int i = 0; i < used; i++) {
            T topology = topologies[i];
            if (topology != null) source.ensureCapacity(topology, counts[i]);
        }
        for (int i = 0; i < used; i++) {
            T topology = topologies[i];
            if (topology == null) continue;
            outBuffers[i] = source.currentBuffer(topology, counts[i]);
            outTypes[i] = source.currentType(topology);
        }
    }

    private SequentialIndexBuffers() {}
}
