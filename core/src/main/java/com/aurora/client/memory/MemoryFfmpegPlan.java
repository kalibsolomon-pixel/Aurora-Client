package com.aurora.client.memory;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure FFmpeg discovery, encoder selection and managed-download metadata for
 * Memory video exports (ADR 0012).
 *
 * <p>Aurora never bundles FFmpeg in its mod JAR. Instead it looks for an
 * already-installed FFmpeg (Aurora's managed folder first, then {@code PATH},
 * then common platform install directories that GUI launchers often omit),
 * probes its available encoders once off the client thread, and offers a
 * consented one-click download of BtbN's LGPL-3.0 build on supported platforms.
 */
public final class MemoryFfmpegPlan {
    public static final String RELEASE_BASE_URL =
            "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/";
    public static final String CHECKSUMS_ASSET = "checksums.sha256";
    public static final String CHECKSUMS_URL = RELEASE_BASE_URL + CHECKSUMS_ASSET;
    public static final String SOURCE_NAME = "BtbN FFmpeg-Builds (GitHub)";
    public static final String LICENSE_SHORT = "LGPL v3";
    public static final String LICENSE_DETAIL = "LGPL v3 (downloaded on request; not bundled with Aurora)";
    public static final String MACOS_INSTALL_COMMAND = "brew install ffmpeg";

    /** Matches one encoder line from {@code ffmpeg -hide_banner -encoders}, capturing type (V/A/S) and name. */
    private static final Pattern ENCODER_LINE = Pattern.compile("^\\s*([VAS])[.A-Z]{5}\\s+(\\S+)\\s+.*$");
    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-fA-F]{64}$");

    private MemoryFfmpegPlan() {}

    public enum Os {
        WINDOWS, MACOS, LINUX, OTHER;

        public String executableName() {
            return this == WINDOWS ? "ffmpeg.exe" : "ffmpeg";
        }
    }

    /** Archive packaging used by BtbN FFmpeg-Builds. */
    public enum ArchiveKind { NONE, ZIP, TAR_XZ }

    /**
     * Target platform for Aurora's consented FFmpeg download.
     *
     * <p>Always selects the LGPL build so Aurora never steers players to a GPL
     * binary. macOS has no BtbN release asset and directs players to Homebrew.
     */
    public enum Platform {
        WIN64(Os.WINDOWS, "ffmpeg-master-latest-win64-lgpl.zip", ArchiveKind.ZIP, "About 180 MB"),
        WINARM64(Os.WINDOWS, "ffmpeg-master-latest-winarm64-lgpl.zip", ArchiveKind.ZIP, "About 125 MB"),
        LINUX64(Os.LINUX, "ffmpeg-master-latest-linux64-lgpl.tar.xz", ArchiveKind.TAR_XZ, "About 60 MB"),
        LINUXARM64(Os.LINUX, "ffmpeg-master-latest-linuxarm64-lgpl.tar.xz", ArchiveKind.TAR_XZ, "About 50 MB"),
        MACOS(Os.MACOS, null, ArchiveKind.NONE, null),
        UNSUPPORTED(Os.OTHER, null, ArchiveKind.NONE, null);

        public final Os os;
        public final String assetName;
        public final ArchiveKind archiveKind;
        public final String approxSizeLabel;

        Platform(Os os, String assetName, ArchiveKind archiveKind, String approxSizeLabel) {
            this.os = os;
            this.assetName = assetName;
            this.archiveKind = archiveKind;
            this.approxSizeLabel = approxSizeLabel;
        }

        public boolean supportsDownload() {
            return assetName != null && archiveKind != ArchiveKind.NONE;
        }

        public boolean isMacOs() {
            return this == MACOS;
        }

        public String downloadUrl() {
            return supportsDownload() ? RELEASE_BASE_URL + assetName : null;
        }
    }

    /** Where a discovered FFmpeg executable came from. */
    public enum Source {
        MANAGED("Aurora managed"),
        PATH("PATH"),
        COMMON("system install");

        public final String label;

        Source(String label) {
            this.label = label;
        }
    }

    /** A discovered FFmpeg binary and which tier located it. */
    public record Found(Path executable, Source source) {}

    /** Supported video encoders that Memory can drive with quality settings. */
    public enum VideoEncoder {
        LIBX264("libx264", MemoryVideoCodec.H264, "x264 (CPU)", false),
        H264_MF("h264_mf", MemoryVideoCodec.H264, "Windows", true),
        LIBOPENH264("libopenh264", MemoryVideoCodec.H264, "OpenH264 (CPU)", false),
        H264_NVENC("h264_nvenc", MemoryVideoCodec.H264, "NVIDIA", true),
        H264_QSV("h264_qsv", MemoryVideoCodec.H264, "Intel", true),
        H264_AMF("h264_amf", MemoryVideoCodec.H264, "AMD", true),
        H264_VIDEOTOOLBOX("h264_videotoolbox", MemoryVideoCodec.H264, "Apple", true),
        LIBX265("libx265", MemoryVideoCodec.HEVC, "x265 (CPU)", false),
        HEVC_NVENC("hevc_nvenc", MemoryVideoCodec.HEVC, "NVIDIA", true),
        HEVC_QSV("hevc_qsv", MemoryVideoCodec.HEVC, "Intel", true),
        HEVC_AMF("hevc_amf", MemoryVideoCodec.HEVC, "AMD", true),
        HEVC_VIDEOTOOLBOX("hevc_videotoolbox", MemoryVideoCodec.HEVC, "Apple", true),
        HEVC_MF("hevc_mf", MemoryVideoCodec.HEVC, "Windows", true),
        LIBSVTAV1("libsvtav1", MemoryVideoCodec.AV1, "SVT-AV1 (CPU)", false),
        AV1_NVENC("av1_nvenc", MemoryVideoCodec.AV1, "NVIDIA", true),
        AV1_QSV("av1_qsv", MemoryVideoCodec.AV1, "Intel", true),
        AV1_AMF("av1_amf", MemoryVideoCodec.AV1, "AMD", true),
        LIBVPX_VP9("libvpx-vp9", MemoryVideoCodec.VP9, "libvpx (CPU)", false),
        LIBVPX("libvpx", MemoryVideoCodec.VP8, "libvpx (CPU)", false),
        PRORES_KS("prores_ks", MemoryVideoCodec.PRORES, "FFmpeg (CPU)", false);

        public final String ffmpegName;
        public final MemoryVideoCodec codec;
        public final String label;
        /** Listed by every FFmpeg build that knows it, whether or not this computer has the hardware. */
        public final boolean hardware;
        public final boolean h264;

        VideoEncoder(String ffmpegName, MemoryVideoCodec codec, String label, boolean hardware) {
            this.ffmpegName = ffmpegName;
            this.codec = codec;
            this.label = label;
            this.hardware = hardware;
            this.h264 = codec == MemoryVideoCodec.H264;
        }
    }

    /** Preference order for H.264 encoders (MP4 and GIF intermediate). */
    public static final List<VideoEncoder> H264_ORDER = List.of(
            VideoEncoder.LIBX264,
            VideoEncoder.H264_MF,
            VideoEncoder.LIBOPENH264,
            VideoEncoder.H264_NVENC,
            VideoEncoder.H264_QSV,
            VideoEncoder.H264_AMF,
            VideoEncoder.H264_VIDEOTOOLBOX);

    /** Preference order for WebM encoders (VP9 first, VP8 fallback). */
    public static final List<VideoEncoder> WEBM_ORDER = List.of(
            VideoEncoder.LIBVPX_VP9,
            VideoEncoder.LIBVPX);

    /** Encodes a tenth of a second of black to nowhere: only an encoder this computer can run exits cleanly. */
    public static List<String> encoderCheckCommand(String ffmpeg, VideoEncoder encoder) {
        return List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "color=black:s=640x360:r=30:d=0.1",
                "-pix_fmt", encoder.codec == MemoryVideoCodec.PRORES ? "yuv422p10le" : "yuv420p",
                "-c:v", encoder.ffmpegName, "-f", "null", "-");
    }

    /** Cached result of probing {@code ffmpeg -hide_banner -encoders}. */
    public record ProbeResult(VideoEncoder h264, VideoEncoder webm, Set<String> videoEncoders) {
        public ProbeResult {
            videoEncoders = videoEncoders == null ? Set.of() : Set.copyOf(videoEncoders);
        }

        /** Picks the probed encoder for {@code format}, or {@code null} when unsupported or not needed. */
        public VideoEncoder encoderFor(MemoryExportPlan.Format format) {
            if (format == null) return null;
            return switch (format) {
                case MP4, MKV, MOV, GIF -> h264;
                case WEBM -> webm;
                case PNG -> null;
            };
        }

        /** Every encoder this build lists for {@code codec}, the automatic choice first. */
        public List<VideoEncoder> encodersFor(MemoryVideoCodec codec) {
            List<VideoEncoder> found = new ArrayList<>();
            List<VideoEncoder> order = codec == MemoryVideoCodec.H264 ? H264_ORDER : List.of(VideoEncoder.values());
            for (VideoEncoder encoder : order)
                if (encoder.codec == codec && videoEncoders.contains(encoder.ffmpegName)) found.add(encoder);
            return found;
        }

        /** The same probe without encoders that are listed but cannot run here. */
        public ProbeResult without(Set<VideoEncoder> unusable) {
            if (unusable.isEmpty()) return this;
            Set<String> left = new LinkedHashSet<>(videoEncoders);
            for (VideoEncoder encoder : unusable) left.remove(encoder.ffmpegName);
            return new ProbeResult(selectH264Encoder(left), selectWebmEncoder(left), left);
        }

        /** The codecs {@code format} can hold that this build can write, in the format's own order. */
        public List<MemoryVideoCodec> codecsFor(MemoryExportPlan.Format format) {
            return format.codecs.stream().filter(codec -> !encodersFor(codec).isEmpty()).toList();
        }

        /**
         * The encoder for an export: the chosen codec and encoder where the
         * container and build allow them, else the nearest that works, or null.
         */
        public VideoEncoder choose(MemoryExportPlan.Format format, MemoryVideoCodec codec, String encoder) {
            if (!format.needsFfmpeg()) return null;
            var codecs = codecsFor(format);
            if (codecs.isEmpty()) return null;
            var options = encodersFor(codecs.contains(codec) ? codec : codecs.getFirst());
            for (VideoEncoder option : options) if (option.ffmpegName.equals(encoder)) return option;
            return options.getFirst();
        }

        public String summary() {
            return "h264=" + (h264 == null ? "none" : h264.ffmpegName)
                    + ", webm=" + (webm == null ? "none" : webm.ffmpegName);
        }
    }

    // ---- Platform detection ----

    public static Os detectOs(String osName) {
        if (osName == null) return Os.OTHER;
        String lower = osName.toLowerCase(Locale.ROOT);
        if (lower.contains("mac") || lower.contains("darwin")) return Os.MACOS;
        if (lower.contains("win")) return Os.WINDOWS;
        if (lower.contains("nux") || lower.contains("nix")) return Os.LINUX;
        return Os.OTHER;
    }

    public static Platform detectPlatform(String osName, String osArch) {
        Os os = detectOs(osName);
        String arch = osArch == null ? "" : osArch.toLowerCase(Locale.ROOT);
        boolean arm64 = arch.equals("aarch64") || arch.equals("arm64");
        boolean x64 = arch.equals("amd64") || arch.equals("x86_64") || arch.equals("x64");
        return switch (os) {
            case WINDOWS -> arm64 ? Platform.WINARM64 : x64 ? Platform.WIN64 : Platform.UNSUPPORTED;
            case LINUX -> arm64 ? Platform.LINUXARM64 : x64 ? Platform.LINUX64 : Platform.UNSUPPORTED;
            case MACOS -> Platform.MACOS;
            case OTHER -> Platform.UNSUPPORTED;
        };
    }

    // ---- Managed install paths ----

    /** Root folder for Aurora's managed FFmpeg: {@code <game dir>/aurora/ffmpeg}. */
    public static Path managedDirectory(Path gameDir) {
        return gameDir.resolve("aurora").resolve("ffmpeg");
    }

    /** Expected executable inside Aurora's managed folder: {@code <game dir>/aurora/ffmpeg/bin/ffmpeg(.exe)}. */
    public static Path managedExecutable(Path gameDir, Os os) {
        return managedDirectory(gameDir).resolve("bin").resolve(os.executableName());
    }

    /** Locates an existing executable inside {@code managedDir} ({@code bin/ffmpeg} or {@code ffmpeg}). */
    public static Path findManaged(Path gameDir, Os os) {
        if (gameDir == null || os == null) return null;
        String name = os.executableName();
        Path dir = managedDirectory(gameDir);
        Path inBin = dir.resolve("bin").resolve(name);
        if (Files.isRegularFile(inBin)) return inBin;
        Path direct = dir.resolve(name);
        if (Files.isRegularFile(direct)) return direct;
        return null;
    }

    // ---- Common install locations ----

    /**
     * Common FFmpeg binary directories that GUI launchers often omit from {@code PATH}.
     * Pure and deterministic given {@code os}, {@code env} and {@code userHome}.
     */
    public static List<Path> commonDirectories(Os os, Map<String, String> env, Path userHome) {
        if (os == null) return List.of();
        Map<String, String> e = env == null ? Map.of() : env;
        LinkedHashSet<Path> dirs = new LinkedHashSet<>();
        switch (os) {
            case MACOS -> {
                addPath(dirs, "/opt/homebrew/bin");
                addPath(dirs, "/usr/local/bin");
            }
            case LINUX -> {
                addPath(dirs, "/usr/bin");
                addPath(dirs, "/usr/local/bin");
            }
            case WINDOWS -> {
                // WinGet shim directory.
                String localAppData = envIgnoreCase(e, "LOCALAPPDATA");
                if (localAppData != null) {
                    addChild(dirs, localAppData, "Microsoft", "WinGet", "Links");
                } else if (userHome != null) {
                    dirs.add(userHome.resolve("AppData").resolve("Local")
                            .resolve("Microsoft").resolve("WinGet").resolve("Links"));
                }
                // Chocolatey shim directories.
                String choco = envIgnoreCase(e, "ChocolateyInstall");
                if (choco != null) {
                    addChild(dirs, choco, "bin");
                }
                String programData = envIgnoreCase(e, "ProgramData");
                if (programData != null) {
                    addChild(dirs, programData, "chocolatey", "bin");
                } else {
                    addPath(dirs, "C:\\ProgramData\\chocolatey\\bin");
                }
                // Conventional %ProgramFiles%\ffmpeg\bin install.
                String programFiles = envIgnoreCase(e, "ProgramFiles");
                if (programFiles != null) {
                    addChild(dirs, programFiles, "ffmpeg", "bin");
                } else {
                    addPath(dirs, "C:\\Program Files\\ffmpeg\\bin");
                }
            }
            case OTHER -> { }
        }
        return List.copyOf(dirs);
    }

    // ---- Discovery ----

    /**
     * Searches for FFmpeg in priority order:
     * <ol>
     *   <li>Aurora's managed copy ({@code <game dir>/aurora/ffmpeg/...});</li>
     *   <li>{@code PATH};</li>
     *   <li>common platform install locations ({@link #commonDirectories}).</li>
     * </ol>
     */
    public static Found find(Path gameDir, Os os, String pathEnv, List<Path> commonDirs) {
        if (os == null) return null;
        String name = os.executableName();
        Path managed = findManaged(gameDir, os);
        if (managed != null) {
            return new Found(managed, Source.MANAGED);
        }
        Path onPath = findOnPath(pathEnv, name, File.pathSeparator);
        if (onPath != null) {
            return new Found(onPath, Source.PATH);
        }
        if (commonDirs != null) {
            for (Path dir : commonDirs) {
                if (dir == null) continue;
                try {
                    Path candidate = dir.resolve(name);
                    if (Files.isRegularFile(candidate)) {
                        return new Found(candidate, Source.COMMON);
                    }
                } catch (InvalidPathException ignored) {
                    // Skip malformed directory entries.
                }
            }
        }
        return null;
    }

    /** Convenience overload reading {@code PATH} and common directories from {@code env}. */
    public static Found find(Path gameDir, Os os, Map<String, String> env, Path userHome) {
        String pathEnv = env == null ? null : envIgnoreCase(env, "PATH");
        return find(gameDir, os, pathEnv, commonDirectories(os, env, userHome));
    }

    static Path findOnPath(String pathEnv, String executableName, String pathSeparator) {
        if (pathEnv == null || pathEnv.isBlank()) return null;
        for (String dir : pathEnv.split(Pattern.quote(pathSeparator))) {
            String trimmed = dir.strip();
            if (trimmed.length() > 1 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                trimmed = trimmed.substring(1, trimmed.length() - 1);
            }
            if (trimmed.isEmpty()) continue;
            try {
                Path candidate = Path.of(trimmed, executableName);
                if (Files.isRegularFile(candidate)) return candidate;
            } catch (InvalidPathException ignored) {
                // A malformed PATH entry names no program.
            }
        }
        return null;
    }

    // ---- Encoder probing & selection ----

    /** Parses the video encoder names listed by {@code ffmpeg -hide_banner -encoders}. */
    public static Set<String> parseVideoEncoders(String encodersOutput) {
        if (encodersOutput == null || encodersOutput.isEmpty()) return Set.of();
        Set<String> video = new LinkedHashSet<>();
        for (String line : encodersOutput.split("\\R")) {
            Matcher m = ENCODER_LINE.matcher(line);
            if (m.matches() && "V".equals(m.group(1))) {
                video.add(m.group(2));
            }
        }
        return Collections.unmodifiableSet(video);
    }

    /** Picks the preferred H.264 encoder from {@code videoEncoders}, or {@code null} if none is present. */
    public static VideoEncoder selectH264Encoder(Set<String> videoEncoders) {
        if (videoEncoders == null || videoEncoders.isEmpty()) return null;
        for (VideoEncoder candidate : H264_ORDER) {
            if (videoEncoders.contains(candidate.ffmpegName)) {
                return candidate;
            }
        }
        return null;
    }

    /** Picks VP9 ({@code libvpx-vp9}) for WebM, falling back to VP8 ({@code libvpx}) or {@code null}. */
    public static VideoEncoder selectWebmEncoder(Set<String> videoEncoders) {
        if (videoEncoders == null || videoEncoders.isEmpty()) return null;
        for (VideoEncoder candidate : WEBM_ORDER) {
            if (videoEncoders.contains(candidate.ffmpegName)) {
                return candidate;
            }
        }
        return null;
    }

    /** Parses {@code ffmpeg -hide_banner -encoders} output into a ready-to-cache {@link ProbeResult}. */
    public static ProbeResult probeFromOutput(String encodersOutput) {
        Set<String> video = parseVideoEncoders(encodersOutput);
        return new ProbeResult(selectH264Encoder(video), selectWebmEncoder(video), video);
    }

    // ---- Checksums & archive hygiene ----

    /**
     * Parses a GNU {@code sha256sum} file ({@code <hex>  <filename>}) and returns
     * the lowercase 64-character SHA-256 hex digest for {@code assetName}, or {@code null}.
     */
    public static String parseSha256(String checksumsText, String assetName) {
        if (checksumsText == null || assetName == null || assetName.isBlank()) return null;
        for (String raw : checksumsText.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int space = -1;
            for (int i = 0; i < line.length(); i++) {
                if (Character.isWhitespace(line.charAt(i))) {
                    space = i;
                    break;
                }
            }
            if (space <= 0) continue;
            String digest = line.substring(0, space);
            String file = line.substring(space).strip();
            if (file.startsWith("*")) file = file.substring(1);
            if (file.equals(assetName) && SHA256_HEX.matcher(digest).matches()) {
                return digest.toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    /** Case-insensitive comparison of two 64-hex SHA-256 digests. */
    public static boolean sha256Matches(String expected, String actual) {
        if (expected == null || actual == null) return false;
        if (!SHA256_HEX.matcher(expected).matches() || !SHA256_HEX.matcher(actual).matches()) return false;
        return expected.equalsIgnoreCase(actual);
    }

    /**
     * Classifies a zip/tar entry path safely (rejecting path traversal) to decide
     * whether it is one of the two files Aurora keeps from the archive:
     * {@code bin/ffmpeg(.exe)} or {@code LICENSE.txt}.
     *
     * @return the relative destination inside the managed directory ({@code "bin/ffmpeg.exe"},
     *         {@code "bin/ffmpeg"}, or {@code "LICENSE.txt"}), or {@code null} to skip
     */
    public static String managedTargetForArchiveEntry(String entryName, Os os) {
        if (entryName == null || entryName.isBlank() || os == null) return null;
        String normalized = entryName.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.endsWith("/") || normalized.contains(":")) return null;
        String[] parts = normalized.split("/");
        List<String> clean = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) return null; // Reject ZipSlip traversal.
            clean.add(part);
        }
        if (clean.isEmpty()) return null;
        String fileName = clean.get(clean.size() - 1);
        String exeName = os.executableName();
        if (fileName.equals(exeName) && clean.size() >= 2 && clean.get(clean.size() - 2).equals("bin")) {
            return "bin/" + exeName;
        }
        if (fileName.equalsIgnoreCase("LICENSE.txt") && clean.size() <= 2) {
            return "LICENSE.txt";
        }
        return null;
    }

    // ---- Formatting helpers ----

    /** Percentage {@code 0..100} when {@code totalBytes > 0}, or {@code -1} when total size is unknown. */
    public static int progressPercent(long downloadedBytes, long totalBytes) {
        if (totalBytes <= 0 || downloadedBytes < 0) return -1;
        return (int) Math.max(0, Math.min(100, (downloadedBytes * 100L) / totalBytes));
    }

    /** Human-readable byte size in MB (e.g. {@code "171 MB"} or {@code "0.5 MB"}). */
    public static String formatMegabytes(long bytes) {
        if (bytes <= 0) return "0 MB";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 10.0) return Math.round(mb) + " MB";
        return String.format(Locale.ROOT, "%.1f MB", mb);
    }

    private static String envIgnoreCase(Map<String, String> env, String key) {
        String exact = env.get(key);
        if (exact != null && !exact.isBlank()) return exact;
        for (Map.Entry<String, String> entry : env.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key)
                    && entry.getValue() != null && !entry.getValue().isBlank()) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static void addPath(Set<Path> out, String raw) {
        try {
            out.add(Path.of(raw));
        } catch (InvalidPathException ignored) { }
    }

    private static void addChild(Set<Path> out, String base, String... children) {
        try {
            Path p = Path.of(base);
            for (String child : children) p = p.resolve(child);
            out.add(p);
        } catch (InvalidPathException ignored) { }
    }
}
