package com.aurora.client.memory;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class MemoryProgressTest {
    private final MemoryProgress progress = new MemoryProgress();
    private final Path file = Path.of("game.aurora-memory");
    private final MemoryClipFile.Meta meta = new MemoryClipFile.Meta("26.3", 777, Instant.EPOCH, 70_000, false, null);

    @Test void positionsUseTheViewerClockAndClearAtEitherEnd() {
        progress.remember(file, meta, 15_000, 60_000);
        assertEquals(15_000, progress.get(file, meta).offsetMs());
        assertEquals(0.25f, progress.get(file, meta).fraction());
        progress.remember(file, meta, 59_900, 60_000);
        assertNull(progress.get(file, meta));
        progress.remember(file, meta, 500, 60_000);
        assertNull(progress.get(file, meta));
    }

    @Test void followsRenamesButNotAReplacementOrDeletion() {
        Path next = Path.of("renamed.aurora-memory");
        progress.remember(file, meta, 12_000, 60_000);
        progress.renamed(file, next);
        assertNull(progress.get(file, meta));
        assertEquals(12_000, progress.get(next, meta).offsetMs());
        var replacement = new MemoryClipFile.Meta("26.3", 777, Instant.ofEpochSecond(5), 70_000, false, null);
        assertNull(progress.get(next, replacement));
        progress.forget(next);
        assertNull(progress.get(next, meta));
    }

    @Test void historyIsBoundedAndNeverCrossesSessions() {
        progress.remember(file, meta, 5_000, 60_000);
        assertNull(new MemoryProgress().get(file, meta));
        for (int i = 0; i < MemoryProgress.LIMIT; i++)
            progress.remember(Path.of("game" + i), meta, 5_000, 60_000);
        assertNull(progress.get(file, meta));
    }
}
