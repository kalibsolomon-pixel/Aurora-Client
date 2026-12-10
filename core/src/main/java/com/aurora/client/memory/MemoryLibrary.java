package com.aurora.client.memory;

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

    /** Metadata needed to sort, filter, and describe one clip or recording in the library. */
    public interface Item {
        String name();
        MemoryClipFile.Meta meta();
        long bytes();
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
        if (items == null || items.isEmpty()) return List.of();
        Sort order = sort == null ? Sort.NEWEST : sort;
        String[] terms = query == null || query.isBlank()
                ? null
                : query.trim().toLowerCase(Locale.ROOT).split("\\s+");

        List<T> result = new ArrayList<>(items.size());
        for (T item : items) {
            if (terms == null || matchesName(item.name(), terms)) {
                result.add(item);
            }
        }
        result.sort(comparator(order));
        return List.copyOf(result);
    }

    private static boolean matchesName(String name, String[] terms) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        for (String term : terms) {
            if (!term.isEmpty() && !lower.contains(term)) return false;
        }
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
            case LONGEST -> Comparator.comparingLong((Item i) -> i.meta().durationMs()).reversed()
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
