package com.aurora.client.memory;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileFieldSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MemoryVideosTest {
    @TempDir Path dir;

    @Test void startupIsLocalAndOnlyLaunchesMinimized() {
        assertFalse(new AuroraConfig().memoryStartObs);
        assertFalse(ProfileFieldSet.isProfileScoped("memoryStartObs"));
        Path exe = ObsLauncher.locations(MemoryFfmpegPlan.Os.WINDOWS, Map.of("ProgramFiles", dir.toString())).getFirst();
        assertEquals(dir.resolve("obs-studio/bin/64bit/obs64.exe"), exe);
        assertTrue(ObsLauncher.matches(exe.toString()));
        assertTrue(ObsLauncher.matches("/Applications/OBS.app/Contents/MacOS/OBS"));
        assertTrue(ObsLauncher.matches("/usr/bin/obs"));
        assertFalse(ObsLauncher.matches("obs-browser-page.exe"));
        var command = ObsLauncher.command(exe);
        assertEquals(exe.getParent().toFile(), command.directory());
        assertEquals(List.of(exe.toString(), "--minimize-to-tray"), command.command());
        assertTrue(ObsLauncher.locations(MemoryFfmpegPlan.Os.OTHER, Map.of()).isEmpty());
    }

    @Test void browserOnlyListsLocalNonemptyVideosNewestFirst() throws IOException {
        var older = Files.writeString(dir.resolve("A movie.mKv"), "video");
        Files.setLastModifiedTime(older, FileTime.fromMillis(1_700_000_000_000L));
        var newer = Files.writeString(dir.resolve("2.mp4"), "video");
        Files.createFile(dir.resolve("incomplete.mov"));
        Files.createDirectory(dir.resolve("folder.webm"));
        Files.writeString(dir.resolve("list.m3u8"), "playlist");
        Files.writeString(dir.resolve("fight.aurora-memory"), "clip");
        assertEquals(List.of(newer, older), MemoryVideos.scan(dir).stream().map(MemoryVideos.Entry::path).toList());
        assertThrows(IOException.class, () -> MemoryVideos.scan(Path.of("relative")));
    }

    @Test void decoderUsesLocalContainerAndPreservesFileNameAsOneArgument() throws IOException {
        var file = Files.writeString(dir.resolve("two  spaces & quotes'.mkv"), "fixture");
        var args = MemoryVideos.decoder(dir.resolve("ffmpeg"), file, 2450, false).command();
        assertEquals(file.toString(), args.get(args.indexOf("-i") + 1));
        assertEquals("file", args.get(args.indexOf("-protocol_whitelist") + 1));
        assertEquals("matroska", args.get(args.indexOf("-f") + 1));
        assertEquals("2450ms", args.get(args.indexOf("-ss") + 1));
        assertTrue(args.contains("rgba"));
        var audio = MemoryVideos.decoder(dir.resolve("ffmpeg"), file, 0, true).command();
        assertTrue(audio.contains("0:a:0"));
        assertTrue(audio.contains("s16le"));
        assertFalse(audio.contains("-ss"));
        var bad = Files.writeString(dir.resolve("playlist.m3u8"), "fixture");
        assertThrows(IOException.class, () -> MemoryVideos.decoder(dir.resolve("ffmpeg"), bad, 0, false));
        Files.delete(file);
        assertThrows(IOException.class, () -> MemoryVideos.decoder(dir.resolve("ffmpeg"), file, 0, true));
    }

    @Test void durationIgnoresOtherDecoderOutputAndSupportsLongRecordings() {
        assertEquals(90_123_450L, MemoryVideo.parseDuration("  Duration: 25:02:03.45, start: 0.0"));
        assertEquals(0, MemoryVideo.parseDuration("  Duration: N/A"));
        assertEquals(0, MemoryVideo.parseDuration("   title: Duration: 99:00:00.00"));
    }
}
