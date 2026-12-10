package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Off-thread, consented download and atomic installation of BtbN's LGPL FFmpeg
 * build into {@code <game dir>/aurora/ffmpeg} (ADR 0012).
 *
 * <p>Never starts automatically; callers must show {@link MemoryFfmpegScreen}
 * first. Reports progress, cancellation and errors through {@link MemoryNotices}
 * toasts as well as a live {@link Progress} snapshot for the consent screen.
 */
public final class MemoryFfmpegDownload {
    public enum Phase {
        IDLE, CHECKING, DOWNLOADING, VERIFYING, UNPACKING, PROBING, DONE, CANCELLED, FAILED;

        public boolean active() {
            return this == CHECKING || this == DOWNLOADING || this == VERIFYING
                    || this == UNPACKING || this == PROBING;
        }
    }

    public record Progress(Phase phase, long downloadedBytes, long totalBytes, String detail, String error) {
        static final Progress IDLE_STATE = new Progress(Phase.IDLE, 0, -1, "", null);

        public int percent() {
            return MemoryFfmpegPlan.progressPercent(downloadedBytes, totalBytes);
        }
    }

    private static final String USER_AGENT = "AuroraClient/" + resolveAuroraVersion() + " (memory ffmpeg downloader)";
    private static final int BUFFER_SIZE = 64 * 1024;
    private static final int MAX_HTTP_ATTEMPTS = 3;
    private static final long PROGRESS_TOAST_MIN_INTERVAL_MS = 2_500L;

    /** Lazily created so HTTP selector and download threads are never started unless a user consents to download. */
    private static final class DownloadPool {
        static final ExecutorService EXECUTOR = create();
        private static ExecutorService create() {
            ThreadPoolExecutor exec = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
                Thread t = new Thread(r, "Aurora-Memory-FFmpeg-Download");
                t.setDaemon(true);
                return t;
            });
            exec.allowCoreThreadTimeOut(true);
            return exec;
        }
    }

    private static final class HttpHolder {
        static final HttpClient CLIENT = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();
    }

    private static final AtomicReference<ActiveTask> ACTIVE = new AtomicReference<>();
    private static volatile Progress progress = Progress.IDLE_STATE;

    private MemoryFfmpegDownload() {}

    public static Progress progress() {
        return progress;
    }

    public static boolean isActive() {
        return ACTIVE.get() != null;
    }

    /**
     * Starts downloading the LGPL FFmpeg archive for the current platform, or
     * attaches {@code onReady} to an already-running download.
     *
     * @return {@code true} if a download is now running
     */
    public static boolean start(Minecraft mc, Runnable onReady) {
        MemoryFfmpegPlan.Platform platform = MemoryFfmpeg.platform();
        if (!platform.supportsDownload()) {
            return false;
        }
        ActiveTask existing = ACTIVE.get();
        if (existing != null) {
            if (onReady != null) existing.readyCallbacks.add(onReady);
            return true;
        }
        ActiveTask task = new ActiveTask(mc, platform);
        if (onReady != null) task.readyCallbacks.add(onReady);
        if (!ACTIVE.compareAndSet(null, task)) {
            ActiveTask current = ACTIVE.get();
            if (current != null && onReady != null) current.readyCallbacks.add(onReady);
            return true;
        }
        progress = new Progress(Phase.CHECKING, 0, -1, "Checking FFmpeg release...", null);
        progressNotice("Downloading FFmpeg...");
        DownloadPool.EXECUTOR.execute(() -> run(task));
        return true;
    }

    /** Cancels any active FFmpeg download and deletes partial files. */
    public static void cancel() {
        ActiveTask task = ACTIVE.get();
        if (task == null) return;
        task.cancel();
    }

    private static void run(ActiveTask task) {
        task.workerThread = Thread.currentThread();
        long startedNs = System.nanoTime();
        Path auroraDir = MemoryFfmpeg.gameDir().resolve("aurora");
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Path partFile = auroraDir.resolve(".ffmpeg-dl-" + tag + ".part");
        Path stagingDir = auroraDir.resolve(".ffmpeg-staging-" + tag);
        Path extractDir = auroraDir.resolve(".ffmpeg-extract-" + tag);
        Path oldDir = auroraDir.resolve(".ffmpeg-old-" + tag);
        boolean completed = false;
        try {
            Files.createDirectories(auroraDir);
            checkCancelled(task);

            String expectedSha256 = fetchExpectedSha256(task);
            checkCancelled(task);
            // Fail closed: a program Aurora runs is never installed unverified.
            if (expectedSha256 == null) {
                throw new DownloadFailure("Couldn't get FFmpeg's published checksum, so nothing was downloaded");
            }

            DownloadResult dl = downloadArchive(task, partFile);
            checkCancelled(task);

            progress = new Progress(Phase.VERIFYING, dl.bytes, dl.bytes, "Verifying checksum...", null);
            if (!MemoryFfmpegPlan.sha256Matches(expectedSha256, dl.sha256)) {
                throw new DownloadFailure("FFmpeg download didn't match its checksum");
            }
            AuroraClient.LOGGER.info("Memory verified FFmpeg SHA-256 ({}) for {}", dl.sha256, task.platform.assetName);
            checkCancelled(task);

            progress = new Progress(Phase.UNPACKING, dl.bytes, dl.bytes, "Unpacking FFmpeg...", null);
            progressNotice("Unpacking FFmpeg...");
            unpackArchive(task, partFile, extractDir, stagingDir);
            checkCancelled(task);

            installAtomically(stagingDir, MemoryFfmpeg.managedDirectory(), oldDir);
            MemoryFfmpeg.markManagedInstalled(true);

            progress = new Progress(Phase.PROBING, dl.bytes, dl.bytes, "Checking encoders...", null);
            MemoryFfmpegPlan.Found found = MemoryFfmpeg.find();
            if (found != null) {
                try {
                    MemoryFfmpeg.probeBlocking(found);
                } catch (IOException e) {
                    AuroraClient.LOGGER.warn("Memory could not warm-probe managed FFmpeg", e);
                }
            }

            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);
            AuroraClient.LOGGER.info("Memory installed managed FFmpeg ({}, {} bytes) in {} ms",
                    task.platform.assetName, dl.bytes, elapsedMs);
            progress = new Progress(Phase.DONE, dl.bytes, dl.bytes, "FFmpeg is ready", null);
            MemoryNotices.record("FFmpeg is ready");
            completed = true;
        } catch (CancelledException e) {
            progress = new Progress(Phase.CANCELLED, 0, -1, "Download cancelled", null);
            AuroraClient.LOGGER.info("Memory FFmpeg download cancelled");
            MemoryNotices.record("FFmpeg download cancelled");
        } catch (DownloadFailure e) {
            progress = new Progress(Phase.FAILED, 0, -1, e.getMessage(), e.getMessage());
            AuroraClient.LOGGER.warn("Memory FFmpeg download failed: {}", e.getMessage());
            MemoryNotices.record(e.getMessage());
        } catch (Throwable t) {
            if (task.cancelled.get()) {
                progress = new Progress(Phase.CANCELLED, 0, -1, "Download cancelled", null);
                AuroraClient.LOGGER.info("Memory FFmpeg download cancelled");
                MemoryNotices.record("FFmpeg download cancelled");
            } else {
                String msg = "Couldn't download FFmpeg";
                progress = new Progress(Phase.FAILED, 0, -1, msg, msg);
                AuroraClient.LOGGER.warn("Memory FFmpeg download failed", t);
                MemoryNotices.record(msg);
            }
        } finally {
            ACTIVE.compareAndSet(task, null);
            quietDelete(partFile);
            quietDeleteTree(extractDir);
            quietDeleteTree(stagingDir);
            quietDeleteTree(oldDir);
            if (completed && task.mc != null) {
                List<Runnable> callbacks = List.copyOf(task.readyCallbacks);
                task.mc.execute(() -> {
                    for (Runnable r : callbacks) {
                        try { r.run(); } catch (RuntimeException e) {
                            AuroraClient.LOGGER.warn("Memory FFmpeg ready callback failed", e);
                        }
                    }
                });
            }
        }
    }

    private static String fetchExpectedSha256(ActiveTask task) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(MemoryFfmpegPlan.CHECKSUMS_URL))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        for (int attempt = 1; attempt <= MAX_HTTP_ATTEMPTS; attempt++) {
            checkCancelled(task);
            try {
                HttpResponse<String> resp = HttpHolder.CLIENT.send(req, HttpResponse.BodyHandlers.ofString());
                int code = resp.statusCode();
                if (code == 200) {
                    return MemoryFfmpegPlan.parseSha256(resp.body(), task.platform.assetName);
                }
                if (code == 404) {
                    AuroraClient.LOGGER.warn("BtbN checksums.sha256 returned HTTP 404; FFmpeg will not be installed");
                    return null;
                }
                if (isRetryableStatus(code) && attempt < MAX_HTTP_ATTEMPTS) {
                    AuroraClient.LOGGER.info("BtbN checksums.sha256 returned HTTP {} (attempt {}/{}); retrying",
                            code, attempt, MAX_HTTP_ATTEMPTS);
                    sleepCancelable(task, 1_500L * attempt);
                    continue;
                }
                AuroraClient.LOGGER.warn("BtbN checksums.sha256 returned HTTP {}; FFmpeg will not be installed", code);
                return null;
            } catch (InterruptedException e) {
                if (task.cancelled.get()) throw new CancelledException();
                throw e;
            }
        }
        return null;
    }

    private record DownloadResult(long bytes, String sha256) {}

    private static DownloadResult downloadArchive(ActiveTask task, Path partFile) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(task.platform.downloadUrl()))
                .timeout(Duration.ofMinutes(10))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        HttpResponse<InputStream> resp = null;
        for (int attempt = 1; attempt <= MAX_HTTP_ATTEMPTS; attempt++) {
            checkCancelled(task);
            try {
                resp = HttpHolder.CLIENT.send(req, HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException e) {
                if (task.cancelled.get()) throw new CancelledException();
                throw e;
            }
            int code = resp.statusCode();
            if (code / 100 == 2) break;
            closeQuietly(resp.body());
            if (isRetryableStatus(code) && attempt < MAX_HTTP_ATTEMPTS) {
                AuroraClient.LOGGER.info("FFmpeg archive download returned HTTP {} (attempt {}/{}); retrying",
                        code, attempt, MAX_HTTP_ATTEMPTS);
                sleepCancelable(task, 1_500L * attempt);
                resp = null;
                continue;
            }
            throw new DownloadFailure("Couldn't download FFmpeg (HTTP " + code + ")");
        }
        if (resp == null) {
            throw new DownloadFailure("Couldn't download FFmpeg");
        }
        long total = resp.headers().firstValueAsLong("Content-Length").orElse(-1L);
        MessageDigest digest = sha256Digest();
        long downloaded = 0L;
        int nextToastMilestone = 25;
        long lastToastMs = System.currentTimeMillis();
        progress = new Progress(Phase.DOWNLOADING, 0, total, downloadDetail(0, total), null);

        try (InputStream in = resp.body(); OutputStream out = Files.newOutputStream(partFile)) {
            task.activeStream = in;
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) != -1) {
                checkCancelled(task);
                out.write(buf, 0, n);
                digest.update(buf, 0, n);
                downloaded += n;
                progress = new Progress(Phase.DOWNLOADING, downloaded, total, downloadDetail(downloaded, total), null);
                int pct = MemoryFfmpegPlan.progressPercent(downloaded, total);
                if (pct >= nextToastMilestone && nextToastMilestone < 100) {
                    long now = System.currentTimeMillis();
                    if (now - lastToastMs >= PROGRESS_TOAST_MIN_INTERVAL_MS) {
                        progressNotice("Downloading FFmpeg... " + nextToastMilestone + "%");
                        lastToastMs = now;
                    }
                    while (nextToastMilestone <= pct) nextToastMilestone += 25;
                }
            }
        } catch (IOException e) {
            if (task.cancelled.get()) throw new CancelledException();
            throw e;
        } finally {
            task.activeStream = null;
        }
        checkCancelled(task);
        if (total > 0 && downloaded != total) {
            throw new DownloadFailure("FFmpeg download ended early");
        }
        return new DownloadResult(downloaded, HexFormat.of().formatHex(digest.digest()));
    }

    private static void unpackArchive(ActiveTask task, Path partFile, Path extractDir, Path stagingDir)
            throws IOException, InterruptedException {
        Files.createDirectories(stagingDir);
        switch (task.platform.archiveKind) {
            case ZIP -> unpackZip(task, partFile, stagingDir);
            case TAR_XZ -> unpackTarXz(task, partFile, extractDir, stagingDir);
            case NONE -> throw new DownloadFailure("No archive available for this platform");
        }
        Path exe = stagingDir.resolve("bin").resolve(task.platform.os.executableName());
        if (!Files.isRegularFile(exe)) {
            throw new DownloadFailure("The downloaded archive did not contain FFmpeg");
        }
        if (task.platform.os != MemoryFfmpegPlan.Os.WINDOWS) {
            markExecutable(exe);
        }
    }

    private static void unpackZip(ActiveTask task, Path zipFile, Path stagingDir) throws IOException {
        Path normalizedRoot = stagingDir.toAbsolutePath().normalize();
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                checkCancelled(task);
                if (entry.isDirectory()) continue;
                String relTarget = MemoryFfmpegPlan.managedTargetForArchiveEntry(entry.getName(), task.platform.os);
                if (relTarget == null) continue;
                Path dest = normalizedRoot.resolve(relTarget).normalize();
                if (!dest.startsWith(normalizedRoot)) {
                    throw new DownloadFailure("Unsafe path in FFmpeg archive");
                }
                Files.createDirectories(dest.getParent());
                try (OutputStream out = Files.newOutputStream(dest)) {
                    byte[] buf = new byte[BUFFER_SIZE];
                    int n;
                    while ((n = zis.read(buf)) != -1) {
                        checkCancelled(task);
                        out.write(buf, 0, n);
                    }
                }
            }
        }
    }

    private static void unpackTarXz(ActiveTask task, Path tarXzFile, Path extractDir, Path stagingDir)
            throws IOException, InterruptedException {
        Files.createDirectories(extractDir);
        Process proc = new ProcessBuilder("tar", "-xJf", tarXzFile.toString(), "-C", extractDir.toString())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
        task.activeProcess = proc;
        try {
            if (!proc.waitFor(5, TimeUnit.MINUTES)) {
                proc.destroyForcibly();
                throw new DownloadFailure("Unpacking FFmpeg timed out");
            }
            checkCancelled(task);
            if (proc.exitValue() != 0) {
                throw new DownloadFailure("Couldn't unpack FFmpeg archive (tar exited " + proc.exitValue() + ")");
            }
        } catch (InterruptedException e) {
            proc.destroyForcibly();
            if (task.cancelled.get()) throw new CancelledException();
            throw e;
        } finally {
            task.activeProcess = null;
        }
        Path normalizedStaging = stagingDir.toAbsolutePath().normalize();
        try (Stream<Path> walk = Files.walk(extractDir)) {
            for (Path file : walk.filter(Files::isRegularFile).toList()) {
                checkCancelled(task);
                String rel = extractDir.relativize(file).toString().replace('\\', '/');
                String relTarget = MemoryFfmpegPlan.managedTargetForArchiveEntry(rel, task.platform.os);
                if (relTarget == null) continue;
                Path dest = normalizedStaging.resolve(relTarget).normalize();
                if (!dest.startsWith(normalizedStaging)) continue;
                Files.createDirectories(dest.getParent());
                Files.move(file, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static void installAtomically(Path stagingDir, Path finalDir, Path oldDir) throws IOException {
        boolean movedOld = false;
        if (Files.exists(finalDir)) {
            moveDir(finalDir, oldDir);
            movedOld = true;
        }
        try {
            moveDir(stagingDir, finalDir);
        } catch (IOException e) {
            if (movedOld && !Files.exists(finalDir) && Files.exists(oldDir)) {
                try { moveDir(oldDir, finalDir); } catch (IOException ignored) { }
            }
            throw e;
        }
    }

    private static void moveDir(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void markExecutable(Path file) {
        try {
            Files.setPosixFilePermissions(file, EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE,
                    PosixFilePermission.GROUP_READ,
                    PosixFilePermission.GROUP_EXECUTE,
                    PosixFilePermission.OTHERS_READ,
                    PosixFilePermission.OTHERS_EXECUTE));
        } catch (UnsupportedOperationException | IOException ignored) {
            file.toFile().setExecutable(true, false);
        }
    }

    private static String downloadDetail(long downloaded, long total) {
        int pct = MemoryFfmpegPlan.progressPercent(downloaded, total);
        if (pct >= 0) {
            return "Downloading FFmpeg... " + pct + "% ("
                    + MemoryFfmpegPlan.formatMegabytes(downloaded) + " / "
                    + MemoryFfmpegPlan.formatMegabytes(total) + ")";
        }
        return "Downloading FFmpeg... " + MemoryFfmpegPlan.formatMegabytes(downloaded);
    }

    /** Progress toasts only when the download window is hidden; it shows the same progress itself. */
    private static void progressNotice(String message) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc != null && com.aurora.client.adapter.NativeUi.screen(mc) instanceof MemoryFfmpegScreen) return;
        MemoryNotices.record(message);
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static boolean isRetryableStatus(int code) {
        return code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
    }

    private static void sleepCancelable(ActiveTask task, long millis) {
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            checkCancelled(task);
            try {
                Thread.sleep(Math.min(150L, Math.max(1L, deadline - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                if (task.cancelled.get()) throw new CancelledException();
                Thread.currentThread().interrupt();
                throw new CancelledException();
            }
        }
    }

    private static void checkCancelled(ActiveTask task) {
        if (task.cancelled.get() || Thread.currentThread().isInterrupted()) {
            throw new CancelledException();
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in == null) return;
        try { in.close(); } catch (IOException ignored) { }
    }

    private static void quietDelete(Path file) {
        if (file == null) return;
        try { Files.deleteIfExists(file); } catch (IOException ignored) { }
    }

    private static void quietDeleteTree(Path dir) {
        if (dir == null) return;
        try { MemoryFfmpeg.deleteTree(dir); } catch (IOException ignored) { }
    }

    private static String resolveAuroraVersion() {
        try {
            return FabricLoader.getInstance().getModContainer("aurora")
                    .map(c -> c.getMetadata().getVersion().getFriendlyString())
                    .orElse("unknown");
        } catch (Throwable t) {
            return "unknown";
        }
    }

    private static final class ActiveTask {
        final Minecraft mc;
        final MemoryFfmpegPlan.Platform platform;
        final AtomicBoolean cancelled = new AtomicBoolean();
        final List<Runnable> readyCallbacks = new CopyOnWriteArrayList<>();
        volatile Thread workerThread;
        volatile InputStream activeStream;
        volatile Process activeProcess;

        ActiveTask(Minecraft mc, MemoryFfmpegPlan.Platform platform) {
            this.mc = mc;
            this.platform = platform;
        }

        void cancel() {
            if (!cancelled.compareAndSet(false, true)) return;
            closeQuietly(activeStream);
            Process p = activeProcess;
            if (p != null) p.destroyForcibly();
            Thread t = workerThread;
            if (t != null) t.interrupt();
        }
    }

    private static final class CancelledException extends RuntimeException {
        CancelledException() { super(null, null, false, false); }
    }

    private static final class DownloadFailure extends RuntimeException {
        DownloadFailure(String message) { super(message); }
    }
}
