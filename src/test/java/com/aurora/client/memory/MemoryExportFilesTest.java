package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MemoryExportFilesTest {
    @TempDir Path dir;

    @Test void sameSecondVideosPublishSeparatelyAndKeepTheirExtension() throws IOException {
        Path dest = Files.writeString(dir.resolve("Session.mp4"), "old");
        var first = new MemoryExportFiles(dest, MemoryExportPlan.Format.MP4);
        var second = new MemoryExportFiles(dest, MemoryExportPlan.Format.MP4);
        first.prepare();
        second.prepare();
        assertNotEquals(first.output, second.output);
        Files.writeString(first.output, "first");
        Files.writeString(second.output, "second");
        assertEquals(dir.resolve("Session (2).mp4"), second.publish());
        second.cleanup();
        assertEquals(dir.resolve("Session (3).mp4"), first.publish());
        first.cleanup();
        assertEquals("old", Files.readString(dest));
        assertEquals("first", Files.readString(dir.resolve("Session (3).mp4")));
        assertEquals("second", Files.readString(dir.resolve("Session (2).mp4")));
        assertFalse(Files.exists(first.output.getParent()));
        assertFalse(Files.exists(second.output.getParent()));
    }

    @Test void frameFoldersNeverMergeAndCancellationLeavesPreviousFramesAlone() throws IOException {
        Path dest = Files.createDirectory(dir.resolve("Practice"));
        String name = MemoryExportPlan.frameName(0);
        Files.writeString(dest.resolve(name), "old");
        var cancelled = new MemoryExportFiles(dest, MemoryExportPlan.Format.PNG);
        cancelled.cleanup();
        cancelled.prepare();
        Files.writeString(cancelled.output.resolve(name), "incomplete");
        cancelled.cleanup();
        cancelled.cleanup();
        assertFalse(Files.exists(cancelled.output.getParent()));
        var finished = new MemoryExportFiles(dest, MemoryExportPlan.Format.PNG);
        finished.prepare();
        Files.writeString(finished.output.resolve(name), "new");
        Files.writeString(finished.output.resolve("audio.wav"), "sound");
        Path saved = finished.publish();
        finished.cleanup();
        assertEquals(dir.resolve("Practice (2)"), saved);
        assertEquals("old", Files.readString(dest.resolve(name)));
        assertEquals("new", Files.readString(saved.resolve(name)));
        assertEquals("sound", Files.readString(saved.resolve("audio.wav")));
        assertFalse(Files.exists(dest.resolve("audio.wav")));
    }

    @Test void anUnownedDirectoryCannotBeCleanedWhenPreparationFails() throws IOException {
        var files = new MemoryExportFiles(dir.resolve("Practice.gif"), MemoryExportPlan.Format.GIF);
        Files.createDirectory(files.output.getParent());
        Files.writeString(files.output, "unrelated");
        assertThrows(IOException.class, files::prepare);
        assertFalse(files.ownsWork());
        files.cleanup();
        assertEquals("unrelated", Files.readString(files.output));
    }
}
