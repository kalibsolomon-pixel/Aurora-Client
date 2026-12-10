package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MemoryPngWriterTest {
    @Test void flipsVerticallyAndForcesOpaqueAcrossSizes(@TempDir Path dir) throws IOException {
        try (MemoryPngWriter.Scratch scratch = new MemoryPngWriter.Scratch()) {
            verifyRoundTrip(dir.resolve("small.png"), 5, 3, scratch);
            verifyRoundTrip(dir.resolve("odd.png"), 137, 89, scratch);
            verifyRoundTrip(dir.resolve("single.png"), 1, 1, scratch);
        }
    }

    @Test void rejectsInvalidInput() {
        try (MemoryPngWriter.Scratch scratch = new MemoryPngWriter.Scratch()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            assertThrows(IllegalArgumentException.class,
                    () -> MemoryPngWriter.writeOpaqueBottomUp(out, new byte[4], 0, 1, scratch));
            assertThrows(IllegalArgumentException.class,
                    () -> MemoryPngWriter.writeOpaqueBottomUp(out, new byte[12], 2, 2, scratch));
        }
    }

    private static void verifyRoundTrip(Path path, int width, int height, MemoryPngWriter.Scratch scratch) throws IOException {
        byte[] bottomUp = new byte[width * height * 4];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = (y * width + x) * 4;
                bottomUp[i] = (byte) ((x * 37 + y * 13) & 0xFF);
                bottomUp[i + 1] = (byte) ((x * 7 + y * 53 + 19) & 0xFF);
                bottomUp[i + 2] = (byte) ((x * 17 + y * 29 + 101) & 0xFF);
                // Arbitrary non-opaque framebuffer alpha must be ignored so the PNG is opaque.
                bottomUp[i + 3] = (byte) ((x + y) & 0x7F);
            }
        }
        MemoryPngWriter.writeOpaqueBottomUp(path, bottomUp, width, height, scratch);
        BufferedImage decoded = ImageIO.read(path.toFile());
        assertNotNull(decoded);
        assertEquals(width, decoded.getWidth());
        assertEquals(height, decoded.getHeight());
        assertFalse(decoded.getColorModel().hasAlpha(), "encoded PNG must be opaque RGB");
        for (int y = 0; y < height; y++) {
            int srcY = height - 1 - y;
            for (int x = 0; x < width; x++) {
                int i = (srcY * width + x) * 4;
                int expected = 0xFF000000
                        | ((bottomUp[i] & 0xFF) << 16)
                        | ((bottomUp[i + 1] & 0xFF) << 8)
                        | (bottomUp[i + 2] & 0xFF);
                assertEquals(expected, decoded.getRGB(x, y), "pixel (" + x + "," + y + ")");
            }
        }

        // Also verify stream overload matches file output when reusing the same Scratch.
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        MemoryPngWriter.writeOpaqueBottomUp(bytes, bottomUp, width, height, scratch);
        BufferedImage fromStream = ImageIO.read(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(decoded.getRGB(0, 0), fromStream.getRGB(0, 0));
        assertEquals(decoded.getRGB(width - 1, height - 1), fromStream.getRGB(width - 1, height - 1));
    }
}
