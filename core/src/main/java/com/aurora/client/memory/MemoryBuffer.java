package com.aurora.client.memory;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * The rolling buffer behind Memory (ADR 0012): the session header plus the
 * last few minutes of play records, in compressed segments.
 *
 * <p>A segment closes after {@link #SEGMENT_MS} or {@link #SEGMENT_BYTES} and
 * is deflated on the given executor, so writers never wait for compression.
 * Large {@link MemoryRecordKind#STATE} records (typically keyframe chunks) are
 * deduplicated across keyframes in RAM by content hash with reference counting,
 * so unchanged chunks stay resident only once while clips still reconstruct the
 * exact original stream. Every {@link #beginKeyframe keyframe} starts a new
 * segment; a keyframe segment and the segments after it, up to the next
 * keyframe, form a group. Trimming and the memory cap drop whole groups, oldest
 * first, and never the newest complete keyframe at or before the window start,
 * so a clip can always start at a complete keyframe.
 *
 * <p>Appends come from the network thread and the client thread; every
 * method locks the buffer, and none does more than copy bytes under it.
 */
public final class MemoryBuffer {
    static final long SEGMENT_MS = 5_000;
    static final int SEGMENT_BYTES = 1 << 20;
    /** Balanced level for background segment compression (~12% smaller than BEST_SPEED at ~9 ms/MB). */
    static final int DEFLATE_LEVEL = 4;
    /** Minimum STATE payload size (bytes) eligible for cross-keyframe deduplication. */
    static final int DEDUP_MIN_BYTES = 512;
    /** Internal-only record kind used inside compressed segment stubs to reference a deduplicated STATE payload. */
    private static final byte INTERNAL_STATE_REF = -1;
    /** Maximum backing array size kept in the segment buffer recycle pool (covers 1 MB segments after 2x growth). */
    private static final int RECYCLE_MAX_BYTES = (SEGMENT_BYTES * 2) + (256 << 10);
    private static final int RECYCLE_POOL_CAP = 2;

    private final Executor compressor;
    // Bound both many small flushes and a few large keyframe segments. Reservations
    // survive clear() until the FIFO has actually drained the previous session.
    private static final int MAX_PENDING_SEGMENTS = 256;
    private long byteLimit = 256L << 20;
    private long reservedBytes;
    private int pendingSegments;
    private long detachedBytes;
    private boolean waitingForKeyframe;
    private int pressureDrops;
    private boolean catchUpScheduled;
    private final ArrayDeque<Segment> segments = new ArrayDeque<>();
    private MemoryRecords.Bytes header = new MemoryRecords.Bytes(64 * 1024);
    private final ArrayDeque<byte[]> segmentPool = new ArrayDeque<>(RECYCLE_POOL_CAP);
    private final Map<StateKey, DedupEntry> statePool = new HashMap<>();
    private long statePoolBytes;
    private Segment open;
    private Segment pendingKeyframe;
    private long lastTimeMs;
    private Segment markerSegment;
    private long lastMarkerMs;
    private long generation;

    /** Reusable compressor state; guarded by itself and released on {@link #clear()}. */
    private final Object deflateLock = new Object();
    private Deflater reusableDeflater;
    private byte[] deflateChunk;
    private byte[] deflateOut;
    private MessageDigest sha256;

    /** Sees every segment as it is compressed, in order, on the compressor's thread. */
    public interface SegmentListener {
        /**
         * {@code keyframeStart}: the segment begins with a keyframe.
         * {@code deflated} is the segment's records, deflated.
         */
        void segment(long startMs, boolean keyframeStart, byte[] deflated);

        /** Stop at the last admitted segment. Called on the producer thread, never block here. */
        default void overloaded() {}
    }

    private SegmentListener listener;
    private boolean listenerSawBegin;
    private volatile long listenerStartMs = -1;

    /** The current recording has a whole starting keyframe, even if compression is still queued. */
    public boolean listenerReady() { return listenerStartMs >= 0; }

    /** Packet time since the listener's first complete frame. Waiting for a keyframe and recording pauses add nothing. */
    public synchronized long listenerDurationMs() {
        return listenerStartMs < 0 ? 0 : Math.max(0, lastTimeMs - listenerStartMs);
    }

    public MemoryBuffer(Executor compressor) {
        this.compressor = compressor;
    }

    /** Swap the recording tap and return the previous tap's playable time at this exact boundary. */
    public synchronized long listen(SegmentListener listener) {
        if (this.listener == listener) return 0;
        long duration = listenerDurationMs();
        // Close under the old owner. A queued segment must never follow a later pause,
        // resume or server switch merely because the compressor was busy.
        closeOpen();
        this.listener = listener;
        listenerSawBegin = false;
        listenerStartMs = -1;
        return duration;
    }

    /** A copy of the session header. */
    public synchronized byte[] header() {
        return header.toByteArray();
    }

    /** Shrinks the session header's backing array to its exact written length once configuration ends. */
    public synchronized void trimHeader() {
        header.trimToSize();
    }

    /** Closes the open segment now, so everything appended so far reaches the listener. */
    public synchronized void flush() {
        closeOpen();
    }

    /** Runs {@code task} on the compressor after every segment closed so far has been delivered. */
    public void afterPending(Runnable task) {
        compressor.execute(task);
    }

    /** Drops everything, including the session header, recycled buffers, dedup table and native compressor. */
    public void clear() {
        long clearedGen;
        synchronized (this) {
            generation++;
            clearedGen = generation;
            listenerSawBegin = false;
            listenerStartMs = -1;
            waitingForKeyframe = false;
            pressureDrops = 0;
            for (Segment s : segments) retire(s);
            segments.clear();
            // Even a small header may still belong to a held clip from the previous server.
            header = new MemoryRecords.Bytes(64);
            segmentPool.clear();
            statePool.clear();
            statePoolBytes = 0;
            open = null;
            pendingKeyframe = null;
            lastTimeMs = 0;
            markerSegment = null;
        }
        // Release the reusable native Deflater on the compressor executor instead of blocking
        // Netty/client threads on deflateLock while a segment is mid-deflation.
        compressor.execute(() -> {
            synchronized (this) {
                if (generation != clearedGen) return;
            }
            synchronized (deflateLock) {
                if (reusableDeflater != null) {
                    reusableDeflater.end();
                    reusableDeflater = null;
                }
                deflateChunk = null;
                deflateOut = null;
                sha256 = null;
            }
        });
    }

    /** Appends a record to the session header (configuration phase). */
    public synchronized void appendHeader(byte kind, long timeMs, byte[] payload, int offset, int length) {
        header.writeRecord(kind, timeMs, payload, offset, length);
    }

    public synchronized void append(byte kind, long timeMs, byte[] payload, int offset, int length) {
        Segment segment = openFor(timeMs);
        if (segment == null) return;
        segment.bytes.writeRecord(kind, timeMs, payload, offset, length);
        if (kind == MemoryRecordKind.MARKER) {
            markerSegment = segment;
            lastMarkerMs = timeMs;
        }
        if (kind == MemoryRecordKind.STATE && length >= DEDUP_MIN_BYTES) {
            segment.hasDedupCandidates = true;
        }
        segment.endMs = Math.max(segment.endMs, timeMs);
        lastTimeMs = Math.max(lastTimeMs, timeMs);
    }

    public void append(byte kind, long timeMs, byte[] payload) {
        append(kind, timeMs, payload, 0, payload.length);
    }

    /** Starts a keyframe in a new segment. An unfinished earlier keyframe is abandoned. */
    public synchronized void beginKeyframe(long timeMs) {
        closeOpen();
        if (waitingForKeyframe) {
            // Packets were skipped. Never splice two discontinuous ranges into a clip.
            dropBefore(null);
            waitingForKeyframe = false;
        }
        open = new Segment(timeMs, true, borrowSegmentBuffer());
        segments.addLast(open);
        pendingKeyframe = open;
        listenerSawBegin = listener != null;
        append(MemoryRecordKind.KEYFRAME_BEGIN, timeMs, EMPTY, 0, 0);
    }

    /** Completes the keyframe begun last; playback may start at it from now on. */
    public synchronized void endKeyframe(long timeMs) {
        if (pendingKeyframe == null) return;
        append(MemoryRecordKind.KEYFRAME_END, timeMs, EMPTY, 0, 0);
        if (pendingKeyframe == null) return; // overflow while sealing the previous segment
        pendingKeyframe.keyframeComplete = true;
        pendingKeyframe.playableMs = timeMs;
        if (listenerSawBegin && listenerStartMs < 0) listenerStartMs = timeMs;
        pendingKeyframe = null;
    }

    /** Abandons the keyframe in progress: it never becomes a starting point. */
    public synchronized void abortKeyframe() {
        pendingKeyframe = null;
    }

    public synchronized boolean keyframeInProgress() {
        return pendingKeyframe != null;
    }

    /**
     * Drops groups that ended before the window, then the oldest groups while
     * the buffer is over {@code maxBytes}. Returns how many groups the cap
     * dropped (zero when only the window trimmed).
     */
    public synchronized int trim(long lengthMs, long maxBytes) {
        byteLimit = Math.max(1, maxBytes);
        long windowStart = lastTimeMs - lengthMs;
        Segment keep = null;
        for (Segment s : segments) {
            if (s.startMs > windowStart) break;
            if (s.isStart() && s.playableMs <= windowStart) keep = s;
        }
        if (keep != null) dropBefore(keep);

        int dropped = pressureDrops;
        pressureDrops = 0;
        return dropped + trimToLimit(false);
    }

    private int trimToLimit(boolean stalled) {
        int dropped = 0;
        // Account for each evicted group once, including shared state freed by its last owner.
        long remaining = memoryBytes();
        while (remaining > byteLimit) {
            Segment next = secondStart();
            if (next == null) {
                // A stalled worker can fill the budget before another complete group exists.
                // Keep the playable prefix, then resume only from a fresh keyframe.
                if (stalled && !waitingForKeyframe) {
                    pendingKeyframe = null;
                    waitingForKeyframe = true;
                    dropped++;
                }
                break;
            }
            remaining -= dropBefore(next);
            dropped++;
        }
        return dropped;
    }

    /**
     * Freezes the last {@code lengthMs} as a clip, starting at the newest
     * complete keyframe at or before the window start (or the oldest one
     * when the session is younger than the window). Null when no keyframe is
     * complete yet.
     */
    public synchronized Clip clip(long lengthMs) { return clip(lengthMs, Long.MAX_VALUE); }

    /** Choose the reconstruction frame relative to the pause boundary, even if later packets arrived. */
    public synchronized Clip clip(long lengthMs, long throughMs) {
        return freeze(clipStart(Math.min(lastTimeMs, throughMs) - lengthMs));
    }

    private Clip freeze(Segment start) {
        if (start == null) return null;
        List<Segment> picked = new ArrayList<>();
        boolean in = false;
        for (Segment s : segments) {
            if (s == start) in = true;
            if (in) {
                s.clipped = true;
                picked.add(s);
            }
        }
        // Sealing a segment can trigger pressure trimming. Pin the entire selection first.
        closeOpen();
        // PLAY normally trimmed this already. An exact-size, append-only header is safe to
        // share: even one late configuration record must grow onto a different array.
        header.trimToSize();
        return new Clip(header.backingArray(), List.copyOf(picked), start.startMs, lastTimeMs);
    }

    public record Selection(Clip clip, Window window) {}

    /** Resolve the start and freeze its reconstruction packets under the same lock. */
    public synchronized Selection selectWindow(long lengthMs, boolean fromMarker, long throughMs) {
        long end = Math.min(lastTimeMs, throughMs);
        if (fromMarker) {
            Segment start = markerStart(end);
            return start == null ? null : new Selection(freeze(start), new Window(lastMarkerMs, end));
        }
        Clip clip = clip(lengthMs, throughMs);
        Window window = clip == null ? null : clip.window(end, lengthMs, 0);
        return window == null ? null : new Selection(clip, window);
    }

    /** Do not shorten an expired bookmark to whatever is still buffered. */
    public synchronized long sinceMarkerMs(long throughMs) {
        long end = Math.min(lastTimeMs, throughMs);
        return markerStart(end) == null ? 0 : end - lastMarkerMs;
    }

    private Segment markerStart(long end) {
        if (markerSegment == null || lastMarkerMs >= end) return null;
        Segment start = null;
        for (Segment segment : segments) {
            if (segment.isStart() && segment.playableMs <= lastMarkerMs) start = segment;
            // A keyframe recorded later at exactly the same time must not hide the marker.
            if (segment == markerSegment) return start;
        }
        return null;
    }

    /** A read-only preview of Save Clip. Never flushes, pins segments or copies packet data. */
    public record Preview(boolean ready, long durationMs, long bytes) {}

    /** Playback bounds in stream time. A clip retains the setup packets before this range. */
    public record Window(long fromMs, long untilMs) {}

    public synchronized Preview preview(long lengthMs) { return preview(lengthMs, false, Long.MAX_VALUE); }

    /** Exact-length saves keep the reconstruction packets but only play the selected tail. */
    public synchronized Preview preview(long lengthMs, boolean fixedLength, long throughMs) {
        long end = Math.min(lastTimeMs, throughMs);
        Segment start = clipStart(end - lengthMs);
        long available = start == null ? 0 : Math.max(0, end - start.playableMs);
        long duration = fixedLength ? Math.min(available, Math.max(0, lengthMs)) : available;
        return new Preview(start != null && (!fixedLength || duration > 0), duration, memoryBytes());
    }

    private Segment clipStart(long from) {
        Segment start = null;
        for (Segment s : segments) {
            if (!s.isStart()) continue;
            if (start == null || s.playableMs <= from) start = s;
        }
        return start;
    }

    public synchronized long memoryBytes() {
        return memoryBytesLocked() + header.size();
    }

    public synchronized long lastTimeMs() {
        return lastTimeMs;
    }

    synchronized int segmentCount() {
        return segments.size();
    }

    synchronized int uniqueStateCount() {
        return statePool.size();
    }

    private long memoryBytesLocked() {
        long total = statePoolBytes + detachedBytes;
        for (Segment s : segments) total += s.memoryBytes();
        return total;
    }

    private Segment secondStart() {
        boolean first = true;
        for (Segment s : segments) {
            if (!s.isStart()) continue;
            if (first) { first = false; continue; }
            return s;
        }
        return null;
    }

    private long dropBefore(Segment keep) {
        long poolBefore = statePoolBytes, released = 0;
        while (!segments.isEmpty() && segments.peekFirst() != keep) {
            Segment dropped = segments.removeFirst();
            released += dropped.memoryBytes();
            released -= retire(dropped);
            if (dropped == pendingKeyframe) pendingKeyframe = null;
            if (dropped == markerSegment) markerSegment = null;
            releaseStateRefsLocked(dropped);
        }
        return released + (poolBefore - statePoolBytes);
    }

    /** Only a saved clip or a recording may keep evicted raw bytes alive. */
    private long retire(Segment segment) {
        segment.dropped = true;
        if (!segment.clipped && !segment.recording) segment.raw = null;
        if (segment.queued && segment.raw != null) {
            segment.detached = segment.raw.length;
            detachedBytes += segment.detached;
        }
        return segment.detached;
    }

    private void releaseStateRefsLocked(Segment segment) {
        if (!segment.countedInPool || segment.stateRefs == null) return;
        segment.countedInPool = false;
        for (DedupEntry ref : segment.stateRefs) {
            if (--ref.refCount <= 0) {
                if (statePool.remove(ref.key, ref)) {
                    statePoolBytes -= ref.deflated.length;
                }
            }
        }
    }

    private byte[] borrowSegmentBuffer() {
        byte[] recycled = segmentPool.pollFirst();
        return recycled != null ? recycled : new byte[64 * 1024];
    }

    private void recycleSegmentBufferLocked(byte[] buf) {
        if (buf != null && buf.length >= 64 * 1024 && buf.length <= RECYCLE_MAX_BYTES
                && segmentPool.size() < RECYCLE_POOL_CAP) {
            segmentPool.addFirst(buf);
        }
    }

    private Segment openFor(long timeMs) {
        if (open != null && (open.bytes.size() >= SEGMENT_BYTES || timeMs - open.startMs >= SEGMENT_MS)) {
            closeOpen();
        }
        if (waitingForKeyframe) return null;
        if (open == null) {
            open = new Segment(timeMs, false, borrowSegmentBuffer());
            segments.addLast(open);
        }
        return open;
    }

    private void closeOpen() {
        Segment segment = open;
        if (segment == null) return;
        open = null;
        byte[] raw = segment.bytes.backingArray();
        int rawLength = segment.bytes.size();
        segment.bytes = null;
        segment.raw = raw;
        segment.rawLength = rawLength;
        if (pendingSegments >= MAX_PENDING_SEGMENTS || reservedBytes + raw.length > byteLimit) {
            // Leave the segment readable in the rolling window. Trimming can reclaim
            // it directly. Never block a network thread or lose a middle recording segment.
            stopListenerOnPressure();
            pressureDrops += trimToLimit(true);
            if (!catchUpScheduled) {
                catchUpScheduled = true;
                compressor.execute(this::compressRetained);
            }
            return;
        }
        long taskGen = generation;
        SegmentListener tap = listener;
        segment.recording = tap != null;
        segment.queued = true;
        int capacity = raw.length;
        reservedBytes += capacity;
        pendingSegments++;
        // Do not capture raw here. Eviction must release it even if the worker is stalled.
        compressor.execute(() -> {
            try {
                byte[] input;
                synchronized (this) { input = segment.raw; }
                if (input != null) compressSegment(segment, input, rawLength, taskGen, tap);
            } finally {
                synchronized (this) {
                    reservedBytes -= capacity;
                    pendingSegments--;
                    segment.queued = false;
                    detachedBytes -= segment.detached;
                }
            }
        });
    }

    /** One FIFO entry for all work deferred under pressure. Evicted footage needs no work. */
    private void compressRetained() {
        List<Segment> retained = new ArrayList<>();
        long taskGen;
        synchronized (this) {
            catchUpScheduled = false;
            taskGen = generation;
            for (Segment s : segments) {
                if (!s.queued && s.raw != null) retained.add(s);
            }
        }
        for (Segment s : retained) {
            byte[] raw;
            synchronized (this) { raw = s.raw; }
            if (raw != null) compressSegment(s, raw, s.rawLength, taskGen, null);
        }
    }

    private void stopListenerOnPressure() {
        SegmentListener tap = listener;
        if (tap == null) return;
        listener = null;
        listenerSawBegin = false;
        listenerStartMs = -1;
        tap.overloaded();
    }

    private void compressSegment(Segment segment, byte[] raw, int rawLength, long taskGen, SegmentListener tap) {
        boolean skipRamDedup;
        synchronized (this) {
            boolean obsolete = (generation != taskGen || segment.dropped) && !segment.clipped;
            if (obsolete && tap == null) {
                segment.raw = null;
                if (generation == taskGen) recycleSegmentBufferLocked(raw);
                return;
            }
            skipRamDedup = obsolete;
        }

        if (!segment.hasDedupCandidates || skipRamDedup) {
            byte[] deflated = deflateReusable(raw, 0, rawLength);
            synchronized (this) {
                if (!skipRamDedup) {
                    segment.deflated = deflated;
                    segment.stubLength = rawLength;
                }
                boolean canRecycle = !segment.clipped && generation == taskGen;
                segment.raw = null;
                if (canRecycle) recycleSegmentBufferLocked(raw);
            }
            if (tap != null) tap.segment(segment.startMs, segment.keyframeStart, deflated);
            return;
        }

        // Keyframe segment with large STATE payloads: deduplicate across keyframes in RAM.
        // Never nest `this` and `deflateLock` so clear() and compressSegment() cannot deadlock.
        byte[] listenerDeflated = tap != null ? deflateReusable(raw, 0, rawLength) : null;

        // Pass 1: hash all STATE dedup candidates outside `this` lock, then probe statePool in ONE lock.
        List<StateKey> candidateKeys = new ArrayList<>();
        int[] candidateOffsets = new int[16];
        int[] candidateLengths = new int[16];
        int candidateCount = 0;
        MemoryRecords.Cursor scan = new MemoryRecords.Cursor(raw, 0, rawLength);
        while (scan.next()) {
            if (scan.kind() == MemoryRecordKind.STATE && scan.length() >= DEDUP_MIN_BYTES) {
                candidateKeys.add(hashState(raw, scan.offset(), scan.length()));
                if (candidateCount == candidateOffsets.length) {
                    int nextCap = candidateOffsets.length * 2;
                    candidateOffsets = Arrays.copyOf(candidateOffsets, nextCap);
                    candidateLengths = Arrays.copyOf(candidateLengths, nextCap);
                }
                candidateOffsets[candidateCount] = scan.offset();
                candidateLengths[candidateCount] = scan.length();
                candidateCount++;
            }
        }
        DedupEntry[] existingHits = new DedupEntry[candidateCount];
        synchronized (this) {
            if (generation == taskGen && !segment.dropped) {
                for (int i = 0; i < candidateCount; i++) {
                    existingHits[i] = statePool.get(candidateKeys.get(i));
                }
            }
        }

        List<DedupEntry> refs = new ArrayList<>(candidateCount);
        Map<StateKey, DedupEntry> localSeen = null;
        MemoryRecords.Bytes stub = new MemoryRecords.Bytes(Math.max(256, rawLength / 4));
        MemoryRecords.Cursor cursor = new MemoryRecords.Cursor(raw, 0, rawLength);
        int candIdx = 0;
        while (cursor.next()) {
            if (cursor.kind() == MemoryRecordKind.STATE && cursor.length() >= DEDUP_MIN_BYTES) {
                StateKey key = candidateKeys.get(candIdx);
                DedupEntry entry = existingHits[candIdx];
                int off = candidateOffsets[candIdx];
                int len = candidateLengths[candIdx];
                candIdx++;
                if (entry == null && localSeen != null) {
                    entry = localSeen.get(key);
                }
                if (entry == null) {
                    byte[] deflatedPayload = deflateReusable(raw, off, len);
                    entry = new DedupEntry(key, deflatedPayload, len);
                    if (localSeen == null) localSeen = new HashMap<>();
                    localSeen.put(key, entry);
                }
                refs.add(entry);
                stub.writeRecord(INTERNAL_STATE_REF, cursor.timeMs(), EMPTY, 0, 0);
            } else {
                stub.writeRecord(cursor.kind(), cursor.timeMs(), raw, cursor.offset(), cursor.length());
            }
        }
        int stubLen = stub.size();
        byte[] deflatedStub = deflateReusable(stub.backingArray(), 0, stubLen);
        DedupEntry[] refArray = refs.isEmpty() ? null : refs.toArray(new DedupEntry[0]);

        synchronized (this) {
            if (refArray != null && generation == taskGen && !segment.dropped) {
                for (int i = 0; i < refArray.length; i++) {
                    DedupEntry candidate = refArray[i];
                    DedupEntry existing = statePool.get(candidate.key);
                    if (existing != null) {
                        existing.refCount++;
                        refArray[i] = existing;
                    } else {
                        candidate.refCount = 1;
                        statePool.put(candidate.key, candidate);
                        statePoolBytes += candidate.deflated.length;
                    }
                }
                segment.countedInPool = true;
            }
            segment.stateRefs = refArray;
            segment.stubLength = stubLen;
            segment.deflated = deflatedStub;
            boolean canRecycle = !segment.clipped && generation == taskGen;
            segment.raw = null;
            if (canRecycle) recycleSegmentBufferLocked(raw);
        }

        if (tap != null) tap.segment(segment.startMs, segment.keyframeStart, listenerDeflated);
    }

    private StateKey hashState(byte[] data, int offset, int length) {
        byte[] digest;
        synchronized (deflateLock) {
            if (sha256 == null) {
                try {
                    sha256 = MessageDigest.getInstance("SHA-256");
                } catch (NoSuchAlgorithmException e) {
                    throw new IllegalStateException("SHA-256 unavailable", e);
                }
            }
            sha256.reset();
            sha256.update(data, offset, length);
            digest = sha256.digest();
        }
        return new StateKey(
                getLong(digest, 0),
                getLong(digest, 8),
                getLong(digest, 16),
                getLong(digest, 24),
                length);
    }

    private static long getLong(byte[] b, int off) {
        return ((long) (b[off] & 0xFF) << 56)
                | ((long) (b[off + 1] & 0xFF) << 48)
                | ((long) (b[off + 2] & 0xFF) << 40)
                | ((long) (b[off + 3] & 0xFF) << 32)
                | ((long) (b[off + 4] & 0xFF) << 24)
                | ((long) (b[off + 5] & 0xFF) << 16)
                | ((long) (b[off + 6] & 0xFF) << 8)
                | (long) (b[off + 7] & 0xFF);
    }

    private byte[] deflateReusable(byte[] raw, int offset, int length) {
        synchronized (deflateLock) {
            return deflateReusableLocked(raw, offset, length);
        }
    }

    private byte[] deflateReusableLocked(byte[] raw, int offset, int length) {
        if (reusableDeflater == null) reusableDeflater = new Deflater(DEFLATE_LEVEL);
        else reusableDeflater.reset();
        if (deflateChunk == null) deflateChunk = new byte[16 * 1024];
        if (deflateOut == null) deflateOut = new byte[64 * 1024];

        reusableDeflater.setInput(raw, offset, length);
        reusableDeflater.finish();
        int pos = 0;
        while (!reusableDeflater.finished()) {
            int n = reusableDeflater.deflate(deflateChunk);
            if (n > 0) {
                if (pos + n > deflateOut.length) {
                    deflateOut = Arrays.copyOf(deflateOut, Math.max(deflateOut.length * 2, pos + n));
                }
                System.arraycopy(deflateChunk, 0, deflateOut, pos, n);
                pos += n;
            }
        }
        byte[] result = Arrays.copyOf(deflateOut, pos);
        if (deflateOut.length > RECYCLE_MAX_BYTES) deflateOut = new byte[64 * 1024];
        return result;
    }

    static byte[] deflate(byte[] raw) {
        return deflate(raw, 0, raw.length);
    }

    static byte[] deflate(byte[] raw, int offset, int length) {
        Deflater deflater = new Deflater(DEFLATE_LEVEL);
        try {
            deflater.setInput(raw, offset, length);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, length / 3));
            byte[] chunk = new byte[16 * 1024];
            while (!deflater.finished()) {
                int n = deflater.deflate(chunk);
                out.write(chunk, 0, n);
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    static byte[] inflate(byte[] deflated) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(deflated);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, deflated.length * 3));
            byte[] chunk = new byte[16 * 1024];
            while (!inflater.finished()) {
                int n = inflater.inflate(chunk);
                if (n == 0 && !inflater.finished() && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new IllegalStateException("truncated Memory segment");
                }
                out.write(chunk, 0, n);
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IllegalStateException("corrupt Memory segment", e);
        } finally {
            inflater.end();
        }
    }

    /** Inflates into an exact pre-sized array when the uncompressed length is known. */
    static byte[] inflateExact(byte[] deflated, int expectedLength) {
        if (expectedLength <= 0) return EMPTY;
        byte[] out = new byte[expectedLength];
        Inflater inflater = new Inflater();
        try {
            inflateInto(inflater, deflated, out, 0, expectedLength);
            return out;
        } finally {
            inflater.end();
        }
    }

    private static void inflateInto(Inflater inflater, byte[] deflated, byte[] dst, int dstOffset, int expectedLength) {
        inflater.reset();
        inflater.setInput(deflated);
        int pos = 0;
        try {
            while (pos < expectedLength && !inflater.finished()) {
                int n = inflater.inflate(dst, dstOffset + pos, expectedLength - pos);
                if (n == 0 && !inflater.finished() && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new IllegalStateException("truncated Memory segment");
                }
                pos += n;
            }
            if (pos != expectedLength) {
                throw new IllegalStateException("Memory segment length mismatch: " + pos + " != " + expectedLength);
            }
        } catch (DataFormatException e) {
            throw new IllegalStateException("corrupt Memory segment", e);
        }
    }

    private static byte[] reconstruct(byte[] deflatedStub, int stubLength, int rawLength, DedupEntry[] refs) {
        Inflater inflater = new Inflater();
        try {
            byte[] stub = new byte[stubLength];
            inflateInto(inflater, deflatedStub, stub, 0, stubLength);
            MemoryRecords.Bytes out = new MemoryRecords.Bytes(rawLength);
            MemoryRecords.Cursor cursor = new MemoryRecords.Cursor(stub, 0, stubLength);
            int refIndex = 0;
            while (cursor.next()) {
                if (cursor.kind() == INTERNAL_STATE_REF) {
                    DedupEntry ref = refs[refIndex++];
                    int dstOff = out.beginPayload(MemoryRecordKind.STATE, cursor.timeMs(), ref.rawLength);
                    inflateInto(inflater, ref.deflated, out.backingArray(), dstOff, ref.rawLength);
                } else {
                    out.writeRecordExact(cursor.kind(), cursor.timeMs(), stub, cursor.offset(), cursor.length());
                }
            }
            return out.size() == out.backingArray().length ? out.backingArray() : out.toByteArray();
        } finally {
            inflater.end();
        }
    }

    private static final byte[] EMPTY = new byte[0];

    private record StateKey(long h0, long h1, long h2, long h3, int length) {}

    private static final class DedupEntry {
        final StateKey key;
        final byte[] deflated;
        final int rawLength;
        int refCount;

        DedupEntry(StateKey key, byte[] deflated, int rawLength) {
            this.key = key;
            this.deflated = deflated;
            this.rawLength = rawLength;
        }
    }

    /** A run of records. Mutable only while it is the open segment, under the buffer's lock. */
    static final class Segment {
        final long startMs;
        final boolean keyframeStart;
        long endMs;
        boolean keyframeComplete;
        long playableMs;
        boolean hasDedupCandidates;
        boolean dropped;
        boolean clipped;
        boolean queued;
        boolean recording;
        int detached;
        boolean countedInPool;
        MemoryRecords.Bytes bytes;
        byte[] raw;
        int rawLength;
        int stubLength;
        byte[] deflated;
        DedupEntry[] stateRefs;

        Segment(long startMs, boolean keyframeStart, byte[] backing) {
            this.startMs = startMs;
            this.endMs = startMs;
            this.keyframeStart = keyframeStart;
            this.bytes = new MemoryRecords.Bytes(backing);
        }

        boolean isStart() { return keyframeStart && keyframeComplete; }

        long memoryBytes() {
            if (bytes != null) return bytes.backingArray().length;
            if (deflated != null) return deflated.length;
            return raw != null ? raw.length : 0;
        }
    }

    /**
     * A frozen clip: the session header and the closed segments from its
     * starting keyframe on. Reading may wait for a segment's compression.
     */
    public final class Clip implements MemoryClipFile.Segments {
        private final byte[] header;
        private final List<Segment> segments;
        private final long startMs;
        private final long endMs;

        Clip(byte[] header, List<Segment> segments, long startMs, long endMs) {
            this.header = header;
            this.segments = segments;
            this.startMs = startMs;
            this.endMs = endMs;
        }

        /** Copy on the saving worker. Offers from the same session share the frozen original. */
        public byte[] header() { return header.clone(); }
        public long startMs() { return startMs; }
        public long endMs() { return endMs; }
        public long playableMs() { return segments.getFirst().playableMs; }

        /** Anchor both bounds to the capture clock, even if the last packet arrived a few ticks ago. */
        public Window window(long nowMs, long lengthMs, long endEarlyMs) {
            long from = Math.max(playableMs(), nowMs - Math.max(0, lengthMs));
            long until = Math.min(endMs, nowMs - Math.max(0, endEarlyMs));
            return until > from ? new Window(from, until) : null;
        }

        public long durationMs() { return endMs - startMs; }
        @Override public int segmentCount() { return segments.size(); }

        /** The records of segment {@code i}, decompressed. */
        @Override public byte[] segment(int i) {
            Segment s = segments.get(i);
            byte[] raw;
            int rawLength;
            int stubLength;
            byte[] deflated;
            DedupEntry[] refs;
            synchronized (MemoryBuffer.this) {
                raw = s.raw;
                rawLength = s.rawLength;
                stubLength = s.stubLength;
                deflated = s.deflated;
                refs = s.stateRefs;
            }
            if (raw != null) {
                return raw.length == rawLength ? raw : Arrays.copyOf(raw, rawLength);
            }
            if (refs != null) {
                return reconstruct(deflated, stubLength, rawLength, refs);
            }
            return inflateExact(deflated, rawLength);
        }
    }
}
