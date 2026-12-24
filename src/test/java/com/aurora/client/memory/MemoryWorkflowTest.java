package com.aurora.client.memory;

import static org.junit.jupiter.api.Assertions.*;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.MemorySettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

class MemoryWorkflowTest {
    @Test void captureReadingsRespectGapsAndDoNotRoundUp() {
        var ready = new MemoryBuffer.Preview(true, 42_990, 256);
        assertEquals("Off", MemoryCaptureStatus.recent(false, false, ready));
        assertEquals("Starts next join", MemoryCaptureStatus.recent(true, true, ready));
        assertEquals("42 s available", MemoryCaptureStatus.recent(true, false, ready));
        assertFalse(MemoryCaptureStatus.recent(true, false, new MemoryBuffer.Preview(false, 5_000, 100)).contains("available"));
        assertFalse(MemoryCaptureStatus.recent(true, false, new MemoryBuffer.Preview(true, 0, 100)).contains("available"));
        assertEquals("Mic off · Voice chat enabled", MemoryCaptureStatus.voice(false, false, false, true, true));
        assertEquals("Mic open · Voice chat needs Simple Voice Chat", MemoryCaptureStatus.voice(true, true, false, true, false));
    }

    @Test void restoredClipCannotReplaceAnExistingFile(@TempDir Path dir) throws IOException {
        Path clip = dir.resolve("clip" + MemoryClipFile.EXTENSION);
        Files.writeString(clip, "first");
        Path first = MemoryStorage.trash(clip);
        Files.writeString(clip, "second");
        Path second = MemoryStorage.trash(clip);
        assertEquals(clip, MemoryStorage.restore(dir, first, ""));
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> MemoryStorage.restore(dir, second, ""));
        assertEquals("second", Files.readString(MemoryStorage.restore(dir, second, "renamed")));
        assertEquals("first", Files.readString(clip));
    }

    @Test void projectUsesVideoTrackPreferencesWithoutChangingTheSingleClipFormat() {
        var cfg = new AuroraConfig();
        cfg.memoryExportFormat = MemoryExportPlan.Format.GIF;
        cfg.memoryExportAudio = true;
        cfg.memoryExportMicrophone = false;
        cfg.memoryExportVoiceChat = true;
        cfg.memoryExportSeparateTracks = true;
        var project = MemorySettings.projectExport(cfg);
        assertEquals(MemoryExportPlan.Format.MP4, project.format());
        assertEquals(MemoryAudioCodec.AAC, project.audioCodec());
        assertTrue(project.gameAudio());
        assertFalse(project.microphone());
        assertTrue(project.voiceChat());
        assertFalse(project.separateTracks());
        assertEquals(MemoryExportPlan.Format.GIF, MemorySettings.export(cfg).format());
        assertFalse(MemorySettings.export(cfg).audio());
    }

    @Test void summaryUsesResolvedTracksLayersAndGifLimits() {
        var edits = new MemoryEdits();
        edits.hideNametags = true;
        edits.hideOtherPlayers = true;
        var gif = settings(MemoryExportPlan.Format.GIF, MemoryExportPlan.Resolution.CUSTOM);
        assertEquals("GIF · 640×360 · 20 fps", MemoryOutputSummary.video(gif, gif.output(320, 240, 0)));
        assertTrue(MemoryOutputSummary.sound(gif, edits, true, true).contains("silent"));
        assertEquals("Others hidden · Nametags off · Interface off · Chat off", MemoryOutputSummary.visuals(gif, edits));
        var video = settings(MemoryExportPlan.Format.MP4, MemoryExportPlan.Resolution.WINDOW);
        edits.hiddenLayers.add(MemoryLayer.CHAT);
        assertEquals("Others hidden · Nametags off · Interface on · Chat off", MemoryOutputSummary.visuals(video, edits));
        assertEquals("Voice chat 100% · Game 80%", MemoryOutputSummary.sound(video, edits, false, true));
    }

    private static MemoryExportSettings settings(MemoryExportPlan.Format format, MemoryExportPlan.Resolution resolution) {
        return new MemoryExportSettings(format, null, null, null, 0, resolution, 1920, 1080, 60, 1, false,
                true, true, true, true, 80, null, 192, false);
    }
}
