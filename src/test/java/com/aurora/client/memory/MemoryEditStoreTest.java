package com.aurora.client.memory;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MemoryEditStoreTest {
    @TempDir Path dir;

    @Test void browsingDoesNotTouchDamagedEditsAndTheFirstEditPreservesExactBytes() throws Exception {
        var clip = dir.resolve("sample");
        var file = MemoryEdits.pathFor(clip);
        byte[] broken = {(byte) 255, '{', 0, '['};
        Files.write(file, broken);
        assertTrue(MemoryEdits.load(clip).isEmpty());
        var opened = MemoryEditStore.open(clip);
        var store = opened.store();
        assertEquals(MemoryEditStore.Status.DAMAGED, store.status());
        assertArrayEquals(broken, Files.readAllBytes(file));
        try (var paths = Files.list(dir)) { assertEquals(1, paths.count()); }
        opened.edits().addMarker(960, "Landing");
        store.save(opened.edits().toJson(), Runnable::run, e -> fail(e));
        assertEquals(MemoryEditStore.Status.BACKED_UP, store.status());
        assertEquals("Landing", MemoryEdits.load(clip).markers.getFirst().label);
        store.save(null, Runnable::run, e -> fail(e));
        assertFalse(Files.exists(file));
        try (var paths = Files.list(dir)) {
            var files = paths.toList();
            assertEquals(1, files.size());
            assertTrue(files.getFirst().toString().endsWith(".bak"));
            assertArrayEquals(broken, Files.readAllBytes(files.getFirst()));
        }
    }

    @Test void changedEditsSurviveUndoAndSaveCanRetryAfterRestore() throws Exception {
        var clip = dir.resolve("sample");
        var file = MemoryEdits.pathFor(clip);
        String original = "{\"inMs\":100}", other = "{\"inMs\":200}";
        Files.writeString(file, original);
        var store = MemoryEditStore.open(clip).store();
        Files.writeString(file, other);
        store.save(null, Runnable::run, e -> fail(e));
        assertEquals(MemoryEditStore.Status.CONFLICT, store.status());
        assertEquals(other, Files.readString(file));
        Files.writeString(file, original);
        store.save(null, Runnable::run, e -> fail(e));
        assertEquals(MemoryEditStore.Status.SAVED, store.status());
        assertFalse(Files.exists(file));
    }

    @Test void confirmedConflictSavesTheViewerAndKeepsEachExternalRevision() throws Exception {
        var clip = dir.resolve("sample");
        var file = MemoryEdits.pathFor(clip);
        var store = MemoryEditStore.open(clip).store();
        for (int i = 1; i <= 2; i++) {
            String viewer = "{\"outMs\":" + i + "}";
            Files.writeString(file, "revision " + i);
            store.save(viewer, Runnable::run, e -> fail(e));
            assertEquals(MemoryEditStore.Status.CONFLICT, store.status());
            store.saveWithBackup(viewer, Runnable::run, e -> fail(e));
            assertEquals(MemoryEditStore.Status.BACKED_UP, store.status());
            assertEquals(viewer, Files.readString(file));
        }
        try (var paths = Files.list(dir)) {
            var copies = new ArrayList<String>();
            for (Path path : paths.toList()) if (path.toString().endsWith(".bak")) copies.add(Files.readString(path));
            assertEquals(java.util.List.of("revision 1", "revision 2"), copies.stream().sorted().toList());
        }
    }

    @Test void rapidChangesPersistOnlyTheLatestAndRetryAfterWriteFailure() throws Exception {
        var clip = dir.resolve("sample");
        var file = MemoryEdits.pathFor(clip);
        var store = MemoryEditStore.open(clip).store();
        var tasks = new ArrayList<Runnable>();
        var errors = new ArrayList<Exception>();
        store.save("{}", tasks::add, errors::add);
        store.save("{\"inMs\":300}", tasks::add, errors::add);
        tasks.getFirst().run();
        assertFalse(Files.exists(file));
        assertEquals(MemoryEditStore.Status.SAVING, store.status());
        Files.createDirectory(file);
        tasks.getLast().run();
        assertTrue(Files.isDirectory(file));
        assertEquals(1, errors.size());
        assertEquals(MemoryEditStore.Status.FAILED, store.status());
        Files.delete(file);
        store.save("{\"inMs\":300}", Runnable::run, e -> fail(e));
        assertEquals(MemoryEditStore.Status.SAVED, store.status());
        assertEquals(300, MemoryEdits.load(clip).inMs);
    }

    @Test void partialJsonUnsafeNumbersAndOversizedEditsNeverPreventPlayback() throws Exception {
        var clip = dir.resolve("sample");
        var file = MemoryEdits.pathFor(clip);
        for (String json : new String[]{"{", "null", "{\"camera\":[{\"x\":1e999}]}", "{\"timeKeys\":[{\"value\":\"NaN\"}]}"}) {
            Files.writeString(file, json);
            assertEquals(MemoryEditStore.Status.DAMAGED, MemoryEditStore.open(clip).store().status());
        }
        Files.writeString(file, "{\"hiddenEntities\":[null,3]}");
        assertEquals(java.util.List.of(3), MemoryEdits.load(clip).hiddenEntities);
        try (var out = new java.io.RandomAccessFile(file.toFile(), "rw")) {
            out.setLength(MemoryEditStore.MAX_BYTES + 1L);
        }
        var opened = MemoryEditStore.open(clip);
        assertEquals(MemoryEditStore.Status.UNREADABLE, opened.store().status());
        assertTrue(opened.edits().isEmpty());
        var failures = new ArrayList<Exception>();
        opened.store().save(null, Runnable::run, failures::add);
        assertEquals(1, failures.size());
        assertEquals(MemoryEditStore.MAX_BYTES + 1L, Files.size(file));
    }
}
