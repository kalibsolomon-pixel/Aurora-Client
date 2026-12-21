package com.aurora.client.memory;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** A local, ordered edit list. Only relative clip names and detached edits go on disk. */
public record MemoryProject(String name, List<Cut> cuts) {
    public MemoryProject {
        name = name.strip();
        if (name.isEmpty() || name.length() > 48 || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Choose a project name of up to 48 characters");
        cuts = List.copyOf(cuts);
        if (cuts.isEmpty() || cuts.size() > 100) throw new IllegalArgumentException("Use 1 to 100 shots");
    }

    public record Cut(String file, String recorded, int protocol, long start, long duration,
                      long position, String camera, int speed, float fov, float roll, int target,
                      String edits, List<MemoryTimeline.Range> scenes) {
        public Cut {
            if (file.startsWith(".") || file.contains("/") || file.contains("\\") || file.contains(":")
                    || !file.endsWith(MemoryClipFile.EXTENSION) || Path.of(file).getNameCount() != 1
                    || recorded == null || camera == null || edits == null || position < 0
                    || speed < 25 || speed > 1600 || !Float.isFinite(fov) || !Float.isFinite(roll))
                throw new IllegalArgumentException("Invalid project shot");
            scenes = List.copyOf(scenes);
        }

        public Path source(Path dir) { return dir.resolve(file); }

        public boolean matches(MemoryClipFile.Meta meta) {
            return recorded.equals(meta.recordedAt().toString()) && protocol == meta.protocolVersion()
                    && start == meta.startMs() && duration == meta.durationMs();
        }
    }

    public MemoryProject append(Cut cut) {
        var copy = new ArrayList<>(cuts);
        copy.add(cut);
        return new MemoryProject(name, copy);
    }

    public MemoryProject update(int index, Cut cut) {
        var copy = new ArrayList<>(cuts);
        copy.set(index, cut);
        return new MemoryProject(name, copy);
    }

    public MemoryProject move(int index, int to) {
        var copy = new ArrayList<>(cuts);
        copy.add(to, copy.remove(index));
        return new MemoryProject(name, copy);
    }

    public MemoryProject remove(int index) {
        var copy = new ArrayList<>(cuts);
        copy.remove(index);
        return new MemoryProject(name, copy);
    }

    /** Access only on the ordered Memory worker. Reject external edits and unknown versions. */
    public static final class Store {
        private static final Gson JSON = new Gson();
        private record Library(int version, List<MemoryProject> projects) {}
        private final Path file;
        private byte[] expected;
        private boolean loaded;

        public Store(Path dir) { file = dir.resolve("projects.json"); }

        private byte[] read() throws IOException {
            try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = stream.readNBytes(MemoryEditStore.MAX_BYTES + 1);
                if (bytes.length > MemoryEditStore.MAX_BYTES) throw new IOException("Projects file too large");
                return bytes;
            } catch (NoSuchFileException missing) { return null; }
        }

        public List<MemoryProject> load() throws IOException {
            loaded = false;
            expected = read();
            try {
                var library = expected == null ? new Library(1, List.of())
                        : JSON.fromJson(new String(expected, StandardCharsets.UTF_8), Library.class);
                if (library == null || library.version != 1) throw new IOException("Unsupported projects file");
                var projects = List.copyOf(library.projects);
                for (var project : projects)
                    for (var cut : project.cuts) MemoryEdits.parse(cut.edits);
                loaded = true;
                return projects;
            } catch (RuntimeException damaged) {
                throw new IOException("Unreadable projects file", damaged);
            }
        }

        public void save(List<MemoryProject> projects) throws IOException {
            if (!loaded) throw new IOException("Open projects before saving");
            byte[] bytes = MemoryEditStore.encode(JSON.toJson(new Library(1, List.copyOf(projects))));
            if (!Arrays.equals(expected, read())) throw new IOException("Projects changed on disk. Reopen Projects");
            MemoryEdits.write(file, bytes);
            expected = bytes;
        }
    }
}
