package parityprobe;

import com.aurora.client.modrinth.ModrinthProject;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.modrinth.ModrinthVersion;
import com.aurora.client.modrinth.PackDownload;
import com.aurora.client.screen.ResourcePackManagerScreen;
import com.aurora.client.screen.ResourcePackBrowserScreen;
import com.aurora.client.ui.util.MenuScaleContext;
import net.minecraft.client.Minecraft;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Deterministic search responses for exercising the real browser without a network dependency. */
final class PackFeed extends ResourcePackBrowserScreen {
    private CompletableFuture<List<ModrinthProject>> request;

    PackFeed() {
        super(NativeUi.screen(Minecraft.getInstance()) instanceof ResourcePackManagerScreen manager
                ? manager : ResourcePackManagerScreen.open(null));
    }

    @Override
    protected CompletableFuture<Optional<ModrinthVersion>> resolvePack(ModrinthProject pack) {
        return CompletableFuture.completedFuture(Optional.of(new ModrinthVersion(pack.title, "1", "release",
                "", "Aurora-probe.zip", 0)));
    }

    @Override
    protected CompletableFuture<PackDownload.Status> downloadPack(ModrinthVersion version) {
        var folder = Minecraft.getInstance().getResourcePackDirectory();
        return CompletableFuture.supplyAsync(() -> {
            try {
                var bytes = new ByteArrayOutputStream();
                if (!version.name.equals("Invalid")) {
                    try (var zip = new ZipOutputStream(bytes)) {
                        ZipEntry metadata = new ZipEntry("pack.mcmeta");
                        metadata.setTime(0);
                        zip.putNextEntry(metadata);
                        String json = "{\"pack\":{\"description\":\"" + (version.name.equals("Conflict") ? "Other" : "Probe")
                                + "\",\"min_format\":65,\"max_format\":120}}";
                        zip.write(json.getBytes(StandardCharsets.UTF_8));
                    }
                }
                var status = PackDownload.install(folder, version, () -> new ByteArrayInputStream(bytes.toByteArray()));
                System.out.println("[parity-probe] pack install " + status);
                return status;
            } catch (IOException | InterruptedException failure) {
                throw new CompletionException(failure);
            }
        });
    }

    @Override
    protected CompletableFuture<List<ModrinthProject>> fetchPacks(String query, String category) {
        System.out.println("[parity-probe] pack search query=" + query + " category=" + category);
        request = new CompletableFuture<>();
        return request;
    }

    void reply(String name) {
        var space = MenuScaleContext.resolveCurrent();
        if (width != space.auroraWidth() || height != space.auroraHeight()) {
            throw new AssertionError("Pack browser replaced the Aurora viewport with its panel dimensions");
        }
        if (request == null || request.isDone()) throw new AssertionError("No outstanding pack search");
        if ("error".equals(name)) request.completeExceptionally(new IllegalStateException("Offline"));
        else if ("empty".equals(name)) request.complete(List.of());
        else request.complete(List.of(new ModrinthProject(name, name, name, "Fixture",
                "Sample search result", null, 123, 4)));
    }
}
