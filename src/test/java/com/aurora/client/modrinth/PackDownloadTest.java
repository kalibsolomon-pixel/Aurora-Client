package com.aurora.client.modrinth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.aurora.client.modrinth.PackDownload.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class PackDownloadTest {
    @TempDir Path directory;

    private static byte[] zip(String entry, int value) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(value);
        }
        return bytes.toByteArray();
    }

    private static ModrinthVersion version(byte[] bytes) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes));
        return new ModrinthVersion("Sample", "1", "release", "", "Sample.zip", bytes.length, hash);
    }

    @Test void sameNameUpdatePreservesOrderAndCanRollBackOrCommit() throws Exception {
        byte[] original = zip("pack.mcmeta", 1), newer = zip("pack.mcmeta", 2);
        var path = Files.write(directory.resolve("Sample.zip"), original);
        var hash = PackUpdate.fingerprint(path);
        var backups = directory.resolve("backups");
        for (boolean accept : List.of(false, true)) {
            var update = PackUpdate.stage(path, hash, version(newer), () -> new ByteArrayInputStream(newer));
            assertNotNull(update);
            assertNotEquals(path, update.replacement());
            assertArrayEquals(original, Files.readAllBytes(path));
            assertEquals(List.of("vanilla", update.nextId(), "file/top.zip"),
                    PackUpdate.substitute(List.of("vanilla", "file/Sample.zip", "file/top.zip"), List.of(update)));
            update.finish(PackReplacements.load(backups), accept);
            assertEquals(accept, Files.exists(update.replacement()));
            assertEquals(!accept, Files.exists(path));
            assertArrayEquals(original, Files.readAllBytes(accept ? backups.resolve(hash + ".zip") : path));
        }
    }

    @Test void inactiveProfilesFollowOnlyCommittedUpdatesAcrossRestarts() throws Exception {
        var backup = directory.resolve("backup");
        var original = Files.write(directory.resolve("Original.zip"), zip("pack.mcmeta", 1));
        var saved = List.of("file/base.zip", "file/Original.zip", "file/top.zip");
        var available = Set.of("file/base.zip", "file/Sample.zip", "file/top.zip");
        var newer = zip("pack.mcmeta", 2);
        for (boolean accept : List.of(false, true)) {
            var update = PackUpdate.stage(original, PackUpdate.fingerprint(original), version(newer),
                    () -> new ByteArrayInputStream(newer));
            update.finish(PackReplacements.load(backup), accept);
            var expected = accept ? List.of("file/base.zip", update.nextId(), "file/top.zip") : saved;
            assertEquals(expected, PackReplacements.load(backup).resolve(saved, available));
        }
        var second = zip("pack.mcmeta", 3);
        var path = directory.resolve("Sample.zip");
        var update = PackUpdate.stage(path, PackUpdate.fingerprint(path), version(second),
                () -> new ByteArrayInputStream(second));
        update.finish(PackReplacements.load(backup), true);
        var history = PackReplacements.load(backup);
        assertEquals(List.of("file/base.zip", update.nextId(), "file/top.zip"),
                history.resolve(saved, Set.of("file/base.zip", update.nextId(), "file/top.zip")));
        assertEquals(saved, history.resolve(saved, Set.copyOf(saved)), "reinstalled originals retain priority");
        assertEquals(saved, history.resolve(saved, Set.of()), "preserve missing selections");
    }

    @Test void rollbackNeverDeletesAnEditedDownload() throws Exception {
        byte[] newer = zip("pack.mcmeta", 2), edited = zip("pack.mcmeta", 3);
        var path = Files.write(directory.resolve("Old.zip"), zip("pack.mcmeta", 1));
        var update = PackUpdate.stage(path, PackUpdate.fingerprint(path), version(newer), () -> new ByteArrayInputStream(newer));
        Files.write(update.replacement(), edited);
        update.finish(PackReplacements.load(directory.resolve("backups")), false);
        assertArrayEquals(edited, Files.readAllBytes(update.replacement()));
        assertTrue(Files.exists(path));
    }

    private void assertFiles(String... names) throws IOException {
        try (var files = Files.list(directory)) {
            assertEquals(List.of(names), files.map(p -> p.getFileName().toString()).sorted().toList());
        }
    }

    @Test void verifiesContentAndNeverOverwritesThePlayersCopy() throws Exception {
        byte[] bytes = zip("pack.mcmeta", 1);
        var version = version(bytes);
        assertEquals(DOWNLOADED, PackDownload.install(directory, version, () -> new ByteArrayInputStream(bytes)));
        assertEquals(ALREADY_INSTALLED, PackDownload.install(directory, version, () -> fail("Unnecessary download")));
        byte[] edited = bytes.clone();
        edited[0]++;
        Path target = Files.write(directory.resolve(version.fileName), edited);
        assertEquals(NAME_CONFLICT, PackDownload.install(directory, version, () -> fail("Would replace user file")));
        assertArrayEquals(edited, Files.readAllBytes(target));
        assertFiles("Sample.zip");
    }

    @Test void rejectsShortLongCorruptAndNonPackDownloads() throws Exception {
        byte[] bytes = zip("pack.mcmeta", 1);
        var version = version(bytes);
        for (int size : new int[] {bytes.length - 1, bytes.length + 1, bytes.length}) {
            assertEquals(INVALID, PackDownload.install(directory, version, () -> new ByteArrayInputStream(new byte[size])));
        }
        var wrongHash = new ModrinthVersion("Sample", "1", "release", "", "Sample.zip", bytes.length, "0".repeat(128));
        assertEquals(INVALID, PackDownload.install(directory, wrongHash, () -> new ByteArrayInputStream(bytes)));
        byte[] noMetadata = zip("readme.txt", 1);
        assertEquals(INVALID, PackDownload.install(directory, version(noMetadata), () -> new ByteArrayInputStream(noMetadata)));
        assertEquals(INVALID, PackDownload.install(directory, version(new byte[5]), () -> new ByteArrayInputStream(new byte[5])));
        assertFiles();
    }

    @Test void onlyLocalZipNamesReachTheDownloadSource() throws Exception {
        for (String name : List.of("../pack.zip", "other\\pack.zip", "C:pack.zip", "pack.txt", "bad\n.zip")) {
            var version = new ModrinthVersion("Sample", "1", "release", "", name, 0);
            assertEquals(INVALID, PackDownload.install(directory, version, () -> fail("Invalid filename")));
        }
        assertFiles();
    }

    @Test void closesFailedStreamAndCleansUpEvenWhenOpeningFails() throws Exception {
        var version = version(zip("pack.mcmeta", 1));
        var broken = new InputStream() {
            boolean closed;
            @Override public int read() throws IOException { throw new IOException("Interrupted"); }
            @Override public void close() { closed = true; }
        };
        assertThrows(IOException.class, () -> PackDownload.install(directory, version, () -> broken));
        assertTrue(broken.closed);
        assertThrows(InterruptedException.class, () -> PackDownload.install(directory, version,
                () -> { throw new InterruptedException(); }));
        assertFiles();
    }

    @Test void simultaneousDifferentPacksCannotReplaceEachOther() throws Exception {
        byte[] first = zip("pack.mcmeta", 1), second = zip("pack.mcmeta", 2);
        var start = new CyclicBarrier(2);
        var version = new ModrinthVersion("Sample", "1", "release", "", "Sample.zip", 0);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var results = List.of(first, second).stream().map(bytes -> executor.submit(() ->
                    PackDownload.install(directory, version, () -> {
                        try { start.await(5, java.util.concurrent.TimeUnit.SECONDS); }
                        catch (java.util.concurrent.BrokenBarrierException | java.util.concurrent.TimeoutException e) {
                            throw new IOException(e);
                        }
                        return new ByteArrayInputStream(bytes);
                    }))).toList();
            var one = results.getFirst().get();
            var two = results.getLast().get();
            assertEquals(Set.of(DOWNLOADED, NAME_CONFLICT), Set.of(one, two));
            assertArrayEquals(one == DOWNLOADED ? first : second, Files.readAllBytes(directory.resolve(version.fileName)));
        }
        assertFiles("Sample.zip");
    }
}
