package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemoryLibraryTest {
    private record StubItem(String name, MemoryClipFile.Meta meta, long bytes) implements MemoryLibrary.Item {}

    private static StubItem item(String name, Instant recordedAt, long durationMs, long bytes) {
        return new StubItem(name, new MemoryClipFile.Meta("26.3", 775, recordedAt, durationMs, false, null), bytes);
    }

    @Test
    void thumbnailSidecarSitsBesideClipAndEdits() {
        Path clip = Path.of("memories", "2026-12-10_03.30.00.aurora-memory");
        assertEquals(Path.of("memories", "2026-12-10_03.30.00.aurora-memory.png"),
                MemoryLibrary.thumbnailPath(clip));
        assertEquals(MemoryEdits.pathFor(clip).getParent(), MemoryLibrary.thumbnailPath(clip).getParent());
        assertNotEquals(MemoryEdits.pathFor(clip), MemoryLibrary.thumbnailPath(clip));
    }

    @Test
    void scaledSizeDownscalesPreservingAspectAndNeverUpscales() {
        assertEquals(new MemoryLibrary.Size(256, 144), MemoryLibrary.scaledSize(1920, 1080, 256));
        assertEquals(new MemoryLibrary.Size(256, 144), MemoryLibrary.scaledSize(1280, 720, 256));
        assertEquals(new MemoryLibrary.Size(256, 144), MemoryLibrary.scaledSize(854, 480, 256));
        assertEquals(new MemoryLibrary.Size(200, 120), MemoryLibrary.scaledSize(200, 120, 256));
        assertEquals(new MemoryLibrary.Size(256, 1), MemoryLibrary.scaledSize(5120, 1, 256));
        assertEquals(new MemoryLibrary.Size(1, 1), MemoryLibrary.scaledSize(0, 100, 256));
    }

    @Test
    void sortOrdersMatchNewestOldestLongestLargest() {
        StubItem a = item("alpha", Instant.parse("2026-12-08T10:00:00Z"), 90_000, 20_000_000);
        StubItem b = item("beta", Instant.parse("2026-12-10T10:00:00Z"), 30_000, 5_000_000);
        StubItem c = item("gamma", Instant.parse("2026-12-09T10:00:00Z"), 240_000, 50_000_000);
        List<StubItem> items = List.of(a, b, c);

        assertEquals(List.of(b, c, a), MemoryLibrary.filterAndSort(items, "", MemoryLibrary.Sort.NEWEST));
        assertEquals(List.of(a, c, b), MemoryLibrary.filterAndSort(items, "", MemoryLibrary.Sort.OLDEST));
        assertEquals(List.of(c, a, b), MemoryLibrary.filterAndSort(items, "", MemoryLibrary.Sort.LONGEST));
        assertEquals(List.of(c, a, b), MemoryLibrary.filterAndSort(items, "", MemoryLibrary.Sort.LARGEST));
    }

    @Test
    void searchFiltersByNameCaseInsensitivelyAndMultiTerm() {
        StubItem a = item("Clutch Bedwars Finals", Instant.parse("2026-12-09T10:00:00Z"), 60_000, 12_000_000);
        StubItem b = item("Survival Base Tour", Instant.parse("2026-12-10T10:00:00Z"), 180_000, 30_000_000);
        StubItem c = item("Bedwars Rush", Instant.parse("2026-12-08T10:00:00Z"), 45_000, 8_000_000);
        List<StubItem> items = List.of(a, b, c);

        assertEquals(List.of(a, c), MemoryLibrary.filterAndSort(items, "bedwars", MemoryLibrary.Sort.NEWEST));
        assertEquals(List.of(c, a), MemoryLibrary.filterAndSort(items, "BEDWARS", MemoryLibrary.Sort.OLDEST));
        assertEquals(List.of(a), MemoryLibrary.filterAndSort(items, "finals clutch", MemoryLibrary.Sort.NEWEST));
        assertTrue(MemoryLibrary.filterAndSort(items, "nonexistent", MemoryLibrary.Sort.NEWEST).isEmpty());
    }

    @Test
    void formattingAndStreamerModeLabels() {
        assertEquals("512 B", MemoryLibrary.formatSize(512));
        assertEquals("24 KB", MemoryLibrary.formatSize(24 * 1024));
        assertEquals("14.5 MB", MemoryLibrary.formatSize((long) (14.5 * 1024 * 1024)));
        assertEquals("250 MB", MemoryLibrary.formatSize(250L * 1024 * 1024));
        assertEquals("1.50 GB", MemoryLibrary.formatSize((long) (1.5 * 1024 * 1024 * 1024)));

        Instant now = Instant.parse("2026-12-10T03:00:00Z");
        MemoryClipFile.Meta clipSp = new MemoryClipFile.Meta("26.3", 775, now, 60_000, false, null);
        MemoryClipFile.Meta recP1 = clipSp.asRecording(1);
        MemoryClipFile.Meta recP2 = new MemoryClipFile.Meta("26.3", 775, now, 60_000, true, "play.example.net").asRecording(2);
        MemoryClipFile.Meta mpHidden = new MemoryClipFile.Meta("26.3", 775, now, 60_000, true, null);

        assertEquals("Clip", MemoryLibrary.kindLabel(clipSp));
        assertEquals("Recording", MemoryLibrary.kindLabel(recP1));
        assertEquals("Recording part 2", MemoryLibrary.kindLabel(recP2));

        assertEquals("0 markers", MemoryLibrary.markerLabel(0));
        assertEquals("1 marker", MemoryLibrary.markerLabel(1));
        assertEquals("4 markers", MemoryLibrary.markerLabel(4));

        assertEquals("Singleplayer", MemoryLibrary.serverLabel(clipSp, false));
        assertEquals("play.example.net", MemoryLibrary.serverLabel(recP2, false));
        assertNull(MemoryLibrary.serverLabel(mpHidden, false));
        assertNull(MemoryLibrary.serverLabel(clipSp, true));
        assertNull(MemoryLibrary.serverLabel(recP2, true));
    }

    @Test
    void recordingFinishCarriesOrDeletesThumbnailSidecar(@TempDir Path dir) throws IOException {
        MemoryClipFile.Meta meta = new MemoryClipFile.Meta("26.3", 775,
                Instant.parse("2026-12-10T03:00:00Z"), 0, false, null).asRecording(1);

        // Finished recording carries its thumbnail sidecar to the clip path.
        MemoryRecordingFile rec = MemoryRecordingFile.create(dir, meta, new byte[]{1, 2});
        Path recThumb = MemoryLibrary.thumbnailPath(rec.file());
        Files.write(recThumb, new byte[]{(byte) 0x89, 'P', 'N', 'G'});
        MemoryRecords.Bytes seg = new MemoryRecords.Bytes(64);
        seg.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 0, new byte[0], 0, 0);
        seg.writeRecord(MemoryRecordKind.KEYFRAME_END, 100, new byte[0], 0, 0);
        rec.appendRecords(seg.toByteArray());
        rec.close();

        Path clip = MemoryRecordingFile.finish(rec.file(), dir);
        assertNotNull(clip);
        assertFalse(Files.exists(recThumb));
        assertTrue(Files.isRegularFile(MemoryLibrary.thumbnailPath(clip)));

        // Too-short recording (no keyframe) deletes its thumbnail sidecar too.
        MemoryRecordingFile shortRec = MemoryRecordingFile.create(dir, meta, new byte[]{1, 2});
        Path shortThumb = MemoryLibrary.thumbnailPath(shortRec.file());
        Files.write(shortThumb, new byte[]{(byte) 0x89, 'P', 'N', 'G'});
        shortRec.close();

        assertNull(MemoryRecordingFile.finish(shortRec.file(), dir));
        assertFalse(Files.exists(shortThumb));
    }
}
