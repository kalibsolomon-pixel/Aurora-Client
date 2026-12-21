package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class MemoryStorageTest {
    @Test void restorePreservesSidecarsAndNeverOverwrites(@TempDir Path dir) throws Exception {
        Path clip = Files.writeString(dir.resolve("Game" + MemoryClipFile.EXTENSION), "clip");
        Files.writeString(MemoryEdits.pathFor(clip), "edits");
        Files.writeString(MemoryLibrary.thumbnailPath(clip), "png");
        MemoryStorage.trash(clip);
        assertEquals(12, MemoryStorage.inspect(dir).trash());
        Files.writeString(clip, "new");
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> MemoryStorage.restoreLatest(dir));
        assertEquals("new", Files.readString(clip));
        Files.delete(clip);
        assertEquals(clip, MemoryStorage.restoreLatest(dir));
        assertEquals("edits", Files.readString(MemoryEdits.pathFor(clip)));
        assertEquals("png", Files.readString(MemoryLibrary.thumbnailPath(clip)));
        assertEquals(12, MemoryStorage.inspect(dir).clips());
        assertNull(MemoryStorage.restoreLatest(dir));
    }

    @Test void browseAndRestoreAsPreserveBothCopies(@TempDir Path dir) throws Exception {
        Path a = dir.resolve("A" + MemoryClipFile.EXTENSION);
        Path older = MemoryStorage.trash(Files.writeString(a, "first"));
        Path newer = MemoryStorage.trash(Files.writeString(a, "second"));
        Files.writeString(a, "current");
        assertEquals(java.util.List.of(newer, older), MemoryStorage.deleted(dir));
        assertThrows(java.io.IOException.class, () -> MemoryStorage.restore(dir, older, "../outside"));
        assertEquals("first", Files.readString(MemoryStorage.restore(dir, older, "Recovered")));
        assertEquals("current", Files.readString(a));
        assertEquals(java.util.List.of(newer), MemoryStorage.deleted(dir));
    }

    @Test void recordingNeedsRoomForFinalization() {
        assertFalse(MemoryStorage.hasRoom(300L << 20, 44L << 20));
        assertTrue(MemoryStorage.hasRoom(300L << 20, 43L << 20));
    }

    @Test void indexReconcilesGrowthDeletionAndIncompleteScans(@TempDir Path dir) throws Exception {
        try (var index = new MemoryUsageIndex()) {
            Path clip = Files.writeString(dir.resolve("clip"), "1234");
            assertEquals(4, index.bytes(dir, 2));
            Files.writeString(dir.resolve("other"), "123");
            assertEquals(7, index.bytes(dir, 100));
            Files.writeString(clip, "123456");
            awaitBytes(index, dir, 9);
            Files.delete(clip);
            awaitBytes(index, dir, 3);
        }
    }

    @Test void transientNamesDoNotRescanTheLibrary(@TempDir Path dir) throws Exception {
        try (var index = new MemoryUsageIndex()) {
            Path exports = Files.createDirectory(dir.resolve("exports"));
            assertEquals(0, index.bytes(dir, 100));
            for (int i = 1; i <= 5; i++) {
                Files.move(Files.writeString(dir.resolve("clip.tmp"), "a"), dir.resolve("clip" + i));
                Path work = Files.createDirectory(exports.resolve(".memory-" + i));
                Files.move(Files.writeString(work.resolve("part"), "bc"), exports.resolve(i + ".mp4"));
                Files.delete(work);
                awaitBytes(index, dir, i * 3L);
            }
            assertEquals(1, index.builds());
        }
    }

    private static void awaitBytes(MemoryUsageIndex index, Path dir, long expected) throws Exception {
        for (int i = 0; i < 100 && index.bytes(dir, 100) != expected; i++) Thread.sleep(10);
        assertEquals(expected, index.bytes(dir, 100));
    }

    @Test void monitorCanStopAnyPassAndReserveOnlyRemainingBytes(@TempDir Path dir) throws Exception {
        var process = new MemoryExportProcess();
        Path output = dir.resolve("output");
        process.reserve(100, output);
        assertEquals(100, process.remaining());
        Files.writeString(output, "1234");
        assertEquals(96, process.remaining());
        String executable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process child = process.start(new ProcessBuilder(executable, "-version"));
        process.stop();
        assertTrue(child.waitFor(5, java.util.concurrent.TimeUnit.SECONDS));
        assertThrows(java.io.IOException.class, () -> process.start(new ProcessBuilder(executable, "-version")));
    }

    @Test void budgetCountsTrashAndKeepsFreeReserve() {
        var usage = new MemoryStorage.Usage(0, 0, 0, 1L << 30, 512L << 20);
        assertEquals(0, usage.allowance(1));
        assertEquals(256L << 20, usage.allowance(0));
        assertEquals(0, new MemoryStorage.Usage(0, 0, 0, 0, 1).allowance(0));
    }
}
