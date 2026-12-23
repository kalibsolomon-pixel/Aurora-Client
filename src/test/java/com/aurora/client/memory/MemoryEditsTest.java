package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemoryEditsTest {
    @TempDir Path dir;

    @Test void pausedMarkerTextIsExactAndPrefersAnEditedNameOverAReviewCue() {
        var edits = new MemoryEdits();
        var recorded = List.of(new MemoryTimeline.Marker(80, "Start"),
                new MemoryTimeline.Marker(100, "Hit · 1.50 m", MemoryTimeline.Cue.HIT),
                new MemoryTimeline.Marker(101, "Empty swing", MemoryTimeline.Cue.EMPTY));
        assertEquals("Recorded marker", edits.markerLabelAt(recorded, 80));
        assertEquals("", edits.markerLabelAt(recorded, 99));
        assertEquals("Pulsar · Hit · 1.50 m", edits.markerLabelAt(recorded, 100));
        edits.addMarker(100, "Marker");
        edits.addMarker(100, "Portal");
        assertEquals("Portal", edits.markerLabelAt(recorded, 100));
        assertEquals("Pulsar · Empty swing", edits.markerLabelAt(recorded, 101));
        edits.renameMarker(edits.markers.getLast(), "");
        assertEquals("Pulsar · Hit · 1.50 m", edits.markerLabelAt(recorded, 100));
        assertEquals("", edits.markerLabelAt(recorded, 102));
    }

    private static final byte[] EMPTY = new byte[0];

    /** Keyframes at 0 and 30 s, a recorded marker at 12 s, a packet every second to 60 s. */
    private Path clip() throws Exception {
        MemoryRecords.Bytes b = new MemoryRecords.Bytes(1024);
        b.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 0, EMPTY, 0, 0);
        b.writeRecord(MemoryRecordKind.KEYFRAME_END, 0, EMPTY, 0, 0);
        for (long t = 1_000; t <= 60_000; t += 1_000) {
            if (t == 30_000) {
                b.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, t, EMPTY, 0, 0);
                b.writeRecord(MemoryRecordKind.STATE, t, new byte[]{7}, 0, 1);
                b.writeRecord(MemoryRecordKind.KEYFRAME_END, t + 500, EMPTY, 0, 0);
            }
            if (t == 12_000) {
                byte[] label = "Fight".getBytes(StandardCharsets.UTF_8);
                b.writeRecord(MemoryRecordKind.MARKER, t, label, 0, label.length);
            }
            b.writeRecord(MemoryRecordKind.PACKET, t, new byte[]{(byte) (t / 1000)}, 0, 1);
        }
        byte[] records = b.toByteArray();
        return MemoryClipFile.write(dir, "source", new byte[]{1}, new MemoryClipFile.Segments() {
            @Override public int segmentCount() { return 1; }
            @Override public byte[] segment(int i) { return records; }
        }, new MemoryClipFile.Meta("26.3", 777, Instant.EPOCH, 0, false, null));
    }

    @Test void recordedNamesSurviveRangeCopiesWithoutDuplicatingOrMovingFlags() throws Exception {
        var source = clip();
        byte[] original = Files.readAllBytes(source);
        var timeline = MemoryTimeline.index(MemoryClipFile.read(source).stream());
        var flag = timeline.markers().getFirst();
        var edits = new MemoryEdits();
        assertTrue(edits.renameRecorded(flag, "  Blue bridge  "));
        assertFalse(edits.renameRecorded(flag, "Blue bridge"));
        assertFalse(edits.renameRecorded(flag, "a".repeat(MemoryEdits.MAX_MARKER_NAME + 1)));
        assertFalse(edits.renameRecorded(flag, "bad\nname"));
        edits.save(source);
        assertArrayEquals(original, Files.readAllBytes(source));
        var loaded = MemoryEdits.load(source);
        var match = new MemoryLibrary.NamedMarker("Blue bridge", 12_000);
        assertTrue(loaded.markers.isEmpty());
        assertEquals(List.of(match), loaded.namedMarkers(List.of(12_000L, 12_000L)));
        assertTrue(loaded.namedMarkers(List.of()).isEmpty());
        assertTrue(match.available(timeline, loaded));
        assertTrue(loaded.renameRecorded(flag, "Bridge"));
        assertFalse(match.available(timeline, loaded));
        var saved = MemoryClipFile.trim(source, 12_000, 16_000, dir, "included");
        var copy = MemoryEdits.load(saved);
        var meta = MemoryClipFile.readMeta(saved);
        assertEquals(List.of(match), copy.namedMarkers(meta.markers()));
        assertEquals("Blue bridge", copy.markerLabelAt(timeline.markers(), 12_000));
        assertEquals(List.of(12_000L), copy.allMarkerTimes(timeline.markers()));
        var excluded = MemoryClipFile.trim(source, 12_001, 16_000, dir, "excluded");
        assertFalse(Files.exists(MemoryEdits.pathFor(excluded)));
        assertTrue(copy.renameRecorded(flag, "  "));
        assertTrue(copy.isEmpty());
        assertFalse(match.available(timeline, copy));
        copy.save(saved);
        assertFalse(Files.exists(MemoryEdits.pathFor(saved)));
    }

    @Test void loadedRangeNeedsNoSourceFileAndNeverWritesPulsarOverlays() throws Exception {
        var source = clip();
        var contents = MemoryClipFile.readForPlayback(source, 1);
        var raw = MemoryTimeline.index(contents.stream());
        var edits = new MemoryEdits();
        edits.renameRecorded(raw.markers().getFirst(), "Bridge");
        edits.addMarker(11_999, "Outside");
        edits.addMarker(35_000, "Finish");
        edits.addMarker(35_001, "After");
        var timeline = raw.withReviewMarkers(List.of(
                new MemoryTimeline.Marker(12_000, "Blocked", MemoryTimeline.Cue.BLOCKED),
                new MemoryTimeline.Marker(19_000, "Hit", MemoryTimeline.Cue.HIT)));
        Files.delete(source);
        var range = timeline.range(12_000, 35_000);
        var saved = MemoryClipFile.trim(contents.meta(), contents.header(), timeline, range, dir, "cut", edits);
        var result = MemoryClipFile.read(saved);
        var playback = MemoryTimeline.index(result.stream(), result.meta().startMs());
        assertArrayEquals(contents.header(), result.header());
        assertEquals(23_000, playback.durationMs());
        assertEquals(raw.markers(), playback.markers());
        assertEquals(List.of(12_000L), result.meta().markers());
        assertEquals(List.of(new MemoryLibrary.NamedMarker("Bridge", 12_000),
                        new MemoryLibrary.NamedMarker("Finish", 35_000)),
                MemoryEdits.load(saved).namedMarkers(result.meta().markers()));
    }

    @Test void temporaryReviewCuesCannotAcquireOrMaskRecordedNames() {
        var edits = new MemoryEdits();
        var review = new MemoryTimeline.Marker(100, "Hit", MemoryTimeline.Cue.HIT);
        var fixed = new MemoryTimeline.Marker(100, "Marker");
        assertFalse(edits.renameRecorded(review, "Wrong"));
        assertTrue(edits.renameRecorded(fixed, "Portal"));
        assertEquals("", edits.recordedName(review));
        assertEquals("Portal", edits.markerLabelAt(List.of(review, fixed), 100));
        edits.addMarker(80, "Early");
        edits.addMarker(105, "Late");
        assertEquals(List.of("Early", "Portal", "Late"), edits.namedMarkers(List.of(100L)).stream()
                .map(MemoryLibrary.NamedMarker::name).toList());
        assertEquals("Pulsar · Hit", edits.markerLabelAt(List.of(review), 100));
    }

    @Test void timelinesListRecordedMarkersAndCuts() throws Exception {
        MemoryTimeline t = MemoryTimeline.index(MemoryClipFile.read(clip()).stream());
        assertEquals(List.of(new MemoryTimeline.Marker(12_000, "Fight")), t.markers());
        assertTrue(t.gaps().isEmpty());
        assertEquals(0, t.startMs());
        assertEquals(20_000, MemoryTimeline.index(MemoryClipFile.read(clip()).stream(), 20_000).startMs(),
                "a trimmed clip plays from its in point");
    }

    @Test void editsRoundTripBesideTheClipAndVanishWhenEmpty() throws Exception {
        Path clip = clip();
        MemoryEdits edits = MemoryEdits.load(clip);
        assertTrue(edits.isEmpty());
        edits.addMarker(40_000, "Clutch");
        edits.addMarker(5_000, "Start");
        edits.setIn(20_000);
        edits.setOut(45_000);
        edits.save(clip);
        assertTrue(Files.exists(MemoryEdits.pathFor(clip)));

        MemoryEdits read = MemoryEdits.load(clip);
        assertEquals(List.of(5_000L, 40_000L), read.markers.stream().map(m -> m.timeMs).toList());
        assertEquals(20_000, read.inMs);
        assertEquals(45_000, read.outMs);

        read.setOut(10_000);
        assertEquals(-1, read.inMs, "an in point after the new out point is cleared");
        read.markers.clear();
        read.clearRange();
        read.save(clip);
        assertFalse(Files.exists(MemoryEdits.pathFor(clip)), "nothing left to keep removes the file");
    }

    @Test void queuedEditsAreImmutableUntilWritten() throws Exception {
        Path file = clip();
        var edits = new MemoryEdits();
        edits.addMarker(1000, "First");
        String first = edits.toJson();
        edits.addMarker(2000, "Second");
        MemoryEdits.saveSnapshot(file, first);
        assertEquals(1, MemoryEdits.load(file).markers.size());
        MemoryEdits.saveSnapshot(file, null);
        assertFalse(Files.exists(MemoryEdits.pathFor(file)));
    }

    @Test void namesFollowMarkersAcrossMovesAndReloadsAndIgnoreStaleEdits() {
        MemoryEdits edits = new MemoryEdits();
        edits.addMarker(50, "Marker");
        edits.addMarker(75, "Second");
        var flag = edits.markers.getFirst();
        assertEquals("", flag.displayName());
        assertTrue(edits.renameMarker(flag, "  Ice bridge  "));
        assertFalse(edits.renameMarker(flag, "Ice bridge"));
        assertFalse(edits.renameMarker(flag, "x".repeat(MemoryEdits.MAX_MARKER_NAME + 1)));
        assertFalse(edits.renameMarker(flag, "two\nlines"));
        edits.moveMarker(0, 110);
        var restored = MemoryEdits.fromJson(edits.toJson());
        assertFalse(restored.renameMarker(flag, "Stale"));
        var moved = restored.markers.getLast();
        assertEquals("Ice bridge", moved.displayName());
        assertEquals(110, moved.timeMs);
        assertTrue(restored.renameMarker(moved, "  "));
        assertEquals("", moved.displayName());
    }

    @Test void markerJumpsSkipTheOneYouAreOn() {
        MemoryEdits edits = new MemoryEdits();
        edits.addMarker(40_000, "b");
        List<Long> all = edits.allMarkerTimes(List.of(new MemoryTimeline.Marker(12_000, "a")));
        assertEquals(List.of(12_000L, 40_000L), all);
        assertEquals(40_000, MemoryEdits.next(all, 12_000, 250));
        assertEquals(12_000, MemoryEdits.previous(all, 40_100, 250));
        assertEquals(-1, MemoryEdits.previous(all, 12_100, 250));
        assertEquals(-1, MemoryEdits.next(all, 40_000, 250));
    }

    @Test void jumpsSkipDuplicateTimesAndChooseTheClosestTrackInEitherDirection() {
        MemoryEdits edits = new MemoryEdits();
        edits.speedKeys.add(new MemoryKeyTrack.Key(1250, 1));
        edits.speedKeys.add(new MemoryKeyTrack.Key(1800, 2));
        edits.timeKeys.add(new MemoryKeyTrack.Key(600, 500));
        var camera = new MemoryEdits.CameraKeyframe();
        camera.timeMs = 1500;
        edits.camera.add(camera);
        var times = List.of(750L, 750L, 1250L, 1250L, 1450L);
        assertEquals(1450, edits.jumpTarget(times, 1000, 250, true));
        assertEquals(1500, edits.jumpTarget(List.of(), 1000, 250, true));
        assertEquals(600, edits.jumpTarget(times, 1000, 250, false));
        assertEquals(1800, edits.jumpTarget(times, 1500, 250, true));
        assertEquals(-1, edits.jumpTarget(times, 2000, 0, true));
    }

    @Test void trimmingKeepsTheRangeFromTheKeyframeInPlace() throws Exception {
        Path trimmed = MemoryClipFile.trim(clip(), 35_000, 50_000, dir, "trimmed");
        MemoryClipFile.Contents contents = MemoryClipFile.read(trimmed);
        assertEquals(35_000, contents.meta().startMs());
        assertEquals(15_000, contents.meta().durationMs(), "the length counts from the in point");
        MemoryTimeline t = MemoryTimeline.index(contents.stream(), contents.meta().startMs());
        assertEquals(30_000, t.keyframes().get(0).beginMs(), "it starts at the keyframe in place by the in point");
        assertEquals(35_000, t.startMs());
        assertEquals(50_000, t.endMs());
        assertArrayEquals(new byte[]{1}, contents.header());
    }

    @Test void savingARangeKeepsOnlyItsFlagsAndEndsBetweenPackets() throws Exception {
        Path source = clip();
        var edits = new MemoryEdits();
        edits.addMarker(34_999, "Before");
        edits.addMarker(35_000, "Start");
        edits.addMarker(35_450, "Finish");
        edits.addMarker(35_451, "After");
        edits.setIn(35_000);
        edits.nightVision = true;
        edits.save(source);
        Path first = dir.resolve("selection" + MemoryClipFile.EXTENSION);
        Files.writeString(MemoryEdits.pathFor(first), "orphan");
        Path second = dir.resolve("selection_2" + MemoryClipFile.EXTENSION);
        Files.writeString(MemoryLibrary.thumbnailPath(second), "preview");
        Path saved = MemoryClipFile.trim(source, 35_000, 35_450, dir, "selection");
        assertEquals("selection_3" + MemoryClipFile.EXTENSION, saved.getFileName().toString());
        assertEquals("orphan", Files.readString(MemoryEdits.pathFor(first)));
        assertEquals("preview", Files.readString(MemoryLibrary.thumbnailPath(second)));
        var contents = MemoryClipFile.read(saved);
        var timeline = MemoryTimeline.index(contents.stream(), contents.meta().startMs());
        assertEquals(450, contents.meta().footageMs());
        assertEquals(35_450, timeline.endMs());
        assertFalse(timeline.applies(timeline.size() - 1, timeline.keyframes().getFirst()));
        var copy = MemoryEdits.load(saved);
        assertEquals(List.of("Start", "Finish"), copy.markers.stream().map(m -> m.label).toList());
        assertEquals(-1, copy.inMs);
        assertFalse(copy.nightVision);
        assertEquals(4, MemoryEdits.load(source).markers.size());
        var zero = MemoryClipFile.trim(source, 0, 100, dir, "zero");
        assertTrue(MemoryClipFile.readMeta(zero).trimmed());
        assertFalse(Files.exists(MemoryEdits.pathFor(zero)));
    }

    @Test void movingKeyframesMarkersAndRangeKeepsOrderAndBounds() {
        MemoryEdits edits = new MemoryEdits();
        edits.putKeyframe(new MemoryEdits.CameraKeyframe(10_000, 1, 2, 3, 0, 0, 70, 0, MemoryCameraPath.Interpolation.SMOOTH), 100);
        edits.putKeyframe(new MemoryEdits.CameraKeyframe(20_000, 4, 5, 6, 0, 0, 70, 0, MemoryCameraPath.Interpolation.LINEAR), 100);
        edits.putKeyframe(new MemoryEdits.CameraKeyframe(30_000, 7, 8, 9, 0, 0, 70, 0, MemoryCameraPath.Interpolation.HERMITE), 100);

        int newIdx = edits.moveKeyframe(0, 25_000);
        assertEquals(1, newIdx);
        assertEquals(List.of(20_000L, 25_000L, 30_000L), edits.camera.stream().map(k -> k.timeMs).toList());
        assertEquals(1.0, edits.camera.get(1).x, "moved keyframe preserves its pose");
        assertEquals(-1, edits.moveKeyframe(-1, 5_000));
        assertEquals(-1, edits.moveKeyframe(9, 5_000));
        assertTrue(edits.removeKeyframe(1));
        assertFalse(edits.removeKeyframe(5));
        assertEquals(List.of(20_000L, 30_000L), edits.camera.stream().map(k -> k.timeMs).toList());

        edits.addMarker(5_000, "First");
        edits.addMarker(15_000, "Second");
        int movedMarker = edits.moveMarker(0, 25_000);
        assertEquals(1, movedMarker);
        assertEquals(List.of(15_000L, 25_000L), edits.markers.stream().map(m -> m.timeMs).toList());
        assertEquals("First", edits.markers.get(1).label);
        assertTrue(edits.removeMarker(0));
        assertEquals(List.of(25_000L), edits.markers.stream().map(m -> m.timeMs).toList());

        edits.setIn(10_000);
        edits.setOut(20_000);
        edits.moveIn(25_000, 50);
        assertEquals(19_950, edits.inMs, "dragging in handle stops one tick before out instead of clearing out");
        assertEquals(20_000, edits.outMs);
        edits.moveOut(15_000, 50);
        assertEquals(20_000, edits.outMs, "dragging out handle stops one tick after in instead of clearing in");
        edits.moveIn(12_000, 50);
        edits.moveOut(30_000, 50);
        assertEquals(12_000, edits.inMs);
        assertEquals(30_000, edits.outMs);
    }

    private static MemoryEdits tracked() {
        var edits = new MemoryEdits();
        for (long t : new long[]{1000, 2000, 3000})
            edits.putKeyframe(new MemoryEdits.CameraKeyframe(t, t, 0, 0, 0, 0, 70, 0, MemoryCameraPath.Interpolation.LINEAR), 0);
        MemoryKeyTrack.put(edits.fovKeys, new MemoryKeyTrack.Key(1500, 30, MemoryCameraPath.Interpolation.HOLD), 0);
        MemoryKeyTrack.put(edits.shakeKeys, new MemoryKeyTrack.Key(2500, 150), 0);
        return edits;
    }

    @Test void editorTracksRoundTripAndTolerateNewerNames() {
        var edits = tracked();
        edits.toggle(MemoryTrack.FOV);
        edits.toggle(MemoryLayer.CHAT);
        edits.voiceVolume = 40;
        var back = MemoryEdits.fromJson(edits.toJson());
        assertEquals(edits.toJson(), back.toJson());
        assertTrue(back.active(MemoryTrack.FOV).isEmpty());
        assertEquals(1, back.fovKeys.size(), "a row that is off keeps its keys");
        assertEquals(MemoryLayer.CHAT.bit(), MemoryLayer.mask(back.hiddenLayers));
        var newer = MemoryEdits.fromJson("{\"hiddenLayers\":[\"HOLOGRAMS\",\"SKY\",\"SKY\"],\"mutedTracks\":null,\"voiceVolume\":9000}");
        assertEquals(java.util.List.of(MemoryLayer.SKY), newer.hiddenLayers);
        assertEquals(MemoryEdits.MAX_VOLUME, newer.voiceVolume);
        assertTrue(new MemoryEdits().isEmpty());
        assertFalse(back.isEmpty());
        var old = MemoryEdits.fromJson("{\"speedKeys\":[{\"timeMs\":5,\"value\":2}]}");
        assertEquals(MemoryCameraPath.Interpolation.SMOOTH, old.speedKeys.getFirst().interpolation());
        assertEquals(100, old.microphoneVolume);
    }

    @Test void selectedKeysMoveTogetherAndStopAtTheClipEdge() {
        var edits = tracked();
        var picked = java.util.List.of(new MemoryEdits.KeyRef(MemoryTrack.CAMERA, 0), new MemoryEdits.KeyRef(MemoryTrack.FOV, 0));
        var moved = edits.shiftKeys(picked, 1600, 0, 10_000);
        assertEquals(java.util.List.of(new MemoryEdits.KeyRef(MemoryTrack.CAMERA, 1), new MemoryEdits.KeyRef(MemoryTrack.FOV, 0)), moved);
        assertEquals(2600, edits.camera.get(1).timeMs);
        assertEquals(1000, edits.camera.get(1).x, "the same key, now second");
        assertEquals(3100, edits.fovKeys.getFirst().timeMs);
        edits.shiftKeys(moved, 60_000, 0, 10_000);
        assertEquals(9500, edits.camera.getLast().timeMs, "spacing is kept");
        assertEquals(10_000, edits.fovKeys.getFirst().timeMs);
    }

    @Test void keysCopyPasteAndDeleteAcrossRows() {
        var edits = tracked();
        var picked = java.util.List.of(new MemoryEdits.KeyRef(MemoryTrack.SHAKE, 0), new MemoryEdits.KeyRef(MemoryTrack.CAMERA, 1));
        var copied = edits.copyKeys(picked);
        assertEquals(2, edits.pasteKeys(copied, 5000, 10_000, 100));
        assertEquals(5000, edits.camera.getLast().timeMs);
        assertEquals(2000, edits.camera.getLast().x);
        assertEquals(5500, edits.shakeKeys.getLast().timeMs);
        assertEquals(1, edits.pasteKeys(copied, 9800, 10_000, 100), "the second would fall past the end");
        assertEquals(2, edits.removeKeys(java.util.List.of(new MemoryEdits.KeyRef(MemoryTrack.CAMERA, 0),
                new MemoryEdits.KeyRef(MemoryTrack.CAMERA, 2), new MemoryEdits.KeyRef(MemoryTrack.CAMERA, 99))));
        assertEquals(java.util.List.of(2000L, 5000L, 9800L), edits.camera.stream().map(k -> k.timeMs).toList());
    }
}
