package com.aurora.client.memory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MemoryProjectTest {
    @TempDir Path dir;

    private static MemoryProject.Cut shot(String name, MemoryEdits edits) {
        return new MemoryProject.Cut(name + MemoryClipFile.EXTENSION, "2026-12-20T12:30:00Z",
                99, 0, 8000, 1400, "PATH", 150, 80, 0, -1, edits.toJson(),
                List.of(new MemoryTimeline.Range(1000, 3000)));
    }

    @Test void projectsRoundTripWithoutOverwritingSourceEdits() throws Exception {
        var edits = new MemoryEdits();
        edits.putKeyframe(new MemoryEdits.CameraKeyframe(500, 1, 2, 3, 4, 5, 75, 0,
                MemoryCameraPath.Interpolation.SMOOTH), 0);
        var a = shot("Round one", edits);
        var b = shot("Round two", new MemoryEdits());
        Path original = Files.writeString(MemoryEdits.pathFor(a.source(dir)), "original");
        var project = new MemoryProject("Highlights", List.of(a)).append(b).move(1, 0);
        var store = new MemoryProject.Store(dir);
        assertTrue(store.load().isEmpty());
        store.save(List.of(project));
        var restored = new MemoryProject.Store(dir).load().getFirst();
        assertEquals(List.of(b, a), restored.cuts());
        assertEquals(1, MemoryEdits.parse(restored.cuts().get(1).edits()).camera.size());
        assertEquals(List.of(a), restored.remove(0).cuts());
        assertEquals(List.of(a, a), restored.update(0, a).cuts());
        assertEquals("original", Files.readString(original));
    }

    @Test void refusesExternalEditsUnknownVersionsAndTraversal() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> shot("../outside", new MemoryEdits()));
        assertThrows(IllegalArgumentException.class, () -> shot("C:\\outside", new MemoryEdits()));
        var store = new MemoryProject.Store(dir);
        store.load();
        var file = Files.writeString(dir.resolve("projects.json"), "{\"version\":99,\"projects\":[]}");
        assertThrows(IOException.class, () -> store.save(List.of()));
        assertThrows(IOException.class, store::load);
        assertThrows(IOException.class, () -> store.save(List.of()));
        assertTrue(Files.readString(file).contains("99"));
    }

    @Test void neverJoinsMismatchedFramesOrDeletesTheFinishedShots() throws Exception {
        var movie = new MemoryProjectMovie(dir, 2);
        var first = Files.writeString(movie.part(0), "first");
        var second = Files.writeString(movie.part(1), "second");
        assertFalse(movie.add(0, first, 800, 600, 60, true, null));
        assertThrows(IOException.class, () -> movie.add(1, second, 640, 480, 60, true, null));
        assertEquals("first", Files.readString(first));
        assertEquals("second", Files.readString(second));
    }
}
