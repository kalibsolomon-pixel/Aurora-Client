package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class MemoryBufferTest {
    @Test void elapsedOnlyCountsCompletedSeconds() {
        assertEquals("0:00", MemoryNotices.elapsed(999));
        assertEquals("0:59", MemoryNotices.elapsed(59_999));
        assertEquals("1:00", MemoryNotices.elapsed(60_000));
        assertEquals("1:00", MemoryNotices.duration(59_999));
    }

    @TempDir Path directory;

    private static byte[] payload(int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) (i * 31 + n);
        return b;
    }

    /** A session that keyframes every {@code keyframeMs} and appends one packet per 50 ms tick. */
    private static MemoryBuffer session(long untilMs, long keyframeMs, int packetBytes) {
        return session(untilMs, keyframeMs, packetBytes, null);
    }

    /** As above; with {@code noise} the packets are incompressible. */
    private static MemoryBuffer session(long untilMs, long keyframeMs, int packetBytes, Random noise) {
        MemoryBuffer buffer = new MemoryBuffer(Runnable::run);
        for (long t = 0; t <= untilMs; t += 50) {
            if (t % keyframeMs == 0) {
                buffer.beginKeyframe(t);
                buffer.append(MemoryRecordKind.STATE, t, payload(8));
                buffer.endKeyframe(t);
            }
            byte[] packet = payload(packetBytes);
            if (noise != null) noise.nextBytes(packet);
            buffer.append(MemoryRecordKind.PACKET, t, packet);
        }
        return buffer;
    }

    private static List<MemoryRecords.Record> records(MemoryBuffer.Clip clip) {
        List<MemoryRecords.Record> out = new ArrayList<>();
        for (int i = 0; i < clip.segmentCount(); i++) {
            MemoryRecords.Reader reader = new MemoryRecords.Reader(clip.segment(i));
            while (reader.hasNext()) out.add(reader.next());
        }
        return out;
    }

    @Test void holdingFightOffersDoesNotCopyTheSessionHeader() {
        var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        var allocations = (com.sun.management.ThreadMXBean) bean;
        org.junit.jupiter.api.Assumptions.assumeTrue(allocations.isThreadAllocatedMemorySupported()
                && allocations.isThreadAllocatedMemoryEnabled());

        var buffer = new MemoryBuffer(Runnable::run);
        byte[] config = payload(1 << 20);
        buffer.appendHeader(MemoryRecordKind.PACKET, 0, config, 0, config.length);
        buffer.trimHeader();
        buffer.beginKeyframe(1);
        buffer.endKeyframe(2);
        buffer.clip(60_000); // Finish compression and initialize the clip path before measuring.
        long before = allocations.getCurrentThreadAllocatedBytes();
        var held = buffer.clip(60_000);
        long allocated = allocations.getCurrentThreadAllocatedBytes() - before;
        assertNotNull(held);
        assertTrue(allocated < config.length, "holding a second offer allocated " + allocated + " bytes");
    }

    @Test void heldHeadersSurviveLateConfigurationAndServerSwitches() throws Exception {
        var buffer = new MemoryBuffer(Runnable::run);
        buffer.appendHeader(MemoryRecordKind.PACKET, 0, payload(4), 0, 4);
        buffer.trimHeader();
        buffer.beginKeyframe(1);
        buffer.endKeyframe(2);
        buffer.append(MemoryRecordKind.PACKET, 12, payload(8));
        byte[] expected = buffer.header();
        var first = buffer.clip(60_000);
        var second = buffer.clip(60_000);
        first.header()[0] ^= 1;
        assertArrayEquals(expected, buffer.header());
        assertArrayEquals(expected, second.header());
        buffer.appendHeader(MemoryRecordKind.PACKET, 13, payload(2), 0, 2);
        assertTrue(buffer.header().length > expected.length);
        var later = buffer.clip(60_000);
        byte[] extended = buffer.header();
        buffer.clear();
        buffer.appendHeader(MemoryRecordKind.PACKET, 0, payload(6), 0, 6);
        assertArrayEquals(extended, later.header());
        assertArrayEquals(expected, first.header());
        var meta = new MemoryClipFile.Meta("26.2", 777, Instant.EPOCH, 11, true, null).forFight("fight", 2);
        Path saved = MemoryClipFile.write(directory, second, meta);
        assertArrayEquals(expected, MemoryClipFile.read(saved).header());
    }

    @Test void queuedSegmentsKeepTheirRecordingThroughPauseAndRapidRestart() {
        List<Runnable> queue = new ArrayList<>();
        MemoryBuffer buffer = new MemoryBuffer(queue::add);
        List<Long> first = new ArrayList<>(), second = new ArrayList<>();
        buffer.listen((time, key, bytes) -> first.add(time));
        buffer.beginKeyframe(10);
        buffer.endKeyframe(11);
        buffer.listen(null);
        buffer.append(MemoryRecordKind.PACKET, 12, payload(8));
        buffer.listen((time, key, bytes) -> first.add(time));
        buffer.beginKeyframe(13);
        buffer.endKeyframe(14);
        buffer.listen(null);
        buffer.listen((time, key, bytes) -> second.add(time));
        buffer.beginKeyframe(15);
        buffer.endKeyframe(16);
        buffer.listen(null);
        buffer.clear();
        queue.forEach(Runnable::run);
        assertEquals(List.of(10L, 13L), first);
        assertEquals(List.of(15L), second);
    }

    @Test void previewUsesTheSameCompleteKeyframeWithoutClosingTheOpenSegment() {
        List<Runnable> queue = new ArrayList<>();
        MemoryBuffer buffer = new MemoryBuffer(queue::add);
        buffer.beginKeyframe(100);
        assertFalse(buffer.preview(500).ready());
        buffer.endKeyframe(120);
        buffer.append(MemoryRecordKind.PACKET, 900, payload(8));
        var preview = buffer.preview(500);
        assertTrue(preview.ready());
        assertEquals(buffer.memoryBytes(), preview.bytes());
        assertTrue(queue.isEmpty());
        assertEquals(780, preview.durationMs());
        var clip = buffer.clip(500);
        assertEquals(preview.durationMs(), clip.endMs() - clip.playableMs());
        assertEquals(1, queue.size());
    }

    @Test void aKeyframeStillLoadingAtTheRequestedTimeCannotHideTheFightOpening() {
        MemoryBuffer buffer = new MemoryBuffer(Runnable::run);
        buffer.beginKeyframe(0);
        buffer.endKeyframe(0);
        buffer.beginKeyframe(1000);
        buffer.listen((t, key, bytes) -> {});
        buffer.endKeyframe(3000);
        assertFalse(buffer.listenerReady(), "a recording joined partway through this keyframe");
        buffer.append(MemoryRecordKind.PACKET, 4000, payload(8));
        buffer.trim(2000, Long.MAX_VALUE);
        assertEquals(0, buffer.clip(2000).startMs());
        assertEquals(1000, buffer.clip(1000).startMs());
        buffer.beginKeyframe(5000);
        buffer.endKeyframe(5500);
        assertTrue(buffer.listenerReady());
        buffer.listen(null);
        assertFalse(buffer.listenerReady());
    }

    @Test void fromMarkerIsExactEvenWhenTheNextKeyframeHasTheSameTimestamp() throws Exception {
        var buffer = new MemoryBuffer(Runnable::run);
        buffer.beginKeyframe(0);
        buffer.append(MemoryRecordKind.MARKER, 10, payload(3));
        buffer.endKeyframe(50);
        assertEquals(0, buffer.sinceMarkerMs(100));
        buffer.append(MemoryRecordKind.MARKER, 100, payload(3));
        buffer.append(MemoryRecordKind.MARKER, 400, payload(3));
        assertNull(buffer.selectWindow(100, true, Long.MAX_VALUE));
        buffer.beginKeyframe(400);
        buffer.endKeyframe(400);
        buffer.append(MemoryRecordKind.PACKET, 2_000, payload(4));
        buffer.append(MemoryRecordKind.PACKET, 4_000, payload(4));
        assertEquals(1600, buffer.sinceMarkerMs(2_000));
        var selection = buffer.selectWindow(100, true, 2_000);
        assertEquals(new MemoryBuffer.Window(400, 2_000), selection.window());
        var clip = selection.clip();
        var meta = new MemoryClipFile.Meta("26.3", 777, Instant.EPOCH, 0, false, null).forWindow(400);
        var file = MemoryClipFile.write(directory, "bookmark", clip.header(), clip, meta, selection.window().untilMs());
        var saved = MemoryClipFile.read(file);
        assertEquals(List.of(400L), saved.meta().markers());
        assertEquals(1600, saved.meta().footageMs());
        assertEquals(3600, buffer.sinceMarkerMs(Long.MAX_VALUE));
        buffer.trim(1_000, Long.MAX_VALUE);
        assertEquals(0, buffer.sinceMarkerMs(Long.MAX_VALUE));
        assertNull(buffer.selectWindow(100, true, Long.MAX_VALUE));
        buffer.append(MemoryRecordKind.MARKER, 4_100, payload(3));
        buffer.append(MemoryRecordKind.PACKET, 4_800, payload(3));
        assertEquals(700, buffer.sinceMarkerMs(Long.MAX_VALUE));
        buffer.clear();
        assertEquals(0, buffer.sinceMarkerMs(Long.MAX_VALUE));
    }

    @Test void fixedLengthClipsKeepSetupWithoutShowingEarlierMarkersOrExtendingTheReplay(@TempDir Path dir)
            throws Exception {
        var buffer = new MemoryBuffer(Runnable::run);
        buffer.beginKeyframe(0);
        buffer.endKeyframe(5_000);
        buffer.append(MemoryRecordKind.MARKER, 10_000, payload(3));
        buffer.append(MemoryRecordKind.MARKER, 24_500, payload(3));
        buffer.append(MemoryRecordKind.PACKET, 30_000, payload(4));
        assertEquals(25_000, buffer.preview(15_000).durationMs());
        // A later keyframe and housekeeping packets arrive while the player is in the pause menu.
        buffer.beginKeyframe(35_000);
        buffer.endKeyframe(40_000);
        buffer.append(MemoryRecordKind.MARKER, 60_000, payload(3));
        assertEquals(15_000, buffer.preview(15_000, true, 30_000).durationMs());
        assertEquals(25_000, buffer.preview(60_000, true, 30_000).durationMs());
        assertEquals(25_000, buffer.preview(15_000, false, 30_000).durationMs());
        assertEquals(0, buffer.preview(15_000, true, 3_000).durationMs());
        assertEquals(35_000, buffer.clip(15_000).startMs());
        var clip = buffer.clip(15_000, 30_000);
        var window = clip.window(30_000, 15_000, 0);
        var meta = new MemoryClipFile.Meta("26.3", 777, Instant.EPOCH, 0, false, null).forWindow(window.fromMs());
        var file = MemoryClipFile.write(dir, "short", clip.header(), clip, meta, window.untilMs());
        var saved = MemoryClipFile.read(file);
        var timeline = MemoryTimeline.index(saved.stream(), saved.meta().startMs());
        assertEquals(15_000, timeline.durationMs());
        assertEquals(15_000, saved.meta().footageMs());
        assertEquals(List.of(24_500L), saved.meta().markers());
        assertEquals(1, timeline.markers().size());
        assertTrue(saved.meta().bufferWindow());
        assertFalse(saved.meta().asTrim(20_000).bufferWindow());
        assertNull(saved.meta().fightId());
        var marked = MemoryClipFile.write(dir, "marked", clip.header(), clip, meta, window.untilMs(), true);
        var contents = MemoryClipFile.read(marked);
        assertEquals(List.of(24_500L, 30_000L), contents.meta().markers());
        var replay = MemoryTimeline.index(contents.stream(), contents.meta().startMs());
        assertEquals(new MemoryTimeline.Marker(30_000, "Marker"), replay.markers().getLast());
        assertEquals(15_000, replay.durationMs());
    }

    @Test void recordingStatusReplacesStaleFeedbackWithoutDroppingSaveResults() {
        MemoryNotices.clear();
        try {
            MemoryNotices.recordingStatus("Paused");
            MemoryNotices.record("Saved");
            MemoryNotices.recordingStatus("Resuming");
            assertEquals("Resuming", MemoryNotices.recordingStatus().text());
            MemoryNotices.recordingStatus(null);
            assertNull(MemoryNotices.recordingStatus());
            MemoryNotices.editorStatus("In point set");
            MemoryNotices.editorStatus("Out point set");
            assertEquals("Out point set", MemoryNotices.status().text());
            MemoryNotices.editorStatus(null);
            assertNull(MemoryNotices.status());
            assertEquals("Saved", MemoryNotices.poll());
            assertNull(MemoryNotices.poll());
        } finally {
            MemoryNotices.clear();
        }
    }

    @Test void recordingTimeStartsAtTheFirstCompleteFrameAndFreezesAtDetach() {
        MemoryBuffer buffer = new MemoryBuffer(Runnable::run);
        MemoryBuffer.SegmentListener recorder = (time, key, bytes) -> {};
        buffer.beginKeyframe(10);
        buffer.endKeyframe(20);
        buffer.beginKeyframe(100);
        buffer.listen(recorder);
        assertEquals(0, buffer.listenerDurationMs());
        // A manual request replaces a periodic snapshot. The previous complete group still plays.
        buffer.beginKeyframe(800);
        buffer.append(MemoryRecordKind.STATE, 1_500, payload(6));
        assertEquals(0, buffer.listenerDurationMs());
        assertEquals(10, buffer.clip(20_000).startMs());
        buffer.endKeyframe(2_000);
        buffer.append(MemoryRecordKind.PACKET, 2_650, payload(6));
        assertEquals(650, buffer.listenerDurationMs());
        buffer.beginKeyframe(3_000);
        buffer.endKeyframe(4_000);
        assertEquals(2_000, buffer.listen(null), "later snapshots must not reset the clock");
        buffer.append(MemoryRecordKind.PACKET, 8_900, payload(6));
        buffer.listen(recorder);
        buffer.beginKeyframe(9_000);
        assertEquals(0, buffer.listen(null), "pausing during preparation adds no footage");
        buffer.listen(recorder);
        buffer.endKeyframe(10_000);
        assertFalse(buffer.listenerReady());
        buffer.beginKeyframe(10_500);
        buffer.endKeyframe(12_000);
        buffer.append(MemoryRecordKind.PACKET, 12_350, payload(6));
        assertEquals(350, buffer.listen(null));
        assertEquals(0, buffer.listenerDurationMs());
    }

    @Test void playbackRequiresCompleteNonemptyConfigurationPackets() {
        var header = new MemoryRecords.Bytes(64);
        assertThrows(IllegalStateException.class, () -> MemoryRecords.checkConfiguration(header.toByteArray()));
        header.writeRecord(MemoryRecordKind.PACKET, 0, payload(5), 0, 5);
        MemoryRecords.checkConfiguration(header.toByteArray());
        header.writeRecord(MemoryRecordKind.STATE, 1, payload(5), 0, 5);
        assertThrows(IllegalStateException.class, () -> MemoryRecords.checkConfiguration(header.toByteArray()));
        assertThrows(IllegalStateException.class, () -> MemoryRecords.checkConfiguration(new byte[]{0, 0, 0}));
        assertThrows(IllegalStateException.class, () -> MemoryRecords.checkConfiguration(new byte[]{0, 1, 2, 3}));
    }

    @Test void recordReadersRejectBrokenLengthsWithoutAllocatingTheDeclaredPayload() {
        byte[][] broken = {{0, -128}, {0, 0, -128}, {0, 0, -1, -1, -1, -1, 7},
                {0, 0, -128, -128, -128, -128, 16}, {0, 0, 4, 1, 2}};
        for (byte[] data : broken) {
            assertThrows(IllegalStateException.class, () -> new MemoryRecords.Cursor(data).next());
            assertThrows(IllegalStateException.class, () -> new MemoryRecords.Reader(data).next());
            assertThrows(java.io.IOException.class, () -> MemoryClipFile.thinKeyframes(
                    new java.io.ByteArrayInputStream(data), 2, 16));
        }
        var sliced = new MemoryRecords.Reader(new byte[]{0, 0, -128, 0}, 0, 3);
        assertThrows(IllegalStateException.class, sliced::next);
    }

    @Test void thinningStreamsLargePacketsAndChecksEvenDiscardedPayloads() throws Exception {
        var records = new MemoryRecords.Bytes(64);
        byte[] body = payload(150_000);
        records.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 0, body, 0, 0);
        records.writeRecord(MemoryRecordKind.KEYFRAME_END, 10, body, 0, 0);
        records.writeRecord(MemoryRecordKind.PACKET, 15, body, 0, body.length);
        byte[] expected = records.toByteArray();
        records.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 20, body, 0, 0);
        records.writeRecord(MemoryRecordKind.STATE, 21, body, 0, body.length);
        var complete = new java.io.ByteArrayInputStream(records.toByteArray());
        assertArrayEquals(expected, MemoryClipFile.thinKeyframes(complete, 3, 16));
        var partial = new java.io.ByteArrayInputStream(records.toByteArray(), 0, records.size() - 1);
        assertThrows(java.io.EOFException.class, () -> MemoryClipFile.thinKeyframes(partial, 3, 16));
    }

    @Test void recordsRoundTripThroughTheByteLayout() {
        MemoryRecords.Bytes bytes = new MemoryRecords.Bytes(4);
        bytes.writeRecord(MemoryRecordKind.PACKET, 0, payload(3), 0, 3);
        bytes.writeRecord(MemoryRecordKind.LOCAL, 1L << 40, payload(300), 0, 300);
        bytes.writeRecord(MemoryRecordKind.KEYFRAME_END, 7, new byte[0], 0, 0);
        MemoryRecords.Reader reader = new MemoryRecords.Reader(bytes.toByteArray());
        MemoryRecords.Record a = reader.next();
        assertEquals(MemoryRecordKind.PACKET, a.kind());
        assertArrayEquals(payload(3), a.payload());
        MemoryRecords.Record b = reader.next();
        assertEquals(1L << 40, b.timeMs());
        assertArrayEquals(payload(300), b.payload());
        assertEquals(0, reader.next().length());
        assertFalse(reader.hasNext());
    }

    @Test void clipStartsAtTheNewestCompleteKeyframeBeforeTheWindow() {
        MemoryBuffer buffer = session(200_000, 30_000, 100);
        MemoryBuffer.Clip clip = buffer.clip(120_000);
        // Window starts at 80 s; the keyframe before it is at 60 s.
        assertEquals(60_000, clip.startMs());
        assertEquals(200_000, clip.endMs());
        List<MemoryRecords.Record> records = records(clip);
        assertEquals(MemoryRecordKind.KEYFRAME_BEGIN, records.get(0).kind());
        assertEquals(60_000, records.get(0).timeMs());
        assertEquals(MemoryRecordKind.PACKET, records.get(records.size() - 1).kind());
    }

    @Test void aYoungSessionClipsFromItsFirstKeyframe() {
        MemoryBuffer buffer = session(40_000, 30_000, 10);
        assertEquals(0, buffer.clip(120_000).startMs());
    }

    @Test void anUnfinishedKeyframeIsNeverAStartingPoint() {
        MemoryBuffer buffer = new MemoryBuffer(Runnable::run);
        buffer.beginKeyframe(0);
        buffer.endKeyframe(0);
        buffer.append(MemoryRecordKind.PACKET, 10_000, payload(4));
        buffer.beginKeyframe(30_000);
        buffer.append(MemoryRecordKind.STATE, 30_000, payload(4));
        buffer.append(MemoryRecordKind.PACKET, 200_000, payload(4));
        assertTrue(buffer.keyframeInProgress());
        assertEquals(0, buffer.clip(10_000).startMs());
        buffer.trim(10_000, Long.MAX_VALUE);
        assertEquals(0, buffer.clip(10_000).startMs(), "trimming keeps the only complete keyframe");
    }

    @Test void noClipBeforeTheFirstKeyframeCompletes() {
        MemoryBuffer buffer = new MemoryBuffer(Runnable::run);
        buffer.append(MemoryRecordKind.PACKET, 0, payload(4));
        assertNull(buffer.clip(60_000));
        buffer.beginKeyframe(10);
        assertNull(buffer.clip(60_000));
    }

    @Test void trimmingDropsWholeGroupsBeforeTheWindow() {
        MemoryBuffer buffer = session(600_000, 30_000, 100);
        // Compare compressed groups on both sides. An open segment now counts its entire backing array.
        buffer.flush();
        long before = buffer.memoryBytes();
        assertEquals(0, buffer.trim(120_000, Long.MAX_VALUE));
        assertTrue(buffer.memoryBytes() < before / 3, "a 2 min window keeps 2 of 10 minutes");
        MemoryBuffer.Clip clip = buffer.clip(120_000);
        assertEquals(480_000, clip.startMs());
        assertEquals(MemoryRecordKind.KEYFRAME_BEGIN, records(clip).get(0).kind());
    }

    @Test void theMemoryCapDropsTheOldestGroupsButKeepsOne() {
        // 6 MB of incompressible packets; a 30 s group is about 600 KB.
        MemoryBuffer buffer = session(300_000, 30_000, 1_000, new Random(7));
        int dropped = buffer.trim(300_000, 1_000_000);
        assertTrue(dropped > 0);
        assertTrue(buffer.memoryBytes() <= 1_000_000, "within the cap");
        MemoryBuffer.Clip clip = buffer.clip(300_000);
        assertNotNull(clip);
        assertEquals(MemoryRecordKind.KEYFRAME_BEGIN, records(clip).get(0).kind());

        MemoryBuffer tiny = session(300_000, 30_000, 1_000, new Random(7));
        tiny.trim(300_000, 1);
        assertNotNull(tiny.clip(300_000), "the newest complete group survives any cap");
    }

    @Test void stalledCompressionCannotRetainUnlimitedFootage() {
        var tasks = new ArrayList<Runnable>();
        var buffer = new MemoryBuffer(tasks::add);
        int budget = 4 << 20;
        var packet = new byte[32768];
        for (int second = 0; second < 24; second++) {
            buffer.beginKeyframe(second * 1000L);
            buffer.endKeyframe(second * 1000L);
            for (int i = 0; i < 32; i++) {
                buffer.append(MemoryRecordKind.PACKET, second * 1000L + i, packet);
            }
            buffer.flush();
            buffer.trim(120_000, budget);
        }
        assertTrue(tasks.size() <= 4, "compression backlog = " + tasks.size());
        assertTrue(buffer.memoryBytes() <= budget);
        tasks.forEach(Runnable::run);
        assertTrue(buffer.memoryBytes() < 64 * 1024, "retained footage compresses once the worker catches up");
        var clip = buffer.clip(120_000);
        assertNotNull(clip);
        assertEquals(23_031, clip.endMs());
        assertEquals(MemoryRecordKind.KEYFRAME_BEGIN, records(clip).getFirst().kind());
    }

    @Test void pressureStopsARecordingOnceAndDrainsItsAcceptedPrefixInOrder() {
        var tasks = new ArrayList<Runnable>();
        var buffer = new MemoryBuffer(tasks::add);
        var events = new ArrayList<Long>();
        buffer.trim(120_000, 128 << 10);
        buffer.listen(new MemoryBuffer.SegmentListener() {
            public void segment(long time, boolean keyframe, byte[] data) { events.add(time); }
            public void overloaded() { events.add(-1L); }
        });
        for (int i = 0; i < 10; i++) {
            buffer.beginKeyframe(i);
            buffer.endKeyframe(i);
            buffer.flush();
            buffer.trim(120_000, 128 << 10);
        }
        var held = buffer.clip(120_000);
        assertNotNull(held);
        var first = held.segment(0);
        buffer.clear();
        tasks.forEach(Runnable::run);
        assertEquals(List.of(-1L, 0L, 1L), events);
        assertArrayEquals(first, held.segment(0));
    }

    @Test void sealingAnOverloadedClipStillIncludesItsStart() {
        var queue = new ArrayList<Runnable>();
        var buffer = new MemoryBuffer(queue::add);
        buffer.trim(120_000, 64 << 10);
        buffer.beginKeyframe(0);
        buffer.endKeyframe(1);
        buffer.beginKeyframe(10);
        buffer.endKeyframe(11);
        var held = buffer.clip(120_000);
        assertNotNull(held);
        assertEquals(MemoryRecordKind.KEYFRAME_BEGIN, records(held).getFirst().kind());
        assertEquals(held.startMs(), records(held).getFirst().timeMs());
        queue.forEach(Runnable::run);
        assertEquals(held.startMs(), records(held).getFirst().timeMs());
    }

    @Test void stalledSingleGroupStopsGrowingAndResumesWithoutSplicing() {
        var tasks = new ArrayList<Runnable>();
        var buffer = new MemoryBuffer(tasks::add);
        buffer.trim(120_000, 128 << 10);
        buffer.beginKeyframe(0);
        buffer.endKeyframe(1);
        for (int i = 1; i < 100; i++) {
            buffer.append(MemoryRecordKind.PACKET, i * 5_000L, payload(16));
        }
        assertTrue(buffer.segmentCount() <= 3);
        var held = buffer.clip(600_000);
        assertNotNull(held);
        assertTrue(held.endMs() < 495_000);
        tasks.forEach(Runnable::run);
        buffer.beginKeyframe(500_000);
        buffer.endKeyframe(500_001);
        assertEquals(500_000, buffer.clip(600_000).startMs());
        assertEquals(0, held.startMs());
    }

    @Test void segmentsAreCompressedAfterTheyClose() {
        List<Runnable> queued = new ArrayList<>();
        MemoryBuffer buffer = new MemoryBuffer(queued::add);
        buffer.beginKeyframe(0);
        buffer.endKeyframe(0);
        byte[] repetitive = new byte[200_000];
        for (long t = 0; t < 20_000; t += 50) buffer.append(MemoryRecordKind.PACKET, t, repetitive);
        long uncompressed = buffer.memoryBytes();
        MemoryBuffer.Clip clip = buffer.clip(60_000);
        List<MemoryRecords.Record> beforeCompression = records(clip);
        queued.forEach(Runnable::run);
        assertTrue(buffer.memoryBytes() < uncompressed / 50);
        assertEquals(beforeCompression.size(), records(clip).size(), "a clip reads the same before and after");
    }

    @Test void clearDropsTheHeaderAndEverySegment() {
        MemoryBuffer buffer = session(60_000, 30_000, 100);
        buffer.appendHeader(MemoryRecordKind.PACKET, 0, payload(50), 0, 50);
        buffer.clear();
        assertEquals(0, buffer.memoryBytes());
        assertNull(buffer.clip(60_000));
    }

    @Test void aClipFileRoundTrips() throws Exception {
        MemoryBuffer buffer = session(90_000, 30_000, 100);
        buffer.appendHeader(MemoryRecordKind.PACKET, 0, payload(50), 0, 50);
        MemoryBuffer.Clip clip = buffer.clip(45_000);
        Instant at = Instant.parse("2026-12-09T12:00:00Z");
        MemoryClipFile.Meta meta = new MemoryClipFile.Meta("26.3", 777, at, clip.durationMs(), true, null);

        Path first = MemoryClipFile.write(directory, clip, meta);
        Path second = MemoryClipFile.write(directory, clip, meta);
        assertNotEquals(first, second, "a second clip in the same second gets its own name");
        assertTrue(first.getFileName().toString().endsWith(MemoryClipFile.EXTENSION));
        try (var listing = Files.list(directory)) {
            assertEquals(2, listing.count(), "no temporary files are left behind");
        }

        MemoryClipFile.Contents contents = MemoryClipFile.read(first);
        assertEquals(MemoryClipFile.FORMAT, contents.format());
        assertEquals(meta, contents.meta());
        assertArrayEquals(clip.header(), contents.header());
        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        for (int i = 0; i < clip.segmentCount(); i++) expected.write(clip.segment(i));
        assertArrayEquals(expected.toByteArray(), contents.stream());
    }

    @Test void aHighlightOpensAtTheRequestedTimeAndHidesEarlierMarkers() throws Exception {
        MemoryBuffer buffer = new MemoryBuffer(Runnable::run);
        buffer.beginKeyframe(1_000);
        buffer.endKeyframe(3_000);
        buffer.append(MemoryRecordKind.MARKER, 5_000, "Warmup".getBytes());
        buffer.append(MemoryRecordKind.MARKER, 28_000, "Combo".getBytes());
        buffer.append(MemoryRecordKind.PACKET, 32_950, payload(20));
        buffer.append(MemoryRecordKind.PACKET, 34_000, payload(20));
        var clip = buffer.clip(10_000);
        var window = clip.window(35_000, 10_000, 2_000);
        assertEquals(new MemoryBuffer.Window(25_000, 33_000), window);
        assertEquals(new MemoryBuffer.Window(3_000, 34_000), clip.window(35_000, 90_000, 0));
        assertNull(clip.window(35_000, 10_000, 12_000));
        Instant end = Instant.parse("2026-12-10T12:00:00Z");
        var meta = new MemoryClipFile.Meta("26.3", 777, end, 0, false, null).forFight("fight", window.fromMs());
        Path file = MemoryClipFile.write(directory, "highlight", clip.header(), clip, meta, window.untilMs());
        var saved = MemoryClipFile.read(file);
        assertEquals("fight", saved.meta().fightId());
        assertEquals(end.minusMillis(50), saved.meta().recordedAt());
        assertEquals(7_950, saved.meta().timelineMs());
        assertEquals(List.of(28_000L), saved.meta().markers());
        var timeline = MemoryTimeline.index(saved.stream(), saved.meta().startMs());
        assertEquals(25_000, timeline.startMs());
        assertEquals(7_950, timeline.durationMs());
        assertEquals(1_000, timeline.keyframeFor(timeline.startMs()).beginMs());
        assertEquals(List.of(new MemoryTimeline.Marker(28_000, "Combo")), timeline.markers());
    }

    @Test void aClipCanEndBeforeItsLastRecord() throws Exception {
        MemoryRecords.Bytes first = new MemoryRecords.Bytes(32);
        first.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 0, new byte[0], 0, 0);
        first.writeRecord(MemoryRecordKind.PACKET, 1_000, payload(20), 0, 20);
        first.writeRecord(MemoryRecordKind.MARKER, 2_000, "Hit".getBytes(), 0, 3);
        MemoryRecords.Bytes second = new MemoryRecords.Bytes(32);
        second.writeRecord(MemoryRecordKind.PACKET, 3_000, payload(20), 0, 20);
        second.writeRecord(MemoryRecordKind.PACKET, 6_000, payload(20), 0, 20);
        second.writeRecord(MemoryRecordKind.MARKER, 7_000, "Late".getBytes(), 0, 4);
        byte[][] raw = {first.toByteArray(), second.toByteArray()};
        MemoryClipFile.Segments segments = new MemoryClipFile.Segments() {
            @Override public int segmentCount() { return raw.length; }
            @Override public byte[] segment(int i) { return raw[i]; }
        };
        MemoryClipFile.Meta meta = new MemoryClipFile.Meta("26.3", 777, Instant.parse("2026-12-10T12:00:00Z"), 0, true, null);

        Path cut = MemoryClipFile.write(directory, "cut", new byte[0], segments, meta, 3_000);
        MemoryClipFile.Contents contents = MemoryClipFile.read(cut);
        assertEquals(3_000, contents.meta().durationMs(), "the clip ends at the cut");
        assertEquals(List.of(2_000L), contents.meta().markers(), "markers after the cut are left out");
        List<Long> times = new ArrayList<>();
        MemoryRecords.Cursor cursor = new MemoryRecords.Cursor(contents.stream());
        while (cursor.next()) times.add(cursor.timeMs());
        assertEquals(List.of(0L, 1_000L, 2_000L, 3_000L), times, "whole records up to the cut, nothing after");

        Path whole = MemoryClipFile.write(directory, "whole", new byte[0], segments, meta);
        assertEquals(7_000, MemoryClipFile.read(whole).meta().durationMs());
    }

    @Test void durationsReadAsMinutesAndSeconds() {
        assertEquals("2:00", MemoryNotices.duration(120_000));
        assertEquals("0:30", MemoryNotices.duration(29_600));
        assertEquals("10:05", MemoryNotices.duration(605_000));
    }

    @Test void cursorMatchesReaderRecordForRecord() {
        MemoryRecords.Bytes bytes = new MemoryRecords.Bytes(32);
        bytes.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 0, new byte[0], 0, 0);
        bytes.writeRecord(MemoryRecordKind.STATE, 10, payload(1024), 0, 1024);
        bytes.writeRecord(MemoryRecordKind.PACKET, 50, payload(37), 0, 37);
        bytes.writeRecord(MemoryRecordKind.MARKER, 75, "Boss".getBytes(), 0, 4);
        bytes.writeRecord(MemoryRecordKind.KEYFRAME_END, 100, new byte[0], 0, 0);
        byte[] raw = bytes.toByteArray();

        MemoryRecords.Reader reader = new MemoryRecords.Reader(raw);
        MemoryRecords.Cursor cursor = new MemoryRecords.Cursor(raw);
        while (reader.hasNext()) {
            MemoryRecords.Record r = reader.next();
            assertTrue(cursor.next());
            assertEquals(r.kind(), cursor.kind());
            assertEquals(r.timeMs(), cursor.timeMs());
            assertEquals(r.offset(), cursor.offset());
            assertEquals(r.length(), cursor.length());
        }
        assertFalse(cursor.next());
    }

    @Test void identicalStatePayloadsDeduplicateAcrossKeyframesAndRoundTrip() throws Exception {
        Random rng = new Random(42);
        List<byte[]> chunks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            byte[] c = new byte[4096];
            rng.nextBytes(c);
            chunks.add(c);
        }
        byte[] uniqueToFirst = new byte[4096];
        rng.nextBytes(uniqueToFirst);

        MemoryBuffer buffer = new MemoryBuffer(Runnable::run);
        List<byte[]> listenerDeflated = new ArrayList<>();
        buffer.listen((startMs, kfStart, deflated) -> listenerDeflated.add(deflated));

        // Emit 6 keyframes reusing the same 8 chunks; only keyframe 0 has uniqueToFirst.
        for (int kf = 0; kf < 6; kf++) {
            long t = kf * 30_000L;
            buffer.beginKeyframe(t);
            if (kf == 0) buffer.append(MemoryRecordKind.STATE, t, uniqueToFirst);
            for (byte[] chunk : chunks) {
                buffer.append(MemoryRecordKind.STATE, t, chunk);
            }
            // Include a small STATE (< 512 B) and a normal PACKET to ensure mixed records stay intact.
            buffer.append(MemoryRecordKind.STATE, t + 1, payload(12));
            buffer.endKeyframe(t + 2);
            buffer.append(MemoryRecordKind.PACKET, t + 100, payload(64));
        }
        buffer.flush();

        // Only 9 unique large STATE entries exist (8 shared + 1 unique to KF 0), not 6 * 8 + 1 = 49.
        assertEquals(9, buffer.uniqueStateCount());
        long sixKfBytes = buffer.memoryBytes();
        assertTrue(sixKfBytes < 9 * 4096 + 32_768,
                "deduplicated 6-keyframe buffer should hold unique chunks once, was " + sixKfBytes);

        // Listener must receive standard self-contained deflated segments readable by MemoryBuffer.inflate().
        assertFalse(listenerDeflated.isEmpty());
        for (byte[] d : listenerDeflated) {
            MemoryRecords.Cursor c = new MemoryRecords.Cursor(MemoryBuffer.inflate(d));
            assertTrue(c.next(), "listener segment must inflate to valid records");
        }

        // Freezing a clip before trimming, then trimming old groups, must still reconstruct every byte identically.
        MemoryBuffer.Clip fullClip = buffer.clip(180_000);
        assertNotNull(fullClip);

        buffer.trim(60_000, Long.MAX_VALUE);
        assertEquals(8, buffer.uniqueStateCount(), "evicting KF 0 must release uniqueToFirst from the dedup pool");

        List<MemoryRecords.Record> all = records(fullClip);
        int stateCount = 0;
        for (MemoryRecords.Record r : all) {
            if (r.kind() == MemoryRecordKind.STATE && r.length() == 4096) stateCount++;
        }
        assertEquals(6 * 8 + 1, stateCount, "reconstructed clip must contain every original STATE record");
        // Verify first large STATE payload in KF 0 is byte-for-byte uniqueToFirst.
        assertArrayEquals(uniqueToFirst, all.get(1).payload());
        assertArrayEquals(chunks.get(0), all.get(2).payload());

        // Round-trip through MemoryClipFile.write + readForPlayback.
        buffer.appendHeader(MemoryRecordKind.PACKET, 0, payload(128), 0, 128);
        buffer.trimHeader();
        MemoryClipFile.Meta meta = new MemoryClipFile.Meta("26.3", 777, Instant.parse("2026-12-10T12:00:00Z"),
                fullClip.durationMs(), false, null);
        Path saved = MemoryClipFile.write(directory, fullClip, meta);
        MemoryClipFile.Contents readBack = MemoryClipFile.readForPlayback(saved, 64L << 20);
        assertEquals(meta.minecraftVersion(), readBack.meta().minecraftVersion());
        assertArrayEquals(fullClip.header(), readBack.header());

        buffer.clear();
        assertEquals(0, buffer.memoryBytes());
        assertEquals(0, buffer.uniqueStateCount());
    }
}
