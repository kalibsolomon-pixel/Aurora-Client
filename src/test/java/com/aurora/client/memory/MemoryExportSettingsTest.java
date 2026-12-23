package com.aurora.client.memory;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static com.aurora.client.memory.MemoryExportPlan.Format.*;
import static com.aurora.client.memory.MemoryFfmpegPlan.VideoEncoder.*;
import static org.junit.jupiter.api.Assertions.*;

class MemoryExportSettingsTest {
    private static MemoryExportSettings settings(MemoryExportPlan.Format format, MemoryExportPlan.Resolution resolution,
                                                 int fps, int blur, boolean smooth, boolean hud) {
        return new MemoryExportSettings(format, MemoryVideoCodec.H264, "", MemoryExportPlan.Quality.HIGH, 0, resolution,
                1001, 501, fps, blur, smooth, hud, true, true, true, 100, MemoryAudioCodec.AAC, 192, true);
    }

    private static MemoryFfmpegPlan.ProbeResult probe(String... names) {
        var set = Set.of(names);
        return new MemoryFfmpegPlan.ProbeResult(MemoryFfmpegPlan.selectH264Encoder(set), MemoryFfmpegPlan.selectWebmEncoder(set), set);
    }

    @Test void settingsThatCannotApplyAreDropped() {
        var png = settings(PNG, MemoryExportPlan.Resolution.FHD_1080, 60, 8, true, false);
        assertEquals(1, png.blur());
        assertFalse(png.smooth());
        assertTrue(png.audio());
        var gif = settings(GIF, MemoryExportPlan.Resolution.FHD_1080, 60, 1, false, false);
        assertFalse(gif.audio());
        var hud = settings(MP4, MemoryExportPlan.Resolution.WINDOW, 60, 2, true, true);
        assertTrue(hud.hud());
        assertFalse(hud.smooth(), "the interface is laid out at the window's size");
        assertFalse(settings(MP4, MemoryExportPlan.Resolution.UHD_4K, 60, 2, true, true).hud());
        assertEquals(960, settings(MP4, MemoryExportPlan.Resolution.WINDOW, 240, 16, false, false).captureFps());
        var reel = settings(MKV, MemoryExportPlan.Resolution.WINDOW, 60, 1, false, false).forReel();
        assertEquals(MP4, reel.format());
        assertFalse(reel.separateTracks());
    }

    @Test void customSizesAreEvenAndFitTheGpu() {
        var custom = settings(MP4, MemoryExportPlan.Resolution.CUSTOM, 60, 1, true, false);
        var out = custom.output(1920, 1080, 16384);
        assertEquals(new MemoryExportPlan.Dimensions(1000, 500), out);
        assertEquals(new MemoryExportPlan.Dimensions(2000, 1000), custom.render(out, 16384));
        assertEquals(new MemoryExportPlan.Dimensions(1600, 800), custom.render(out, 1600), "as much as fits");
    }

    @Test void codecAndEncoderFallBackToWhatWorks() {
        var probe = probe("h264_mf", "hevc_nvenc", "h264_nvenc", "libvpx-vp9", "libsvtav1");
        assertEquals(H264_MF, probe.choose(MP4, MemoryVideoCodec.H264, ""));
        assertEquals(H264_NVENC, probe.choose(MP4, MemoryVideoCodec.H264, "h264_nvenc"));
        assertEquals(HEVC_NVENC, probe.choose(MP4, MemoryVideoCodec.HEVC, "h264_nvenc"));
        assertEquals(LIBVPX_VP9, probe.choose(WEBM, MemoryVideoCodec.H264, ""));
        assertEquals(LIBSVTAV1, probe.choose(WEBM, MemoryVideoCodec.AV1, ""));
        assertNull(probe.choose(PNG, MemoryVideoCodec.H264, ""));
        assertEquals(List.of(MemoryVideoCodec.H264, MemoryVideoCodec.HEVC), probe.codecsFor(MOV));
        var checked = probe.without(Set.of(HEVC_NVENC, H264_NVENC));
        assertEquals(H264_MF, checked.choose(MP4, MemoryVideoCodec.HEVC, "hevc_nvenc"));
        assertNull(probe("libx265").choose(GIF, MemoryVideoCodec.HEVC, ""));
    }

    @Test void blurSmoothingAndBitrateReachFfmpeg() {
        var plan = new MemoryExportPlan(0, 1000, 240, 1);
        var cmd = plan.videoCommand("ffmpeg", 3840, 2160, 1920, 1080, MOV, MemoryExportPlan.Quality.HIGH, 20_000, 4,
                HEVC_NVENC, Path.of("x.mov"));
        String line = String.join(" ", cmd);
        assertTrue(line.contains("-s 3840x2160 -framerate 240"), line);
        assertTrue(line.contains("-vf vflip,scale=1920:1080:flags=area,tmix=frames=4,framestep=4,scale=out_color_matrix=bt709"), line);
        assertTrue(line.contains("-b:v 20000k -maxrate 30000k -bufsize 40000k"), line);
        assertTrue(line.contains("-tag:v hvc1") && line.contains("-movflags +faststart"), line);
        for (var encoder : MemoryFfmpegPlan.VideoEncoder.values()) {
            for (var format : MemoryExportPlan.Format.values()) {
                if (!format.codecs.contains(encoder.codec)) continue;
                for (int kbps : new int[]{0, 8000}) for (var quality : MemoryExportPlan.Quality.values()) {
                    var args = plan.videoCommand("ffmpeg", 640, 360, 640, 360, format, quality, kbps, 1, encoder, Path.of("x"));
                    assertEquals(encoder.ffmpegName, args.get(args.indexOf("-c:v") + 1));
                    assertEquals("x", args.getLast());
                }
            }
        }
    }

    @Test void separateTracksKeepTheMixFirst() {
        var cmd = String.join(" ", MemoryExportAudioPlan.muxCommand("ffmpeg", Path.of("v.mkv"), List.of(
                new MemoryExportAudioPlan.Track(Path.of("mix.wav"), "Mix"), new MemoryExportAudioPlan.Track(Path.of("mic.wav"), "Microphone")),
                MKV, MemoryAudioCodec.FLAC, 320, Path.of("out.mkv")));
        assertTrue(cmd.contains("-map 0:v:0 -map 1:a:0 -map 2:a:0 -c:v copy -c:a flac"), cmd);
        assertFalse(cmd.contains("-b:a"), cmd);
        assertTrue(cmd.contains("-metadata:s:a:0 title=Mix -disposition:a:0 default"), cmd);
        assertTrue(cmd.contains("-metadata:s:a:1 title=Microphone -disposition:a:1 0"), cmd);
        assertEquals(MemoryAudioCodec.OPUS, WEBM.audioCodec(MemoryAudioCodec.AAC));
    }

    @Test void onlyABitrateGivesASize() {
        var fixed = new MemoryExportSettings(MP4, null, null, null, 8000, null, 0, 0, 60, 1, false, false,
                true, false, false, 100, MemoryAudioCodec.AAC, 192, false);
        assertEquals((8000 + 192) * 10_000L / 8, fixed.estimateBytes(10_000));
        assertEquals(-1, settings(MP4, MemoryExportPlan.Resolution.WINDOW, 60, 1, false, false).estimateBytes(10_000));
    }
}
