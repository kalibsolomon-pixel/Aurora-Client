package com.aurora.client.screenshot;

import com.aurora.client.screenshot.ScreenshotRedaction.Rect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ScreenshotRedactionTest {
    @Test
    void dragRoundsOutwardsAndClampsInBothDirections() {
        assertEquals(new Rect(0, 1, 6, 5), ScreenshotRedaction.fromDrag(5.2, 9.3, -2.9, 1.9, 8, 5));
        assertEquals(new Rect(0, 0, 8, 5), ScreenshotRedaction.fromDrag(-2, -1, 20, 20, 8, 5));
        assertTrue(ScreenshotRedaction.fromDrag(9, 3, 10, 4, 8, 5).empty());
    }

    @Test
    void nudgePreservesSizeWhileResizeStopsAtImageEdgesAndOnePixel() {
        var rect = new Rect(2, 2, 4, 4);
        assertEquals(new Rect(3, 1, 5, 3), rect.adjust(1, -1, false, 5, 5));
        assertEquals(new Rect(0, 3, 2, 5), rect.adjust(-30, 30, false, 5, 5));
        assertEquals(new Rect(2, 2, 3, 5), rect.adjust(-30, 30, true, 5, 5));
        assertFalse(rect.contains(4, 3));
        assertTrue(rect.contains(2, 2));
    }

    @Test
    void exportsOpaqueMasksWithoutChangingOriginalOrExistingSibling(@TempDir Path dir) throws Exception {
        int originalColor = 0x40702536;
        var original = new BufferedImage(6, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < original.getHeight(); y++) {
            for (int x = 0; x < original.getWidth(); x++) original.setRGB(x, y, originalColor);
        }
        Path source = dir.resolve("castle.png");
        assertTrue(ImageIO.write(original, "PNG", source.toFile()));
        byte[] originalBytes = Files.readAllBytes(source);
        Path existing = dir.resolve("castle-redacted.png");
        Files.writeString(existing, "keep");

        var image = ImageIO.read(source.toFile());
        ScreenshotRedaction.apply(image.getWidth(), image.getHeight(),
                List.of(new Rect(-3, 1, 3, 3), new Rect(2, 2, 8, 4), new Rect(1, 0, 1, 1)), image::setRGB);
        Path output = ScreenshotIndex.writeRedactedCopy(source, tmp -> {
            if (!ImageIO.write(image, "PNG", tmp.toFile())) throw new IOException("PNG writer unavailable");
        });
        assertEquals("castle-redacted_2.png", output.getFileName().toString());
        var redacted = ImageIO.read(output.toFile());
        assertEquals(6, redacted.getWidth());
        assertEquals(4, redacted.getHeight());
        for (int y = 0; y < redacted.getHeight(); y++) {
            for (int x = 0; x < redacted.getWidth(); x++) {
                boolean masked = (x < 3 && y >= 1 && y < 3) || (x >= 2 && y >= 2);
                assertEquals(masked ? 0xFF000000 : originalColor, redacted.getRGB(x, y), x + "," + y);
            }
        }
        assertArrayEquals(originalBytes, Files.readAllBytes(source));
        assertEquals("keep", Files.readString(existing));
    }

    @Test
    void concurrentSavesGetDistinctNamesAndFailedEncodingLeavesNoPartialFiles(@TempDir Path dir) throws Exception {
        Path source = Files.writeString(dir.resolve("castle.png"), "source");
        CyclicBarrier writersReady = new CyclicBarrier(2);
        Callable<Path> task = () -> ScreenshotIndex.writeRedactedCopy(source, temp -> {
            try { writersReady.await(5, TimeUnit.SECONDS); }
            catch (Exception e) { throw new IOException(e); }
            Files.writeString(temp, "encoded");
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(task);
            var second = pool.submit(task);
            assertEquals(Set.of(dir.resolve("castle-redacted.png"), dir.resolve("castle-redacted_2.png")),
                    Set.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS)));
        }
        assertThrows(IOException.class, () -> ScreenshotIndex.writeRedactedCopy(source, temp -> {
            Files.writeString(temp, "incomplete");
            throw new IOException("encoder failed");
        }));
        try (var files = Files.list(dir)) {
            assertEquals(3, files.count());
        }
        assertEquals("source", Files.readString(source));
    }
}
