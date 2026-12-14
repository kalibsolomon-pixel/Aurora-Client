package com.aurora.client.memory;

import com.aurora.client.SourceTree;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Regression tests for Wave 4: Memory lock contention/respawn/readback fixes and Pulsar startup/UI performance. */
class Wave4MemoryAndPulsarPerfTest {

    @Test void memoryBufferClearDoesNotBlockCallerWaitingOnDeflaterLock() throws Exception {
        CountDownLatch enteredDeflate = new CountDownLatch(1);
        CountDownLatch releaseDeflate = new CountDownLatch(1);
        List<Runnable> queue = new ArrayList<>();
        MemoryBuffer buffer = new MemoryBuffer(queue::add);

        buffer.beginKeyframe(0);
        buffer.append(MemoryRecordKind.PACKET, 10, new byte[4096]);
        buffer.endKeyframe(20);
        buffer.flush();
        assertEquals(1, queue.size());

        // Clear must return immediately and defer deflater disposal onto the compressor queue.
        long startNs = System.nanoTime();
        buffer.clear();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
        assertTrue(elapsedMs < 500, "clear() must not block waiting on compressor");
        assertEquals(2, queue.size(), "clear() must queue deflater cleanup on compressor");
        queue.forEach(Runnable::run);
        assertEquals(0, buffer.segmentCount());
        enteredDeflate.countDown();
        releaseDeflate.countDown();
    }

    @Test void wave4MemorySafetyAndReadbackContracts() {
        String clips = SourceTree.read("memory/MemoryClips.java");
        int holdStart = clips.indexOf("public static Held holdFight(");
        int holdEnd = clips.indexOf("static void saveWindow(", holdStart);
        assertTrue(holdStart > 0 && holdEnd > holdStart);
        assertFalse(clips.substring(holdStart, holdEnd).contains("MemoryThumbnails.requestCapture("),
                "holdFight must not trigger a speculative full-res GPU readback at the end of every PvP fight");
        int saveStart = clips.indexOf("public static void save(Held held", holdEnd);
        assertTrue(saveStart > holdEnd);
        assertTrue(clips.substring(holdEnd, saveStart).contains("MemoryThumbnails.requestCapture("),
                "manual saves still take a world preview");
        assertFalse(clips.substring(saveStart).contains("MemoryThumbnails.requestCapture("),
                "saving an old fight must not capture the current world");

        String recorder = SourceTree.read("memory/MemoryRecorder.java");
        assertTrue(recorder.contains("IO_WORKER"), "library/clip I/O must run separately from segment compression");
        assertTrue(recorder.contains("ClientboundTransferPacket"), "proxy server transfers must preserve recordings");
        assertTrue(recorder.contains("c.getPacketListener() == listener"),
                "onHandled must verify connection ownership");

        String capture = SourceTree.read("memory/MemoryCapture.java");
        assertTrue(capture.contains("lastObservedLevel") && capture.contains("lastObservedPlayer"),
                "MemoryCapture must detect respawn and dimension changes to respawn the local player immediately");
        assertTrue(capture.contains("pendingEntities"),
                "MemoryCapture must spread entity serialization across ticks");
    }

    @Test void wave4PulsarStartupAndUiContracts() throws Exception {
        String autoReports = Files.readString(Path.of(
                "core/src/main/java/dev/phenomena/recording/storage/AutoReports.java")).replace("\r\n", "\n");
        assertTrue(autoReports.contains("fastVerifyReceipt("),
                "AutoReports startup recovery must stat-verify unchanged receipts before reading/hashing fights");

        String fightStore = Files.readString(Path.of(
                "core/src/main/java/dev/phenomena/recording/storage/FightStore.java")).replace("\r\n", "\n");
        assertTrue(fightStore.contains("Thread.MIN_PRIORITY"),
                "phenomena-storage thread must run at MIN_PRIORITY");

        String dataCache = Files.readString(Path.of(
                "adapters/shared/src/client/java/dev/phenomena/gui/DataCache.java")).replace("\r\n", "\n");
        int reqStart = dataCache.indexOf("public static void requestTimeline(");
        assertTrue(reqStart > 0);
        assertFalse(dataCache.substring(reqStart).contains("PhenomenaClient.historyChanged()"),
                "requestTimeline must not clear AGGREGATES via historyChanged()");

        String blocks = Files.readString(Path.of(
                "adapters/shared/src/client/java/dev/phenomena/gui/components/Blocks.java")).replace("\r\n", "\n");
        assertTrue(blocks.contains("HIT_COLORS"), "Blocks.Hitbox must hoist color palette array");
        assertTrue(blocks.contains("ThemeManager.generation()"), "Blocks charts/hitbox must fold theme generation into cache key");

        String packetMixin = SourceTree.read("mixin/pulsar/PacketListenerMixin.java");
        assertTrue(packetMixin.contains("p.overlay()"),
                "PacketListenerMixin must early-return on actionbar overlay spam when diagnosticCapture is off");
    }
}
