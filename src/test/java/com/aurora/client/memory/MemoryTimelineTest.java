package com.aurora.client.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MemoryTimelineTest {
    private static final byte[] EMPTY = new byte[0];

    /**
     * 0: begin@0 1: end@0 (session start), 2: packet@100, 3: local@200,
     * 4: begin@30000 5: state 6: packet 7: state 8: end@31000, 9: packet@40000,
     * 10: begin@60000 11: state@60000 (never finished), 12: packet@70000
     */
    private static MemoryTimeline sample() {
        MemoryRecords.Bytes b = new MemoryRecords.Bytes(64);
        b.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 0, EMPTY, 0, 0);
        b.writeRecord(MemoryRecordKind.KEYFRAME_END, 0, EMPTY, 0, 0);
        b.writeRecord(MemoryRecordKind.PACKET, 100, new byte[]{1}, 0, 1);
        b.writeRecord(MemoryRecordKind.LOCAL, 200, new byte[]{2}, 0, 1);
        b.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 30_000, EMPTY, 0, 0);
        b.writeRecord(MemoryRecordKind.STATE, 30_000, new byte[]{3}, 0, 1);
        b.writeRecord(MemoryRecordKind.PACKET, 30_500, new byte[]{4}, 0, 1);
        b.writeRecord(MemoryRecordKind.STATE, 30_900, new byte[]{5}, 0, 1);
        b.writeRecord(MemoryRecordKind.KEYFRAME_END, 31_000, EMPTY, 0, 0);
        b.writeRecord(MemoryRecordKind.PACKET, 40_000, new byte[]{6}, 0, 1);
        b.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 60_000, EMPTY, 0, 0);
        b.writeRecord(MemoryRecordKind.STATE, 60_000, new byte[]{7}, 0, 1);
        b.writeRecord(MemoryRecordKind.PACKET, 70_000, new byte[]{8}, 0, 1);
        return MemoryTimeline.index(b.toByteArray());
    }

    @Test void highlightSelectionCombinesNearbyHitsAndSkipsOnlyUnselectedFootage() {
        var timeline = sample().withReviewMarkers(java.util.List.of(
                new MemoryTimeline.Marker(2000, "hit", MemoryTimeline.Cue.HIT),
                new MemoryTimeline.Marker(2400, "hit", MemoryTimeline.Cue.HIT),
                new MemoryTimeline.Marker(6000, "miss", MemoryTimeline.Cue.EMPTY),
                new MemoryTimeline.Marker(9000, "hit", MemoryTimeline.Cue.HIT)));
        var reel = new HighlightReel(timeline);
        assertEquals(2, reel.size());
        assertEquals(new MemoryTimeline.Range(500, 3650), reel.next());
        reel.toggle(timeline.gaps());
        assertEquals(new MemoryTimeline.Range(7500, 10250), reel.next());
        reel.toggle(timeline.gaps());
        assertEquals(7500, reel.jump(3651));
        assertEquals(-1, reel.jump(7500));
        var plan = new MemoryExportPlan(reel.range().inMs(), reel.range().outMs(), 60, 1, reel.skips(), java.util.List.of());
        assertEquals(5900, plan.playableMs());
        var reopened = new HighlightReel(sample());
        reopened.restore(reel.selection(), sample());
        assertEquals(reel.selection(), reopened.selection());
        assertEquals(reel.range(), reopened.range());
        assertEquals(7500, reopened.jump(3651));
        assertThrows(IllegalArgumentException.class, () -> reopened.restore(
                java.util.List.of(new MemoryTimeline.Range(2000, 1000)), sample()));
        reel.toggle(timeline.gaps());
        reel.next();
        reel.toggle(timeline.gaps());
        assertNull(reel.range());
        reel.selectAll(timeline.gaps());
        assertEquals(2, reel.count());
        assertEquals(0, reel.index());
        assertEquals(new MemoryTimeline.Range(500, 10250), reel.range());
        assertEquals(7500, reel.jump(3651));
        var empty = new HighlightReel(sample());
        empty.selectAll(java.util.List.of());
        assertNull(empty.range());
        assertEquals(4, timeline.markers().size());
    }

    @Test void temporaryReviewCuesSharePacketsAndLeaveTheSourceUntouched() {
        var original = MemoryTimeline.index(sample().array(), 30_000);
        var cues = java.util.List.of(
                new MemoryTimeline.Marker(720, "Hit", MemoryTimeline.Cue.HIT),
                new MemoryTimeline.Marker(540, "Empty swing", MemoryTimeline.Cue.EMPTY),
                new MemoryTimeline.Marker(-1, "Before", MemoryTimeline.Cue.HIT),
                new MemoryTimeline.Marker(original.durationMs() + 1, "After", MemoryTimeline.Cue.HIT));
        var review = original.withReviewMarkers(cues);
        assertSame(original.array(), review.array());
        assertTrue(original.markers().isEmpty());
        assertEquals(2, review.markers().size());
        assertEquals(original.startMs() + 540, review.markers().getFirst().timeMs());
        assertEquals(MemoryTimeline.Cue.EMPTY, review.markers().getFirst().cue());
        var times = new MemoryEdits().allMarkerTimes(review.markers());
        assertEquals(original.startMs() + 720, MemoryEdits.next(times, original.startMs() + 540, 0));
        assertEquals(original.startMs() + 540, MemoryEdits.previous(times, original.startMs() + 720, 0));
    }

    @Test void indexesRecordsAndCompleteKeyframesOnly() {
        MemoryTimeline t = sample();
        assertEquals(13, t.size());
        assertEquals(2, t.keyframes().size(), "the unfinished keyframe is no starting point");
        assertEquals(0, t.startMs());
        assertEquals(70_000, t.endMs());
        assertEquals(1, t.length(2));
        assertEquals(6, t.array()[t.offset(9)]);
    }

    @Test void seekingPicksTheNewestKeyframeInPlaceByThen() {
        MemoryTimeline t = sample();
        assertEquals(0, t.keyframeFor(30_500).beginMs(), "the 30 s keyframe is not complete until 31 s");
        assertEquals(30_000, t.keyframeFor(31_000).beginMs());
        assertEquals(30_000, t.keyframeFor(69_000).beginMs());
        assertEquals(0, t.keyframeFor(-5).beginMs());
    }

    @Test void onlyTheStartingKeyframesStateApplies() {
        MemoryTimeline t = sample();
        MemoryTimeline.Keyframe first = t.keyframes().get(0);
        MemoryTimeline.Keyframe second = t.keyframes().get(1);
        assertTrue(t.applies(2, first));
        assertTrue(t.applies(3, first), "local player records always apply");
        assertFalse(t.applies(5, first), "another keyframe's state would reload the world");
        assertTrue(t.applies(6, first));
        assertFalse(t.applies(11, first));
        assertFalse(t.applies(1, first), "markers are not packets");

        assertFalse(t.applies(3, second), "records before the keyframe are skipped");
        assertTrue(t.applies(5, second));
        assertTrue(t.applies(6, second), "live packets inside the keyframe still apply");
        assertTrue(t.applies(7, second));
        assertTrue(t.applies(9, second));
        assertFalse(t.applies(11, second));
    }

    @Test void aLargeClipKeepsEveryNthKeyframeAndEveryPacket(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        MemoryBuffer buffer = new MemoryBuffer(Runnable::run);
        byte[] state = new byte[150_000]; // Skip beyond the reader buffer and still cover every byte in the CRC.
        new java.util.Random(3).nextBytes(state);
        int packets = 0;
        for (long t = 0; t <= 120_000; t += 50) {
            if (t % 30_000 == 0) {
                buffer.beginKeyframe(t);
                buffer.append(MemoryRecordKind.STATE, t, state);
                buffer.endKeyframe(t + 10);
            }
            buffer.append(MemoryRecordKind.PACKET, t, new byte[]{(byte) t});
            packets++;
        }
        MemoryBuffer.Clip clip = buffer.clip(200_000);
        var meta = new MemoryClipFile.Meta("26.3", 777, java.time.Instant.EPOCH, clip.durationMs(), false, null);
        var file = MemoryClipFile.write(dir, clip, meta);

        MemoryTimeline whole = MemoryTimeline.index(MemoryClipFile.readForPlayback(file, Long.MAX_VALUE).stream());
        assertEquals(5, whole.keyframes().size());
        MemoryClipFile.Contents thin = MemoryClipFile.readForPlayback(file, 40_000);
        MemoryTimeline t = MemoryTimeline.index(thin.stream());
        assertTrue(t.keyframes().size() < 5 && t.keyframes().get(0).beginMs() == 0, "the first keyframe always stays");
        assertEquals(MemoryClipFile.readMeta(file), thin.meta(), "thinning keeps the saved playback intervals");
        assertEquals(meta.durationMs() - 10, thin.meta().timelineMs());
        int seen = 0;
        for (int i = 0; i < t.size(); i++) if (t.kind(i) == MemoryRecordKind.PACKET) seen++;
        assertEquals(packets, seen, "live packets are never dropped");
    }

    @Test void aClipWithoutAKeyframeIsRefused() {
        MemoryRecords.Bytes b = new MemoryRecords.Bytes(16);
        b.writeRecord(MemoryRecordKind.PACKET, 0, new byte[]{1}, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> MemoryTimeline.index(b.toByteArray()));
    }

    @Test void playbackSpeedsChangeTimePerTickOrTickRate() {
        MemoryPlayback p = new MemoryPlayback();
        assertEquals("1×", p.speedLabel());
        assertEquals(50, p.tick());
        assertTrue(p.faster());
        assertTrue(p.faster());
        assertEquals("4×", p.speedLabel());
        assertEquals(250, p.tick(), "4× applies 200 ms of recording per tick");
        assertTrue(p.faster());
        assertTrue(p.faster());
        assertFalse(p.faster(), "16× is the timelapse ceiling");
        assertEquals("16×", p.speedLabel());
        p.setPositionMs(250);
        assertEquals(20f, p.tickRate());
        while (p.slower()) { }
        assertEquals("0.25×", p.speedLabel());
        assertEquals(5f, p.tickRate(), "slow motion slows the replay world's ticks");
        assertEquals(4f, p.flySpeedScale());
        assertEquals(300, p.tick());
        p.setPaused(true);
        assertEquals(300, p.tick());
    }
}
