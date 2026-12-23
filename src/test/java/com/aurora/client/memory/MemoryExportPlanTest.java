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
    @Test void aSeekRestartsFractionalTimingAndTheLastTickStopsAtTheOutPoint() {
        var playback = new MemoryPlayback();
        playback.setKeyedSpeed(1.375);
        assertEquals(68, playback.tick());
        assertEquals(137, playback.tick());
        playback.setPositionMs(0);
        assertEquals(68, playback.tick());
        assertEquals(100, playback.tick(100));
        assertEquals(100, playback.positionMs());
    }

    @Test void slowRampsApplyEvenTheSmallestClockChanges() {
        var keys = List.of(new MemoryKeyTrack.Key(0, 0.25), new MemoryKeyTrack.Key(60_000, 0.75));
        var clock = new MemoryPlayback();
        float applied = clock.tickRate();
        for (int i = 0; i <= 1200; i++) {
            if (clock.sampleSpeed(keys)) applied = clock.tickRate();
            assertEquals(clock.tickRate(), applied);
            clock.tick();
        }
        assertEquals(15, applied);
        assertTrue(clock.sampleSpeed(List.of()));
        assertEquals(20, clock.tickRate());
    }

    @Test void keyedEstimatesExcludeCutsAndDoNotDependOnTheNextKeySetting() {
        var keys = List.of(new MemoryKeyTrack.Key(0, 0.25), new MemoryKeyTrack.Key(52_905, 0.75));
        var gaps = List.of(new MemoryTimeline.Gap(10_912, 45_798));
        var plan = new MemoryExportPlan(6_000, 50_000, 30, 16, gaps, keys);
        assertEquals(9_114, plan.playableMs());
        assertEquals(22_965, plan.videoMs());
        assertEquals(690, plan.frameCount());
        assertTrue(plan.shouldCapture(517, 10_900));
        assertFalse(plan.shouldCapture(518, 10_900));
        assertTrue(plan.shouldCapture(518, 45_798));
        assertFalse(plan.shouldCapture(689, 49_999));
        assertTrue(plan.shouldCapture(689, 50_000));
        var fixed = List.of(new MemoryKeyTrack.Key(8_000, 2));
        assertEquals(4_557, new MemoryExportPlan(6_000, 50_000, 30, 1, gaps, fixed).videoMs());
    }

    @Test void speedChangesInBothDirectionsAndAcrossMidRampCuts() {
        var gaps = List.of(new MemoryTimeline.Gap(10_912, 45_798));
        var descending = List.of(new MemoryKeyTrack.Key(0, 0.75), new MemoryKeyTrack.Key(52_905, 0.25));
        var slow = new MemoryExportPlan(6_000, 50_000, 60, 1, gaps, descending);
        assertEquals(22_843, slow.videoMs());
        assertEquals(1372, slow.frameCount());
        var mixed = List.of(new MemoryKeyTrack.Key(5700, 0.5), new MemoryKeyTrack.Key(8000, 1),
                new MemoryKeyTrack.Key(9300, 1.5), new MemoryKeyTrack.Key(10300, 1),
                new MemoryKeyTrack.Key(46000, 1), new MemoryKeyTrack.Key(49500, 2),
                new MemoryKeyTrack.Key(52700, 1));
        var plan = new MemoryExportPlan(6_000, 50_000, 30, 1, gaps, mixed);
        assertEquals(8071, plan.videoMs());
        assertEquals(244, plan.frameCount());
        var extreme = List.of(new MemoryKeyTrack.Key(0, 0.25), new MemoryKeyTrack.Key(10_000, 16));
        double reference = 0;
        for (int ms = 0; ms <= 10_000; ms++)
            reference += (ms == 0 || ms == 10_000 ? 0.5 : 1) / MemoryKeyTrack.sample(extreme, ms);
        assertEquals(reference, MemoryKeyTrack.videoMs(extreme, 0, 10_000), 0.05);
    }

    @Test void delayedTicksDoNotPadEachSideOfACut() {
        var gaps = List.of(new MemoryTimeline.Gap(10_912, 45_798));
        for (int fps : List.of(30, 60)) {
            var plan = new MemoryExportPlan(10_000, 46_000, fps, 1, gaps);
            int frame = 0;
            while (frame < 100 && plan.shouldCapture(frame, 10_900)) frame++;
            assertEquals(fps == 30 ? 28 : 55, frame);
            assertTrue(plan.shouldCapture(frame, 45_798));
            while (frame < 100 && plan.shouldCapture(frame, 45_998)) frame++;
            assertEquals(fps == 30 ? 34 : 67, frame);
            assertTrue(plan.shouldCapture(frame, 46_000));
            assertEquals(plan.frameCount(), frame + 1);
        }
        var fast = new MemoryExportPlan(0, 1_001, 60, 16);
        assertFalse(fast.shouldCapture(4, 999));
        assertTrue(fast.shouldCapture(4, 1_001));
    }

    @Test void progressAndDurationExcludePauseAndResumeSetup() {
        var gaps = java.util.List.of(new MemoryTimeline.Gap(0, 1_000),
                new MemoryTimeline.Gap(4_000, 40_000), new MemoryTimeline.Gap(45_000, 50_000));
        var plan = new MemoryExportPlan(2_000, 42_000, 30, 1, gaps);
        assertEquals(4_000, plan.videoMs());
        assertEquals(121, plan.frameCount());
        assertEquals(0.25f, plan.progress(3_000));
        assertEquals(0.5f, plan.progress(4_000));
        assertEquals(0.5f, plan.progress(25_000));
        assertEquals(0.5f, plan.progress(40_000));
        assertEquals(0.75f, plan.progress(41_000));
        assertEquals(1f, plan.progress(42_000));
        assertThrows(IllegalArgumentException.class, () -> new MemoryExportPlan(5_000, 10_000, 30, 1, gaps));
    }

    @Test void eachSceneWaitsForSectionFadeEvenWhenTheRendererRunsAtHundredsOfFramesPerSecond() {
        var warmup = new MemoryExportPlan.Warmup();
        for (int ms = 0; ms < 500; ms++) assertFalse(warmup.ready(ms, ms >= 40, 750));
        assertFalse(warmup.ready(500, false, 750));
        assertFalse(warmup.ready(510, true, 750));
        assertFalse(warmup.ready(1259, true, 750));
        assertTrue(warmup.ready(1260, true, 750));
        warmup.reset();
        for (int ms = 2000; ms < 2019; ms++) assertFalse(warmup.ready(ms, true, 0));
        assertTrue(warmup.ready(2019, true, 0));
        warmup.reset();
        for (int ms = 3000; ms < 13000; ms += 50) assertFalse(warmup.ready(ms, false, 750));
        assertTrue(warmup.ready(13000, false, 750));
    }

    @Test void exportClockMeasuresOnlyTheSelectionAndFreezesOverPauses() {
        var plan = new MemoryExportPlan(9_000, 31_500, 60, 2,
                java.util.List.of(new MemoryTimeline.Gap(10_500, 30_000)));
        assertEquals(3_000, plan.playableMs());
        assertEquals(1_500, plan.videoMs());
        assertEquals(0, plan.elapsedMs(8_000));
        assertEquals(500, plan.elapsedMs(9_500));
        assertEquals(1_500, plan.elapsedMs(11_000));
        assertEquals(1_500, plan.elapsedMs(30_000));
        assertEquals(3_000, plan.elapsedMs(32_000));
        for (long at = 8_000; at < 33_000; at += 17)
            assertEquals(plan.elapsedMs(at) / 3000f, plan.progress(at));
        assertEquals("PNG · 854×480 · 60 fps", plan.outputLabel(MemoryExportPlan.Format.PNG, 854, 480));
        assertEquals("MP4 · 60 fps", plan.outputLabel(MemoryExportPlan.Format.MP4, 0, 0));
        assertEquals("GIF · 640 px wide · 20 fps", plan.outputLabel(MemoryExportPlan.Format.GIF, 1920, 1080));
        assertEquals("GIF · 480 px wide · 20 fps", plan.outputLabel(MemoryExportPlan.Format.GIF, 480, 720));
    }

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
                MemoryExportPlan.Quality.HIGH, MemoryFfmpegPlan.VideoEncoder.LIBX264, Path.of("out.mp4"));
        String joined = String.join(" ", mp4);
        assertTrue(joined.startsWith("ffmpeg -y"));
        assertTrue(joined.contains("-f rawvideo -pix_fmt rgb0 -s 1920x1080 -framerate 30 -i - -an"));
        assertTrue(joined.contains("-c:v libx264") && joined.contains("-crf 18") && joined.contains("-pix_fmt yuv420p"));
        assertTrue(joined.contains("-vf vflip"), "bottom-up GPU readback is flipped in FFmpeg");
        assertFalse(joined.contains("crop="), "even sizes need no crop");
        assertEquals("out.mp4", mp4.get(mp4.size() - 1));

        String webm = String.join(" ", plan.ffmpegCommand("ffmpeg", 1081, 853, MemoryExportPlan.Format.WEBM,
                MemoryExportPlan.Quality.SMALL, MemoryFfmpegPlan.VideoEncoder.LIBVPX_VP9, Path.of("out.webm")));
        assertTrue(webm.contains("-c:v libvpx-vp9") && webm.contains("-crf 40 -b:v 0"));
        assertTrue(webm.contains("-vf vflip,crop=trunc(iw/2)*2:trunc(ih/2)*2"), "odd window sizes are flipped then cropped to even");
        assertThrows(IllegalArgumentException.class, () -> plan.ffmpegCommand("ffmpeg", 2, 2,
                MemoryExportPlan.Format.PNG, MemoryExportPlan.Quality.HIGH,
                MemoryFfmpegPlan.VideoEncoder.LIBX264, Path.of("x")));
        assertThrows(IllegalArgumentException.class, () -> plan.ffmpegCommand("ffmpeg", 2, 2,
                MemoryExportPlan.Format.MP4, MemoryExportPlan.Quality.HIGH, null, Path.of("x.mp4")));
        assertThrows(IllegalArgumentException.class, () -> plan.ffmpegCommand("ffmpeg", 2, 2,
                MemoryExportPlan.Format.MP4, MemoryExportPlan.Quality.HIGH,
                MemoryFfmpegPlan.VideoEncoder.LIBVPX_VP9, Path.of("x.mp4")));
        assertThrows(IllegalArgumentException.class, () -> plan.ffmpegCommand("ffmpeg", 2, 2,
                MemoryExportPlan.Format.WEBM, MemoryExportPlan.Quality.HIGH,
                MemoryFfmpegPlan.VideoEncoder.LIBX264, Path.of("x.webm")));

        assertEquals(12, MemoryExportPlan.maxInFlight(854 * 480 * 4, MemoryExportPlan.Format.MP4));
        assertEquals(16, MemoryExportPlan.maxInFlight(854 * 480 * 4, MemoryExportPlan.Format.PNG));
        assertEquals(8, MemoryExportPlan.maxInFlight(1920 * 1080 * 4, MemoryExportPlan.Format.MP4));
        assertEquals(4, MemoryExportPlan.maxInFlight(3840 * 2160 * 4, MemoryExportPlan.Format.MP4));
    }

    @Test void buildsQualityFlagsForEverySupportedVideoEncoder() {
        MemoryExportPlan plan = new MemoryExportPlan(0, 1_000, 60, 1);

        // h264_mf (Windows Media Foundation)
        String mfHigh = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.HIGH, MemoryFfmpegPlan.VideoEncoder.H264_MF, Path.of("mf.mp4")));
        String mfMed = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.MEDIUM, MemoryFfmpegPlan.VideoEncoder.H264_MF, Path.of("mf.mp4")));
        String mfSmall = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.SMALL, MemoryFfmpegPlan.VideoEncoder.H264_MF, Path.of("mf.mp4")));
        String mfGif = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.GIF,
                MemoryExportPlan.Quality.SMALL, MemoryFfmpegPlan.VideoEncoder.H264_MF, Path.of("mf.gif.part.mp4")));
        assertTrue(mfHigh.contains("-c:v h264_mf -rate_control quality -quality 85 -pix_fmt yuv420p -movflags +faststart"), mfHigh);
        assertTrue(mfMed.contains("-c:v h264_mf -rate_control quality -quality 70"), mfMed);
        assertTrue(mfSmall.contains("-c:v h264_mf -rate_control quality -quality 50"), mfSmall);
        assertTrue(mfGif.contains("-c:v h264_mf -rate_control quality -quality 95 -pix_fmt yuv420p"), mfGif);

        // libopenh264
        String ohHigh = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.HIGH, MemoryFfmpegPlan.VideoEncoder.LIBOPENH264, Path.of("oh.mp4")));
        String ohMed = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.MEDIUM, MemoryFfmpegPlan.VideoEncoder.LIBOPENH264, Path.of("oh.mp4")));
        String ohSmall = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.SMALL, MemoryFfmpegPlan.VideoEncoder.LIBOPENH264, Path.of("oh.mp4")));
        String ohGif = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.GIF,
                MemoryExportPlan.Quality.MEDIUM, MemoryFfmpegPlan.VideoEncoder.LIBOPENH264, Path.of("oh.part.mp4")));
        assertTrue(ohHigh.contains("-c:v libopenh264 -b:v 16M -pix_fmt yuv420p -movflags +faststart"), ohHigh);
        assertTrue(ohMed.contains("-c:v libopenh264 -b:v 8M"), ohMed);
        assertTrue(ohSmall.contains("-c:v libopenh264 -b:v 4M"), ohSmall);
        assertTrue(ohGif.contains("-c:v libopenh264 -b:v 24M -pix_fmt yuv420p"), ohGif);

        // Hardware H.264 encoders: nvenc, qsv, amf
        String nvenc = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.MEDIUM, MemoryFfmpegPlan.VideoEncoder.H264_NVENC, Path.of("nv.mp4")));
        assertTrue(nvenc.contains("-c:v h264_nvenc -preset p4 -rc vbr -cq 24 -b:v 0 -pix_fmt yuv420p -movflags +faststart"), nvenc);

        String qsv = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.HIGH, MemoryFfmpegPlan.VideoEncoder.H264_QSV, Path.of("qsv.mp4")));
        assertTrue(qsv.contains("-c:v h264_qsv -preset medium -global_quality 18 -pix_fmt yuv420p -movflags +faststart"), qsv);

        String amf = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.MP4,
                MemoryExportPlan.Quality.SMALL, MemoryFfmpegPlan.VideoEncoder.H264_AMF, Path.of("amf.mp4")));
        assertTrue(amf.contains("-c:v h264_amf -quality balanced -rc cqp -qp_i 28 -qp_p 28 -pix_fmt yuv420p -movflags +faststart"), amf);

        // WebM fallback: libvpx (VP8)
        String vp8 = String.join(" ", plan.ffmpegCommand("ffmpeg", 1280, 720, MemoryExportPlan.Format.WEBM,
                MemoryExportPlan.Quality.MEDIUM, MemoryFfmpegPlan.VideoEncoder.LIBVPX, Path.of("vp8.webm")));
        assertTrue(vp8.contains("-c:v libvpx -crf 18 -b:v 6M -pix_fmt yuv420p"), vp8);
    }

    @Test void namesAndCycles() {
        assertEquals("Fight export 2026-12-10_10.00.00.mp4",
                MemoryExportPlan.outputName("Fight", "2026-12-10_10.00.00", MemoryExportPlan.Format.MP4));
        assertEquals("Fight export s", MemoryExportPlan.outputName("Fight", "s", MemoryExportPlan.Format.PNG));
        assertEquals("frame_000042.png", MemoryExportPlan.frameName(42));
        assertEquals(MemoryExportPlan.Format.MKV, MemoryExportPlan.Format.MP4.next());
        assertEquals(MemoryExportPlan.Format.MP4, MemoryExportPlan.Format.PNG.next());
        assertFalse(MemoryExportPlan.Format.PNG.needsFfmpeg());
        assertEquals(MemoryExportPlan.Format.GIF, MemoryExportPlan.Format.WEBM.next());
        assertTrue(MemoryExportPlan.Format.GIF.needsFfmpeg());
        assertFalse(MemoryExportPlan.Format.GIF.carriesAudio());
        assertTrue(MemoryExportPlan.Format.PNG.carriesAudio(), "PNG frames get a WAV beside them");
        MemoryExportPlan gifPlan = new MemoryExportPlan(0, 1_000, 60, 1);
        Path gifOut = Path.of("dir", "out.gif");
        Path part = MemoryExportPlan.gifIntermediate(gifOut);
        Path palette = MemoryExportPlan.gifPalette(gifOut);
        assertEquals(Path.of("dir", "out.gif.part.mp4"), part);
        String first = String.join(" ", gifPlan.ffmpegCommand("ffmpeg", 1920, 1080, MemoryExportPlan.Format.GIF,
                MemoryExportPlan.Quality.HIGH, MemoryFfmpegPlan.VideoEncoder.LIBX264, part));
        assertTrue(first.contains("-c:v libx264") && first.contains("-crf 12") && first.contains("-vf vflip"), first);
        String pal = String.join(" ", gifPlan.gifPaletteCommand("ffmpeg", part, palette));
        assertTrue(pal.contains("fps=20,scale='min(640,iw)':-2:flags=lanczos,palettegen=stats_mode=diff"), pal);
        String gif = String.join(" ", gifPlan.gifEncodeCommand("ffmpeg", part, palette, gifOut));
        assertTrue(gif.contains("paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle"), gif);
        assertTrue(gif.endsWith("-loop 0 " + gifOut));
        assertTrue(String.join(" ", new MemoryExportPlan(0, 1_000, 15, 1).gifPaletteCommand("ffmpeg", part, palette))
                .contains("fps=15,"), "slower clips keep their own rate");
        assertEquals(MemoryExportPlan.Quality.BEST, MemoryExportPlan.Quality.SMALL.next());
        assertEquals(MemoryExportPlan.FrameRate.FPS_120, MemoryExportPlan.FrameRate.FPS_60.next());
        assertEquals("60 fps", MemoryExportPlan.FrameRate.FPS_60.label);

        assertEquals(MemoryExportPlan.Resolution.HD_720, MemoryExportPlan.Resolution.WINDOW.next());
        assertEquals(MemoryExportPlan.Resolution.FHD_1080, MemoryExportPlan.Resolution.HD_720.next());
        assertEquals(MemoryExportPlan.Resolution.QHD_1440, MemoryExportPlan.Resolution.FHD_1080.next());
        assertEquals(MemoryExportPlan.Resolution.UHD_4K, MemoryExportPlan.Resolution.QHD_1440.next());
        assertEquals(MemoryExportPlan.Resolution.VERTICAL_1080, MemoryExportPlan.Resolution.UHD_4K.next());
        assertEquals(MemoryExportPlan.Resolution.WINDOW, MemoryExportPlan.Resolution.CUSTOM.next());
        assertTrue(MemoryExportPlan.Resolution.WINDOW.isWindow());
        assertFalse(MemoryExportPlan.Resolution.VERTICAL_1080.isWindow());
        assertEquals("Vertical 1080×1920", MemoryExportPlan.Resolution.VERTICAL_1080.label);
        assertEquals("1080×1920", MemoryExportPlan.Resolution.VERTICAL_1080.shortLabel);
    }

    @Test void resolvesPresetAndWindowDimensionsWithGpuClamping() {
        // Window uses the window's exact size (even odd sizes, which FFmpeg crops).
        assertEquals(new MemoryExportPlan.Dimensions(1280, 720),
                MemoryExportPlan.resolveDimensions(MemoryExportPlan.Resolution.WINDOW, 1280, 720, 16384));
        assertEquals(new MemoryExportPlan.Dimensions(853, 481),
                MemoryExportPlan.resolveDimensions(MemoryExportPlan.Resolution.WINDOW, 853, 481, 16384));
        assertEquals(new MemoryExportPlan.Dimensions(1280, 720),
                MemoryExportPlan.resolveDimensions(null, 1280, 720, 16384));

        // Standard landscape and vertical presets keep exact target sizes when within GPU limits.
        assertEquals(new MemoryExportPlan.Dimensions(1280, 720),
                MemoryExportPlan.resolveDimensions(MemoryExportPlan.Resolution.HD_720, 854, 480, 16384));
        assertEquals(new MemoryExportPlan.Dimensions(1920, 1080),
                MemoryExportPlan.resolveDimensions(MemoryExportPlan.Resolution.FHD_1080, 854, 480, 16384));
        assertEquals(new MemoryExportPlan.Dimensions(2560, 1440),
                MemoryExportPlan.resolveDimensions(MemoryExportPlan.Resolution.QHD_1440, 854, 480, 16384));
        assertEquals(new MemoryExportPlan.Dimensions(3840, 2160),
                MemoryExportPlan.resolveDimensions(MemoryExportPlan.Resolution.UHD_4K, 854, 480, 16384));

        MemoryExportPlan.Dimensions vertical = MemoryExportPlan.resolveDimensions(
                MemoryExportPlan.Resolution.VERTICAL_1080, 1280, 720, 16384);
        assertEquals(new MemoryExportPlan.Dimensions(1080, 1920), vertical);
        assertTrue(vertical.portrait());
        assertEquals(9f / 16f, vertical.aspectRatio(), 1e-5f);

        // GPU limit clamping preserves aspect ratio and produces even dimensions <= limit.
        MemoryExportPlan.Dimensions clamped4k = MemoryExportPlan.resolveDimensions(
                MemoryExportPlan.Resolution.UHD_4K, 1280, 720, 2048);
        assertEquals(new MemoryExportPlan.Dimensions(2048, 1152), clamped4k);
        assertEquals(16f / 9f, clamped4k.aspectRatio(), 1e-4f);
        assertEquals(0, clamped4k.width() % 2);
        assertEquals(0, clamped4k.height() % 2);

        MemoryExportPlan.Dimensions clampedVertical = MemoryExportPlan.resolveDimensions(
                MemoryExportPlan.Resolution.VERTICAL_1080, 1280, 720, 1024);
        assertEquals(new MemoryExportPlan.Dimensions(576, 1024), clampedVertical);
        assertTrue(clampedVertical.portrait());
        assertEquals(9f / 16f, clampedVertical.aspectRatio(), 1e-4f);

        // Odd GPU limits still clamp to even sizes <= limit.
        MemoryExportPlan.Dimensions oddLimit = MemoryExportPlan.resolveDimensions(
                MemoryExportPlan.Resolution.FHD_1080, 1280, 720, 1001);
        assertTrue(oddLimit.width() <= 1001 && oddLimit.height() <= 1001);
        assertEquals(0, oddLimit.width() % 2);
        assertEquals(0, oddLimit.height() % 2);
        assertEquals(16f / 9f, oddLimit.aspectRatio(), 1e-2f);

        // Window mode also clamps proportionally if window exceeds max texture size.
        MemoryExportPlan.Dimensions clampedWin = MemoryExportPlan.resolveDimensions(
                MemoryExportPlan.Resolution.WINDOW, 5000, 2500, 4096);
        assertEquals(new MemoryExportPlan.Dimensions(4096, 2048), clampedWin);

        // Tiny / invalid window dimensions floor safely at 2x2.
        assertEquals(new MemoryExportPlan.Dimensions(2, 2),
                MemoryExportPlan.resolveDimensions(MemoryExportPlan.Resolution.WINDOW, 0, -5, 4096));
    }

    @Test void previewRectFitsAndCentersWithoutStretching() {
        // Matching aspect ratio fills the entire window.
        assertEquals(new MemoryExportPlan.PreviewRect(0, 0, 1280, 720),
                MemoryExportPlan.previewRect(3840, 2160, 1280, 720));
        assertEquals(new MemoryExportPlan.PreviewRect(0, 0, 1920, 1080),
                MemoryExportPlan.previewRect(1920, 1080, 1920, 1080));

        // Vertical 9:16 inside landscape 16:9 -> pillarboxed centered.
        MemoryExportPlan.PreviewRect verticalInLandscape = MemoryExportPlan.previewRect(1080, 1920, 1280, 720);
        assertEquals(720, verticalInLandscape.height());
        assertEquals(405, verticalInLandscape.width());
        assertEquals(0, verticalInLandscape.y());
        assertEquals((1280 - 405) / 2, verticalInLandscape.x());

        // Landscape 16:9 inside portrait 9:16 -> letterboxed centered.
        MemoryExportPlan.PreviewRect landscapeInPortrait = MemoryExportPlan.previewRect(1920, 1080, 720, 1280);
        assertEquals(720, landscapeInPortrait.width());
        assertEquals(405, landscapeInPortrait.height());
        assertEquals(0, landscapeInPortrait.x());
        assertEquals((1280 - 405) / 2, landscapeInPortrait.y());

        // Wider export (21:9) inside 16:9 -> letterboxed top and bottom.
        MemoryExportPlan.PreviewRect wideIn16x9 = MemoryExportPlan.previewRect(2560, 1080, 1280, 720);
        assertEquals(1280, wideIn16x9.width());
        assertEquals(540, wideIn16x9.height());
        assertEquals(0, wideIn16x9.x());
        assertEquals(90, wideIn16x9.y());

        // Degenerate dimensions never throw or produce negative sizes.
        assertEquals(new MemoryExportPlan.PreviewRect(0, 0, 0, 0),
                MemoryExportPlan.previewRect(1920, 1080, 0, 0));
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

    @Test
    void motionBlurRendersMoreFramesButKeepsTheVideosLengthAndRate() {
        var plain = new MemoryExportPlan(1_000, 6_000, 30, 1, java.util.List.of(), java.util.List.of(), 1);
        var blurred = new MemoryExportPlan(1_000, 6_000, 30, 1, java.util.List.of(), java.util.List.of(), 4);
        assertEquals(120, blurred.fps());
        assertEquals(30, blurred.outputFps());
        assertEquals(plain.videoMs(), blurred.videoMs());
        assertEquals(601, blurred.frameCount());
        assertEquals(151, blurred.videoFrames(blurred.frameCount()));
        assertEquals(plain.frameCount(), blurred.videoFrames(blurred.frameCount()));
    }

    @Test
    void framesTooBigForTheHeapAreRefused() {
        var hd = new MemoryExportPlan.Dimensions(1920, 1080);
        assertTrue(MemoryExportPlan.fitsMemory(hd, 2L << 30));
        assertFalse(MemoryExportPlan.fitsMemory(new MemoryExportPlan.Dimensions(15360, 8640), 2L << 30));
        // One Java array can't hold it, however much memory there is.
        assertFalse(MemoryExportPlan.fitsMemory(new MemoryExportPlan.Dimensions(32768, 32768), Long.MAX_VALUE));
    }
}
