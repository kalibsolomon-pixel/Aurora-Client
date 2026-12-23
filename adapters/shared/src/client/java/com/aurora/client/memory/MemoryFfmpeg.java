package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Runtime FFmpeg discovery, off-thread encoder probing and managed-install
 * lifecycle for Memory video exports (ADR 0012).
 */
public final class MemoryFfmpeg {
    private static final long PROBE_TIMEOUT_SECONDS = 10L;
    private static final long ENCODER_CHECK_SECONDS = 6L;

    /** Lazily created so FFmpeg probing holds no thread when unused. */
    private static final class ProbePool {
        static final ExecutorService EXECUTOR = create();
        private static ExecutorService create() {
            ThreadPoolExecutor exec = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
                Thread t = new Thread(r, "Aurora-Memory-FFmpeg-Probe");
                t.setDaemon(true);
                return t;
            });
            exec.allowCoreThreadTimeOut(true);
            return exec;
        }
    }

    private record CachedProbe(Path executable, long lastModified, long size,
                               MemoryFfmpegPlan.Source source, MemoryFfmpegPlan.ProbeResult result) {}

    private static volatile CachedProbe cachedProbe;
    private static volatile Boolean managedInstalled;
    private static volatile boolean foundChecked;
    private static volatile MemoryFfmpegPlan.Found cachedFound;

    private MemoryFfmpeg() {}

    public static Path gameDir() {
        return FabricLoader.getInstance().getGameDir();
    }

    public static Path managedDirectory() {
        return MemoryFfmpegPlan.managedDirectory(gameDir());
    }

    public static MemoryFfmpegPlan.Os os() {
        return MemoryFfmpegPlan.detectOs(System.getProperty("os.name", ""));
    }

    public static MemoryFfmpegPlan.Platform platform() {
        return MemoryFfmpegPlan.detectPlatform(
                System.getProperty("os.name", ""),
                System.getProperty("os.arch", ""));
    }

    /**
     * Searches Aurora's managed folder, then {@code PATH}, then common OS
     * install directories. Cached in memory until {@link #invalidateCache()}
     * or {@link #markManagedInstalled(boolean)} so UI checks never re-walk PATH.
     */
    public static MemoryFfmpegPlan.Found find() {
        if (foundChecked) {
            MemoryFfmpegPlan.Found hit = cachedFound;
            if (hit == null || Files.isRegularFile(hit.executable())) return hit;
        }
        Path dir = gameDir();
        MemoryFfmpegPlan.Os currentOs = os();
        Path home = userHome();
        MemoryFfmpegPlan.Found found = MemoryFfmpegPlan.find(dir, currentOs, System.getenv(), home);
        managedInstalled = (found != null && found.source() == MemoryFfmpegPlan.Source.MANAGED)
                || MemoryFfmpegPlan.findManaged(dir, currentOs) != null;
        cachedFound = found;
        foundChecked = true;
        return found;
    }

    /**
     * Whether Aurora's managed FFmpeg binary is currently present on disk.
     * Cached in memory so settings visibility predicates never touch disk per frame.
     */
    public static boolean hasManagedInstall() {
        Boolean cached = managedInstalled;
        if (cached == null) {
            boolean present = MemoryFfmpegPlan.findManaged(gameDir(), os()) != null;
            managedInstalled = present;
            return present;
        }
        return cached;
    }

    /** Updates the cached managed-install state and drops any stale encoder probe. */
    static void markManagedInstalled(boolean installed) {
        managedInstalled = installed;
        cachedProbe = null;
        cachedFound = null;
        foundChecked = false;
    }

    /** Drops any cached encoder probe and re-checks the managed-install flag on next read. */
    public static void invalidateCache() {
        cachedProbe = null;
        managedInstalled = null;
        cachedFound = null;
        foundChecked = false;
    }

    /** Returns the cached encoder probe for {@code found} if still valid, or {@code null}. */
    public static MemoryFfmpegPlan.ProbeResult cachedProbe(MemoryFfmpegPlan.Found found) {
        if (found == null) return null;
        CachedProbe entry = cachedProbe;
        if (entry == null || !entry.executable().equals(found.executable())) return null;
        try {
            long mtime = Files.getLastModifiedTime(found.executable()).toMillis();
            long size = Files.size(found.executable());
            if (entry.lastModified() == mtime && entry.size() == size) {
                return entry.result();
            }
        } catch (IOException ignored) {
            // Binary disappeared or changed; force a re-probe.
        }
        return null;
    }

    /**
     * Probes {@code found} with {@code ffmpeg -hide_banner -encoders} on the
     * calling thread (must NOT be called on the client thread) and caches the result.
     */
    static MemoryFfmpegPlan.ProbeResult probeBlocking(MemoryFfmpegPlan.Found found) throws IOException {
        if (found == null) throw new IOException("No FFmpeg executable to probe");
        MemoryFfmpegPlan.ProbeResult cached = cachedProbe(found);
        if (cached != null) return cached;

        Path exe = found.executable();
        long mtime = Files.getLastModifiedTime(exe).toMillis();
        long size = Files.size(exe);
        Path outFile = Files.createTempFile("aurora-ffmpeg-probe", ".txt");
        Process proc = null;
        try {
            proc = new ProcessBuilder(exe.toString(), "-hide_banner", "-encoders")
                    .redirectErrorStream(true)
                    .redirectOutput(outFile.toFile())
                    .start();
            if (!proc.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                throw new IOException("FFmpeg encoder probe timed out");
            }
            if (proc.exitValue() != 0) {
                throw new IOException("FFmpeg encoder probe exited with " + proc.exitValue());
            }
            String text = Files.readString(outFile, StandardCharsets.UTF_8);
            MemoryFfmpegPlan.ProbeResult result = runnable(exe, MemoryFfmpegPlan.probeFromOutput(text));
            cachedProbe = new CachedProbe(exe, mtime, size, found.source(), result);
            AuroraClient.LOGGER.info("Memory found FFmpeg ({}) at {}; encoders: {}",
                    found.source().label, exe, result.summary());
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (proc != null) proc.destroyForcibly();
            throw new IOException("FFmpeg encoder probe interrupted", e);
        } finally {
            try { Files.deleteIfExists(outFile); } catch (IOException ignored) { }
        }
    }

    /**
     * Builds list every hardware encoder they were made with, whether or not this computer
     * has the hardware. Each is asked for a tenth of a second of video, all at once, and
     * those that fail are left out of the choices.
     */
    private static MemoryFfmpegPlan.ProbeResult runnable(Path exe, MemoryFfmpegPlan.ProbeResult probe) throws InterruptedException {
        var checks = new java.util.EnumMap<MemoryFfmpegPlan.VideoEncoder, Process>(MemoryFfmpegPlan.VideoEncoder.class);
        var unusable = java.util.EnumSet.noneOf(MemoryFfmpegPlan.VideoEncoder.class);
        try {
            for (var encoder : MemoryFfmpegPlan.VideoEncoder.values()) {
                if (!encoder.hardware || !probe.videoEncoders().contains(encoder.ffmpegName)) continue;
                try {
                    checks.put(encoder, new ProcessBuilder(MemoryFfmpegPlan.encoderCheckCommand(exe.toString(), encoder))
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start());
                } catch (IOException e) {
                    unusable.add(encoder);
                }
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(ENCODER_CHECK_SECONDS);
            for (var check : checks.entrySet()) {
                boolean ended = check.getValue().waitFor(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (!ended || check.getValue().exitValue() != 0) unusable.add(check.getKey());
            }
        } finally {
            for (Process check : checks.values()) if (check.isAlive()) check.destroyForcibly();
        }
        if (!unusable.isEmpty()) AuroraClient.LOGGER.info("Memory left out encoders this computer can't run: {}",
                unusable.stream().map(e -> e.ffmpegName).toList());
        return probe.without(unusable);
    }

    /**
     * Probes {@code found} off the client thread, caches the result, and
     * dispatches {@code onSuccess} or {@code onFailure} back onto {@code mc}.
     */
    public static void probeAsync(MemoryFfmpegPlan.Found found, Minecraft mc,
                                  Consumer<MemoryFfmpegPlan.ProbeResult> onSuccess,
                                  Consumer<String> onFailure) {
        MemoryFfmpegPlan.ProbeResult cached = cachedProbe(found);
        if (cached != null) {
            if (onSuccess != null) onSuccess.accept(cached);
            return;
        }
        ProbePool.EXECUTOR.execute(() -> {
            try {
                MemoryFfmpegPlan.ProbeResult result = probeBlocking(found);
                if (mc != null && onSuccess != null) {
                    mc.execute(() -> onSuccess.accept(result));
                }
            } catch (IOException | RuntimeException e) {
                AuroraClient.LOGGER.warn("Memory could not probe FFmpeg at {}", found.executable(), e);
                if (mc != null && onFailure != null) {
                    mc.execute(() -> onFailure.accept("Couldn't run FFmpeg to check its encoders"));
                }
            }
        });
    }

    /** Opens the themed FFmpeg consent (or macOS instruction) screen. */
    public static void openConsent(Minecraft mc, Screen parent, Runnable onReady) {
        if (mc == null) return;
        NativeUi.setScreen(mc, new MemoryFfmpegScreen(parent, onReady));
    }

    /**
     * Deletes Aurora's managed FFmpeg folder ({@code <game dir>/aurora/ffmpeg})
     * off the client thread. Never touches any FFmpeg installed elsewhere.
     */
    public static void removeManaged() {
        MemoryFfmpegDownload.cancel();
        Path target = managedDirectory().toAbsolutePath().normalize();
        Path auroraRoot = gameDir().resolve("aurora").toAbsolutePath().normalize();
        if (!target.startsWith(auroraRoot) || target.equals(auroraRoot)) {
            AuroraClient.LOGGER.warn("Refusing to remove unexpected FFmpeg path: {}", target);
            MemoryNotices.record("Couldn't remove downloaded FFmpeg");
            return;
        }
        managedInstalled = false;
        cachedProbe = null;
        ProbePool.EXECUTOR.execute(() -> {
            try {
                if (!Files.exists(target)) {
                    MemoryNotices.record("No downloaded FFmpeg to remove");
                    return;
                }
                deleteTree(target);
                managedInstalled = false;
                cachedProbe = null;
                AuroraClient.LOGGER.info("Memory removed managed FFmpeg at {}", target);
                MemoryNotices.record("Removed downloaded FFmpeg");
            } catch (IOException e) {
                managedInstalled = MemoryFfmpegPlan.findManaged(gameDir(), os()) != null;
                AuroraClient.LOGGER.warn("Memory could not remove managed FFmpeg at {}", target, e);
                MemoryNotices.record("Couldn't remove downloaded FFmpeg");
            }
        });
    }

    /** Diagnostic summary string for logs and acceptance checks. */
    public static String statusSummary() {
        MemoryFfmpegPlan.Found found = find();
        MemoryFfmpegPlan.ProbeResult probe = found == null ? null : cachedProbe(found);
        MemoryFfmpegDownload.Progress dl = MemoryFfmpegDownload.progress();
        return "managed=" + hasManagedInstall()
                + " found=" + (found == null ? "none" : found.source().name())
                + " download=" + dl.phase().name()
                + " encoders=" + (probe == null ? "unprobed" : probe.summary());
    }

    static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static Path userHome() {
        String raw = System.getProperty("user.home", "");
        if (raw.isBlank()) return null;
        try {
            return Path.of(raw);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
