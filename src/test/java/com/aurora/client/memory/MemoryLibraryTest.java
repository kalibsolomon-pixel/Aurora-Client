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
    @Test void generatedTitlesKeepPartsCopiesAndPlayerNamesDistinct() {
        String stamp = "2026-12-12_03.59.23";
        assertEquals("Clip · 03:59:23", MemoryTitle.of(stamp).text());
        assertEquals("Clip · 03:59:23 · Copy 2", MemoryTitle.of(stamp + "_2").text());
        assertEquals("Manual session · Saved 03:59:23", MemoryTitle.of(stamp + " manual session").text());
        assertEquals("Recording part 3 · 03:59:23", MemoryTitle.of(stamp + " recording part 3").text());
        assertEquals("Trimmed recording · 03:59:23 · Copy 2", MemoryTitle.of(stamp + " recording trimmed_2").text());
        var fight = MemoryTitle.labels(stamp + " vs Player_2");
        assertEquals("Fight vs Player_2 · Saved 03:59:23", fight.original().text());
        assertEquals("Fight · Saved 03:59:23", fight.maskedTitle().text());
        for (String custom : List.of("replay", stamp + " training", "2026-02-29_02.15.00", stamp + " recording notes")) {
            assertEquals(new MemoryTitle(custom, false), MemoryTitle.of(custom));
        }
    }

    @Test void searchAcceptsBothAReadableTimeAndTheOriginalFilename() {
        var clip = item("2026-12-12_03.59.23_2", Instant.EPOCH, 5_000, 1);
        for (String query : List.of("clip 03:59 copy", "03.59.23_2", "2026-12-12")) {
            assertEquals(List.of(clip), MemoryLibrary.filterAndSort(List.of(clip), query, MemoryLibrary.Sort.NEWEST,
                    MemoryLibrary.Filter.ALL, false));
        }
    }

    @Test void generatedFightNamesAreMaskedWithoutReplacingOrdinaryTitles() {
        String name = "2026-12-12_03.59.23 vs PlayerB";
        assertEquals(name, MemoryLibrary.displayName(name, false));
        assertEquals("2026-12-12_03.59.23 fight", MemoryLibrary.displayName(name + " trimmed (2)", true));
        assertEquals("Today's best fights vs friends", MemoryLibrary.displayName("Today's best fights vs friends", true));
        var item = new MemoryLibrary.Item() {
            public String name() { return name; }
            public String displayName() { return MemoryLibrary.displayName(name, true); }
            public MemoryClipFile.Meta meta() { return item(name, Instant.EPOCH, 5_000, 1).meta(); }
            public long bytes() { return 1; }
        };
        assertTrue(MemoryLibrary.filterAndSort(List.of(item), "playerb", MemoryLibrary.Sort.NEWEST,
                MemoryLibrary.Filter.ALL, true).isEmpty());
    }

    private record StubItem(String name, MemoryClipFile.Meta meta, long bytes) implements MemoryLibrary.Item {}

    private static StubItem item(String name, Instant recordedAt, long durationMs, long bytes) {
        return new StubItem(name, new MemoryClipFile.Meta("26.3", 775, recordedAt, durationMs, false, null), bytes);
    }

    @Test void theEditorAndFileWriterAcceptTheSameLongNames() {
        assertNull(MemoryLibrary.nameProblem("a".repeat(120)));
        assertEquals("Use at most 120 characters", MemoryLibrary.nameProblem("a".repeat(121)));
        assertNotNull(MemoryLibrary.nameProblem(" "));
        assertNotNull(MemoryLibrary.nameProblem(".hidden"));
        assertNotNull(MemoryLibrary.nameProblem("folder/clip"));
        assertNotNull(MemoryLibrary.nameProblem("bad:name"));
        assertEquals("vs Other", MemoryLibrary.cleanSuffix("vs Other?"));
    }

    @Test void longestIgnoresSetupAndRecordingPauses() {
        var meta = new MemoryClipFile.Meta("26.3", 775, Instant.EPOCH, 70_000, false, null,
                MemoryClipFile.KIND_RECORDING, 1, List.of(), 0,
                List.of(new MemoryClipFile.Span(17_000, 28_000), new MemoryClipFile.Span(63_000, 70_000)));
        var recorded = new StubItem("paused", meta, 1000);
        var continuous = item("clip", Instant.EPOCH, 20_000, 100);
        assertEquals(53_000, meta.timelineMs());
        assertEquals(18_000, meta.footageMs());
        assertEquals(List.of(continuous, recorded),
                MemoryLibrary.filterAndSort(List.of(recorded, continuous), "", MemoryLibrary.Sort.LONGEST));
    }

    @Test
    void renamedHighlightsAppearInBothPulsarAndClips() {
        var regular = item("ordinary", Instant.EPOCH, 12_000, 100);
        var highlight = new StubItem("round", regular.meta().forFight("abc", 2_000), 100);
        var all = List.of(regular, highlight);
        assertEquals(List.of(highlight), MemoryLibrary.filterAndSort(all, "", null, MemoryLibrary.Filter.PULSAR, true));
        assertEquals(all, MemoryLibrary.filterAndSort(all, "", null, MemoryLibrary.Filter.CLIPS, false));
        assertEquals(List.of(highlight), MemoryLibrary.filterAndSort(all, "pulsar", null));
        assertNull(highlight.meta().asTrim(5_000).fightId());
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
    void renameKeepsTheWholeClipTogetherAndRejectsOrphanedSidecars(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("original.aurora-memory"), target = dir.resolve("final.aurora-memory");
        Files.writeString(file, "clip");
        Files.writeString(MemoryEdits.pathFor(file), "edits");
        Files.writeString(MemoryLibrary.thumbnailPath(file), "preview");
        Files.writeString(MemoryEdits.pathFor(target), "other");
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> MemoryLibrary.moveClip(file, target));
        assertFalse(Files.exists(target));
        assertEquals("other", Files.readString(MemoryEdits.pathFor(target)));
        Files.delete(MemoryEdits.pathFor(target));
        assertEquals(target, MemoryLibrary.moveClip(file, target));
        assertEquals("clip", Files.readString(target));
        assertEquals("edits", Files.readString(MemoryEdits.pathFor(target)));
        assertEquals("preview", Files.readString(MemoryLibrary.thumbnailPath(target)));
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
    void filtersUseBothMarkerSourcesAndRespectStreamerMode() {
        var clip = item("Finals", Instant.EPOCH, 800, 100);
        var rec = new StubItem("Finals", new MemoryClipFile.Meta("26.3", 775, Instant.EPOCH, 800, true,
                "play.example.net").asRecording(2).withContent(800, List.of(400L)), 100);
        MemoryLibrary.Item edited = new MemoryLibrary.Item() {
            public String name() { return "Edited"; }
            public MemoryClipFile.Meta meta() { return clip.meta(); }
            public long bytes() { return 120; }
            public int markerCount() { return 2; }
            public List<MemoryLibrary.NamedMarker> namedMarkers() {
                return List.of(new MemoryLibrary.NamedMarker("Ice bridge north", 200),
                        new MemoryLibrary.NamedMarker("Canyon finish north", 500));
            }
        };
        var rows = List.of(clip, rec, edited);
        var sort = MemoryLibrary.Sort.NEWEST;
        assertEquals(List.of(edited), MemoryLibrary.filterAndSort(rows, "EDITED ice BRIDGE", sort, MemoryLibrary.Filter.MARKED, true));
        assertEquals(List.of(edited.namedMarkers().getFirst()), MemoryLibrary.matchingMarkers(edited, "edited BRIDGE", true));
        assertEquals(500, MemoryLibrary.matchingMarkers(edited, "finish", true).getFirst().timeMs());
        assertTrue(MemoryLibrary.matchingMarkers(edited, "edited", true).isEmpty());
        assertEquals(edited.namedMarkers(), MemoryLibrary.matchingMarkers(edited, "edited north", true));
        assertTrue(MemoryLibrary.matchingMarkers(edited, "ice finish", true).isEmpty());
        assertTrue(MemoryLibrary.filterAndSort(rows, "ice finish", sort).isEmpty());
        assertEquals(List.of(edited, rec), MemoryLibrary.filterAndSort(rows, "", sort, MemoryLibrary.Filter.MARKED, false));
        assertEquals(List.of(rec), MemoryLibrary.filterAndSort(rows, "example FINALS", sort, MemoryLibrary.Filter.RECORDINGS, false));
        assertTrue(MemoryLibrary.filterAndSort(rows, "example", sort, MemoryLibrary.Filter.ALL, true).isEmpty());
        assertEquals(List.of(clip), MemoryLibrary.filterAndSort(rows, "26.3 finals", sort, MemoryLibrary.Filter.CLIPS, true));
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
