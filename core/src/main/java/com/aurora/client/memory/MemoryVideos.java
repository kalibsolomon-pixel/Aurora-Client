package com.aurora.client.memory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Read-only local video library. Never follow links or accept playlists as media. */
public final class MemoryVideos {
    public record Entry(Path path, long modified, long size) {}

    private MemoryVideos() {}

    static String demuxer(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return switch (name.substring(name.lastIndexOf('.') + 1)) {
            case "mp4", "mov", "m4v" -> "mov";
            case "mkv", "webm" -> "matroska";
            case "flv" -> "flv";
            case "ts" -> "mpegts";
            default -> "";
        };
    }

    private static boolean local(Path path) {
        return path.isAbsolute() && !path.toString().replace('\\', '/').startsWith("//");
    }

    public static List<Entry> scan(Path directory) throws IOException {
        if (!local(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing local video folder");
        var videos = new ArrayList<Entry>();
        try (var files = Files.newDirectoryStream(directory)) {
            for (var path : files) {
                if (demuxer(path).isEmpty()) continue;
                try {
                    var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (attrs.isRegularFile() && attrs.size() > 0)
                        videos.add(new Entry(path, attrs.lastModifiedTime().toMillis(), attrs.size()));
                } catch (IOException ignored) {
                    // An in-progress recording may disappear during finalization.
                }
            }
        }
        videos.sort(Comparator.comparingLong(Entry::modified).reversed().thenComparing(Entry::path));
        return List.copyOf(videos);
    }

    static ProcessBuilder decoder(Path executable, Path file, long offsetMs, boolean audio) throws IOException {
        if (!local(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || demuxer(file).isEmpty())
            throw new IOException("Video unavailable");
        var args = new ArrayList<>(List.of(executable.toString(), "-nostdin", "-hide_banner", "-nostats",
                "-protocol_whitelist", "file", "-threads", "2", "-f", demuxer(file)));
        if (offsetMs > 0) args.addAll(List.of("-ss", offsetMs + "ms"));
        args.addAll(List.of("-i", file.toString()));
        if (audio) {
            args.addAll(List.of("-map", "0:a:0", "-ac", "2", "-ar", "48000", "-f", "s16le", "pipe:1"));
        } else {
            String size = MemoryVideo.WIDTH + ":" + MemoryVideo.HEIGHT;
            args.addAll(List.of("-map", "0:V:0", "-filter_threads", "2", "-vf",
                    "fps=" + MemoryVideo.FPS + ",scale=" + size + ":force_original_aspect_ratio=decrease,"
                            + "pad=" + size + ":(ow-iw)/2:(oh-ih)/2,setsar=1",
                    "-threads", "1", "-pix_fmt", "rgba", "-f", "rawvideo", "pipe:1"));
        }
        return new ProcessBuilder(args);
    }
}
