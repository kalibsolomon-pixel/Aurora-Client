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

    @Test void compactProjectsAcceptLegacyEditsAndRejectAmbiguousOrBrokenShots() throws Exception {
        var cut = shot("Sample", new MemoryEdits());
        var project = new MemoryProject("Travel", List.of(cut));
        var store = new MemoryProject.Store(dir);
        store.load();
        store.save(List.of(project));
        Path file = dir.resolve("projects.json");
        var root = com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var list = root.getAsJsonArray("projects");
        var first = list.get(0).getAsJsonObject();
        var value = first.getAsJsonArray("cuts").get(0).getAsJsonObject();
        assertTrue(value.get("edits").isJsonObject());
        root.addProperty("version", 1);
        value.addProperty("edits", cut.edits());
        Files.writeString(file, root.toString());
        assertEquals(List.of(project), store.load());
        var duplicate = first.deepCopy();
        duplicate.addProperty("name", "travel");
        list.add(duplicate);
        Files.writeString(file, root.toString());
        assertThrows(IOException.class, store::load);
        list.remove(1);
        value.addProperty("camera", "UNSUPPORTED");
        Files.writeString(file, root.toString());
        assertThrows(IOException.class, store::load);
        assertThrows(IOException.class, () -> store.save(List.of()));
        assertEquals(root.toString(), Files.readString(file));
    }

    @Test void oversizedSaveLeavesLibraryUsableAndOriginalIntact() throws Exception {
        var store = new MemoryProject.Store(dir);
        store.load();
        var cut = shot("Test", new MemoryEdits());
        var saved = new MemoryProject("Original", List.of(cut));
        store.save(List.of(saved));
        var large = new MemoryProject.Cut(cut.file(), cut.recorded(), cut.protocol(), cut.start(), cut.duration(),
                cut.position(), cut.camera(), cut.speed(), cut.fov(), cut.roll(), cut.target(),
                "{\"padding\":\"" + "x".repeat(170000) + "\"}", cut.scenes());
        var oversized = new MemoryProject("Large", java.util.Collections.nCopies(100, large));
        assertThrows(MemoryProject.TooLarge.class, () -> store.save(List.of(oversized)));
        assertEquals(List.of(saved), new MemoryProject.Store(dir).load());
        store.save(List.of());
        assertTrue(store.load().isEmpty());
    }

    @Test void singleShotUsesSafeReadableNameAndToleratesPublicationCollision() throws Exception {
        var movie = new MemoryProjectMovie(dir, 1, "My Reel/../A");
        assertEquals(dir, movie.part(0).getParent());
        assertTrue(movie.part(0).getFileName().toString().startsWith("Reel My Reel"));
        Files.writeString(movie.part(0), "prior");
        var output = new MemoryExportFiles(movie.part(0), MemoryExportPlan.Format.MP4);
        output.prepare();
        Files.writeString(output.output, "new");
        assertTrue(movie.add(0, output.publish(), new MemoryProjectMovie.Shape(640, 480, 30, false,
                MemoryFfmpegPlan.VideoEncoder.LIBX264, MemoryExportPlan.Quality.SMALL), 8, null, new MemoryExportProcess()));
        output.cleanup();
        assertEquals("prior", Files.readString(movie.part(0)));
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
        var movie = new MemoryProjectMovie(dir, 2, "Reel");
        var first = Files.writeString(movie.part(0), "first");
        var second = Files.writeString(movie.part(1), "second");
        var encoder = new MemoryExportProcess();
        var codec = MemoryFfmpegPlan.VideoEncoder.LIBX264;
        var quality = MemoryExportPlan.Quality.HIGH;
        var shape = new MemoryProjectMovie.Shape(800, 600, 60, true, codec, quality);
        assertFalse(movie.add(0, first, shape, 30, null, encoder));
        for (var next : List.of(new MemoryProjectMovie.Shape(640, 480, 60, true, codec, quality),
                new MemoryProjectMovie.Shape(800, 600, 60, true, codec, MemoryExportPlan.Quality.SMALL),
                new MemoryProjectMovie.Shape(800, 600, 60, true, MemoryFfmpegPlan.VideoEncoder.H264_MF, quality)))
            assertThrows(IOException.class, () -> movie.add(1, second, next, 30, null, encoder));
        encoder.stop();
        assertThrows(IOException.class, () -> movie.add(1, second, shape, 30, null, encoder));
        try (var files = Files.list(dir)) { assertEquals(2, files.count()); }
        assertEquals("first", Files.readString(first));
        assertEquals("second", Files.readString(second));
    }
}
