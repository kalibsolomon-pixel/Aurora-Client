package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemoryExportPlanTest {
    @Test void framesCoverTheRangeAtTheRateAndSpeed() {
        MemoryExportPlan plan = new MemoryExportPlan(10_000, 12_000, 60, 1);
        assertEquals(2_000, plan.videoMs());
        assertEquals(121, plan.frameCount(), "two seconds at 60 fps, both ends included");
        assertEquals(1000f / 60, plan.frameMs(), 1e-4f);
        assertEquals(0f, plan.progress(9_000));
        assertEquals(0.5f, plan.progress(11_000), 1e-4f);
        assertEquals(1f, plan.progress(13_000));

        MemoryExportPlan timelapse = new MemoryExportPlan(0, 16_000, 30, 16);
        assertEquals(1_000, timelapse.videoMs(), "16x plays sixteen seconds in one");
        assertEquals(31, timelapse.frameCount());
        assertEquals(4_000, new MemoryExportPlan(0, 1_000, 30, 0.25).videoMs());

        assertThrows(IllegalArgumentException.class, () -> new MemoryExportPlan(5, 5, 60, 1));
        assertThrows(IllegalArgumentException.class, () -> new MemoryExportPlan(0, 5, 0, 1));
    }

    @Test void ffmpegReadsRawFramesAndWritesVideoOnly() {
        MemoryExportPlan plan = new MemoryExportPlan(0, 1_000, 30, 1);
        List<String> mp4 = plan.ffmpegCommand("ffmpeg", 1920, 1080, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.HIGH, Path.of("out.mp4"));
        String joined = String.join(" ", mp4);
        assertTrue(joined.startsWith("ffmpeg -y"));
        assertTrue(joined.contains("-f rawvideo -pix_fmt rgb0 -s 1920x1080 -framerate 30 -i - -an"));
        assertTrue(joined.contains("-c:v libx264") && joined.contains("-crf 18") && joined.contains("-pix_fmt yuv420p"));
        assertTrue(joined.contains("-vf vflip"), "bottom-up GPU readback is flipped in FFmpeg");
        assertFalse(joined.contains("crop="), "even sizes need no crop");
        assertEquals("out.mp4", mp4.get(mp4.size() - 1));

        String webm = String.join(" ", plan.ffmpegCommand("ffmpeg", 1081, 853, MemoryExportPlan.Format.WEBM,
                MemoryExportPlan.Quality.SMALL, Path.of("out.webm")));
        assertTrue(webm.contains("-c:v libvpx-vp9") && webm.contains("-crf 40 -b:v 0"));
        assertTrue(webm.contains("-vf vflip,crop=trunc(iw/2)*2:trunc(ih/2)*2"), "odd window sizes are flipped then cropped to even");
        assertThrows(IllegalArgumentException.class, () -> plan.ffmpegCommand("ffmpeg", 2, 2,
                MemoryExportPlan.Format.PNG, MemoryExportPlan.Quality.HIGH, Path.of("x")));

        assertEquals(12, MemoryExportPlan.maxInFlight(854 * 480 * 4, MemoryExportPlan.Format.MP4));
        assertEquals(16, MemoryExportPlan.maxInFlight(854 * 480 * 4, MemoryExportPlan.Format.PNG));
        assertEquals(8, MemoryExportPlan.maxInFlight(1920 * 1080 * 4, MemoryExportPlan.Format.MP4));
        assertEquals(4, MemoryExportPlan.maxInFlight(3840 * 2160 * 4, MemoryExportPlan.Format.MP4));
    }

    @Test void namesAndCycles() {
        assertEquals("Fight export 2026-12-10_10.00.00.mp4",
                MemoryExportPlan.outputName("Fight", "2026-12-10_10.00.00", MemoryExportPlan.Format.MP4));
        assertEquals("Fight export s", MemoryExportPlan.outputName("Fight", "s", MemoryExportPlan.Format.PNG));
        assertEquals("frame_000042.png", MemoryExportPlan.frameName(42));
        assertEquals(MemoryExportPlan.Format.WEBM, MemoryExportPlan.Format.MP4.next());
        assertEquals(MemoryExportPlan.Format.MP4, MemoryExportPlan.Format.PNG.next());
        assertFalse(MemoryExportPlan.Format.PNG.needsFfmpeg());
        assertEquals(MemoryExportPlan.Quality.HIGH, MemoryExportPlan.Quality.SMALL.next());
        assertEquals(MemoryExportPlan.FrameRate.FPS_30, MemoryExportPlan.FrameRate.FPS_60.next());
        assertEquals("60 fps", MemoryExportPlan.FrameRate.FPS_60.label);
    }

    @Test void findsFfmpegOnThePath(@TempDir Path dir) throws IOException {
        Path empty = Files.createDirectory(dir.resolve("empty"));
        Path bin = Files.createDirectory(dir.resolve("bin dir"));
        Files.writeString(bin.resolve("ffmpeg.exe"), "");
        Files.writeString(bin.resolve("ffmpeg"), "");
        String path = empty + File.pathSeparator + File.pathSeparator + "\"" + bin + "\"";
        assertEquals(bin.resolve("ffmpeg.exe"), MemoryExportPlan.findFfmpeg(path, true));
        assertEquals(bin.resolve("ffmpeg"), MemoryExportPlan.findFfmpeg(path, false));
        assertNull(MemoryExportPlan.findFfmpeg(empty.toString(), true));
        assertNull(MemoryExportPlan.findFfmpeg(null, true));
    }
}
