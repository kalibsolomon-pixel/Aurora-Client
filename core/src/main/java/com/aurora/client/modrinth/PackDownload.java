package com.aurora.client.modrinth;

import com.aurora.client.util.ExclusiveFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/** Worker-side installation. Keep incomplete or mismatched packs out of Minecraft's pack list. */
public final class PackDownload {
    private PackDownload() {}

    public enum Status { DOWNLOADED, ALREADY_INSTALLED, NAME_CONFLICT, INVALID }

    @FunctionalInterface
    public interface Source {
        InputStream open() throws IOException, InterruptedException;
    }

    public static Status install(Path directory, ModrinthVersion version, Source source)
            throws IOException, InterruptedException {
        String name = version.fileName;
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".zip")
                || name.contains("/") || name.contains("\\") || name.contains(":")
                || name.chars().anyMatch(Character::isISOControl)) return Status.INVALID;
        Files.createDirectories(directory);
        Path target = directory.resolve(name);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    || version.sizeBytes > 0 && Files.size(target) != version.sizeBytes) return Status.NAME_CONFLICT;
            if (!version.sha512.isEmpty()) {
                try (var existing = Files.newInputStream(target)) {
                    if (!transfer(existing, OutputStream.nullOutputStream(), version)) return Status.NAME_CONFLICT;
                }
                return isPack(target) ? Status.ALREADY_INSTALLED : Status.INVALID;
            }
        }

        Path staged = Files.createTempFile(directory, "aurora-dl-", ".part");
        try {
            try (var input = source.open(); var output = Files.newOutputStream(staged)) {
                if (!transfer(input, output, version)) return Status.INVALID;
            }
            if (!isPack(staged)) return Status.INVALID;
            try {
                ExclusiveFile.publish(staged, target);
                return Status.DOWNLOADED;
            } catch (FileAlreadyExistsException occupied) {
                // A concurrent install won, or the server supplied no hash for an existing pack.
                return Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.mismatch(staged, target) == -1
                        ? Status.ALREADY_INSTALLED : Status.NAME_CONFLICT;
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static boolean transfer(InputStream input, OutputStream output, ModrinthVersion version) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-512");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        var checked = new DigestInputStream(input, digest);
        long size = version.sizeBytes;
        if (size > 0) {
            // Bound the transfer even if a server keeps streaming past the advertised length.
            byte[] buffer = new byte[64 * 1024];
            while (size > 0) {
                int n = checked.read(buffer, 0, (int) Math.min(size, buffer.length));
                if (n < 0) return false;
                output.write(buffer, 0, n);
                size -= n;
            }
            if (checked.read() != -1) return false;
        } else {
            checked.transferTo(output);
        }
        return version.sha512.isEmpty() || version.sha512.equalsIgnoreCase(HexFormat.of().formatHex(digest.digest()));
    }

    private static boolean isPack(Path path) throws IOException {
        try (var zip = new ZipFile(path.toFile())) {
            var metadata = zip.getEntry("pack.mcmeta");
            return metadata != null && !metadata.isDirectory() && metadata.getSize() > 0;
        } catch (ZipException malformed) {
            return false;
        }
    }
}
