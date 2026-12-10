package com.aurora.client.memory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * A saved clip (ADR 0012): a zip holding {@code meta.json}, {@code config.bin}
 * (the session header: configuration-phase packets) and {@code stream.bin}
 * (play records from the starting keyframe on), both in
 * {@link MemoryRecords} layout. Clips only play on the Minecraft version and
 * protocol in {@code meta.json}.
 */
public final class MemoryClipFile {
    public static final int FORMAT = 1;
    public static final String EXTENSION = ".aurora-memory";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss");

    private MemoryClipFile() {}

    /** What {@code meta.json} says about a clip. {@code server} is null in singleplayer and in Streamer Mode. */
    public record Meta(String minecraftVersion, int protocolVersion, Instant recordedAt,
                       long durationMs, boolean multiplayer, String server) {}

    /** A clip read back from disk. */
    public record Contents(int format, Meta meta, byte[] header, byte[] stream) {}

    /**
     * Writes {@code clip} into {@code dir} under a new name and returns it.
     * The file appears whole or not at all: it is written beside its final
     * name and moved into place, never over an existing file.
     */
    public static Path write(Path dir, MemoryBuffer.Clip clip, Meta meta) throws IOException {
        Files.createDirectories(dir);
        String base = NAME.format(LocalDateTime.ofInstant(meta.recordedAt(), ZoneId.systemDefault()));
        Path part = Files.createTempFile(dir, base, ".part");
        try {
            try (OutputStream file = Files.newOutputStream(part);
                 ZipOutputStream zip = new ZipOutputStream(file)) {
                zip.setLevel(Deflater.BEST_SPEED);
                zip.putNextEntry(new ZipEntry("meta.json"));
                zip.write(metaJson(meta).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("config.bin"));
                zip.write(clip.header());
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("stream.bin"));
                for (int i = 0; i < clip.segmentCount(); i++) zip.write(clip.segment(i));
                zip.closeEntry();
            }
            for (int n = 1; ; n++) {
                Path target = dir.resolve(base + (n == 1 ? "" : "_" + n) + EXTENSION);
                // A plain rename in one directory: ATOMIC_MOVE may replace an existing file on Windows.
                try {
                    Files.move(part, target);
                    return target;
                } catch (FileAlreadyExistsException taken) {
                    if (n >= 100) throw taken;
                }
            }
        } finally {
            Files.deleteIfExists(part);
        }
    }

    public static Contents read(Path file) throws IOException {
        String metaJson = null;
        byte[] header = null;
        byte[] stream = null;
        try (InputStream in = Files.newInputStream(file); ZipInputStream zip = new ZipInputStream(in)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                switch (entry.getName()) {
                    case "meta.json" -> metaJson = new String(readAll(zip), StandardCharsets.UTF_8);
                    case "config.bin" -> header = readAll(zip);
                    case "stream.bin" -> stream = readAll(zip);
                    default -> { }
                }
            }
        }
        if (metaJson == null || header == null || stream == null) throw new IOException("not a Memory clip: " + file);
        JsonObject o = GSON.fromJson(metaJson, JsonObject.class);
        int format = o.get("format").getAsInt();
        Meta meta = new Meta(o.get("minecraftVersion").getAsString(), o.get("protocolVersion").getAsInt(),
                Instant.parse(o.get("recordedAt").getAsString()), o.get("durationMs").getAsLong(),
                o.get("multiplayer").getAsBoolean(), o.has("server") ? o.get("server").getAsString() : null);
        return new Contents(format, meta, header, stream);
    }

    static String metaJson(Meta meta) {
        JsonObject o = new JsonObject();
        o.addProperty("format", FORMAT);
        o.addProperty("minecraftVersion", meta.minecraftVersion());
        o.addProperty("protocolVersion", meta.protocolVersion());
        o.addProperty("recordedAt", meta.recordedAt().toString());
        o.addProperty("durationMs", meta.durationMs());
        o.addProperty("multiplayer", meta.multiplayer());
        if (meta.server() != null) o.addProperty("server", meta.server());
        return GSON.toJson(o);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        in.transferTo(out);
        return out.toByteArray();
    }
}
