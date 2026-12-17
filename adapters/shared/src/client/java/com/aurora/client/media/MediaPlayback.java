package com.aurora.client.media;

import com.aurora.client.config.AuroraConfig;

/** Client-thread routing. A local player and the Windows output monitor are mutually exclusive. */
public final class MediaPlayback {
    private MediaPlayback() {}
    private static LocalMusic local;
    private static volatile AudioSpectrum desktop;
    private static volatile Thread monitor;
    private static volatile long retryAt;
    private static volatile boolean unavailable;
    private static volatile long lastDraw;
    private static volatile java.util.List<WindowsLoopback.Output> outputs = java.util.List.of();
    private static String selected = ""; // Session only. Never write Windows device IDs to profiles or logs.
    private static String outputLabel = "Windows default";

    public static String outputLabel() { return outputLabel; }

    public static void nextOutput() {
        var choices = outputs;
        if (choices.isEmpty()) return;
        int index = 0;
        for (int i = 0; i < choices.size(); i++) {
            if (choices.get(i).id().equals(selected)) index = (i + 1) % choices.size();
        }
        selected = choices.get(index).id();
        outputLabel = choices.get(index).name();
        stopMonitor();
    }

    public static String spectrumStatus() {
        var cfg = AuroraConfig.get();
        if (!cfg.mediaHudSpectrum) return "16 frequency bands";
        if (cfg.mediaLocalMusic) return "Local music";
        if (!SystemMediaBridge.isWindows()) return "Requires Local Music";
        if (!cfg.mediaDesktopSpectrum) return "Enable Desktop Audio for Spotify";
        if (!cfg.mediaControlsEnabled) return "Enable Media Controls";
        long levels = levels(System.nanoTime());
        if (unavailable) return "Output unavailable. Try Next Output.";
        if (desktop == null) return "Connecting to Windows audio";
        return levels == 0 ? "No signal. Check Next Output." : "Receiving desktop audio";
    }

    // A hidden HUD, a closed preview or a stalled render loop must release the output device.
    private static boolean visible() {
        long last = lastDraw;
        return last != 0 && System.nanoTime() - last < 750_000_000L;
    }

    public static boolean desktopUnavailable() { return unavailable; }

    public static MediaTrackState current() {
        return local == null ? SystemMediaBridge.currentTrack() : local.state;
    }

    public static String status() {
        if (local != null) return local.message;
        return unavailable ? "Windows audio unavailable" : "No media playing";
    }

    public static void openFolder() { LocalMusic.openFolder(); }

    public static void dispatch(MediaAction action) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.mediaLocalMusic) {
            SystemMediaBridge.dispatch(action);
        } else if (cfg.mediaControlsEnabled) {
            if (action == MediaAction.VOLUME_UP || action == MediaAction.VOLUME_DOWN) {
                cfg.mediaLocalVolume = Math.clamp(cfg.mediaLocalVolume + (action == MediaAction.VOLUME_UP ? 5 : -5), 0, 100);
                AuroraConfig.save();
            } else {
                ensurePlayer(cfg);
                local.dispatch(action);
            }
        }
    }

    public static void seek(double fraction) { if (local != null) local.seek(fraction); }

    public static long levels(long now) {
        if (local == null && wantsDesktop(AuroraConfig.get())) lastDraw = now;
        AudioSpectrum fft = local == null ? desktop : local.spectrum;
        return fft == null ? 0 : fft.levels(now);
    }

    private static void ensurePlayer(AuroraConfig cfg) {
        if (local == null) {
            local = new LocalMusic();
            local.start();
        }
        local.volume = cfg.mediaLocalVolume;
        local.visualize = cfg.mediaHudSpectrum && cfg.mediaNowPlayingHudEnabled;
    }

    public static boolean wantsDesktop(AuroraConfig cfg) {
        return cfg.mediaControlsEnabled && !cfg.mediaLocalMusic && cfg.mediaNowPlayingHudEnabled
                && cfg.mediaHudSpectrum && cfg.mediaDesktopSpectrum && SystemMediaBridge.isWindows();
    }

    public static void tick(AuroraConfig cfg) {
        boolean playingLocal = cfg.mediaControlsEnabled && cfg.mediaLocalMusic;
        if (playingLocal) ensurePlayer(cfg);
        else if (local != null) {
            local.stop();
            local = null;
        }
        SystemMediaBridge.tick(cfg.mediaControlsEnabled && !playingLocal, cfg.mediaNowPlayingHudEnabled);
        if (!wantsDesktop(cfg) || !visible()) {
            lastDraw = 0;
            if (monitor != null || unavailable) stopMonitor();
            return;
        }
        if (monitor == null && (retryAt == 0 || System.nanoTime() >= retryAt)) {
            String endpoint = selected;
            monitor = Thread.ofPlatform().daemon().name("Aurora output spectrum").unstarted(() -> {
                try {
                    WindowsLoopback.run(MediaPlayback::visible, endpoint, list -> outputs = list, fft -> {
                        if (!Thread.currentThread().isInterrupted()) {
                            desktop = fft;
                            unavailable = false;
                        }
                    });
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                } catch (RuntimeException | LinkageError e) {
                    if (Thread.currentThread().isInterrupted()) return;
                    if (!unavailable) com.aurora.client.AuroraClient.LOGGER.warn("Windows audio visualization unavailable", e);
                    unavailable = true;
                    retryAt = System.nanoTime() + 15_000_000_000L;
                } finally {
                    desktop = null;
                    monitor = null;
                }
            });
            monitor.start();
        }
    }

    private static void stopMonitor() {
        Thread thread = monitor;
        if (thread != null) thread.interrupt();
        desktop = null;
        unavailable = false;
        retryAt = 0;
    }

    public static void shutdown() {
        stopMonitor();
        if (local != null) local.stop();
        local = null;
        SystemMediaBridge.shutdown();
    }
}
