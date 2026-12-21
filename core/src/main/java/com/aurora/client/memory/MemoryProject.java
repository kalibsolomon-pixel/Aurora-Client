package com.aurora.client.memory;

import com.google.gson.Gson;
import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.stream.*;
import java.io.*;
import java.nio.channels.FileChannel;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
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

    private static final Set<String> CAMERAS = Set.of("FREE", "THEIR_VIEW", "FOLLOW", "ORBIT", "PATH");

    public record Cut(String file, String recorded, int protocol, long start, long duration,
                      long position, String camera, int speed, float fov, float roll, int target,
                      @JsonAdapter(EditsJson.class) String edits, List<MemoryTimeline.Range> scenes) {
        public Cut {
            if (file.startsWith(".") || file.contains("/") || file.contains("\\") || file.contains(":")
                    || !file.endsWith(MemoryClipFile.EXTENSION) || Path.of(file).getNameCount() != 1
                    || recorded == null || camera == null || !CAMERAS.contains(camera) || edits == null || position < 0
                    || speed < 25 || speed > 1600 || !Float.isFinite(fov) || !Float.isFinite(roll))
                throw new IllegalArgumentException("Invalid project shot");
            scenes = List.copyOf(scenes);
        }

        public Cut at(long playhead) {
            return new Cut(file, recorded, protocol, start, duration, playhead, camera, speed, fov, roll, target, edits, scenes);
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

    /** New snapshots are compact JSON produced by MemoryEdits. Accept v1's quoted snapshots too. */
    static final class EditsJson extends TypeAdapter<String> {
        @Override public String read(JsonReader input) throws IOException {
            String json = input.peek() == JsonToken.STRING ? input.nextString()
                    : com.google.gson.JsonParser.parseReader(input).toString();
            return MemoryEdits.parse(json).toJson();
        }

        @Override public void write(JsonWriter output, String snapshot) throws IOException {
            output.jsonValue(snapshot);
        }
    }

    public static final class TooLarge extends IOException {
        TooLarge() { super("Projects exceed 16 MiB"); }
    }

    /** Access only on the project worker. Stream the manifest and keep only its fingerprint. */
    public static final class Store {
        private static final Gson JSON = new Gson();
        private record Library(int version, List<MemoryProject> projects) {}
        private final Path file;
        private byte[] expected;
        private boolean loaded;

        public Store(Path dir) { file = dir.resolve("projects.json"); }

        private static MessageDigest digest() {
            try { return MessageDigest.getInstance("SHA-256"); }
            catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        }

        private DigestInputStream open() throws IOException {
            try {
                var attrs = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class,
                        LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isRegularFile() || attrs.size() > MemoryEditStore.MAX_BYTES)
                    throw new IOException("Unsupported projects file");
                return new DigestInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), digest()) {
                    private long bytes;
                    @Override public int read(byte[] buffer, int offset, int len) throws IOException {
                        int count = super.read(buffer, offset, len);
                        if (count > 0 && (bytes += count) > MemoryEditStore.MAX_BYTES) throw new TooLarge();
                        return count;
                    }
                };
            } catch (NoSuchFileException missing) { return null; }
        }

        private static void validateNames(List<MemoryProject> projects) throws IOException {
            var names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            for (var project : projects)
                if (!names.add(project.name)) throw new IOException("Duplicate project name");
        }

        public List<MemoryProject> load() throws IOException {
            loaded = false;
            try (var input = open()) {
                var library = input == null ? new Library(2, List.of())
                        : JSON.fromJson(new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()), Library.class);
                if (library == null || library.version < 1 || library.version > 2)
                    throw new IOException("Unsupported projects file");
                var projects = List.copyOf(library.projects);
                validateNames(projects);
                expected = input == null ? null : input.getMessageDigest().digest();
                loaded = true;
                return projects;
            } catch (RuntimeException damaged) {
                throw new IOException("Unreadable projects file", damaged);
            }
        }

        private void checkCurrent() throws IOException {
            try (var input = open()) {
                if (input != null) input.transferTo(OutputStream.nullOutputStream());
                byte[] actual = input == null ? null : input.getMessageDigest().digest();
                if (!Arrays.equals(expected, actual)) throw new IOException("Projects changed on disk. Reopen Projects");
            }
        }

        private static byte[] write(Path temp, Library library) throws IOException {
            var hash = digest();
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE);
                 var output = new DigestOutputStream(java.nio.channels.Channels.newOutputStream(channel), hash) {
                     @Override public void write(byte[] bytes, int off, int len) throws IOException {
                         if (channel.position() + len > MemoryEditStore.MAX_BYTES) throw new TooLarge();
                         super.write(bytes, off, len);
                     }
                 };
                 var writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8))) {
                JSON.getAdapter(Library.class).write(new JsonWriter(writer), library);
                writer.flush();
                channel.force(true);
            }
            return hash.digest();
        }

        public void save(List<MemoryProject> projects) throws IOException {
            if (!loaded) throw new IOException("Open projects before saving");
            var library = new Library(2, List.copyOf(projects));
            validateNames(library.projects);
            long minimum = 0;
            for (var project : projects)
                for (var cut : project.cuts)
                    if ((minimum += cut.edits.length()) > MemoryEditStore.MAX_BYTES) throw new TooLarge();
            Path temp = Files.createTempFile(file.getParent(), "projects-", ".tmp");
            try {
                byte[] next = write(temp, library);
                for (int attempt = 0; ; attempt++) {
                    try {
                        checkCurrent();
                        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                        expected = next;
                        return;
                    } catch (AccessDeniedException locked) {
                        if (attempt == 4) throw locked;
                        try { Thread.sleep(25L << attempt); }
                        catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException("Project save interrupted", e);
                        }
                    }
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        }
    }
}
