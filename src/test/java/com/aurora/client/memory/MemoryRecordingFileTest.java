package com.aurora.client.memory;

import com.aurora.client.pulsar.PulsarMemory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemoryRecordingFileTest {
    @TempDir Path dir;

    private static MemoryClipFile.Meta meta(int part) {
        return new MemoryClipFile.Meta("26.3", 777, Instant.parse("2026-12-10T12:00:00Z"), 0, true, null,
                MemoryClipFile.KIND_RECORDING, part, List.of());
    }

    @Test void libraryDistinguishesFirstRunFromReadErrorsAndRetriesPartialScans() throws Exception {
        assertFalse(MemoryClips.scan(dir.resolve("not created yet")).incomplete());
        var blocked = Files.writeString(dir.resolve("blocked"), "file instead of folder");
        assertTrue(MemoryClips.scan(blocked).failed());
        var bad = Files.writeString(dir.resolve("damaged" + MemoryClipFile.EXTENSION), "not a clip");
        assertEquals(1, MemoryClips.scan(dir).skipped());
        var recording = MemoryRecordingFile.create(dir, meta(1), new byte[]{1});
        var buffer = tapped(recording, 0, new ArrayList<>());
        buffer.beginKeyframe(0);
        buffer.endKeyframe(0);
        buffer.append(MemoryRecordKind.PACKET, 200, new byte[]{1});
        buffer.flush();
        recording.close();
        Path clip = MemoryRecordingFile.finish(recording.file(), dir);
        var partial = MemoryClips.scan(dir);
        assertEquals(1, partial.skipped());
        assertEquals(clip, partial.entries().getFirst().file());
        Files.copy(clip, bad, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        var recovered = MemoryClips.scan(dir);
        assertFalse(recovered.incomplete());
        assertEquals(2, recovered.entries().size());
        var stamp = Files.getLastModifiedTime(bad);
        Files.writeString(bad, "changed size");
        Files.setLastModifiedTime(bad, stamp);
        assertEquals(1, MemoryClips.scan(dir).skipped(), "do not reuse metadata after a file changes size");
        try (var source = new java.util.zip.ZipFile(clip.toFile());
             var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(bad))) {
            out.putNextEntry(new java.util.zip.ZipEntry("meta.json"));
            try (var in = source.getInputStream(source.getEntry("meta.json"))) { in.transferTo(out); }
        }
        assertThrows(java.io.IOException.class, () -> MemoryClipFile.readMeta(bad));
        assertEquals(1, MemoryClips.scan(dir).skipped(), "metadata alone does not make a replay");
    }

    private Path archive(String name, String json, byte[] header, byte[] stream) throws Exception {
        Path file = dir.resolve(name + MemoryClipFile.EXTENSION);
        try (var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new java.util.zip.ZipEntry("meta.json"));
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.putNextEntry(new java.util.zip.ZipEntry("config.bin"));
            out.write(header);
            out.putNextEntry(new java.util.zip.ZipEntry("stream.bin"));
            out.write(stream);
        }
        return file;
    }

    @Test void compatibilityAndIdentityChecksPrecedeConfigurationAndPacketDecoding() throws Exception {
        String json = MemoryClipFile.metaJson(meta(1));
        byte[] invalid = {1, 2};
        var file = archive("changed", json, invalid, invalid);
        var version = assertThrows(MemoryClipFile.Unavailable.class,
                () -> MemoryClipFile.readForPlayback(file, 1, 776, null));
        assertTrue(version.getMessage().contains("26.3"));
        var changed = assertThrows(MemoryClipFile.Unavailable.class,
                () -> MemoryClipFile.readForPlayback(file, 1, 777, meta(2)));
        assertTrue(changed.getMessage().contains("changed"));
        assertThrows(IllegalStateException.class, () -> MemoryClipFile.readForPlayback(file, 1, 777, meta(1)));
        var future = archive("future", json.replace("\"format\": 1", "\"format\": 99"), invalid, invalid);
        assertThrows(MemoryClipFile.Unavailable.class, () -> MemoryClipFile.readMeta(future));
        assertThrows(MemoryClipFile.Unavailable.class, () -> MemoryClipFile.readForPlayback(future, 1));
        var large = archive("oversize", json + " ".repeat(MemoryClipFile.MAX_METADATA_BYTES), invalid, invalid);
        assertThrows(java.io.IOException.class, () -> MemoryClipFile.readMeta(large));
        assertEquals(2, MemoryClips.scan(dir).skipped());
    }

    @Test void crcMismatchIsCaughtDuringFullAndThinnedPlaybackWithoutReadingPacketsInHistory() throws Exception {
        byte[] packet = {MemoryRecordKind.PACKET, 0, 1, 10};
        Path file = archive("damaged", MemoryClipFile.metaJson(meta(1)), packet, packet);
        assertArrayEquals(packet, MemoryClipFile.readForPlayback(file, 1, 777, null).stream());
        byte[] zip = Files.readAllBytes(file);
        int lastEntry = new String(zip, StandardCharsets.ISO_8859_1).lastIndexOf("PK\001\002");
        assertTrue(lastEntry > 0);
        zip[lastEntry + 16] ^= 1; // Central directory CRC for stream.bin
        Files.write(file, zip);
        assertEquals(meta(1), MemoryClipFile.readMeta(file));
        for (long budget : new long[]{1, Long.MAX_VALUE}) {
            var error = assertThrows(java.io.IOException.class,
                    () -> MemoryClipFile.readForPlayback(file, budget, 777, null));
            assertInstanceOf(MemoryClipFile.Unavailable.class, error);
            assertTrue(error.getMessage().contains("damaged"));
        }
    }

    /** A buffer whose segments go to {@code recording} once it sees a keyframe at or after {@code fromMs}. */
    private static MemoryBuffer tapped(MemoryRecordingFile recording, long fromMs, List<Long> starts) {
        MemoryBuffer buffer = new MemoryBuffer(Runnable::run);
        boolean[] started = {false};
        buffer.listen((startMs, keyframeStart, deflated) -> {
            if (!started[0] && !(keyframeStart && startMs >= fromMs)) return;
            started[0] = true;
            starts.add(startMs);
            try { recording.appendDeflated(deflated); } catch (Exception e) { throw new RuntimeException(e); }
        });
        return buffer;
    }

    @Test void aRecordingBecomesAClipFromItsFirstKeyframeWithItsMarkers() throws Exception {
        MemoryRecordingFile recording = MemoryRecordingFile.create(dir, meta(1), new byte[]{9, 9});
        List<Long> starts = new ArrayList<>();
        MemoryBuffer buffer = tapped(recording, 10_000, starts);
        buffer.beginKeyframe(0);
        buffer.endKeyframe(0);
        buffer.append(MemoryRecordKind.PACKET, 5_000, new byte[]{1});
        buffer.beginKeyframe(10_000);
        buffer.append(MemoryRecordKind.STATE, 10_000, new byte[]{2});
        buffer.endKeyframe(10_100);
        buffer.append(MemoryRecordKind.MARKER, 12_000, "Fight".getBytes(StandardCharsets.UTF_8));
        buffer.append(MemoryRecordKind.PACKET, 70_000, new byte[]{3});
        buffer.flush();
        recording.close();
        assertEquals(10_000, starts.get(0), "nothing before the recording's keyframe is written");

        Path clip = MemoryRecordingFile.finish(recording.file(), dir);
        assertNotNull(clip);
        assertFalse(Files.exists(recording.file()), "the recording file is gone once it is a clip");
        assertTrue(clip.getFileName().toString().contains("recording"));
        MemoryClipFile.Meta read = MemoryClipFile.readMeta(clip);
        assertEquals(MemoryClipFile.KIND_RECORDING, read.kind());
        assertEquals(List.of(12_000L), read.markers());
        assertEquals(60_000, read.durationMs());
        MemoryClipFile.Contents contents = MemoryClipFile.read(clip);
        assertArrayEquals(new byte[]{9, 9}, contents.header());
        assertEquals(10_000, MemoryTimeline.index(contents.stream()).keyframes().get(0).beginMs());
    }

    @Test void interruptedResumesLeadToOneGapAndOneReachableKeyframe() {
        var records = new MemoryRecords.Bytes(256);
        byte[] kinds = {MemoryRecordKind.KEYFRAME_BEGIN, MemoryRecordKind.KEYFRAME_END, MemoryRecordKind.PACKET,
                MemoryRecordKind.CUT, MemoryRecordKind.KEYFRAME_BEGIN, MemoryRecordKind.MARKER, MemoryRecordKind.CUT,
                MemoryRecordKind.KEYFRAME_BEGIN, MemoryRecordKind.KEYFRAME_END, MemoryRecordKind.PACKET};
        for (int i = 0; i < kinds.length; i++) records.writeRecord(kinds[i], i * 100, new byte[0], 0, 0);
        var timeline = MemoryTimeline.index(records.toByteArray());
        assertEquals(List.of(new MemoryTimeline.Gap(200, 800)), timeline.gaps());
        assertEquals(7, timeline.keyframeAfter(3).beginIndex());
        assertTrue(timeline.markers().isEmpty());
        assertFalse(timeline.due(3, 200));
        assertTrue(timeline.due(3, 201));
        assertEquals(800, MemoryTimeline.index(records.toByteArray(), 350).startMs());
    }

    @Test void namedMarkerChecksTheRecordedTimeBeforeOpeningAnEditedClip() {
        var records = new MemoryRecords.Bytes(256);
        byte[] kinds = {MemoryRecordKind.KEYFRAME_BEGIN, MemoryRecordKind.KEYFRAME_END, MemoryRecordKind.PACKET,
                MemoryRecordKind.CUT, MemoryRecordKind.KEYFRAME_BEGIN, MemoryRecordKind.KEYFRAME_END, MemoryRecordKind.PACKET};
        for (int i = 0; i < kinds.length; i++) records.writeRecord(kinds[i], 8000 + i * 100, new byte[0], 0, 0);
        var timeline = MemoryTimeline.index(records.toByteArray(), 8150);
        var edits = new MemoryEdits();
        for (int ms : new int[] {8100, 8200, 8400, 8500, 8650}) edits.markers.add(new MemoryEdits.Marker(ms, "Turn"));
        assertFalse(new MemoryLibrary.NamedMarker("Turn", 8100).available(timeline, edits));
        assertTrue(new MemoryLibrary.NamedMarker("Turn", 8200).available(timeline, edits));
        assertFalse(new MemoryLibrary.NamedMarker("Turn", 8400).available(timeline, edits));
        assertTrue(new MemoryLibrary.NamedMarker("Turn", 8500).available(timeline, edits));
        assertFalse(new MemoryLibrary.NamedMarker("Turn", 8650).available(timeline, edits));
        assertFalse(new MemoryLibrary.NamedMarker("Renamed", 8200).available(timeline, edits));
        assertFalse(new MemoryLibrary.NamedMarker("Turn", 8200).available(timeline, new MemoryEdits()));
    }

    @Test void thinningWaitsForCompleteInitialAndResumeSnapshots() throws Exception {
        var records = new MemoryRecords.Bytes(256);
        byte[] kinds = {MemoryRecordKind.KEYFRAME_BEGIN, MemoryRecordKind.KEYFRAME_BEGIN, MemoryRecordKind.KEYFRAME_END,
                MemoryRecordKind.PACKET, MemoryRecordKind.CUT, MemoryRecordKind.KEYFRAME_BEGIN,
                MemoryRecordKind.KEYFRAME_BEGIN, MemoryRecordKind.KEYFRAME_END, MemoryRecordKind.PACKET,
                MemoryRecordKind.KEYFRAME_BEGIN, MemoryRecordKind.KEYFRAME_END, MemoryRecordKind.PACKET};
        for (int i = 0; i < kinds.length; i++) records.writeRecord(kinds[i], i * 100, new byte[0], 0, 0);
        var input = new java.io.ByteArrayInputStream(records.toByteArray());
        var timeline = MemoryTimeline.index(MemoryClipFile.thinKeyframes(input, 10, 256));
        assertEquals(2, timeline.keyframes().size());
        assertEquals(200, timeline.startMs());
        assertEquals(List.of(new MemoryTimeline.Gap(300, 700)), timeline.gaps());
        assertEquals(1100, timeline.endMs());
    }

    @Test void replayMatchingSkipsSetupAndPauseAndUsesTheViewerClock() throws Exception {
        var source = meta(1);
        var file = MemoryRecordingFile.create(dir, source, new byte[0], 1_000);
        MemoryRecords.Bytes records = new MemoryRecords.Bytes(256);
        byte[] empty = new byte[0];
        records.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 6_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.KEYFRAME_END, 8_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.PACKET, 14_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.CUT, 20_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 20_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.KEYFRAME_END, 23_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.PACKET, 29_000, empty, 0, 0);
        file.appendRecords(records.toByteArray());
        file.close();
        var path = MemoryRecordingFile.finish(file.file(), dir);
        var saved = MemoryClipFile.read(path);
        var meta = saved.meta();
        assertEquals(source.recordedAt().plusMillis(5_000), meta.recordedAt());
        assertEquals(21_000, meta.timelineMs());
        assertEquals(8_000, MemoryClipFile.markerClockStart(path, meta));
        assertEquals(8_000, MemoryClipFile.markerClockStart(path, meta.withContent(21_000, List.of())));
        assertEquals(12_000, meta.footageMs());
        var timeline = MemoryTimeline.index(saved.stream());
        assertEquals(timeline.durationMs(), meta.timelineMs());
        assertEquals(List.of(new MemoryTimeline.Gap(14_000, 23_000)), timeline.gaps());
        assertFalse(timeline.due(3, 14_000), "the last frame before the pause is still reachable");
        assertTrue(timeline.due(3, 14_050), "jump on the next tick, not at the resume timestamp");
        assertEquals(23_000, timeline.keyframeAfter(3).endMs());
        assertEquals(23_000, timeline.playableTime(14_050, true));
        assertEquals(14_000, timeline.playableTime(22_950, false));
        assertNull(timeline.gapAt(14_000));
        assertNull(timeline.gapAt(23_000));
        assertEquals(14_000, timeline.nearestPlayable(17_000, 8_000, 29_000));
        assertEquals(23_000, timeline.nearestPlayable(17_000, 14_050, 29_000));
        assertEquals(14_000, timeline.nearestPlayable(21_000, 8_000, 22_950));
        assertFalse(timeline.hasFootage(14_000, 23_000));
        assertTrue(timeline.hasFootage(14_000, 23_050));
        assertNull(timeline.range(14_000, 23_000));
        assertNull(timeline.range(15_000, 21_000));
        assertNull(timeline.range(25_000, 9_000));
        assertEquals(new MemoryTimeline.Range(8_000, 14_000), timeline.range(-1, 18_000));
        assertEquals(new MemoryTimeline.Range(23_000, 29_000), timeline.range(16_000, -1));
        var selected = timeline.range(12_000, 23_075);
        var playback = new MemoryPlayback();
        playback.setPositionMs(selected.inMs());
        playback.setKeyedSpeed(16);
        assertEquals(12_800, playback.tick(selected.outMs()));
        playback.setPositionMs(timeline.keyframeAfter(3).endMs());
        assertEquals(23_075, playback.tick(selected.outMs()), "preview stops exactly at Out even at 16×");
        assertThrows(java.io.IOException.class, () -> MemoryClipFile.trim(path, 15_000, 21_000, dir, "pause"));
        assertEquals(8_250, timeline.footageMs(10_000, 27_250));
        assertEquals(0, timeline.footageMs(15_000, 21_000));
        assertEquals(2_000, timeline.footageMs(12_000, 21_000));
        assertEquals(1_000, timeline.footageMs(15_000, 24_000));
        assertEquals(180f, MemoryCameraPath.orbitYaw(timeline.footageMs(8_000, 14_000)), 0.001f);
        assertEquals(180f, MemoryCameraPath.orbitYaw(timeline.footageMs(8_000, 23_000)), 0.001f);
        assertEquals(0f, MemoryCameraPath.orbitYaw(timeline.footageMs(8_000, 29_000)), 0.001f);
        var trimmed = MemoryClipFile.trim(path, 10_000, 27_250, dir, "across");
        var range = MemoryClipFile.readMeta(trimmed);
        assertEquals(10_000, MemoryClipFile.markerClockStart(trimmed, range));
        assertEquals(8_250, range.footageMs());
        assertEquals(17_250, range.timelineMs());
        assertEquals(List.of(new MemoryClipFile.Span(0, 4000), new MemoryClipFile.Span(13000, 17250)), range.playable());
        var after = MemoryClipFile.read(MemoryClipFile.trim(path, 15_000, 29_000, dir, "after"));
        assertEquals(23_000, after.meta().startMs());
        assertEquals(6_000, after.meta().durationMs());
        var thinned = MemoryClipFile.readForPlayback(path, 1);
        assertEquals(2, MemoryTimeline.index(thinned.stream()).keyframes().size(), "resume keyframe survives thinning");
        record Item(MemoryClipFile.Meta meta) implements MemoryLibrary.Item {
            public String name() { return "test"; }
            public long bytes() { return 1; }
        }
        var clips = List.of(new Item(meta));
        long at = meta.recordedAt().toEpochMilli();
        assertNull(PulsarMemory.find(clips, at, at + 1_000));
        assertNull(PulsarMemory.find(clips, at + 9_000, at + 16_000));
        var resumed = PulsarMemory.find(clips, at + 18_000, at + 20_000);
        assertEquals(15_000, resumed.offsetMs());
        assertEquals(2_000, resumed.overlapMs());
        assertEquals(12_000, PulsarMemory.find(clips, at, at + 23_000).overlapMs());
    }

    @Test void stoppingDuringResumeLeavesNoFrozenTailOrUnreachableMarkers() throws Exception {
        var file = MemoryRecordingFile.create(dir, meta(1), new byte[0]);
        MemoryRecords.Bytes records = new MemoryRecords.Bytes(256);
        byte[] empty = new byte[0];
        records.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 0, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.KEYFRAME_END, 2_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.MARKER, 5_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.CUT, 50_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 50_000, empty, 0, 0);
        records.writeRecord(MemoryRecordKind.MARKER, 51_000, empty, 0, 0);
        file.appendRecords(records.toByteArray());
        file.close();
        var saved = MemoryClipFile.read(MemoryRecordingFile.finish(file.file(), dir));
        var timeline = MemoryTimeline.index(saved.stream());
        assertEquals(3_000, timeline.durationMs());
        assertEquals(3, timeline.size());
        assertTrue(timeline.gaps().isEmpty());
        assertEquals(timeline.durationMs(), saved.meta().timelineMs());
        assertEquals(List.of(5_000L), saved.meta().markers());
        assertEquals(1, timeline.markers().size());
    }

    @Test void aTruncatedLastChunkIsLeftOutAndTheRestRecovered() throws Exception {
        MemoryRecordingFile recording = MemoryRecordingFile.create(dir, meta(2), new byte[]{1});
        MemoryBuffer buffer = tapped(recording, 0, new ArrayList<>());
        buffer.beginKeyframe(0);
        buffer.endKeyframe(0);
        buffer.append(MemoryRecordKind.PACKET, 4_000, new byte[]{1});
        buffer.flush();
        recording.close();
        try (FileChannel channel = FileChannel.open(recording.file(), StandardOpenOption.APPEND)) {
            channel.write(ByteBuffer.wrap(new byte[]{'S', 0, 0, 1, 0, 42, 42}), channel.size());
        }
        assertEquals(List.of(recording.file()), MemoryRecordingFile.unfinished(dir));
        Path clip = MemoryRecordingFile.finish(recording.file(), dir);
        assertNotNull(clip);
        assertTrue(clip.getFileName().toString().contains("part 2"));
        assertTrue(MemoryRecordingFile.unfinished(dir).isEmpty());
    }

    @Test void aRecordingThatNeverReachedAKeyframeLeavesNothing() throws Exception {
        MemoryRecordingFile recording = MemoryRecordingFile.create(dir, meta(1), new byte[]{1});
        recording.appendRecords(new byte[0]);
        recording.close();
        assertNull(MemoryRecordingFile.finish(recording.file(), dir));
        try (var files = Files.list(dir)) {
            assertEquals(0, files.count());
        }
    }
}
