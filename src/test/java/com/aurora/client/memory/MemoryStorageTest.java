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

    @Test void budgetCountsTrashAndKeepsFreeReserve() {
        var usage = new MemoryStorage.Usage(0, 0, 0, 1L << 30, 512L << 20);
        assertEquals(0, usage.allowance(1));
        assertEquals(256L << 20, usage.allowance(0));
        assertEquals(0, new MemoryStorage.Usage(0, 0, 0, 0, 1).allowance(0));
    }
}
