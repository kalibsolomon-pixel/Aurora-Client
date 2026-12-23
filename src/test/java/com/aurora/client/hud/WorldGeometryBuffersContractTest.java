package com.aurora.client.hud;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * World overlays stage their vertices in a rotation of frames (2026-12-09). With a single
 * {@code StagedVertexBuffer}, a GPU running a frame behind left its pool with nothing recycled, so
 * each Block Overlay draw created and mapped a fresh GPU buffer and waited for the GPU: 20-40 ms
 * bursts that failed the 3.12.1 overhead gate on 26.3 OpenGL. Both staged adapters must keep it.
 */
class WorldGeometryBuffersContractTest {

    private static String read(String line) throws IOException {
        return Files.readString(Path.of("adapters/minecraft-" + line
                + "/src/client/java/com/aurora/client/hud/WorldGeometryBuffers.java"));
    }

    @Test
    void stagedAdaptersRotateTheirVertexBuffersAcrossFrames() throws IOException {
        for (String line : new String[]{"26.2", "26.3"}) {
            String src = read(line);
            assertTrue(src.contains("private static final int FRAMES = 3;"), line + ": three frames in rotation");
            assertTrue(src.contains("private final StagedVertexBuffer[] ring = new StagedVertexBuffer[FRAMES];"), line);
            assertFalse(src.contains("private final StagedVertexBuffer vertices = new StagedVertexBuffer("),
                    line + ": no single shared staged buffer");
            // Only the instance the last frame drew with is recycled, then the rotation moves on.
            assertTrue(src.contains("if (self == null || !self.drew) return;\n"
                    + "        self.vertices.endFrame();\n"
                    + "        self.drew = false;\n"
                    + "        self.slot = (self.slot + 1) % FRAMES;"), line + ": frame-head rotation");
            assertTrue(src.contains("drew = true;\n        try {\n            vertices.upload();"), line + ": a draw marks its frame");
        }
    }

    @Test
    void theFrameHeadHookStillRecyclesTheOverlays() throws IOException {
        String mixin = com.aurora.client.SourceTree.read("mixin/MinecraftClientRenderMixin.java");
        assertTrue(mixin.contains("com.aurora.client.diagnostics.Timed.glass(com.aurora.client.hud.WorldGeometryBuffers::frameEnd);"));
    }

    @Test
    void sequentialIndexResolutionGrowsSharedBuffersBeforeBindingEarlierSlots() {
        final class FakeBuffer {
            final int capacity;
            boolean closed;
            FakeBuffer(int capacity) { this.capacity = capacity; }
        }
        final class FakeStorage {
            FakeBuffer current;
            String type = "SHORT";
            void ensure(int count) {
                if (current == null || count > current.capacity) {
                    if (current != null) current.closed = true;
                    current = new FakeBuffer(count);
                    type = count > 65_535 ? "INT" : "SHORT";
                }
            }
        }
        var pools = new java.util.HashMap<String, FakeStorage>();
        SequentialIndexBuffers.Source<String, FakeBuffer, String> source = new SequentialIndexBuffers.Source<>() {
            @Override public void ensureCapacity(String topology, int indexCount) {
                pools.computeIfAbsent(topology, k -> new FakeStorage()).ensure(indexCount);
            }
            @Override public FakeBuffer currentBuffer(String topology, int indexCount) {
                FakeStorage s = pools.computeIfAbsent(topology, k -> new FakeStorage());
                s.ensure(indexCount);
                return s.current;
            }
            @Override public String currentType(String topology) {
                return pools.get(topology).type;
            }
        };

        // Mirrors the default-settings trigger: distant mob hitbox (228 LINES indices) followed by
        // a 13-edge stair block outline (234 LINES indices) plus an independent QUADS slot and a sorted null slot.
        String[] topologies = {"LINES", "LINES", "QUADS", null};
        int[] counts = {228, 234, 12, 24};
        FakeBuffer[] outBufs = new FakeBuffer[4];
        String[] outTypes = new String[4];
        SequentialIndexBuffers.resolve(topologies, counts, 4, source, outBufs, outTypes);

        assertFalse(outBufs[0].closed, "earlier LINES slot must not bind a buffer closed by a later growth");
        assertFalse(outBufs[1].closed);
        org.junit.jupiter.api.Assertions.assertSame(outBufs[0], outBufs[1]);
        assertTrue(outBufs[0].capacity >= 234);
        org.junit.jupiter.api.Assertions.assertEquals("SHORT", outTypes[0]);
        org.junit.jupiter.api.Assertions.assertEquals("SHORT", outTypes[1]);
        assertFalse(outBufs[2].closed);
        org.junit.jupiter.api.Assertions.assertNotSame(outBufs[0], outBufs[2]);
        org.junit.jupiter.api.Assertions.assertNull(outBufs[3], "sorted-quad null topology slot must be left untouched");

        // Growth past 65,535 indices upgrades index type from SHORT to INT for every sharing slot.
        String[] wideTopologies = {"LINES", "LINES"};
        int[] wideCounts = {228, 70_000};
        FakeBuffer[] wideBufs = new FakeBuffer[2];
        String[] wideTypes = new String[2];
        SequentialIndexBuffers.resolve(wideTopologies, wideCounts, 2, source, wideBufs, wideTypes);
        assertFalse(wideBufs[0].closed);
        org.junit.jupiter.api.Assertions.assertSame(wideBufs[0], wideBufs[1]);
        org.junit.jupiter.api.Assertions.assertEquals("INT", wideTypes[0]);
        org.junit.jupiter.api.Assertions.assertEquals("INT", wideTypes[1]);
    }

    @Test
    void mc264AdapterUsesTwoPhaseSequentialResolutionAndClosesUnbuiltBuffersOnException() throws IOException {
        String src = read("26.4");
        assertTrue(src.contains("SequentialIndexBuffers.resolve(seqTopologies, indexCounts, used,"),
                "26.4 WorldGeometryBuffers must resolve shared AutoStorageIndexBuffers in two phases");
        assertTrue(src.contains("builders[i] = null;") && src.contains("slotBuffers[i].close();\n                        slotBuffers[i] = null;"),
                "26.4 WorldGeometryBuffers must close and discard unbuilt slot buffers after an exception");
        assertTrue(src.contains("if (sortCompleted) {\n                    sortScratch.clear();\n                } else {\n                    sortScratch.close();\n                    sortScratch = null;\n                }"),
                "26.4 WorldGeometryBuffers must close and discard sortScratch if sorting threw");
    }
}
