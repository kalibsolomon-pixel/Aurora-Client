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
        String mixin = Files.readString(Path.of(
                "adapters/shared/src/client/java/com/aurora/client/mixin/MinecraftClientRenderMixin.java"));
        assertTrue(mixin.contains("com.aurora.client.diagnostics.Timed.glass(com.aurora.client.hud.WorldGeometryBuffers::frameEnd);"));
    }
}
