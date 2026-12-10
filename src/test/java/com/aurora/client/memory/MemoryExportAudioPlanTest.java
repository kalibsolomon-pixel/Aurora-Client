package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemoryExportAudioPlanTest {
    @Test void sampleStepperDividesEvenRatesExactly() {
        MemoryExportAudioPlan fps60 = new MemoryExportAudioPlan(48_000, 60);
        for (int i = 0; i < 60; i++) {
            assertEquals(800, fps60.nextFrameSamples());
        }
        assertEquals(48_000, fps60.totalSamples());
        assertEquals(1_000, fps60.durationMs());

        MemoryExportAudioPlan fps30 = new MemoryExportAudioPlan(48_000, 30);
        for (int i = 0; i < 30; i++) {
            assertEquals(1_600, fps30.nextFrameSamples());
        }
        assertEquals(48_000, fps30.totalSamples());
        assertEquals(1_000, fps30.durationMs());
    }

    @Test void sampleStepperCarriesFractionalRemainderWithoutDrift() {
        // 44100 / 24 = 1837.5 samples per frame -> alternates 1837 and 1838.
        MemoryExportAudioPlan plan = new MemoryExportAudioPlan(44_100, 24);
        assertEquals(1_837, plan.nextFrameSamples());
        assertEquals(1_838, plan.nextFrameSamples());
        for (int i = 2; i < 24; i++) {
            int n = plan.nextFrameSamples();
            assertTrue(n == 1_837 || n == 1_838);
        }
        assertEquals(44_100, plan.totalSamples(), "one exact second over 24 frames");
        assertEquals(1_000, plan.durationMs());

        // 48000 / 7 = 6857 + 1/7 -> exact after 700 frames (100 seconds).
        MemoryExportAudioPlan odd = new MemoryExportAudioPlan(48_000, 7);
        for (int i = 0; i < 700; i++) odd.nextFrameSamples();
        assertEquals(4_800_000L, odd.totalSamples());
        assertEquals(100_000L, odd.durationMs());

        assertThrows(IllegalArgumentException.class, () -> new MemoryExportAudioPlan(0, 60));
        assertThrows(IllegalArgumentException.class, () -> new MemoryExportAudioPlan(48_000, 0));
    }

    @Test void muxCommandCopiesVideoAndEncodesAudioPerContainer() {
        Path video = Path.of("clip.mp4");
        Path wav = Path.of("clip.mp4.audio.wav");
        Path out = Path.of("clip.mux.mp4");

        List<String> mp4 = MemoryExportAudioPlan.muxCommand("ffmpeg", video, wav, MemoryExportPlan.Format.MP4, out);
        String mp4Joined = String.join(" ", mp4);
        assertTrue(mp4Joined.startsWith("ffmpeg -y -loglevel error -i clip.mp4 -i clip.mp4.audio.wav"));
        assertTrue(mp4Joined.contains("-map 0:v:0 -map 1:a:0 -c:v copy"));
        assertTrue(mp4Joined.contains("-c:a aac -b:a 192k -movflags +faststart"));
        assertEquals(out.toString(), mp4.get(mp4.size() - 1));

        Path webmOut = Path.of("clip.mux.webm");
        List<String> webm = MemoryExportAudioPlan.muxCommand("ffmpeg", Path.of("clip.webm"), wav,
                MemoryExportPlan.Format.WEBM, webmOut);
        String webmJoined = String.join(" ", webm);
        assertTrue(webmJoined.contains("-c:v copy -c:a libopus -b:a 160k"));
        assertFalse(webmJoined.contains("+faststart"));
        assertEquals(webmOut.toString(), webm.get(webm.size() - 1));

        assertThrows(IllegalArgumentException.class, () -> MemoryExportAudioPlan.muxCommand(
                "ffmpeg", video, wav, MemoryExportPlan.Format.PNG, out));
    }

    @Test void wavAndMuxTempPathsFollowOutputFormat() {
        Path mp4 = Path.of("exports", "Fight export 2026-12-10.mp4");
        assertEquals(Path.of("exports", "Fight export 2026-12-10.mp4.audio.wav"),
                MemoryExportAudioPlan.wavPath(mp4, MemoryExportPlan.Format.MP4));
        assertEquals(Path.of("exports", "Fight export 2026-12-10.mux.mp4"),
                MemoryExportAudioPlan.muxTempPath(mp4, MemoryExportPlan.Format.MP4));

        Path webm = Path.of("exports", "Fight export 2026-12-10.webm");
        assertEquals(Path.of("exports", "Fight export 2026-12-10.mux.webm"),
                MemoryExportAudioPlan.muxTempPath(webm, MemoryExportPlan.Format.WEBM));

        Path pngDir = Path.of("exports", "Fight export 2026-12-10");
        assertEquals(pngDir.resolve("audio.wav"),
                MemoryExportAudioPlan.wavPath(pngDir, MemoryExportPlan.Format.PNG));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryExportAudioPlan.muxTempPath(pngDir, MemoryExportPlan.Format.PNG));
    }

    @Test void wavWriterProducesValidHeaderAndLittleEndianPcm(@TempDir Path dir) throws IOException {
        Path wav = dir.resolve("test.wav");
        short[] samples = {0x1234, (short) 0x8001, 0x0000, 0x7FFF};
        byte[] pcm = new byte[samples.length * 2];
        int packed = MemoryWavWriter.packShortSamplesLittleEndian(samples, samples.length, pcm);
        assertEquals(8, packed);

        try (MemoryWavWriter writer = new MemoryWavWriter(wav)) {
            writer.writePcm(pcm, 0, packed);
            writer.writePcm(pcm, 0, packed);
            assertEquals(16, writer.dataBytes());
        }

        byte[] bytes = Files.readAllBytes(wav);
        assertEquals(MemoryWavWriter.HEADER_BYTES + 16, bytes.length);
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals("RIFF", new String(bytes, 0, 4));
        assertEquals(36 + 16, buf.getInt(4));
        assertEquals("WAVE", new String(bytes, 8, 4));
        assertEquals("fmt ", new String(bytes, 12, 4));
        assertEquals(16, buf.getInt(16));
        assertEquals(1, buf.getShort(20)); // PCM
        assertEquals(2, buf.getShort(22)); // stereo
        assertEquals(48_000, buf.getInt(24)); // sample rate
        assertEquals(192_000, buf.getInt(28)); // byte rate
        assertEquals(4, buf.getShort(32)); // block align
        assertEquals(16, buf.getShort(34)); // bits per sample
        assertEquals("data", new String(bytes, 36, 4));
        assertEquals(16, buf.getInt(40));
        assertEquals(0x1234, buf.getShort(44));
        assertEquals((short) 0x8001, buf.getShort(46));
        assertEquals(0x0000, buf.getShort(48));
        assertEquals(0x7FFF, buf.getShort(50));
    }
}
