package com.aurora.client.modrinth;

import com.aurora.client.AuroraClient;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Keyless Modrinth v2 API client for browsing and installing resource packs.
 *
 * <p>All network I/O runs on a dedicated daemon executor so neither the
 * client tick thread nor the render thread ever blocks on the network —
 * consistent with Aurora's "never stall the tick thread" rule (see
 * {@code AuroraConfig.SAVE_EXECUTOR} for the same rationale applied to disk).
 *
 * <h2>Endpoints used</h2>
 * <ul>
 *   <li>{@code GET /v2/search?query=...&facets=[["project_type:resourcepack"]]&limit=40}
 *       — keyless search.</li>
 *   <li>{@code GET /v2/project/{id}/version?game_versions=["1.21.11"]&loaders=["minecraft"]}
 *       — pick the newest version whose primary file is a resource pack for
 *       this MC version.</li>
 *   <li>{@code <download_url>} — direct CDN download (Modrinth serves the
 *       primary file from {@code cdn.modrinth.com}; no auth needed).</li>
 * </ul>
 *
 * <h2>Rate limits</h2>
 * Modrinth's keyless rate limits are generous for a single-user client
 * (search + a handful of version lookups per session). We send a descriptive
 * {@code User-Agent} so Modrinth can contact us if a misbehaving build ever
 * trips a limit.
 */
public final class ModrinthApi {

    private static final String BASE_URL = "https://api.modrinth.com/v2";
    private static final String USER_AGENT = "AuroraClient/" + resolveAuroraVersion() + " (minecraft resourcepack browser)";

    /** Dedicated daemon executor — never lets network I/O touch the tick thread. */
    static final Executor IO_EXECUTOR = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "Aurora-ModrinthIO");
        t.setDaemon(true);
        return t;
    });

    /** Single shared HTTP client. HttpClient is thread-safe and reusable. */
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .executor(IO_EXECUTOR)
            .build();

    /** @return the shared HTTP client (used by the icon cache for thumbnails). */
    static HttpClient httpClient() { return HTTP; }

    private ModrinthApi() {}

    // ------------------------------------------------------------------
    //  Search
    // ------------------------------------------------------------------

    /**
     * Search Modrinth for resource packs matching {@code query}.
     *
     * @param query free-text search (can be empty for a popularity feed)
     * @return list of hits (newest-first by relevance/download sort), or a
     *         failed future on network/parse error
     */
    public static CompletableFuture<List<ModrinthProject>> search(String query) {
        return search(query, null);
    }

    /**
     * Search Modrinth for resource packs matching {@code query}, optionally
     * filtered by a Modrinth category slug (e.g. {@code "16x"},
     * {@code "animated"}, {@code "gui"}).
     *
     * @param query    free-text search (can be empty for a popularity feed)
     * @param category Modrinth category slug, or {@code null} for no filter
     * @return list of hits, or a failed future on network/parse error
     */
    public static CompletableFuture<List<ModrinthProject>> search(String query, String category) {
        String q = query == null ? "" : query.trim();
        // Build facets JSON: [["project_type:resourcepack"],["categories:<cat>"]]
        // Multiple top-level arrays are AND'd together by Modrinth.
        String facetsJson;
        if (category != null && !category.isEmpty()) {
            facetsJson = "[[\"project_type:resourcepack\"],[\"categories:" + category + "\"]]";
        } else {
            facetsJson = "[[\"project_type:resourcepack\"]]";
        }
        String facets = java.net.URLEncoder.encode(facetsJson,
                java.nio.charset.StandardCharsets.UTF_8);
        String encQuery = java.net.URLEncoder.encode(q, java.nio.charset.StandardCharsets.UTF_8);
        String url = BASE_URL + "/search?query=" + encQuery
                + "&facets=" + facets
                + "&limit=40";

        HttpRequest req = newRequest(url).GET().build();
        return HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .thenApplyAsync(ModrinthApi::parseSearchResponse, IO_EXECUTOR);
    }

    private static List<ModrinthProject> parseSearchResponse(HttpResponse<String> resp) {
        if (resp.statusCode() / 100 != 2) {
            throw new RuntimeException("Modrinth search returned HTTP " + resp.statusCode());
        }
        JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
        JsonArray hits = root.getAsJsonArray("hits");
        if (hits == null) return Collections.emptyList();

        List<ModrinthProject> out = new ArrayList<>(hits.size());
        for (JsonElement e : hits) {
            JsonObject h = e.getAsJsonObject();
            out.add(new ModrinthProject(
                    optString(h, "project_id"),
                    optString(h, "slug"),
                    optString(h, "title"),
                    optString(h, "author"),
                    optString(h, "description"),
                    // "icon_url" may be null for icon-less projects
                    h.has("icon_url") && !h.get("icon_url").isJsonNull()
                            ? h.get("icon_url").getAsString() : null,
                    optLong(h, "downloads"),
                    optLong(h, "followers")
            ));
        }
        return out;
    }

    // ------------------------------------------------------------------
    //  Version resolution
    // ------------------------------------------------------------------

    /**
     * Fetch the newest <em>release</em> version of {@code project} that
     * targets the running Minecraft version and the {@code minecraft}
     * "loader" (resource packs use the literal loader id {@code "minecraft"}).
     *
     * @return the chosen version, or empty if no compatible release exists
     */
    public static CompletableFuture<Optional<ModrinthVersion>> bestVersion(ModrinthProject project) {
        String mc = resolveMinecraftVersion();
        // The version endpoint takes game_versions + loaders as URL-encoded JSON arrays.
        String gvs = java.net.URLEncoder.encode("[\"" + mc + "\"]", java.nio.charset.StandardCharsets.UTF_8);
        String lds = java.net.URLEncoder.encode("[\"minecraft\"]", java.nio.charset.StandardCharsets.UTF_8);
        String idOrSlug = project.slug != null && !project.slug.isEmpty() ? project.slug : project.projectId;
        String url = BASE_URL + "/project/" + idOrSlug + "/version"
                + "?game_versions=" + gvs + "&loaders=" + lds;

        HttpRequest req = newRequest(url).GET().build();
        return HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .thenApplyAsync(ModrinthApi::parseBestVersion, IO_EXECUTOR);
    }

    private static Optional<ModrinthVersion> parseBestVersion(HttpResponse<String> resp) {
        if (resp.statusCode() / 100 != 2) throw new IllegalStateException("Modrinth versions returned HTTP " + resp.statusCode());
        JsonArray versions = JsonParser.parseString(resp.body()).getAsJsonArray();
        if (versions == null || versions.isEmpty()) return Optional.empty();

        // Prefer release > beta > alpha; Modrinth returns newest-first per
        // version, so the first release we see is the newest release.
        ModrinthVersion fallback = null;
        for (JsonElement e : versions) {
            JsonObject v = e.getAsJsonObject();
            String type = optString(v, "version_type");
            ModrinthVersion mv = extractVersion(v);
            if (mv == null) continue;
            if ("release".equals(type)) return Optional.of(mv);
            if (fallback == null && ("beta".equals(type) || "alpha".equals(type))) {
                fallback = mv;
            }
        }
        return Optional.ofNullable(fallback);
    }

    private static ModrinthVersion extractVersion(JsonObject v) {
        JsonArray files = v.getAsJsonArray("files");
        if (files == null || files.isEmpty()) return null;
        // Primary file is conventionally files[0] and is_primary == true.
        JsonObject primary = files.get(0).getAsJsonObject();
        for (JsonElement f : files) {
            JsonObject fo = f.getAsJsonObject();
            if (fo.has("primary") && fo.get("primary").getAsBoolean()) {
                primary = fo;
                break;
            }
        }
        JsonElement hashes = primary.get("hashes");
        return new ModrinthVersion(
                optString(v, "name"),
                optString(v, "version_number"),
                optString(v, "version_type"),
                optString(primary, "url"),
                optString(primary, "filename"),
                optLong(primary, "size"),
                hashes != null && hashes.isJsonObject() ? optString(hashes.getAsJsonObject(), "sha512") : ""
        );
    }

    // ------------------------------------------------------------------
    //  Download + install
    // ------------------------------------------------------------------

    /** Download on the I/O pool. Enabling the installed pack remains the player's choice. */
    public static CompletableFuture<PackDownload.Status> install(ModrinthVersion version) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return PackDownload.install(resourcePacksDir(), version, () -> openDownload(version.downloadUrl));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new java.util.concurrent.CompletionException(interrupted);
            } catch (IOException failure) {
                AuroraClient.LOGGER.warn("Failed to install resource pack {}", version.fileName, failure);
                throw new java.util.concurrent.CompletionException(failure);
            }
        }, IO_EXECUTOR);
    }

    /** Two requests per batch, including the installed version to prevent beta downgrades. */
    static java.util.Map<String, ModrinthVersion> updates(List<String> hashes) throws IOException, InterruptedException {
        JsonObject payload = new JsonObject();
        payload.addProperty("algorithm", "sha512");
        JsonArray files = new JsonArray();
        hashes.forEach(files::add);
        payload.add("hashes", files);
        var installed = lookup("/version_files", payload);
        var known = installedHashes(hashes, installed);
        if (known.isEmpty()) return java.util.Map.of();
        JsonArray recognized = new JsonArray();
        known.forEach(recognized::add);
        payload.add("hashes", recognized);
        payload.add("loaders", only("minecraft"));
        payload.add("game_versions", only(resolveMinecraftVersion()));
        payload.add("version_types", only("release"));
        var latest = lookup("/version_files/update", payload);
        return selectUpdates(known, installed, latest);
    }

    static List<String> installedHashes(List<String> hashes, JsonObject installed) {
        return hashes.stream().distinct().filter(hash -> {
            if (!(installed.get(hash) instanceof JsonObject current)) return false;
            try {
                var primary = extractVersion(current);
                java.time.Instant.parse(optString(current, "date_published"));
                return primary != null && hash.equalsIgnoreCase(primary.sha512)
                        && optString(current, "project_id").matches("[a-zA-Z0-9]+");
            } catch (RuntimeException malformed) {
                return false;
            }
        }).toList();
    }

    static java.util.Map<String, ModrinthVersion> selectUpdates(List<String> hashes, JsonObject installed, JsonObject latest) {
        var updates = new java.util.HashMap<String, ModrinthVersion>();
        for (String hash : hashes) {
            if (!(installed.get(hash) instanceof JsonObject current)
                    || !(latest.get(hash) instanceof JsonObject next)) continue;
            try {
                var primary = extractVersion(current);
                var candidate = extractVersion(next);
                String project = optString(current, "project_id");
                if (!project.matches("[a-zA-Z0-9]+") || !project.equals(optString(next, "project_id"))
                        || primary == null || !hash.equalsIgnoreCase(primary.sha512) || candidate == null
                        || hash.equalsIgnoreCase(candidate.sha512) || !"release".equals(candidate.versionType)
                        || !candidate.downloadUrl.startsWith("https://cdn.modrinth.com/")) continue;
                if (java.time.Instant.parse(optString(next, "date_published"))
                        .isAfter(java.time.Instant.parse(optString(current, "date_published"))))
                    updates.put(hash, candidate);
            } catch (RuntimeException malformed) {
                // A malformed file or timestamp affects only its own hash.
            }
        }
        return updates;
    }

    private static JsonArray only(String value) {
        var array = new JsonArray();
        array.add(value);
        return array;
    }

    private static JsonObject lookup(String path, JsonObject payload) throws IOException, InterruptedException {
        var request = newRequest(BASE_URL + path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
        var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("Modrinth lookup HTTP " + response.statusCode());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    static InputStream openDownload(String url) throws IOException, InterruptedException {
        var response = HTTP.send(newRequest(url).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() / 100 == 2) return response.body();
        try (var ignored = response.body()) {
            throw new IOException("Modrinth download returned HTTP " + response.statusCode());
        }
    }

    // ------------------------------------------------------------------
    //  Helpers
    // ------------------------------------------------------------------

    private static HttpRequest.Builder newRequest(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json");
    }

    private static Path resourcePacksDir() {
        return FabricLoader.getInstance().getGameDir().resolve("resourcepacks");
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

    /**
     * Resolve the running Minecraft version string (e.g. {@code "1.21.11"})
     * via the Fabric loader's mod container for {@code minecraft}. This is
     * cross-version safe — unlike {@code SharedConstants.getCurrentVersion()}
     * whose sub-methods have changed across MC versions.
     */
    private static String resolveMinecraftVersion() {
        try {
            return FabricLoader.getInstance().getModContainer("minecraft")
                    .map(c -> c.getMetadata().getVersion().getFriendlyString())
                    .orElse("1.21.11");
        } catch (Throwable t) {
            return "1.21.11";
        }
    }

    private static String optString(JsonObject o, String key) {
        if (o.has(key) && !o.get(key).isJsonNull()) return o.get(key).getAsString();
        return "";
    }

    private static long optLong(JsonObject o, String key) {
        if (o.has(key) && !o.get(key).isJsonNull()) {
            JsonElement e = o.get(key);
            return e.isJsonPrimitive() ? e.getAsLong() : 0L;
        }
        return 0L;
    }
}
