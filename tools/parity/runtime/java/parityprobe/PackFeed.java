package parityprobe;

import com.aurora.client.modrinth.ModrinthProject;
import com.aurora.client.screen.ResourcePackBrowserScreen;
import com.aurora.client.ui.util.MenuScaleContext;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Deterministic search responses for exercising the real browser without a network dependency. */
final class PackFeed extends ResourcePackBrowserScreen {
    private CompletableFuture<List<ModrinthProject>> request;

    PackFeed() { super(null); }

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
