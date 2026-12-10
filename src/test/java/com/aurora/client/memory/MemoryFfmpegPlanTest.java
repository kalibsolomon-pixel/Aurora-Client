package com.aurora.client.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MemoryFfmpegPlanTest {

    @Test
    void detectsPlatformsAndAlwaysSelectsLgplAssets() {
        assertEquals(MemoryFfmpegPlan.Platform.WIN64, MemoryFfmpegPlan.detectPlatform("Windows 11", "amd64"));
        assertEquals(MemoryFfmpegPlan.Platform.WINARM64, MemoryFfmpegPlan.detectPlatform("Windows 11", "aarch64"));
        assertEquals(MemoryFfmpegPlan.Platform.LINUX64, MemoryFfmpegPlan.detectPlatform("Linux", "amd64"));
        assertEquals(MemoryFfmpegPlan.Platform.LINUX64, MemoryFfmpegPlan.detectPlatform("Linux", "x86_64"));
        assertEquals(MemoryFfmpegPlan.Platform.LINUXARM64, MemoryFfmpegPlan.detectPlatform("Linux", "aarch64"));
        assertEquals(MemoryFfmpegPlan.Platform.MACOS, MemoryFfmpegPlan.detectPlatform("Mac OS X", "aarch64"));
        assertEquals(MemoryFfmpegPlan.Platform.MACOS, MemoryFfmpegPlan.detectPlatform("Darwin", "x86_64"));
        assertEquals(MemoryFfmpegPlan.Platform.UNSUPPORTED, MemoryFfmpegPlan.detectPlatform("Linux", "x86"));
        assertEquals(MemoryFfmpegPlan.Platform.UNSUPPORTED, MemoryFfmpegPlan.detectPlatform("FreeBSD", "amd64"));

        for (MemoryFfmpegPlan.Platform p : MemoryFfmpegPlan.Platform.values()) {
            if (p.supportsDownload()) {
                assertNotNull(p.assetName);
                assertTrue(p.assetName.contains("-lgpl"), p + " must prefer LGPL: " + p.assetName);
                assertFalse(p.assetName.contains("-gpl"), p + " must never select GPL: " + p.assetName);
                assertTrue(p.downloadUrl().startsWith(MemoryFfmpegPlan.RELEASE_BASE_URL));
                assertNotNull(p.approxSizeLabel);
            } else {
                assertNull(p.assetName);
                assertNull(p.downloadUrl());
            }
        }
        assertFalse(MemoryFfmpegPlan.Platform.MACOS.supportsDownload());
        assertTrue(MemoryFfmpegPlan.Platform.MACOS.isMacOs());
        assertEquals("ffmpeg-master-latest-win64-lgpl.zip", MemoryFfmpegPlan.Platform.WIN64.assetName);
        assertEquals("ffmpeg-master-latest-linux64-lgpl.tar.xz", MemoryFfmpegPlan.Platform.LINUX64.assetName);
        assertEquals("ffmpeg-master-latest-linuxarm64-lgpl.tar.xz", MemoryFfmpegPlan.Platform.LINUXARM64.assetName);
    }

    @Test
    void searchesManagedThenPathThenCommonAndReportsSource(@TempDir Path root) throws IOException {
        Path gameDir = Files.createDirectory(root.resolve("game"));
        Path pathDir = Files.createDirectory(root.resolve("on-path"));
        Path commonDir = Files.createDirectory(root.resolve("common"));
        Path emptyDir = Files.createDirectory(root.resolve("empty"));

        // Nothing installed anywhere -> null.
        assertNull(MemoryFfmpegPlan.find(gameDir, MemoryFfmpegPlan.Os.WINDOWS,
                emptyDir.toString(), List.of(commonDir)));

        // Common install found when managed and PATH are absent.
        Path commonExe = Files.writeString(commonDir.resolve("ffmpeg.exe"), "common");
        MemoryFfmpegPlan.Found fromCommon = MemoryFfmpegPlan.find(gameDir, MemoryFfmpegPlan.Os.WINDOWS,
                emptyDir.toString(), List.of(commonDir));
        assertEquals(new MemoryFfmpegPlan.Found(commonExe, MemoryFfmpegPlan.Source.COMMON), fromCommon);

        // PATH takes precedence over common install.
        Path pathExe = Files.writeString(pathDir.resolve("ffmpeg.exe"), "path");
        String pathEnv = emptyDir + File.pathSeparator + "\"" + pathDir + "\"";
        MemoryFfmpegPlan.Found fromPath = MemoryFfmpegPlan.find(gameDir, MemoryFfmpegPlan.Os.WINDOWS,
                pathEnv, List.of(commonDir));
        assertEquals(new MemoryFfmpegPlan.Found(pathExe, MemoryFfmpegPlan.Source.PATH), fromPath);

        // Aurora's managed copy takes precedence over both PATH and common install.
        Path managedExe = MemoryFfmpegPlan.managedExecutable(gameDir, MemoryFfmpegPlan.Os.WINDOWS);
        Files.createDirectories(managedExe.getParent());
        Files.writeString(managedExe, "managed");
        MemoryFfmpegPlan.Found fromManaged = MemoryFfmpegPlan.find(gameDir, MemoryFfmpegPlan.Os.WINDOWS,
                pathEnv, List.of(commonDir));
        assertEquals(new MemoryFfmpegPlan.Found(managedExe, MemoryFfmpegPlan.Source.MANAGED), fromManaged);
    }

    @Test
    void findsDirectManagedBinaryAndPosixName(@TempDir Path root) throws IOException {
        Path gameDir = Files.createDirectory(root.resolve("game"));
        Path managedDir = MemoryFfmpegPlan.managedDirectory(gameDir);
        Files.createDirectories(managedDir);
        Path direct = Files.writeString(managedDir.resolve("ffmpeg"), "#!/bin/sh\n");
        MemoryFfmpegPlan.Found found = MemoryFfmpegPlan.find(gameDir, MemoryFfmpegPlan.Os.LINUX, null, List.of());
        assertEquals(new MemoryFfmpegPlan.Found(direct, MemoryFfmpegPlan.Source.MANAGED), found);
    }

    @Test
    void listsCommonDirectoriesPerPlatform() {
        List<Path> mac = MemoryFfmpegPlan.commonDirectories(MemoryFfmpegPlan.Os.MACOS, Map.of(), null);
        assertEquals(List.of(Path.of("/opt/homebrew/bin"), Path.of("/usr/local/bin")), mac);

        List<Path> linux = MemoryFfmpegPlan.commonDirectories(MemoryFfmpegPlan.Os.LINUX, Map.of(), null);
        assertEquals(List.of(Path.of("/usr/bin"), Path.of("/usr/local/bin")), linux);

        Map<String, String> winEnv = Map.of(
                "LOCALAPPDATA", "C:\\Users\\Alice\\AppData\\Local",
                "ChocolateyInstall", "D:\\choco",
                "ProgramData", "C:\\ProgramData",
                "ProgramFiles", "C:\\Program Files");
        List<Path> win = MemoryFfmpegPlan.commonDirectories(MemoryFfmpegPlan.Os.WINDOWS, winEnv, Path.of("C:\\Users\\Alice"));
        // Expected paths are built the way the plan builds them, so the test also holds on a
        // non-Windows host, where a backslash is not a separator.
        assertTrue(win.contains(Path.of("C:\\Users\\Alice\\AppData\\Local", "Microsoft", "WinGet", "Links")));
        assertTrue(win.contains(Path.of("D:\\choco", "bin")));
        assertTrue(win.contains(Path.of("C:\\ProgramData", "chocolatey", "bin")));
        assertTrue(win.contains(Path.of("C:\\Program Files", "ffmpeg", "bin")));

        // Fallback when LOCALAPPDATA is absent uses userHome.
        List<Path> winFallback = MemoryFfmpegPlan.commonDirectories(MemoryFfmpegPlan.Os.WINDOWS, Map.of(), Path.of("C:\\Users\\Bob"));
        assertTrue(winFallback.contains(Path.of("C:\\Users\\Bob", "AppData", "Local", "Microsoft", "WinGet", "Links")));
    }

    @Test
    void parsesEncodersAndSelectsInPriorityOrder() {
        // Real excerpt from BtbN ffmpeg-master-latest-win64-lgpl.zip (no libx264).
        String btbnLgpl = """
                Encoders:
                 V..... = Video
                 A..... = Audio
                 ------
                 V....D gif                  GIF (Graphics Interchange Format)
                 V....D libopenh264          OpenH264 H.264 / AVC / MPEG-4 AVC / MPEG-4 part 10 (codec h264)
                 V....D h264_amf             AMD AMF H.264 Encoder (codec h264)
                 V....D h264_mf              H264 via MediaFoundation (codec h264)
                 V....D h264_nvenc           NVIDIA NVENC H.264 encoder (codec h264)
                 V..... h264_qsv             H.264 / AVC / MPEG-4 AVC / MPEG-4 part 10 (codec h264)
                 V....D libvpx               libvpx VP8 (codec vp8)
                 V....D libvpx-vp9           libvpx VP9 (codec vp9)
                 A....D aac                  AAC (Advanced Audio Coding)
                 A....D libopus              libopus Opus (codec opus)
                """;
        MemoryFfmpegPlan.ProbeResult lgpl = MemoryFfmpegPlan.probeFromOutput(btbnLgpl);
        assertEquals(MemoryFfmpegPlan.VideoEncoder.H264_MF, lgpl.h264());
        assertEquals(MemoryFfmpegPlan.VideoEncoder.LIBVPX_VP9, lgpl.webm());
        assertEquals(MemoryFfmpegPlan.VideoEncoder.H264_MF, lgpl.encoderFor(MemoryExportPlan.Format.MP4));
        assertEquals(MemoryFfmpegPlan.VideoEncoder.H264_MF, lgpl.encoderFor(MemoryExportPlan.Format.GIF));
        assertEquals(MemoryFfmpegPlan.VideoEncoder.LIBVPX_VP9, lgpl.encoderFor(MemoryExportPlan.Format.WEBM));
        assertNull(lgpl.encoderFor(MemoryExportPlan.Format.PNG));
        assertFalse(lgpl.videoEncoders().contains("aac"), "audio encoders stay out of video encoder set");

        // Exact H.264 priority order: libx264 > h264_mf > libopenh264 > h264_nvenc > h264_qsv > h264_amf.
        assertEquals(MemoryFfmpegPlan.VideoEncoder.LIBX264,
                MemoryFfmpegPlan.selectH264Encoder(Set.of("libx264", "h264_mf", "libopenh264", "h264_nvenc")));
        assertEquals(MemoryFfmpegPlan.VideoEncoder.H264_MF,
                MemoryFfmpegPlan.selectH264Encoder(Set.of("h264_mf", "libopenh264", "h264_nvenc")));
        assertEquals(MemoryFfmpegPlan.VideoEncoder.LIBOPENH264,
                MemoryFfmpegPlan.selectH264Encoder(Set.of("libopenh264", "h264_nvenc", "h264_qsv", "h264_amf")));
        assertEquals(MemoryFfmpegPlan.VideoEncoder.H264_NVENC,
                MemoryFfmpegPlan.selectH264Encoder(Set.of("h264_nvenc", "h264_qsv", "h264_amf")));
        assertEquals(MemoryFfmpegPlan.VideoEncoder.H264_QSV,
                MemoryFfmpegPlan.selectH264Encoder(Set.of("h264_qsv", "h264_amf")));
        assertEquals(MemoryFfmpegPlan.VideoEncoder.H264_AMF,
                MemoryFfmpegPlan.selectH264Encoder(Set.of("h264_amf")));
        assertNull(MemoryFfmpegPlan.selectH264Encoder(Set.of("libvpx-vp9")));

        // WebM prefers VP9, falls back to VP8, then null.
        assertEquals(MemoryFfmpegPlan.VideoEncoder.LIBVPX_VP9,
                MemoryFfmpegPlan.selectWebmEncoder(Set.of("libvpx-vp9", "libvpx")));
        assertEquals(MemoryFfmpegPlan.VideoEncoder.LIBVPX,
                MemoryFfmpegPlan.selectWebmEncoder(Set.of("libvpx")));
        assertNull(MemoryFfmpegPlan.selectWebmEncoder(Set.of("libx264")));
    }

    @Test
    void parsesAndVerifiesSha256Checksums() {
        String checksums = """
                8306ac0c5f32d2b8888b85fb1e73dc3040745b95bae18b8975a3cb9fafaa601e  ffmpeg-master-latest-win64-gpl.zip
                3c7805a8d19799df68c401abce5201848782130c1b38ecf57227cce0d9dee3e2  ffmpeg-master-latest-win64-lgpl.zip
                ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789 *ffmpeg-master-latest-linux64-lgpl.tar.xz
                not-a-valid-hash  broken.zip
                """;
        String winHash = MemoryFfmpegPlan.parseSha256(checksums, "ffmpeg-master-latest-win64-lgpl.zip");
        assertEquals("3c7805a8d19799df68c401abce5201848782130c1b38ecf57227cce0d9dee3e2", winHash);
        assertTrue(MemoryFfmpegPlan.sha256Matches(winHash, winHash.toUpperCase()));
        assertFalse(MemoryFfmpegPlan.sha256Matches(winHash,
                "0000000000000000000000000000000000000000000000000000000000000000"));
        assertEquals("abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
                MemoryFfmpegPlan.parseSha256(checksums, "ffmpeg-master-latest-linux64-lgpl.tar.xz"));
        assertNull(MemoryFfmpegPlan.parseSha256(checksums, "broken.zip"));
        assertNull(MemoryFfmpegPlan.parseSha256(checksums, "missing.zip"));
    }

    @Test
    void filtersArchiveEntriesSafely() {
        assertEquals("bin/ffmpeg.exe", MemoryFfmpegPlan.managedTargetForArchiveEntry(
                "ffmpeg-master-latest-win64-lgpl/bin/ffmpeg.exe", MemoryFfmpegPlan.Os.WINDOWS));
        assertEquals("LICENSE.txt", MemoryFfmpegPlan.managedTargetForArchiveEntry(
                "ffmpeg-master-latest-win64-lgpl/LICENSE.txt", MemoryFfmpegPlan.Os.WINDOWS));
        assertNull(MemoryFfmpegPlan.managedTargetForArchiveEntry(
                "ffmpeg-master-latest-win64-lgpl/bin/ffplay.exe", MemoryFfmpegPlan.Os.WINDOWS));
        assertNull(MemoryFfmpegPlan.managedTargetForArchiveEntry(
                "ffmpeg-master-latest-win64-lgpl/doc/ffmpeg.html", MemoryFfmpegPlan.Os.WINDOWS));
        assertEquals("bin/ffmpeg", MemoryFfmpegPlan.managedTargetForArchiveEntry(
                "ffmpeg-master-latest-linux64-lgpl/bin/ffmpeg", MemoryFfmpegPlan.Os.LINUX));

        // Reject ZipSlip / traversal and absolute paths.
        assertNull(MemoryFfmpegPlan.managedTargetForArchiveEntry("../bin/ffmpeg.exe", MemoryFfmpegPlan.Os.WINDOWS));
        assertNull(MemoryFfmpegPlan.managedTargetForArchiveEntry("a/../../bin/ffmpeg.exe", MemoryFfmpegPlan.Os.WINDOWS));
        assertNull(MemoryFfmpegPlan.managedTargetForArchiveEntry("/bin/ffmpeg", MemoryFfmpegPlan.Os.LINUX));
        assertNull(MemoryFfmpegPlan.managedTargetForArchiveEntry("C:/bin/ffmpeg.exe", MemoryFfmpegPlan.Os.WINDOWS));
    }

    @Test
    void formatsDownloadProgress() {
        assertEquals(-1, MemoryFfmpegPlan.progressPercent(100, -1));
        assertEquals(0, MemoryFfmpegPlan.progressPercent(0, 1000));
        assertEquals(50, MemoryFfmpegPlan.progressPercent(500, 1000));
        assertEquals(100, MemoryFfmpegPlan.progressPercent(1500, 1000));
        assertEquals("171 MB", MemoryFfmpegPlan.formatMegabytes(179_636_438L));
        assertEquals("4.5 MB", MemoryFfmpegPlan.formatMegabytes(4_718_592L));
    }
}
