package com.aurora.client.memory;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Pure clip-library logic (ADR 0012): thumbnail sidecar naming, scaling math,
 * file-size formatting, search filtering, and sorting.
 */
public final class MemoryLibrary {
    public static final String THUMBNAIL_SUFFIX = ".png";
    public static final int THUMBNAIL_TARGET_WIDTH = 256;

    private static final java.util.regex.Pattern BAD_NAME = java.util.regex.Pattern.compile("[\\\\/:*?\"<>|]|^\\.|\\.$");
    public static final int MAX_NAME_LENGTH = 120;

    /** Shared by the inline field and the worker that moves the file and sidecars. */
    public static String nameProblem(String name) {
        if (name.isBlank()) return "Enter a name";
        if (name.length() > MAX_NAME_LENGTH) return "Use at most " + MAX_NAME_LENGTH + " characters";
        if (name.startsWith(".") || name.endsWith(".")) return "Remove the dot at the start or end";
        if (BAD_NAME.matcher(name).find()) return "Remove \\ / : * ? \" < > | from the name";
        return null;
    }

    static String cleanSuffix(String suffix) {
        return suffix == null ? "" : BAD_NAME.matcher(suffix.strip()).replaceAll("");
    }

    /** Sort orders offered in the library toolbar. */
    public enum Sort {
        NEWEST("Newest"),
        OLDEST("Oldest"),
        LONGEST("Longest"),
        LARGEST("Largest");

        private final String label;

        Sort(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static String[] labels() {
            Sort[] values = values();
            String[] out = new String[values.length];
            for (int i = 0; i < values.length; i++) out[i] = values[i].label;
            return out;
        }
    }

    public enum Filter {
        ALL("All"), CLIPS("Clips"), RECORDINGS("Recordings"), PULSAR("Pulsar"), MARKED("Marked"), TRASH("Trash");

        private final String label;

        Filter(String label) { this.label = label; }

        public String label() { return label; }

        boolean accepts(Item item) {
            return switch (this) {
                // The Trash tab reads its own directory on demand.
                case ALL, TRASH -> true;
                case CLIPS -> MemoryClipFile.KIND_CLIP.equals(item.meta().kind());
                case RECORDINGS -> MemoryClipFile.KIND_RECORDING.equals(item.meta().kind());
                case PULSAR -> item.meta().fightId() != null;
                case MARKED -> item.markerCount() > 0;
            };
        }
    }

    /** A marker time belongs to the packet stream, before the viewer subtracts its setup time. */
    public record NamedMarker(String name, long timeMs) {
        public boolean available(MemoryTimeline timeline, MemoryEdits edits) {
            return timeMs >= timeline.startMs() && timeMs <= timeline.endMs()
                    && timeline.playableTime(timeMs, true) == timeMs
                    && !name.isBlank()
                    && (edits.markers.stream().anyMatch(m -> m.timeMs == timeMs && name.equals(m.displayName()))
                    || timeline.markers().stream().anyMatch(m -> m.timeMs() == timeMs && name.equals(edits.recordedName(m))));
        }
    }

    private static final java.util.regex.Pattern FIGHT_NAME =
            java.util.regex.Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}[.][0-9]{2}[.][0-9]{2}");

    /** Mask the generated "timestamp vs player" suffix, including copies and trims, only for display. */
    public static String displayName(String name, boolean hideOpponents) {
        if (hideOpponents && name.startsWith(" vs ", 19) && FIGHT_NAME.matcher(name).region(0, 19).matches()) {
            return name.substring(0, 19) + " fight";
        }
        return name;
    }

    /** Metadata needed to sort, filter, and describe one clip or recording in the library. */
    public interface Item {
        String name();
        default String displayName() { return name(); }
        default MemoryTitle title() { return MemoryTitle.of(displayName()); }
        default String searchName() {
            return title().searchName(displayName());
        }
        MemoryClipFile.Meta meta();
        long bytes();
        default int markerCount() { return meta().markers().size(); }
        default List<NamedMarker> namedMarkers() { return List.of(); }
    }

    /** Move a clip with its sidecars. Never replace or adopt another clip's orphaned edits. */
    public static Path moveClip(Path source, Path target) throws IOException {
        if (source.equals(target)) return source;
        var from = List.of(source, MemoryEdits.pathFor(source), thumbnailPath(source));
        var to = List.of(target, MemoryEdits.pathFor(target), thumbnailPath(target));
        for (Path path : to) {
            if (Files.exists(path)) throw new FileAlreadyExistsException(path.toString());
        }
        List<Integer> moved = new ArrayList<>(3);
        try {
            for (int i = 0; i < from.size(); i++) {
                if (i > 0 && Files.notExists(from.get(i))) continue;
                Files.move(from.get(i), to.get(i));
                moved.add(i);
            }
            return target;
        } catch (IOException failure) {
            for (int i : moved.reversed()) {
                try { Files.move(to.get(i), from.get(i)); }
                catch (IOException rollback) { failure.addSuppressed(rollback); }
            }
            throw failure;
        }
    }

    /** Dimensions of a scaled thumbnail, in pixels. */
    public record Size(int width, int height) {}

    private MemoryLibrary() {}

    /** Sidecar thumbnail path beside a clip or recording file: {@code <file>.png}. */
    public static Path thumbnailPath(Path clip) {
        return clip.resolveSibling(clip.getFileName() + THUMBNAIL_SUFFIX);
    }

    /**
     * Scales {@code srcWidth × srcHeight} down to at most {@code targetWidth}
     * pixels wide, preserving aspect ratio and never upscaling.
     */
    public static Size scaledSize(int srcWidth, int srcHeight, int targetWidth) {
        if (srcWidth <= 0 || srcHeight <= 0 || targetWidth <= 0) return new Size(1, 1);
        if (srcWidth <= targetWidth) return new Size(srcWidth, srcHeight);
        double scale = (double) targetWidth / srcWidth;
        return new Size(targetWidth, Math.max(1, (int) Math.round(srcHeight * scale)));
    }

    /** Filters {@code items} by name (case-insensitive multi-term substring match) and sorts them. */
    public static <T extends Item> List<T> filterAndSort(List<T> items, String query, Sort sort) {
        return filterAndSort(items, query, sort, Filter.ALL, true);
    }

    /** Search only metadata the player can see. Never use a hidden server as a search oracle. */
    public static <T extends Item> List<T> filterAndSort(List<T> items, String query, Sort sort,
                                                         Filter filter, boolean streamerMode) {
        if (items == null || items.isEmpty()) return List.of();
        Sort order = sort == null ? Sort.NEWEST : sort;
        String[] terms = query == null || query.isBlank()
                ? null
                : query.trim().toLowerCase(Locale.ROOT).split("\\s+");

        List<T> result = new ArrayList<>(items.size());
        for (T item : items) {
            if (filter.accepts(item) && (terms == null || matches(item, terms, streamerMode))) {
                result.add(item);
            }
        }
        result.sort(comparator(order));
        return List.copyOf(result);
    }

    private static boolean matches(Item item, String[] terms, boolean streamerMode) {
        String lower = metadata(item, streamerMode);
        if (containsAll(lower, terms)) return true;
        for (NamedMarker marker : item.namedMarkers()) if (matches(marker, lower, terms)) return true;
        return false;
    }

    private static String metadata(Item item, boolean streamerMode) {
        String server = serverLabel(item.meta(), streamerMode);
        return (item.searchName() + " " + kindLabel(item.meta()) + " " + item.meta().minecraftVersion()
                + (server == null ? "" : " " + server)).toLowerCase(Locale.ROOT);
    }

    /** Every extra term must match the same flag. Keep duplicate names at different times. */
    public static List<NamedMarker> matchingMarkers(Item item, String query, boolean streamerMode) {
        if (query == null || query.isBlank() || item.namedMarkers().isEmpty()) return List.of();
        String[] terms = query.strip().toLowerCase(Locale.ROOT).split("\\s+");
        String lower = metadata(item, streamerMode);
        if (containsAll(lower, terms)) return List.of();
        // MemoryEdits already orders flags by time. Only the visible rows need the full list.
        return item.namedMarkers().stream().filter(marker -> matches(marker, lower, terms)).toList();
    }

    private static boolean containsAll(String lower, String[] terms) {
        for (String term : terms) if (!lower.contains(term)) return false;
        return true;
    }

    private static boolean matches(NamedMarker marker, String lower, String[] terms) {
        String label = marker.name().toLowerCase(Locale.ROOT);
        for (String term : terms) if (!lower.contains(term) && !label.contains(term)) return false;
        return true;
    }

    public static Comparator<Item> comparator(Sort sort) {
        Sort order = sort == null ? Sort.NEWEST : sort;
        Comparator<Item> newestFirst = Comparator.comparing((Item i) -> recordedAt(i)).reversed()
                .thenComparing(Item::name, String.CASE_INSENSITIVE_ORDER);
        return switch (order) {
            case NEWEST -> newestFirst;
            case OLDEST -> Comparator.comparing((Item i) -> recordedAt(i))
                    .thenComparing(Item::name, String.CASE_INSENSITIVE_ORDER);
            case LONGEST -> Comparator.comparingLong((Item i) -> i.meta().footageMs()).reversed()
                    .thenComparing(newestFirst);
            case LARGEST -> Comparator.comparingLong(Item::bytes).reversed()
                    .thenComparing(newestFirst);
        };
    }

    private static Instant recordedAt(Item item) {
        Instant t = item.meta().recordedAt();
        return t == null ? Instant.EPOCH : t;
    }

    /** Human-readable file size ({@code B}, {@code KB}, {@code MB}, {@code GB}). */
    public static String formatSize(long bytes) {
        long clamped = Math.max(0L, bytes);
        if (clamped < 1024L) return clamped + " B";
        if (clamped < 1024L * 1024L) return (clamped / 1024L) + " KB";
        double mb = clamped / (1024.0 * 1024.0);
        if (mb < 100.0) return String.format(Locale.ROOT, "%.1f MB", mb);
        if (mb < 1024.0) return Math.round(mb) + " MB";
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }

    /** Kind label: {@code Clip}, {@code Recording}, or {@code Recording part N}. */
    public static String kindLabel(MemoryClipFile.Meta meta) {
        if (meta.fightId() != null) return "Pulsar clip";
        if (!MemoryClipFile.KIND_RECORDING.equals(meta.kind())) return "Clip";
        return meta.part() > 1 ? "Recording part " + meta.part() : "Recording";
    }

    /** Marker count label: {@code 0 markers}, {@code 1 marker}, or {@code N markers}. */
    public static String markerLabel(int count) {
        int n = Math.max(0, count);
        return n == 1 ? "1 marker" : n + " markers";
    }

    /**
     * Server label for the library row, or null when Streamer Mode is on or the
     * clip was recorded in multiplayer while Streamer Mode was on.
     */
    public static String serverLabel(MemoryClipFile.Meta meta, boolean streamerMode) {
        if (streamerMode) return null;
        if (meta.server() != null && !meta.server().isBlank()) return meta.server();
        return meta.multiplayer() ? null : "Singleplayer";
    }
}
