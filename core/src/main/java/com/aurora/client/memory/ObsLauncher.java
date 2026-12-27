package com.aurora.client.memory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Start the installed app only. Never run a command supplied by a profile, server or video. */
public final class ObsLauncher {
    private static final AtomicBoolean STARTING = new AtomicBoolean();

    private ObsLauncher() {}

    static List<Path> locations(MemoryFfmpegPlan.Os os, Map<String, String> env) {
        return switch (os) {
            case WINDOWS -> List.of(Path.of(env.getOrDefault("ProgramW6432", env.getOrDefault("ProgramFiles", "C:\\Program Files")),
                    "obs-studio", "bin", "64bit", "obs64.exe"));
            case MACOS -> List.of(Path.of("/Applications/OBS.app/Contents/MacOS/OBS"));
            case LINUX -> List.of(Path.of("/usr/bin/obs"), Path.of("/usr/local/bin/obs"), Path.of("/snap/bin/obs-studio"));
            default -> List.of();
        };
    }

    static boolean matches(String command) {
        String name = Path.of(command).getFileName().toString().toLowerCase(Locale.ROOT);
        return name.equals("obs64.exe") || name.equals("obs32.exe") || name.equals("obs") || name.equals("obs-studio");
    }

    static ProcessBuilder command(Path executable) {
        return new ProcessBuilder(executable.toString(), "--minimize-to-tray")
                .directory(executable.getParent().toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
    }

    /** Called only on a worker, on explicit request or once at client startup. */
    public static String launch() {
        if (!STARTING.compareAndSet(false, true)) return "OBS is starting";
        try (var processes = ProcessHandle.allProcesses()) {
            if (processes.anyMatch(p -> p.info().command().filter(ObsLauncher::matches).isPresent()))
                return "OBS is already running";
            for (Path file : locations(MemoryFfmpegPlan.detectOs(System.getProperty("os.name", "")), System.getenv())) {
                if (!file.isAbsolute() || !Files.isRegularFile(file) || !Files.isExecutable(file)) continue;
                command(file).start();
                return "Starting OBS in the system tray";
            }
            return "OBS installation not found. Open OBS manually.";
        } catch (IOException | RuntimeException error) {
            return "Could not launch OBS. Open OBS manually.";
        } finally {
            STARTING.set(false);
        }
    }
}
