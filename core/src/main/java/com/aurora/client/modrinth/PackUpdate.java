package com.aurora.client.modrinth;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipFile;

/** A new ZIP gets its own pack ID. Until reload succeeds the original is never moved. */
public record PackUpdate(Path original, String before, Path replacement, String after) {
    public static final long MAX_SIZE = 512L * 1024 * 1024;

    public static String fingerprint(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || !file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")
                || Files.size(file) > MAX_SIZE) return "";
        try (ZipFile zip = new ZipFile(file.toFile())) {
            if (zip.getEntry("pack.mcmeta") == null) return "";
        }
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            var digest = MessageDigest.getInstance("SHA-512");
            byte[] buffer = new byte[64 * 1024];
            for (int n; (n = stream.read(buffer)) != -1;) digest.update(buffer, 0, n);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static PackUpdate stage(Path original, String before, ModrinthVersion version, PackDownload.Source source)
            throws IOException, InterruptedException {
        if (!"release".equals(version.versionType) || version.sizeBytes <= 0 || version.sizeBytes > MAX_SIZE
                || !version.sha512.matches("[a-fA-F0-9]{128}") || version.sha512.equalsIgnoreCase(before)
                || before.isEmpty() || !before.equals(fingerprint(original))) return null;
        String name = version.fileName;
        if (name.equalsIgnoreCase(original.getFileName().toString()))
            name = name.substring(0, name.length() - 4) + "-" + version.sha512.substring(0, 10) + ".zip";
        var target = new ModrinthVersion(version.name, version.versionNumber, version.versionType,
                version.downloadUrl, name, version.sizeBytes, version.sha512);
        var status = PackDownload.install(original.getParent(), target, source);
        if (status != PackDownload.Status.DOWNLOADED) return null;
        return new PackUpdate(original, before, original.resolveSibling(name), version.sha512);
    }

    public String previousId() { return "file/" + original.getFileName(); }
    public String nextId() { return "file/" + replacement.getFileName(); }

    public static List<String> substitute(List<String> order, List<PackUpdate> updates) {
        var ids = new java.util.HashMap<String, String>();
        for (var u : updates) ids.put(u.previousId(), u.nextId());
        return order.stream().map(id -> ids.getOrDefault(id, id)).toList();
    }

    /** Do not touch files subsequently edited or replaced by the player. */
    public void finish(Path backup, boolean success) throws IOException {
        if (!success) {
            if (after.equalsIgnoreCase(fingerprint(replacement))) Files.delete(replacement);
        } else if (before.equals(fingerprint(original)) && after.equalsIgnoreCase(fingerprint(replacement))) {
            Files.createDirectories(backup);
            Files.move(original, backup.resolve(before + ".zip"));
        }
    }
}
