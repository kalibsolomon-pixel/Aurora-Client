package parityprobe;

import com.aurora.client.adapter.NativeKeyboard;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.screen.*;
import com.aurora.client.screen.setting.KeybindSetting;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.ui.interaction.SemanticFeedback;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import com.aurora.client.adapter.NativeGui;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.Files;
import java.nio.file.Path;

/** API-driven visual/input acceptance in a marked disposable fixture only. */
public final class ParityProbe implements ClientModInitializer {
    private Path root;
    /** System.nanoTime() of the last "reload" command while its overlay is up; 0 otherwise. */
    private long reloadStarted;
    /** Degrees the camera turns every tick ("spin"); 0 = still. */
    private float spinPerTick;
    private Object rememberedTooltip;
    private Object rememberedPanorama;
    private boolean probeHudFailure;
    /** Particles added around the player every tick ("particles N"); half of them underground. */
    private int particlesPerTick;
    /** The running "fps" sample: label, end time and the once-a-second readings so far. */
    private String fpsLabel;
    private long fpsUntil, fpsNextReading;
    private net.minecraft.client.InactivityFpsLimit fpsPreviousInactivity;
    private final java.util.List<Integer> fpsReadings = new java.util.ArrayList<>();
    /** The running "count" window: label, start, end and frames seen. */
    private String countLabel;
    private long countStart, countUntil, countFrames, countSteps;
    /** The running "pulsar-reach" approach: ticks left and the husk being sprinted at. */
    private int reachTicks;
    private int movementTicks;
    private net.minecraft.world.entity.LivingEntity reachTarget;
    private net.minecraft.client.player.RemotePlayer remotePlayer;
    @Override public void onInitializeClient() {
        root = Path.of(System.getProperty("aurora.parity.probe"));
        if (!Files.isRegularFile(root.resolve("DISPOSABLE.txt"))) throw new IllegalStateException("Disposable fixture required");
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("parityprobe", "failure_check"),
                com.aurora.client.diagnostics.Timed.hud((ctx, delta) -> {
                    if (!probeHudFailure) return;
                    probeHudFailure = false;
                    new HudFailureProbe().run(ctx);
                }));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                if (movementTicks > 0) {
                    movementTicks--;
                    System.out.println("[parity-probe] movement sprint=" + client.options.keySprint.isDown()
                            + " sneak=" + client.options.keyShift.isDown());
                }
                var screen = NativeUi.screen(client);
                if (screen == null) UiBounds.cancel();
                UiCacheBenchmark.cancelIfDifferent(screen);
                ShapeBenchmark.cancelUnlessManager(screen instanceof WaypointManagerScreen
                        || screen instanceof dev.phenomena.gui.screens.PhenomenaScreen);
                // Copied port fixtures may ask for acknowledgement before quick-play.
                if (screen != null && (screen.getClass().getSimpleName().equals("BackupConfirmScreen")
                        || screen.getTitle().getString().equals("Upgrading World Completed"))) {
                    for (var child : screen.children()) if (child instanceof Button button
                            && (button.getMessage().getString().equals("I Know What I'm Doing!") || button.getMessage().getString().equals("Yes"))) {
                        button.onPress(NativeGui.keyEvent(InputConstants.KEY_RETURN, 0, 0));
                        break;
                    }
                }
                if (spinPerTick != 0 && client.player != null) {
                    client.player.setYRot(client.player.getYRot() + spinPerTick);
                    client.player.yRotO = client.player.getYRot() - spinPerTick;
                }
                if (particlesPerTick > 0 && client.level != null && client.player != null) {
                    var random = client.level.getRandom();
                    for (int i = 0; i < particlesPerTick; i++) {
                        double x = client.player.getX() + (random.nextDouble() - .5) * 48;
                        double z = client.player.getZ() + (random.nextDouble() - .5) * 48;
                        // Half above the player, half 16-40 blocks below it, inside the terrain.
                        double y = client.player.getY() + (i % 2 == 0 ? random.nextDouble() * 8 : -16 - random.nextDouble() * 24);
                        client.level.addParticle(net.minecraft.core.particles.ParticleTypes.FLAME, x, y, z, 0, 0.01, 0);
                    }
                }
                if (reachTicks > 0 && client.player != null) reachStep(client);
                if (StressSuite.isActive()) StressSuite.tick(client);
                if (reloadStarted != 0 && NativeUi.overlay(client) == null) {
                    System.out.println("[parity-probe] reload overlay cleared after "
                            + (System.nanoTime() - reloadStarted) / 1_000_000 + " ms");
                    reloadStarted = 0;
                }
                if (fpsLabel != null && System.nanoTime() >= fpsNextReading) {
                    // Minecraft.getFps() is refreshed once a second; read it once a second after the first.
                    fpsReadings.add(client.getFps());
                    fpsNextReading += 1_000_000_000L;
                    if (fpsNextReading > fpsUntil) {
                        System.out.println("[parity-probe] fps " + fpsLabel + " " + fpsReadings);
                        fpsLabel = null;
                        restoreFpsOptions(client);
                    }
                }
                if (countLabel != null) {
                    long now = System.nanoTime();
                    if (now >= countUntil) {
                        double seconds = (now - countStart) / 1e9;
                        System.out.println(String.format(java.util.Locale.ROOT, "[parity-probe] count %s: %.1f listener updates/s, %.1f text effects/s, %.1f atlas draws/s, %.2f us per atlas draw, %.3f atlas ms/s, %.1f atlas quads/s, %.1f left out/s, %.1f animation steps/s, %.1f fps",
                                countLabel, Counters.LISTENER_UPDATES.get() / seconds, Counters.TEXT_EFFECTS.get() / seconds,
                                Counters.ATLAS_DRAWS.get() / seconds,
                                Counters.ATLAS_NANOS.get() / 1000.0 / Math.max(1, Counters.ATLAS_DRAWS.get()),
                                Counters.ATLAS_NANOS.get() / 1e6 / seconds, Counters.ATLAS_QUADS.get() / seconds,
                                Counters.ATLAS_QUADS_SKIPPED.get() / seconds,
                                (com.aurora.client.util.SpriteAnimationClock.ticks() - countSteps) / seconds, (double) client.getFps()));
                        countLabel = null;
                    }
                }
                var command = root.resolve("command.txt");
                if (!Files.exists(command)) return;
                String text = Files.readString(command).strip();
                if (text.equals("world") && client.level == null) return;
                Files.delete(command);
                execute(client, text);
                Files.writeString(root.resolve("result.txt"), text + "\nOK\n");
            } catch (Throwable failure) {
                failure.printStackTrace();
                try { Files.writeString(root.resolve("result.txt"), "FAILED: " + failure); }
                catch (Exception ignored) {}
            }
        });
    }

    /**
     * Sprints at the husk while clicking the real attack key, so attacks go through Minecraft.tick's
     * pick and startAttack with the player moving; restarts the approach from 4.6 blocks on contact.
     */
    private void reachStep(Minecraft client) {
        var player = client.player;
        if (--reachTicks == 0 || !reachTarget.isAlive()) {
            reachTicks = 0;
            ReachCheck.report();
            return;
        }
        double dx = reachTarget.getX() - player.getX(), dz = reachTarget.getZ() - player.getZ();
        double length = Math.hypot(dx, dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        if (length < 1.6) {
            player.snapTo(reachTarget.getX() - dx / length * 4.6, player.getY(), reachTarget.getZ() - dz / length * 4.6, yaw, 0);
            return;
        }
        player.setYRot(yaw);
        player.yRotO = yaw;
        player.setXRot(0);
        player.xRotO = 0;
        player.setSprinting(true);
        player.setDeltaMovement(dx / length * .28, player.getDeltaMovement().y, dz / length * .28);
        net.minecraft.client.KeyMapping.click(InputConstants.getKey(client.options.keyAttack.saveString()));
    }

    private static boolean hasMethod(Class<?> type, String name) {
        for (var method : type.getMethods()) if (method.getName().equals(name) && method.getParameterCount() == 0) return true;
        return false;
    }

    /** The native modifier bit for `ctrl`/`shift`: GLFW bits on 26.1/26.2, SDL pairs on 26.3. */
    private static int modifierBit(String name) {
        for (int bit : new int[]{1, 2, 3, 4, 64, 128, 192, 256}) {
            var event = NativeGui.keyEvent(0, 0, bit);
            if (name.equals("alt") && event.hasAltDown()) return bit;
            if (name.equals("ctrl") && event.hasControlDownWithQuirk() && !event.hasShiftDown()) return bit;
            if (name.equals("shift") && event.hasShiftDown() && !event.hasControlDown()) return bit;
        }
        throw new IllegalArgumentException("Unknown modifier " + name);
    }

    private void execute(Minecraft client, String text) throws Exception {
        String[] args = text.split(" ", 3);
        var config = AuroraConfig.get();
        switch (args[0]) {
            case "pulsar" -> {
                var state = dev.phenomena.gui.ui.UiState.SESSION;
                if (args.length > 1) state.tab = dev.phenomena.gui.ui.UiState.Tab.valueOf(args[1]);
                if (args.length > 2 && state.tab == dev.phenomena.gui.ui.UiState.Tab.SETTINGS)
                    state.settings = dev.phenomena.gui.ui.UiState.SettingsSection.valueOf(args[2]);
                dev.phenomena.PhenomenaClient.openDashboard(null);
            }
            case "pulsar-enable" -> config.pulsarEnabled = Boolean.parseBoolean(args[1]);
            case "pulsar-load" -> {
                for (var fight : java.util.List.copyOf(dev.phenomena.PhenomenaClient.history))
                    dev.phenomena.gui.DataCache.requestTimeline(fight.id(), dev.phenomena.PhenomenaClient::historyChanged);
            }
            case "pulsar-detail" -> {
                var fight = dev.phenomena.PhenomenaClient.history.get(args.length > 1 ? Integer.parseInt(args[1]) : 0);
                dev.phenomena.gui.ui.UiState.SESSION.openFight(fight.id());
                dev.phenomena.PhenomenaClient.openDashboard(null);
            }
            // In-memory summaries for checking large History lists, never submitted to the recording store.
            case "pulsar-opponents" -> {
                var history = dev.phenomena.PhenomenaClient.history;
                var sample = history.getFirst();
                for (int i = 1; i <= 250; i++) {
                    String label = String.format(java.util.Locale.ROOT, "Practice%03d", i);
                    long delta = i * 60_000L;
                    history.add(new dev.phenomena.combat.fights.FightRecord(sample.schemaVersion(), "probe-" + i,
                            sample.startEpochMillis() - delta, sample.endEpochMillis() - delta, sample.durationNanos(),
                            label, sample.outcome(), sample.reason(), sample.statistics(), java.util.List.of(),
                            sample.policy(), java.util.List.of(), label));
                }
                dev.phenomena.PhenomenaClient.historyVersion++;
            }
            case "pulsar-list" -> {
                dev.phenomena.gui.ui.UiState.SESSION.closeDetail();
                dev.phenomena.gui.ui.UiState.SESSION.tab = dev.phenomena.gui.ui.UiState.Tab.HISTORY;
                dev.phenomena.PhenomenaClient.openDashboard(null);
            }
            case "pulsar-delete" -> {
                // The real History delete confirmation: select a recorded fight, press Delete.
                var history = dev.phenomena.PhenomenaClient.history;
                var state = dev.phenomena.gui.ui.UiState.SESSION;
                state.closeDetail();
                state.tab = dev.phenomena.gui.ui.UiState.Tab.HISTORY;
                state.selectedFight = history.get(Math.min(1, history.size() - 1)).id();
                dev.phenomena.PhenomenaClient.openDashboard(null);
                var delete = NativeUi.screen(client).children().stream()
                        .filter(w -> w instanceof dev.phenomena.gui.components.KButton b
                                && b.active && b.getMessage().getString().equals("Delete"))
                        .map(w -> (dev.phenomena.gui.components.KButton) w)
                        .findFirst().orElseThrow(() -> new IllegalStateException("No enabled Delete button"));
                delete.onPress(NativeGui.keyEvent(InputConstants.KEY_RETURN, 0, 0));
            }
            case "pulsar-confirm" -> ((dev.phenomena.gui.screens.PhenomenaScreen) NativeUi.screen(client))
                    .confirm("Delete recording?", "Delete this local recording? Exported reports are kept.", "Delete", () -> {});
            case "expect-reach" -> {
                var sample = com.aurora.client.feature.impl.ReachTrackerFeature.reading();
                if (args[1].equals("none")) {
                    if (sample != null) throw new AssertionError("Unexpected reach " + sample.distance());
                } else if (sample == null || Math.abs(sample.distance() - Double.parseDouble(args[1])) > 0.01) {
                    throw new AssertionError("Expected reach " + args[1] + ", got " + sample);
                }
            }
            case "pulsar-target" -> {
                if (!Files.exists(root.resolve("DISPOSABLE.txt"))) throw new IllegalStateException("Disposable fixture required");
                var server = client.getSingleplayerServer();
                var player = client.player;
                String command = "summon minecraft:husk " + (player.getX() + 1.8) + " " + player.getY() + " " + player.getZ()
                        + " {NoAI:1b,PersistenceRequired:1b,Silent:1b}";
                server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command));
            }
            case "pulsar-attack" -> {
                NativeUi.setScreen(client, null);
                var target = client.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                        client.player.getBoundingBox().inflate(4), e -> e.getType().getDescription().getString().equals("Husk")).getFirst();
                client.player.setYRot(-90);
                client.player.setXRot(0);
                client.gameMode.attack(client.player, target);
                for (var method : client.player.getClass().getMethods()) {
                    if (!method.getName().equals("swing")) continue;
                    if (method.getParameterCount() == 1) {
                        method.invoke(client.player, net.minecraft.world.InteractionHand.MAIN_HAND);
                        break;
                    }
                    if (method.getParameterCount() == 3 && method.getParameterTypes()[1].isEnum()) {
                        method.invoke(client.player, net.minecraft.world.InteractionHand.MAIN_HAND, method.getParameterTypes()[1].getEnumConstants()[0], true);
                        break;
                    }
                }
            }
            case "pulsar-controls" -> {
                var slider = new dev.phenomena.gui.components.KSlider("probe", 5, 0, 10, 1, v -> "" + v, v -> {});
                slider.setX(10); slider.setWidth(155);
                slider.onClick(new net.minecraft.client.input.MouseButtonEvent(94, 10, new net.minecraft.client.input.MouseButtonInfo(0, 0)), false);
                if (slider.current() != 10) throw new AssertionError("Track endpoint does not map to maximum");
                slider.setFocused(true);
                slider.keyPressed(NativeGui.keyEvent(InputConstants.KEY_LEFT, 0, 0));
                if (slider.current() != 9) throw new AssertionError("Arrow did not move exactly one step");
            }
            case "pulsar-measure" -> {
                if (!com.aurora.client.diagnostics.FrameBenchmark.start(1, 5,
                        () -> com.aurora.client.ui.util.RenderUtil.fillsSubmitted()
                                + com.aurora.client.ui.util.NativeShapeRenderer.quadsSubmitted(),
                        com.aurora.client.ui.render.blur.BlurPanelRenderer::capturesSubmitted,
                        stats -> System.out.println("[parity-probe] pulsar-measure " + stats)))
                    throw new IllegalStateException("Benchmark already running");
            }
            case "pulsar-extract-measure" -> {
                if (!(NativeUi.screen(client) instanceof dev.phenomena.gui.screens.PhenomenaScreen))
                    throw new IllegalStateException("Pulsar dashboard required");
                ShapeBenchmark.armPulsar(root.resolve("pulsar-extraction.json"));
            }
            case "pulsar-scroll" -> ((dev.phenomena.gui.screens.PhenomenaScreen) NativeUi.screen(client))
                    .setScroll(Integer.parseInt(args[1]));
            case "pulsar-input" -> {
                var dashboard = (dev.phenomena.gui.screens.PhenomenaScreen) NativeUi.screen(client);
                int[] committed = {0};
                dashboard.confirm("Probe", "Keyboard confirmation", "Delete", () -> committed[0]++);
                dashboard.keyPressed(NativeGui.keyEvent(InputConstants.KEY_RETURN, 0, 0));
                if (committed[0] != 0) throw new AssertionError("Confirmation did not default to Cancel");
                dashboard.confirm("Probe", "Keyboard confirmation", "Delete", () -> committed[0]++);
                dashboard.keyPressed(NativeGui.keyEvent(InputConstants.KEY_RIGHT, 0, 0));
                dashboard.keyPressed(NativeGui.keyEvent(InputConstants.KEY_RETURN, 0, 0));
                if (committed[0] != 1) throw new AssertionError("Confirmation keyboard action failed");
                dashboard.confirm("Probe", "Keyboard confirmation", "Delete", () -> committed[0]++);
                dashboard.keyPressed(NativeGui.keyEvent(InputConstants.KEY_ESCAPE, 0, 0));
                if (committed[0] != 1) throw new AssertionError("Escape committed a destructive action");
                double prior = client.options.screenEffectScale().get();
                client.options.screenEffectScale().set(0.0);
                if (!dev.phenomena.gui.theme.Theme.reducedMotion()) throw new AssertionError("Vanilla reduced motion ignored");
                client.options.screenEffectScale().set(prior);
            }
            case "pulsar-readable" -> {
                var dashboard = (dev.phenomena.gui.screens.PhenomenaScreen) NativeUi.screen(client);
                var readable = dashboard.children().stream()
                        .filter(child -> child instanceof dev.phenomena.gui.components.ReadableBlock)
                        .map(child -> (dev.phenomena.gui.components.ReadableBlock) child)
                        .filter(block -> block.narration().stream().anyMatch(line -> line.contains("Target deviation")))
                        .findFirst().orElseThrow();
                dashboard.setFocused(readable);
                readable.setFocused(true);
                client.setLastInputType(net.minecraft.client.InputType.KEYBOARD_ARROW);
                for (int i = 0; i < readable.narration().size() && !readable.description().contains("Target deviation"); i++)
                    dashboard.keyPressed(NativeGui.keyEvent(InputConstants.KEY_RIGHT, 0, 0));
                if (!readable.description().contains("Mean absolute difference"))
                    throw new AssertionError("Metric explanation unavailable through keyboard");
                var spoken = new java.util.ArrayList<String>();
                var output = (net.minecraft.client.gui.narration.NarrationElementOutput) java.lang.reflect.Proxy.newProxyInstance(
                        getClass().getClassLoader(), new Class<?>[]{net.minecraft.client.gui.narration.NarrationElementOutput.class},
                        (proxy, method, values) -> {
                            if (method.getName().equals("nest")) return proxy;
                            if (method.getName().equals("narrationTrigger")) return method.getReturnType().getEnumConstants()[0];
                            if (method.getName().equals("add")) {
                                for (Object value : values) {
                                    if (value instanceof net.minecraft.client.gui.narration.NarrationThunk<?> thunk) thunk.getText(spoken::add);
                                    else if (value instanceof net.minecraft.network.chat.Component component) spoken.add(component.getString());
                                    else if (value instanceof String line) spoken.add(line);
                                }
                            }
                            return null;
                        });
                readable.updateNarration(output);
                if (spoken.stream().noneMatch(line -> line.contains("Target deviation") && line.contains("Mean absolute difference")))
                    throw new AssertionError("Native narration omitted full metric explanation: " + spoken);
                System.out.println("[parity-probe] narrated " + spoken);
            }
            case "pulsar-reach" -> {
                if (!Files.exists(root.resolve("DISPOSABLE.txt"))) throw new IllegalStateException("Disposable fixture required");
                NativeUi.setScreen(client, null);
                var server = client.getSingleplayerServer();
                boolean creative = args.length > 2 && args[2].equals("creative");
                server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                        "gamemode " + (creative ? "creative" : "survival") + " @a"));
                reachTarget = client.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                        client.player.getBoundingBox().inflate(8), e -> e.getType().getDescription().getString().equals("Husk")).getFirst();
                reachTicks = args.length > 1 ? Integer.parseInt(args[1]) : 400;
                ReachCheck.start(creative);
            }
            case "pulsar-reach-stats" -> {
                var fight = dev.phenomena.PhenomenaClient.history.getFirst();
                if (fight.events() == null || fight.events().isEmpty())
                    throw new IllegalStateException("Latest recording has no loaded events: " + fight.id());
                System.out.println("[parity-probe] " + ReachCheck.stats(fight, args.length > 1 && args[1].equals("creative")));
            }
            case "pulsar-review" -> {
                if (!config.pulsarEnabled || !dev.phenomena.PhenomenaClient.isInitialized()
                        || !com.aurora.client.memory.MemoryViewer.watching() || client.level == null)
                    throw new AssertionError("Open a Memory replay with Pulsar enabled first");
                long tick = dev.phenomena.combat.tracking.ClientCapture.clientTick();
                dev.phenomena.combat.tracking.ClientCapture.startTick();
                dev.phenomena.recording.RecordingCommands.start();
                if (dev.phenomena.PhenomenaClient.liveWorld() || dev.phenomena.PhenomenaClient.capturing()
                        || dev.phenomena.combat.tracking.ClientCapture.clientTick() != tick
                        || dev.phenomena.PhenomenaClient.recording.manual() || dev.phenomena.PhenomenaClient.engine.engaged())
                    throw new AssertionError("Pulsar treated a replay as live play");
            }
            case "pulsar-start" -> {
                dev.phenomena.recording.RecordingCommands.start();
                if (!dev.phenomena.PhenomenaClient.recording.manual()) throw new AssertionError("Manual session did not start");
            }
            case "pulsar-end" -> {
                dev.phenomena.recording.RecordingCommands.end();
                if (dev.phenomena.PhenomenaClient.recording.manual()) throw new AssertionError("Manual session did not end");
            }
            case "pulsar-disabled" -> {
                if (dev.phenomena.PhenomenaClient.isInitialized()) throw new AssertionError("Disabled startup initialized storage");
                if (Files.exists(client.gameDirectory.toPath().resolve("phenomena"))) throw new AssertionError("Disabled startup touched storage");
            }
            case "memory-clip" -> {
                long seconds = args.length > 1 ? Long.parseLong(args[1]) : config.memoryLengthSeconds;
                var clip = com.aurora.client.memory.MemoryRecorder.clip(seconds * 1000L);
                if (clip == null) throw new AssertionError("Memory has no complete keyframe yet");
                com.aurora.client.memory.MemoryClips.save(client, clip);
            }
            case "memory-test-reel", "memory-test-highlights" -> {
                var file = com.aurora.client.memory.MemoryClips.latest();
                var meta = com.aurora.client.memory.MemoryClipFile.readMeta(file);
                var review = new com.aurora.client.memory.MemoryViewer.Review(meta, () -> java.util.List.of(
                        new com.aurora.client.memory.MemoryTimeline.Marker(2000, "Hit | Aim 75% | Jump 1 tick",
                                com.aurora.client.memory.MemoryTimeline.Cue.HIT),
                        new com.aurora.client.memory.MemoryTimeline.Marker(8000, "Hit | Aim 75% | Jump -",
                                com.aurora.client.memory.MemoryTimeline.Cue.HIT)), args[0].equals("memory-test-highlights"));
                com.aurora.client.memory.MemoryViewer.watchReview(client, NativeUi.screen(client), file, 0, review);
            }
            case "memory-watch" -> {
                var latest = com.aurora.client.memory.MemoryClips.latest();
                if (latest == null) throw new AssertionError("No saved Memory clip");
                com.aurora.client.memory.MemoryViewer.open(client, latest);
            }
            // `memory-control pause|faster|slower|camera|target|keyframe|time|weather|nametags|players|seek <seconds from the start>|controls`
            case "memory-control" -> {
                switch (args[1]) {
                    case "pause" -> com.aurora.client.memory.MemoryViewer.togglePause();
                    case "faster" -> com.aurora.client.memory.MemoryViewer.faster();
                    case "slower" -> com.aurora.client.memory.MemoryViewer.slower();
                    case "camera" -> com.aurora.client.memory.MemoryCamera.cycle(client);
                    case "target" -> com.aurora.client.memory.MemoryCamera.pickTarget(client);
                    case "keyframe" -> com.aurora.client.memory.MemoryCamera.addKeyframe(client);
                    case "time" -> com.aurora.client.memory.MemoryVisuals.cycleTime();
                    case "weather" -> com.aurora.client.memory.MemoryVisuals.cycleWeather();
                    case "nametags" -> com.aurora.client.memory.MemoryVisuals.toggleNametags();
                    case "players" -> com.aurora.client.memory.MemoryVisuals.toggleOtherPlayers();
                    case "shake" -> com.aurora.client.memory.MemoryCamera.cycleShake();
                    case "night-vision" -> com.aurora.client.memory.MemoryVisuals.toggleNightVision(client);
                    case "guides" -> com.aurora.client.memory.MemoryVisuals.toggleGuides();
                    case "overlays" -> com.aurora.client.memory.MemoryVisuals.toggleOverlays();
                    case "speed-key" -> com.aurora.client.memory.MemoryKeys.addSpeedKey();
                    case "zoom-in" -> com.aurora.client.memory.MemoryCamera.zoom(client, -1);
                    case "zoom-out" -> com.aurora.client.memory.MemoryCamera.zoom(client, 1);
                    case "roll-left" -> com.aurora.client.memory.MemoryCamera.tilt(-1);
                    case "roll-right" -> com.aurora.client.memory.MemoryCamera.tilt(1);
                    case "lens-reset" -> com.aurora.client.memory.MemoryCamera.resetLens();
                    case "undo" -> com.aurora.client.memory.MemoryViewer.undo(true);
                    case "next-key" -> com.aurora.client.memory.MemoryViewer.jumpKey(client, true);
                    case "previous-key" -> com.aurora.client.memory.MemoryViewer.jumpKey(client, false);
                    case "redo" -> com.aurora.client.memory.MemoryViewer.undo(false);
                    case "time-key" -> com.aurora.client.memory.MemoryKeys.addTimeKey();
                    // `key <camera|fov|speed|time|shake> [value]`: a key at the playhead.
                    case "key" -> {
                        String[] p = args[2].split(" ");
                        if (p[0].equals("camera")) com.aurora.client.memory.MemoryCamera.addKeyframe(client);
                        else com.aurora.client.memory.MemoryKeys.put(p[0], Double.parseDouble(p[1]));
                    }
                    case "layer" -> com.aurora.client.memory.MemoryVisuals.toggle(
                            com.aurora.client.memory.MemoryLayer.valueOf(args[2].toUpperCase(java.util.Locale.ROOT)));
                    case "queue-add" -> com.aurora.client.memory.MemoryExport.queue(client, false);
                    case "queue-start" -> com.aurora.client.memory.MemoryExport.queue(client, true);
                    case "fold" -> ((com.aurora.client.memory.MemoryViewerScreen) NativeUi.screen(client)).fold(Boolean.parseBoolean(args[2]));
                    case "timeline-menu" -> {
                        String[] p = args[2].split(" ");
                        ((com.aurora.client.memory.MemoryViewerScreen) NativeUi.screen(client)).timelineMenu(p[0], Double.parseDouble(p[1]));
                    }
                    case "clear-keys" -> {
                        com.aurora.client.memory.MemoryKeys.clearSpeedKeys();
                        com.aurora.client.memory.MemoryKeys.clearTimeKeys();
                    }
                    case "player-list" -> NativeUi.setScreen(client, new com.aurora.client.memory.MemoryPlayersScreen(
                            new com.aurora.client.memory.MemoryViewerScreen()));
                    case "seek" -> com.aurora.client.memory.MemoryViewer.seekFromStart(client, Long.parseLong(args[2]) * 1000L);
                    case "controls" -> NativeUi.setScreen(client, args.length > 2
                            ? com.aurora.client.memory.MemoryViewerScreen.onTab(args[2])
                            : new com.aurora.client.memory.MemoryViewerScreen());
                    case "leave" -> com.aurora.client.memory.MemoryViewer.leave(client);
                    // As Memory's Watch button does: in a world, this asks before leaving it.
                    case "watch-latest" -> com.aurora.client.memory.MemoryViewer.watchLatest(client, NativeUi.screen(client));
                    // The editor: in and out points, saving the range, markers.
                    case "in" -> com.aurora.client.memory.MemoryViewer.setIn();
                    case "out" -> com.aurora.client.memory.MemoryViewer.setOut();
                    case "save-range" -> com.aurora.client.memory.MemoryViewer.saveRange();
                    case "clear-range" -> com.aurora.client.memory.MemoryViewer.clearRange();
                    case "marker" -> com.aurora.client.memory.MemoryViewer.addMarker();
                    case "next-marker" -> com.aurora.client.memory.MemoryViewer.jumpMarker(client, true);
                    case "previous-marker" -> com.aurora.client.memory.MemoryViewer.jumpMarker(client, false);
                    case "timeline-zoom" -> {
                        if (!(NativeUi.screen(client) instanceof com.aurora.client.memory.MemoryViewerScreen controls))
                            throw new IllegalStateException("MemoryViewerScreen must be open");
                        System.out.println("[parity-probe] timeline-zoom " + controls.timelineZoom(Double.parseDouble(args[2])));
                    }
                    case "timeline-pan" -> {
                        if (!(NativeUi.screen(client) instanceof com.aurora.client.memory.MemoryViewerScreen controls))
                            throw new IllegalStateException("MemoryViewerScreen must be open");
                        System.out.println("[parity-probe] timeline-pan " + controls.timelinePan(Double.parseDouble(args[2])));
                    }
                    case "timeline-drag" -> {
                        if (!(NativeUi.screen(client) instanceof com.aurora.client.memory.MemoryViewerScreen controls))
                            throw new IllegalStateException("MemoryViewerScreen must be open");
                        String[] p = args[2].split(" ");
                        System.out.println("[parity-probe] timeline-drag "
                                + controls.timelineDrag(p[0], Double.parseDouble(p[1]), Double.parseDouble(p[2])));
                    }
                    case "timeline-remove" -> {
                        if (!(NativeUi.screen(client) instanceof com.aurora.client.memory.MemoryViewerScreen controls))
                            throw new IllegalStateException("MemoryViewerScreen must be open");
                        String[] p = args[2].split(" ");
                        System.out.println("[parity-probe] timeline-remove "
                                + controls.timelineRemove(p[0], Double.parseDouble(p[1])));
                    }
                    case "timeline-hover" -> {
                        if (!(NativeUi.screen(client) instanceof com.aurora.client.memory.MemoryViewerScreen controls))
                            throw new IllegalStateException("MemoryViewerScreen must be open");
                        String[] p = args[2].split(" ");
                        double[] coords = controls.timelineItemCoords(p[0], Double.parseDouble(p[1]));
                        float scale = client.getWindow().getGuiScale();
                        var mouse = client.mouseHandler;
                        var xField = mouse.getClass().getDeclaredField("xpos");
                        var yField = mouse.getClass().getDeclaredField("ypos");
                        xField.setAccessible(true);
                        yField.setAccessible(true);
                        xField.setDouble(mouse, coords[0] * scale);
                        yField.setDouble(mouse, coords[1] * scale);
                        System.out.println(String.format(java.util.Locale.ROOT, "[parity-probe] timeline-hover %s %.2fs gui=%.1f,%.1f",
                                p[0], Double.parseDouble(p[1]), coords[0], coords[1]));
                    }
                    // Video export: `export [mp4|webm|png] [30|60] [window|720p|1080p|1440p|4k|vertical]`, as the Export tab's button does; `export-cancel` as Esc does.
                    case "export" -> {
                        String[] options = args.length > 2 ? args[2].split(" ") : new String[0];
                        if (options.length > 0) config.memoryExportFormat = switch (options[0]) {
                            case "webm" -> com.aurora.client.memory.MemoryExportPlan.Format.WEBM;
                            case "png" -> com.aurora.client.memory.MemoryExportPlan.Format.PNG;
                            case "gif" -> com.aurora.client.memory.MemoryExportPlan.Format.GIF;
                            default -> com.aurora.client.memory.MemoryExportPlan.Format.MP4;
                        };
                        if (options.length > 1) config.memoryExportFrameRate = options[1].equals("30")
                                ? com.aurora.client.memory.MemoryExportPlan.FrameRate.FPS_30
                                : com.aurora.client.memory.MemoryExportPlan.FrameRate.FPS_60;
                        if (options.length > 2) config.memoryExportResolution = switch (options[2].toLowerCase(java.util.Locale.ROOT)) {
                            case "720p" -> com.aurora.client.memory.MemoryExportPlan.Resolution.HD_720;
                            case "1080p" -> com.aurora.client.memory.MemoryExportPlan.Resolution.FHD_1080;
                            case "1440p" -> com.aurora.client.memory.MemoryExportPlan.Resolution.QHD_1440;
                            case "4k" -> com.aurora.client.memory.MemoryExportPlan.Resolution.UHD_4K;
                            case "vertical", "vertical_1080", "1080x1920" -> com.aurora.client.memory.MemoryExportPlan.Resolution.VERTICAL_1080;
                            default -> com.aurora.client.memory.MemoryExportPlan.Resolution.WINDOW;
                        };
                        com.aurora.client.memory.MemoryExport.start(client);
                    }
                    case "export-cancel" -> com.aurora.client.memory.MemoryExport.cancel();
                    case "ffmpeg-accept" -> {
                        if (!(NativeUi.screen(client) instanceof com.aurora.client.memory.MemoryFfmpegScreen screen)) {
                            throw new IllegalStateException("Expected MemoryFfmpegScreen, got " + NativeUi.screen(client));
                        }
                        if (!screen.acceptDownload()) {
                            throw new IllegalStateException("FFmpeg download could not be started");
                        }
                    }
                    case "ffmpeg-remove" -> com.aurora.client.memory.MemoryFfmpeg.removeManaged();
                    case "ffmpeg-screen" -> com.aurora.client.memory.MemoryFfmpeg.openConsent(client, NativeUi.screen(client), null);
                    case "ffmpeg-state" -> System.out.println("[parity-probe] ffmpeg-state "
                            + com.aurora.client.memory.MemoryFfmpeg.statusSummary());
                    default -> throw new IllegalArgumentException("Unknown memory control " + args[1]);
                }
            }
            case "memory-state" -> System.out.println("[parity-probe] memory-state " + com.aurora.client.memory.MemoryViewer.describe(client)
                    + " export=" + (com.aurora.client.memory.MemoryExport.active() ? "active" : "idle"));
            // `memory-voice <microphone|chat|both> <seconds>`: made-up speech (a warbling tone) through the
            // same entry points as the microphone's and Simple Voice Chat's own. No device is opened.
            case "memory-voice" -> {
                boolean microphone = !args[1].equals("chat"), chat = !args[1].equals("microphone");
                int frames = Integer.parseInt(args[2]) * 50;
                var speaker = java.util.UUID.nameUUIDFromBytes("probe".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                Thread.ofPlatform().daemon().name("parity-probe-voice").start(() -> {
                    long next = System.nanoTime();
                    double own = 0, other = 0;
                    for (int f = 0; f < frames; f++) {
                        short[] mine = new short[960], theirs = new short[960];
                        // One second of sound, half a second of silence.
                        double loud = f % 75 < 50 ? 9000 : 0;
                        for (int i = 0; i < 960; i++) {
                            own += 2 * Math.PI * (330 + 40 * Math.sin(f / 8.0)) / 48_000;
                            other += 2 * Math.PI * (660 + 80 * Math.sin(f / 5.0)) / 48_000;
                            mine[i] = (short) (loud * Math.sin(own));
                            theirs[i] = (short) (loud * Math.sin(other));
                        }
                        if (microphone) com.aurora.client.memory.MemoryMicrophone.accept(mine, 960);
                        if (chat && loud > 0) com.aurora.client.memory.MemoryVoiceChat.hear(speaker, theirs, 48, 1);
                        next += 20_000_000L;
                        try { Thread.sleep(Math.max(0, (next - System.nanoTime()) / 1_000_000L)); }
                        catch (InterruptedException stop) { return; }
                    }
                    System.out.println("[parity-probe] memory-voice finished");
                });
            }
            case "memory-voice-screen" -> NativeUi.setScreen(client, new com.aurora.client.memory.MemoryVoiceScreen(NativeUi.screen(client)));
            // Recording and library, as their keys and buttons do.
            case "memory-record" -> com.aurora.client.memory.MemoryRecording.toggle(client);
            case "memory-pause" -> com.aurora.client.memory.MemoryRecording.togglePause();
            case "memory-marker" -> com.aurora.client.feature.impl.MemoryFeature.addMarker();
            case "memory-library" -> NativeUi.setScreen(client, new com.aurora.client.memory.MemoryLibraryScreen(NativeUi.screen(client)));
            case "memory-panel" -> NativeUi.setScreen(client, new com.aurora.client.memory.MemoryPanelScreen(NativeUi.screen(client)));
            case "pause-menu" -> client.pauseGame(false);
            // Esc pressed and released through the keyboard handler's own entry point, as the window's key callback calls it.
            case "native-escape" -> {
                var press = net.minecraft.client.KeyboardHandler.class.getDeclaredMethod("keyPress",
                        long.class, int.class, net.minecraft.client.input.KeyEvent.class);
                press.setAccessible(true);
                var event = NativeGui.keyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0, 0);
                press.invoke(client.keyboardHandler, client.getWindow().handle(), 1, event);
                press.invoke(client.keyboardHandler, client.getWindow().handle(), 0, event);
            }
            case "settings" -> NativeUi.setScreen(client, AuroraScreen.create());
            case "screenshots" -> NativeUi.setScreen(client,
                    new com.aurora.client.screen.ScreenshotManagerScreen(AuroraScreen.create()));
            case "ui-bounds" -> {
                if (args.length != 2 || !args[1].matches("[a-zA-Z0-9_-]+"))
                    throw new IllegalArgumentException("A safe, unique result label is required");
                UiBounds.arm(root.resolve(args[1] + ".json"), NativeUi.screen(client));
            }
            case "ui-benchmark", "ui-open-benchmark", "ui-cache-state" -> {
                if (args.length < 2 || !args[1].matches("[a-zA-Z0-9_-]+"))
                    throw new IllegalArgumentException("A safe, unique result label is required");
                Path output = root.resolve(args[1] + ".json");
                if (args[0].equals("ui-cache-state")) {
                    UiCacheBenchmark.write(output, UiCacheBenchmark.cacheState());
                    break;
                }
                var target = NativeUi.screen(client);
                boolean fresh = args[0].equals("ui-open-benchmark");
                if (fresh) {
                    if (args.length < 3 || args[2].equals("modules")) target = AuroraScreen.create();
                    else {
                        FeatureRegistry.modules();
                        var feature = FeatureRegistry.all().stream().filter(f -> f.id.equals(args[2])).findFirst().orElseThrow();
                        target = FeatureDetailScreen.destination(null, feature);
                    }
                }
                if (!(target instanceof FeatureDetailScreen))
                    throw new IllegalStateException("UI benchmark requires a main or feature detail screen");
                UiCacheBenchmark.arm(output, target, !fresh && args.length > 2 && args[2].equals("scroll"), fresh);
                if (fresh) NativeUi.setScreen(client, target);
            }
            case "ui-suppress" -> com.aurora.client.ui.render.blur.BlurPanelRenderer.noteScreenshotGrab();
            case "ui-tooltip" -> {
                var field = com.aurora.client.ui.component.TooltipPresenter.class.getDeclaredField("layout");
                field.setAccessible(true);
                Object layout = field.get(null);
                switch (args[1]) {
                    case "remember" -> {
                        if (layout == null) throw new AssertionError("Hover a described label until its tooltip is visible");
                        rememberedTooltip = layout;
                    }
                    case "unchanged" -> {
                        if (rememberedTooltip == null || layout != rememberedTooltip)
                            throw new AssertionError("Unchanged tooltip did not reuse its layout");
                    }
                    case "changed" -> {
                        if (layout == null || rememberedTooltip == null || layout == rememberedTooltip)
                            throw new AssertionError("Tooltip layout did not invalidate");
                        rememberedTooltip = layout;
                    }
                    case "absent" -> {
                        if (layout != null) throw new AssertionError("Faded tooltip retained its layout");
                        rememberedTooltip = null;
                    }
                    default -> throw new IllegalArgumentException(text);
                }
            }
            case "brightness" -> {
                var gamma = client.options.gamma();
                if (args[1].equals("disable")) config.fullBright = false;
                else if (!args[1].equals("save")) gamma.set(Double.parseDouble(args[1]));
                client.options.save();
                System.out.println("[parity-probe] brightness after save=" + gamma.get());
            }
            case "expect-brightness" -> {
                double actual = client.options.gamma().get();
                if (Double.compare(actual, Double.parseDouble(args[1])) != 0) {
                    throw new AssertionError("brightness " + actual + ", expected " + args[1]);
                }
            }
            case "fps-cap" -> {
                client.options.framerateLimit().set(Integer.parseInt(args[1]));
                client.options.enableVsync().set(false);
            }
            case "stable-settings" -> NativeUi.setScreen(client, new FeatureDetailScreen(null,
                    FeatureRegistry.modules().stream().filter(feature -> feature.id.equals("zoom")).findFirst().orElseThrow()) {
                @Override public boolean isPauseScreen() { return true; }
            });
            case "world" -> NativeUi.setScreen(client, null);
            // `window-focused false`: what the window's focus callback records, without moving real focus
            // (tests of focus-dependent behaviour while the owner keeps working in another window).
            case "window-focused" -> {
                var field = client.getWindow().getClass().getDeclaredField("focused");
                field.setAccessible(true);
                field.setBoolean(client.getWindow(), Boolean.parseBoolean(args[1]));
            }
            // `create-world`: open vanilla's fresh Create World screen (then `press Create New World`).
            case "create-world" -> {
                var type = net.minecraft.client.gui.screens.worldselection.CreateWorldScreen.class;
                var open = java.util.Arrays.stream(type.getMethods())
                        .filter(m -> m.getName().equals("openFresh") && m.getParameterCount() == 2).findFirst().orElseThrow();
                Object closer = open.getParameterTypes()[1] == Runnable.class ? (Runnable) () -> {} : null;
                open.invoke(null, client, closer);
            }
            // `press <label>`: press the open screen's button with exactly that label.
            case "press" -> {
                String label = text.substring(6);
                var button = NativeUi.screen(client).children().stream()
                        .filter(c -> c instanceof net.minecraft.client.gui.components.AbstractButton b && b.getMessage().getString().equals(label))
                        .map(net.minecraft.client.gui.components.AbstractButton.class::cast).findFirst().orElseThrow(() -> new IllegalStateException("No button " + label));
                button.onPress(NativeGui.keyEvent(InputConstants.KEY_RETURN, 0, 0));
            }
            case "effect-state" -> {
                if (client.player == null) throw new IllegalStateException("Join a world first");
                var ticks = client.player.getActiveEffects().stream().map(e ->
                        e.getEffect().value().getDescriptionId() + "=" + e.getDuration()).toList();
                var alerts = com.aurora.client.hud.AlertHudState.effects().stream()
                        .map(row -> row.effectId() + "=" + row.secondsLeft()).toList();
                System.out.println("[parity-probe] effect ticks " + ticks + " alerts " + alerts);
            }
            // `server <command>`: run a server command in the disposable world (e.g. `time set noon`).
            case "server" -> {
                if (!Files.exists(root.resolve("DISPOSABLE.txt"))) throw new IllegalStateException("Disposable fixture required");
                var server = client.getSingleplayerServer();
                String command = text.substring(7);
                server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command));
            }
            // `expect-config <field> <json>`: fail unless the live AuroraConfig field equals the value.
            case "expect-config" -> {
                String[] kv = text.substring(14).split(" ", 2);
                var field = AuroraConfig.class.getField(kv[0]);
                Object want = new com.google.gson.Gson().fromJson(kv[1], field.getGenericType());
                if (!java.util.Objects.equals(want, field.get(config)))
                    throw new AssertionError(kv[0] + "=" + field.get(config) + ", expected " + want);
            }
            // `expect-screen <SimpleName|none>`: fail unless the open screen's class has that simple name.
            case "expect-screen" -> {
                var screen = NativeUi.screen(client);
                String name = screen == null ? "none" : screen.getClass().getSimpleName();
                if (!name.equals(args[1])) throw new AssertionError("screen " + name + ", expected " + args[1]);
            }
            // `remote-use <item> lost|kept`: another player swaps to the item and uses it at once. `lost` applies
            // the use flag before the held item, as servers before 26.3 send them; `kept` the other way round.
            case "remote-use" -> {
                if (client.level == null) throw new IllegalStateException("A world must be loaded");
                if (remotePlayer != null) client.level.removeEntity(remotePlayer.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                var id = java.util.UUID.nameUUIDFromBytes("aurora-parity-remote".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                remotePlayer = new net.minecraft.client.player.RemotePlayer(client.level, new com.mojang.authlib.GameProfile(id, "Remote"));
                remotePlayer.setId(-7007);
                float yaw = client.player.getYRot();
                double angle = Math.toRadians(yaw);
                remotePlayer.snapTo(client.player.getX() - Math.sin(angle) * 2.2, client.player.getY(),
                        client.player.getZ() + Math.cos(angle) * 2.2, yaw + 140, 0);
                remotePlayer.setYHeadRot(yaw + 140);
                remotePlayer.setYBodyRot(yaw + 140);
                var food = net.minecraft.core.registries.BuiltInRegistries.ITEM
                        .getValue(net.minecraft.resources.Identifier.parse(args[1])).getDefaultInstance();
                boolean lost = args[2].equals("lost");
                remotePlayer.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                        lost ? net.minecraft.world.item.Items.DIAMOND_SWORD.getDefaultInstance() : food);
                client.level.addEntity(remotePlayer);
                var field = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("DATA_LIVING_ENTITY_FLAGS");
                field.setAccessible(true);
                @SuppressWarnings("unchecked")
                var flags = (net.minecraft.network.syncher.EntityDataAccessor<Byte>) field.get(null);
                remotePlayer.getEntityData().assignValues(java.util.List.of(
                        net.minecraft.network.syncher.SynchedEntityData.DataValue.create(flags, (byte) 1)));
                remotePlayer.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, food);
            }
            // `expect-remote-use <min> <max>`: the use time renderers read for that player, in ticks.
            case "expect-remote-use" -> {
                float ticks = remotePlayer.getTicksUsingItem(0.5f);
                System.out.println("[parity-probe] remote-use ticks=" + ticks + " useItem=" + remotePlayer.getUseItem()
                        + " flag=" + remotePlayer.isUsingItem());
                if (ticks < Float.parseFloat(args[1]) || ticks > Float.parseFloat(args[2]))
                    throw new AssertionError("remote use time " + ticks);
            }
            // `look <yaw> <pitch>`: point the local player's view (degrees, vanilla convention).
            case "look" -> {
                NativeUi.setScreen(client, null);
                client.player.setYRot(Float.parseFloat(args[1]));
                client.player.setXRot(Float.parseFloat(args[2]));
                client.player.yRotO = client.player.getYRot();
                client.player.xRotO = client.player.getXRot();
            }
            // `toggle-gui`: one press of the F1 mapping, which hides or shows the HUD and hand.
            case "toggle-gui" -> net.minecraft.client.KeyMapping.click(InputConstants.getKey(client.options.keyToggleGui.saveString()));
            // `occlusion-counts`: entities and block entities skipped so far, and frames the test ran.
            case "occlusion-counts" -> Files.writeString(root.resolve("occlusion-counts.txt"),
                    com.aurora.client.performance.EntityOcclusion.bodiesSkipped + " "
                            + com.aurora.client.performance.EntityOcclusion.chestsSkipped + " "
                            + com.aurora.client.performance.EntityOcclusion.framesActive);
            // `occlusion-scene`: entities in the level, then leashed, glowing and named ones.
            case "occlusion-scene" -> {
                int entities = 0, leashed = 0, glowing = 0, named = 0;
                for (var entity : client.level.entitiesForRendering()) {
                    entities++;
                    if (entity instanceof net.minecraft.world.entity.Leashable l && l.getLeashHolder() != null) leashed++;
                    if (client.shouldEntityAppearGlowing(entity)) glowing++;
                    if (entity.hasCustomName()) named++;
                }
                Files.writeString(root.resolve("occlusion-scene.txt"), entities + " " + leashed + " " + glowing + " " + named);
            }
            // `occlusion-image <name>`: read the last frame back into <name>.png.
            case "occlusion-image" -> {
                Path out = root.resolve(args[1] + ".png");
                net.minecraft.client.Screenshot.takeScreenshot(NativeUi.mainTarget(client), image -> {
                    try (image) {
                        image.writeToFile(out);
                    } catch (java.io.IOException failure) {
                        throw new java.io.UncheckedIOException(failure);
                    }
                });
            }
            // `perspective first|back|front`: the camera type F5 cycles through.
            case "perspective" -> client.options.setCameraType(switch (args[1]) {
                case "back" -> net.minecraft.client.CameraType.THIRD_PERSON_BACK;
                case "front" -> net.minecraft.client.CameraType.THIRD_PERSON_FRONT;
                default -> net.minecraft.client.CameraType.FIRST_PERSON;
            });
            // `key-press attack|use`: one press of that key mapping, as a mouse click queues it.
            case "key-press" -> net.minecraft.client.KeyMapping.click(InputConstants.getKey(
                    (args[1].equals("use") ? client.options.keyUse : client.options.keyAttack).saveString()));
            // `slot <0-8>`: select a hotbar slot, as a number key does.
            case "slot" -> client.player.getInventory().setSelectedSlot(Integer.parseInt(args[1]));
            case "pointer" -> {
                // Parks the GUI pointer (window pixels) without moving the OS cursor: GLFW drops
                // synthetic moves at an unchanged position, so the parked value holds.
                for (String name : new String[]{"xpos", "ypos"}) {
                    var field = net.minecraft.client.MouseHandler.class.getDeclaredField(name);
                    field.setAccessible(true);
                    field.setDouble(client.mouseHandler, Double.parseDouble(args[name.equals("xpos") ? 1 : 2]));
                }
            }
            case "waypoints40" -> {
                if (client.level == null) throw new IllegalStateException("A world must be loaded");
                var feature = WaypointFeature.get();
                if (feature == null || WaypointFeature.scopeKey() == null)
                    throw new IllegalStateException("Waypoint scope is unavailable");
                if (!Files.isRegularFile(client.gameDirectory.toPath().resolve("SHAPE-BENCHMARK-DISPOSABLE.txt")))
                    throw new IllegalStateException("Shape benchmark fixture marker missing from game directory");
                if (!feature.currentWorldWaypoints().isEmpty())
                    throw new IllegalStateException("Shape benchmark requires a world with no waypoints");
                String dimension = client.level.dimension().identifier().toString();
                for (int i = 0; i < 40; i++) {
                    feature.addWaypoint(new AuroraConfig.Waypoint("Benchmark " + (i + 1),
                            i * 16, 64, 0, dimension, 0xFF4FC3F7));
                }
                if (feature.currentWorldWaypoints().size() != 40) throw new AssertionError("Expected 40 waypoints");
                NativeUi.setScreen(client, new WaypointManagerScreen(null));
            }
            case "shape-benchmark" -> {
                if (!(NativeUi.screen(client) instanceof WaypointManagerScreen)
                        || WaypointFeature.get().currentWorldWaypoints().size() != 40)
                    throw new IllegalStateException("Run waypoints40 first");
                Files.deleteIfExists(root.resolve("shape-benchmark.json"));
                ShapeBenchmark.arm(root.resolve("shape-benchmark.json"));
            }
            case "waypoints-screen" -> {
                if (client.level == null) throw new IllegalStateException("A world must be loaded");
                NativeUi.setScreen(client, new WaypointManagerScreen(null));
            }
            case "shape-cases" -> NativeUi.setScreen(client, new ShapeTestScreen());
            case "blur" -> NativeUi.setScreen(client, new com.aurora.client.ui.render.blur.BlurTestScreen());
            case "blur-radius" -> {
                config.themeOrDefault().blurRadius = Integer.parseInt(args[1]);
                ThemeManager.reload();
            }
            case "hud-failure" -> probeHudFailure = true;
            case "hud-editor" -> NativeUi.setScreen(client, new HudEditorScreen());
            case "expect-chat-row" -> {
                if (!(NativeUi.chat(client) instanceof com.aurora.client.chat.ChatSuiteAccess access)) {
                    throw new AssertionError("Chat access missing");
                }
                int y = client.getWindow().getGuiScaledHeight() - Integer.parseInt(args[1]);
                var message = access.aurora$messageAtScreenPos(5, y);
                if (access.aurora$overlapsChat(5, y, 1, 1) != (message != null)) {
                    throw new AssertionError("Chat bounds and click disagree");
                }
                if (args[2].equals("none") ? message != null
                        : message == null || !message.content().getString().contains(args[2])) {
                    throw new AssertionError("Unexpected chat row");
                }
            }
            case "profile-switch-async" -> com.aurora.client.config.profile.ProfileManager.getInstance()
                    .switchAsync(args[1], client::execute);
            case "profile-switch" -> {
                var manager = com.aurora.client.config.profile.ProfileManager.getInstance();
                if (!manager.switchTo(args[1])) throw new AssertionError("Could not switch to " + args[1]);
            }
            case "profile-packs" -> {
                var expected = args.length == 1 ? java.util.List.<String>of()
                        : java.util.List.of(text.substring("profile-packs ".length()).split("\\|"));
                if (!client.options.resourcePacks.equals(expected)) throw new AssertionError(client.options.resourcePacks);
            }
            case "profiles" -> NativeUi.setScreen(client, new ProfileManagerScreen(AuroraScreen.create()));
            case "packs" -> NativeUi.setScreen(client, com.aurora.client.screen.ResourcePackManagerScreen.open(null));
            case "pack-feed" -> NativeUi.setScreen(client, new PackFeed());
            case "pack-reply" -> ((PackFeed) NativeUi.screen(client)).reply(args[1]);
            case "profile-create" -> {
                var screen = (ProfileManagerScreen) NativeUi.screen(client);
                var begin = ProfileManagerScreen.class.getDeclaredMethod("beginCreate");
                begin.setAccessible(true);
                begin.invoke(screen);
            }
            case "profile-name" -> {
                var field = ProfileManagerScreen.class.getDeclaredField("createField");
                field.setAccessible(true);
                ((EditBox) field.get(NativeUi.screen(client))).setValue(text.substring(13));
            }
            case "hover" -> {
                float scale = client.getWindow().getGuiScale();
                var mouse = client.mouseHandler;
                var x = mouse.getClass().getDeclaredField("xpos");
                var y = mouse.getClass().getDeclaredField("ypos");
                x.setAccessible(true); y.setAccessible(true);
                x.setDouble(mouse, Double.parseDouble(args[1]) * scale);
                y.setDouble(mouse, Double.parseDouble(args[2]) * scale);
            }
            case "click" -> {
                var event = new net.minecraft.client.input.MouseButtonEvent(
                        Double.parseDouble(args[1]), Double.parseDouble(args[2]),
                        new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
                var pressed = NativeUi.screen(client);
                pressed.mouseClicked(event, false);
                // Measure closes the menu immediately. Never release into another screen.
                if (NativeUi.screen(client) == pressed) pressed.mouseReleased(event);
            }
            // `mouse-down x y` / `mouse-drag x y` / `mouse-up x y` (GUI px): one left press, drag
            // step or release through the open screen, with the GUI pointer parked there too.
            case "mouse-down", "mouse-drag", "mouse-up" -> {
                double gx = Double.parseDouble(args[1]), gy = Double.parseDouble(args[2]);
                float scale = client.getWindow().getGuiScale();
                var mouse = client.mouseHandler;
                var x = mouse.getClass().getDeclaredField("xpos");
                var y = mouse.getClass().getDeclaredField("ypos");
                x.setAccessible(true); y.setAccessible(true);
                x.setDouble(mouse, gx * scale);
                y.setDouble(mouse, gy * scale);
                var event = new net.minecraft.client.input.MouseButtonEvent(gx, gy,
                        new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
                var screen = NativeUi.screen(client);
                switch (args[0]) {
                    case "mouse-down" -> screen.mouseClicked(event, false);
                    case "mouse-drag" -> screen.mouseDragged(event, 0, 0);
                    default -> screen.mouseReleased(event);
                }
            }
            case "assert-inactivity" -> {
                if (!client.options.inactivityFpsLimit().get().getSerializedName().equals(args[1]))
                    throw new AssertionError("Inactivity FPS option was not restored");
            }
            case "stop" -> { UiCacheBenchmark.cancel(); ShapeBenchmark.cancel(); restoreFpsOptions(client); client.stop(); }
            case "background-reload" -> {
                if (!config.resourcepackBackgroundReload || NativeUi.overlay(client) != null)
                    throw new IllegalStateException("Enable Background Reloads and wait for the current overlay to close");
                var first = client.reloadResourcePacks();
                if (NativeUi.overlay(client) != null || !com.aurora.client.resourcepack.BackgroundReload.inProgress())
                    throw new AssertionError("Reload still blocks the client");
                var next = client.reloadResourcePacks();
                if (first == next || next != client.reloadResourcePacks())
                    throw new AssertionError("Repeated requests did not share one queued reload");
                java.util.concurrent.CompletableFuture.allOf(first, next).thenRun(() ->
                        System.out.println("[parity-probe] background-reload finished both reloads"));
            }
            case "panorama-view" -> {
                var id = com.aurora.client.screen.BrowserTheme.panoramaTexture(NativeUi.screen(client), null);
                if (id == null) throw new AssertionError("Aurora panorama is not displayed");
                var texture = client.getTextureManager().getTexture(id);
                Object view;
                try {
                    view = texture.getClass().getMethod("textureView").invoke(texture);
                } catch (NoSuchMethodException legacy) {
                    view = texture.getClass().getMethod("getTextureView").invoke(texture);
                }
                switch (args[1]) {
                    case "remember" -> rememberedPanorama = view;
                    case "same", "changed" -> {
                        if (rememberedPanorama == null || (rememberedPanorama == view) != args[1].equals("same"))
                            throw new AssertionError("Expected " + args[1] + " panorama view");
                    }
                    default -> throw new IllegalArgumentException(args[1]);
                }
            }
            // The reload F3+T starts; the log line marks when every listener, the Shader Loader included, has applied.
            case "reload-resources" -> client.reloadResourcePacks()
                    .thenRun(() -> System.out.println("[parity-probe] reload-resources finished"));
            case "resize" -> client.getWindow().setWindowed(Integer.parseInt(args[1]), Integer.parseInt(args[2]));
            case "move-window" -> {
                long handle = client.getWindow().handle();
                int wx = Integer.parseInt(args[1]), wy = Integer.parseInt(args[2]);
                try {
                    Class.forName("org.lwjgl.sdl.SDLVideo")
                            .getMethod("SDL_SetWindowPosition", long.class, int.class, int.class)
                            .invoke(null, handle, wx, wy);
                } catch (ClassNotFoundException glfwLine) {
                    Class.forName("org.lwjgl.glfw.GLFW")
                            .getMethod("glfwSetWindowPos", long.class, int.class, int.class)
                            .invoke(null, handle, wx, wy);
                }
            }
            // `semantic <label>`: every semantic control's pointer rect on the current screen.
            case "semantic" -> {
                if (args.length != 2 || !args[1].matches("[a-zA-Z0-9_-]+"))
                    throw new IllegalArgumentException("A safe, unique result label is required");
                var screen = NativeUi.screen(client);
                var rows = new java.util.ArrayList<java.util.Map<String, Object>>();
                for (Class<?> type = screen.getClass(); type != null; type = type.getSuperclass()) {
                    for (var field : type.getDeclaredFields()) {
                        if (!com.aurora.client.ui.interaction.SemanticControlHost.class.isAssignableFrom(field.getType())) continue;
                        field.setAccessible(true);
                        var host = (com.aurora.client.ui.interaction.SemanticControlHost) field.get(screen);
                        if (host == null) continue;
                        for (var control : host.controls()) {
                            var row = new java.util.LinkedHashMap<String, Object>();
                            row.put("name", control.getMessage().getString());
                            row.put("x", control.getX()); row.put("y", control.getY());
                            row.put("w", control.getWidth()); row.put("h", control.getHeight());
                            row.put("available", control.isAvailable());
                            rows.add(row);
                        }
                    }
                }
                var report = new java.util.LinkedHashMap<String, Object>();
                report.put("screen", screen.getClass().getName());
                report.put("controls", rows);
                UiCacheBenchmark.write(root.resolve(args[1] + ".json"), report);
            }
            // `fullscreen on|off`: borderless fullscreen on the monitor the window is on.
            case "fullscreen" -> {
                // Reflective: these Window methods exist on 26.3 only, and the probe builds per line.
                var window = client.getWindow();
                window.getClass().getMethod("setExclusiveFullscreen", boolean.class).invoke(window, false);
                window.getClass().getMethod("setFullscreen", boolean.class).invoke(window, args[1].equals("on"));
                window.getClass().getMethod("updateFullscreenIfChanged").invoke(window);
            }
            // Window geometry and where the GUI believes the pointer is, for pointer-mapping checks.
            case "window-state" -> {
                var window = client.getWindow();
                var mouse = client.mouseHandler;
                var xpos = mouse.getClass().getDeclaredField("xpos");
                var ypos = mouse.getClass().getDeclaredField("ypos");
                xpos.setAccessible(true); ypos.setAccessible(true);
                double mx = xpos.getDouble(mouse), my = ypos.getDouble(mouse);
                System.out.println("[parity-probe] window pos=" + window.getX() + "," + window.getY()
                        + " screen=" + window.getScreenWidth() + "x" + window.getScreenHeight()
                        + " framebuffer=" + window.getWidth() + "x" + window.getHeight()
                        + " gui=" + window.getGuiScaledWidth() + "x" + window.getGuiScaledHeight()
                        + " scale=" + window.getGuiScale()
                        + " pointer=" + mx + "," + my
                        + " guiPointer=" + (mx * window.getGuiScaledWidth() / window.getScreenWidth()) + ","
                        + (my * window.getGuiScaledHeight() / window.getScreenHeight()));
            }
            case "gui-scale" -> {
                client.options.guiScale().set(Integer.parseInt(args[1]));
                // This native entry point was renamed in 26.3.
                java.lang.reflect.Method resize;
                try { resize = Minecraft.class.getMethod("resizeGui"); }
                catch (NoSuchMethodException olderLine) { resize = Minecraft.class.getMethod("resizeDisplay"); }
                resize.invoke(client);
            }
            case "pause" -> NativeUi.setScreen(client, new net.minecraft.client.gui.screens.PauseScreen(true));
            // `theme-set <field> <json>` sets one ThemeDefinition field and reloads the theme.
            case "theme-set" -> {
                String[] kv = text.substring(10).split(" ", 2);
                var theme = config.themeOrDefault();
                var field = theme.getClass().getField(kv[0]);
                field.set(theme, new com.google.gson.Gson().fromJson(kv[1], field.getGenericType()));
                ThemeManager.reload();
                System.out.println("[parity-probe] theme " + kv[0] + "=" + field.get(theme));
            }
            case "font" -> {
                config.activeFont = AuroraConfig.FontType.valueOf(args[1]);
                config.textRendererMode = AuroraConfig.TextRendererMode.valueOf(args[2]);
            }
            case "info-privacy" -> {
                if (client.player == null || client.level == null || !config.streamerHideCoords
                        || !config.showFps || !config.showCoords || !config.infoShowChunkLocal
                        || !config.infoShowChunkCoords || !config.infoShowYRelSea) {
                    throw new IllegalStateException("Requires a world, FPS, four coordinate rows and Hide Coordinates");
                }
                boolean original = config.streamerModeEnabled;
                try {
                    var info = new com.aurora.client.hud.module.InfoModule();
                    int line = client.font.lineHeight + 1;
                    config.streamerModeEnabled = false;
                    int normal = info.getHeight() / line;
                    config.streamerModeEnabled = true;
                    int hidden = info.getHeight() / line;
                    config.streamerHideCoords = false;
                    int unmasked = info.getHeight() / line;
                    config.streamerHideCoords = true;
                    int masked = info.getHeight() / line;
                    System.out.println("[parity-probe] Info HUD rows " + normal + "/" + hidden + "/" + unmasked + "/" + masked);
                    if (normal - hidden != 4 || unmasked != normal || masked != hidden) {
                        throw new AssertionError("Stale Info HUD rows during privacy change");
                    }
                } finally {
                    config.streamerHideCoords = true;
                    config.streamerModeEnabled = original;
                }
            }
            case "mipmap-check" -> MipmapCheck.run(config);
            case "font-state" -> {
                var access = (com.aurora.client.mixin.MinecraftFontManagerAccessor) client;
                var fonts = (com.aurora.client.mixin.FontManagerAccessor) access.aurora$fontManager();
                long pending = fonts.aurora$fontSets().values().stream()
                        .filter(font -> font instanceof com.aurora.client.ui.util.DeferredFontSet deferred
                                && deferred.aurora$pending()).count();
                System.out.println("[parity-probe] fonts pending=" + pending);
            }
            case "font-check" -> {
                var access = (com.aurora.client.mixin.MinecraftFontManagerAccessor) client;
                var fonts = (com.aurora.client.mixin.FontManagerAccessor) access.aurora$fontManager();
                var ids = new java.util.TreeSet<>(fonts.aurora$fontSets().keySet());
                long checksum = 1;
                int count = 0;
                for (var id : ids) if (id.getNamespace().equals("aurora")) {
                    var style = net.minecraft.network.chat.Style.EMPTY.withFont(
                            new net.minecraft.network.chat.FontDescription.Resource(id));
                    for (String sample : java.util.List.of("Aurora 0123456789", "\u00c9\u03a9\u0416\u4e16\u754c", "\u00a7k")) {
                        checksum = checksum * 31 + client.font.width(Component.literal(sample).withStyle(style));
                        checksum = checksum * 31 + client.font.width(Component.literal(sample).withStyle(style.withBold(true).withItalic(true)));
                    }
                    var font = fonts.aurora$fontSets().get(id);
                    if (font instanceof com.aurora.client.ui.util.DeferredFontSet deferred && deferred.aurora$pending())
                        throw new AssertionError("Font was not initialized by text lookup: " + id);
                    count++;
                }
                System.out.println("[parity-probe] font-check faces=" + count + " widthChecksum=" + checksum);
            }
            case "font-first-use" -> {
                var style = net.minecraft.network.chat.Style.EMPTY.withFont(
                        new net.minecraft.network.chat.FontDescription.Resource(
                                net.minecraft.resources.Identifier.parse(args[1])));
                long start = System.nanoTime();
                int width = client.font.width(Component.literal("Aurora 0123456789 \u00c9\u03a9\u0416\u4e16\u754c").withStyle(style));
                System.out.println("[parity-probe] font-first-use " + args[1] + " width=" + width
                        + " us=" + (System.nanoTime() - start) / 1000);
            }
            case "font-specimen" -> NativeUi.setScreen(client, new FontSpecimenScreen());
            case "sdf-compare" -> NativeUi.setScreen(client,
                    new SdfCompareScreen(args.length > 1 ? args[1] : "1"));
            case "benchmark" -> {
                var output = root.resolve(args[1] + ".json");
                if (Files.exists(output)) throw new IllegalStateException("Benchmark result already exists");
                var previous = client.options.inactivityFpsLimit().get();
                client.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
                boolean started = com.aurora.client.diagnostics.FrameBenchmark.start(2, 8,
                        com.aurora.client.ui.util.RenderUtil::fillsSubmitted,
                        com.aurora.client.ui.render.blur.BlurPanelRenderer::capturesSubmitted, stats -> {
                            client.options.inactivityFpsLimit().set(previous);
                            try { Files.writeString(output, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(stats) + "\n"); }
                            catch (java.io.IOException failure) { throw new RuntimeException(failure); }
                            System.out.println("[parity-probe] benchmark " + args[1] + "\n"
                                    + com.aurora.client.diagnostics.DiagnosticsReport.build(stats));
                        });
                if (!started) {
                    client.options.inactivityFpsLimit().set(previous);
                    throw new IllegalStateException("Benchmark already running");
                }
            }
            case "grab" -> {
                // "grab <label>": reads the main render target (the last finished frame) back into <label>.png.
                var output = root.resolve(args[1] + ".png");
                if (Files.exists(output)) throw new IllegalStateException("Capture already exists");
                // Minecraft.getMainRenderTarget() on 26.1; GameRenderer.mainRenderTarget() from 26.2.
                var target = (com.mojang.blaze3d.pipeline.RenderTarget) (hasMethod(Minecraft.class, "getMainRenderTarget")
                        ? Minecraft.class.getMethod("getMainRenderTarget").invoke(client)
                        : client.gameRenderer.getClass().getMethod("mainRenderTarget").invoke(client.gameRenderer));
                net.minecraft.client.Screenshot.takeScreenshot(target, image -> {
                    try (image) { image.writeToFile(output); }
                    catch (java.io.IOException failure) { throw new RuntimeException(failure); }
                    System.out.println("[parity-probe] grab " + args[1]);
                });
            }
            case "zoom-key" -> {
                if (args[1].equals("native")) com.aurora.client.adapter.NativePorts.install();
                else {
                    int held = args[1].equals("down") ? com.aurora.client.util.KeyCombo.key(config.zoomKey) : -1;
                    com.aurora.client.util.AuroraKey.install(new com.aurora.client.port.InputPort() {
                        public boolean isDown(int key) { return key == held; }
                        public boolean suppressed() { return NativeUi.screen(client) != null; }
                    });
                }
            }
            case "zoom-wheel" -> com.aurora.client.feature.impl.ZoomFeature.onScroll(Double.parseDouble(args[1]));
            case "zoom-save" -> {
                client.options.save();
                System.out.println("[parity-probe] sensitivity=" + client.options.sensitivity().get());
            }
            case "zoom-turn" -> {
                if (client.getSingleplayerServer() == null || client.player == null
                        || !(client.mouseHandler instanceof com.aurora.client.mixin.MouseAccessor mouse)) {
                    throw new IllegalStateException("Requires a disposable singleplayer world and mouse access");
                }
                double expectedSetting = Double.parseDouble(args[1]);
                double divisor = Double.parseDouble(args[2]);
                double dx = mouse.aurora$getCursorDeltaX(), dy = mouse.aurora$getCursorDeltaY();
                float yaw = client.player.getYRot();
                float previousYaw = client.player.yRotO;
                try {
                    mouse.aurora$setCursorDeltaX(10);
                    mouse.aurora$setCursorDeltaY(0);
                    if (config.inputSamplingDecoupled) {
                        var turn = java.util.Arrays.stream(Minecraft.class.getDeclaredMethods())
                                .filter(m -> m.getName().contains("aurora$applyMouseDeltaPerFrame"))
                                .findFirst().orElseThrow();
                        turn.setAccessible(true);
                        var grabbed = net.minecraft.client.MouseHandler.class.getDeclaredField("mouseGrabbed");
                        grabbed.setAccessible(true);
                        boolean wasGrabbed = grabbed.getBoolean(client.mouseHandler);
                        try {
                            grabbed.setBoolean(client.mouseHandler, true);
                            turn.invoke(client, false, null);
                        } finally {
                            grabbed.setBoolean(client.mouseHandler, wasGrabbed);
                        }
                    } else {
                        var turn = net.minecraft.client.MouseHandler.class.getDeclaredMethod("turnPlayer", double.class);
                        turn.setAccessible(true);
                        turn.invoke(client.mouseHandler, 0.016);
                    }
                    double observed = Math.abs(client.player.getYRot() - yaw);
                    double s = expectedSetting / divisor * 0.6F + 0.2F;
                    double expected = 10 * s * s * s * 8 * 0.15;
                    double actual = client.options.sensitivity().get();
                    System.out.println("[parity-probe] sensitivity=" + actual + " turn=" + observed + " expected=" + expected);
                    if (Math.abs(observed - expected) > 0.001 || Math.abs(actual - expectedSetting) > 0.00001) {
                        throw new AssertionError("Zoom sensitivity or mouse turn differed");
                    }
                } finally {
                    client.player.setYRot(yaw);
                    client.player.yRotO = previousYaw;
                    mouse.aurora$setCursorDeltaX(dx);
                    mouse.aurora$setCursorDeltaY(dy);
                }
            }
            case "flat-faces-mode" -> Counters.FLAT_FACES_MODE = Integer.parseInt(args[1]);
            case "option" -> {
                // "option <name> <json>": sets one vanilla option in memory, e.g. "option glintSpeed 0.5"; not saved.
                @SuppressWarnings("unchecked")
                var option = (net.minecraft.client.OptionInstance<Object>) net.minecraft.client.Options.class
                        .getMethod(args[1]).invoke(client.options);
                option.set(new com.google.gson.Gson().fromJson(args[2], option.get().getClass()));
                System.out.println("[parity-probe] option " + args[1] + "=" + option.get());
            }
            case "detail" -> {
                FeatureRegistry.modules();
                var feature = FeatureRegistry.all().stream().filter(f -> f.id.equals(args[1])).findFirst().orElseThrow();
                NativeUi.setScreen(client, FeatureDetailScreen.destination(AuroraScreen.create(), feature));
            }
            // `detail-reveal <setting label>`: scroll the open feature page to that setting, as a search result does.
            case "detail-reveal" -> {
                var reveal = FeatureDetailScreen.class.getDeclaredMethod("revealMatch", String.class, String.class);
                reveal.setAccessible(true);
                reveal.invoke(NativeUi.screen(client), text.substring(14), null);
            }
            case "search" -> {
                // Setting the query can replace the screen's result widgets synchronously.
                for (var child : java.util.List.copyOf(NativeUi.screen(client).children())) if (child instanceof EditBox box) {
                    NativeUi.screen(client).setFocused(box); box.setFocused(true); box.setValue(text.substring(7));
                }
            }
            case "escape" -> NativeUi.screen(client).keyPressed(NativeGui.keyEvent(InputConstants.KEY_ESCAPE, 0, 0));
            // `config <field> <json>` sets one AuroraConfig field in memory (disposable fixtures only).
            case "config" -> {
                String[] kv = text.substring(7).split(" ", 2);
                var field = AuroraConfig.class.getField(kv[0]);
                field.set(config, new com.google.gson.Gson().fromJson(kv[1], field.getGenericType()));
                System.out.println("[parity-probe] config " + kv[0] + "=" + field.get(config));
            }
            // `hold <forward|left|back|right|jump|attack|use> <on|off>` holds a vanilla key mapping down.
            case "hold" -> {
                String[] kv = text.substring(5).split(" ");
                var options = client.options;
                var mapping = switch (kv[0]) {
                    case "forward" -> options.keyUp; case "left" -> options.keyLeft;
                    case "back" -> options.keyDown; case "right" -> options.keyRight;
                    case "jump" -> options.keyJump; case "attack" -> options.keyAttack;
                    case "use" -> options.keyUse; case "sneak" -> options.keyShift;
                    case "sprint" -> options.keySprint;
                    default -> throw new IllegalArgumentException("Unknown key " + kv[0]);
                };
                mapping.setDown(kv[1].equals("on"));
            }
            // A controlled physical input for Aurora's edge detectors in the disposable client.
            case "probe-key" -> {
                if (args[1].equals("native")) com.aurora.client.adapter.NativePorts.install();
                else {
                    int held = Integer.parseInt(args[1]);
                    com.aurora.client.util.AuroraKey.install(new com.aurora.client.port.InputPort() {
                        public boolean isDown(int key) { return key == held; }
                        public boolean suppressed() { return NativeUi.screen(client) != null; }
                    });
                }
            }
            case "movement-mode" -> {
                boolean toggle = args[2].equals("toggle");
                switch (args[1]) {
                    case "sprint" -> client.options.toggleSprint().set(toggle);
                    case "sneak" -> client.options.toggleCrouch().set(toggle);
                    default -> throw new IllegalArgumentException("Unknown key " + args[1]);
                }
            }
            case "movement-state" -> movementTicks = Integer.parseInt(args[1]);
            case "expect-down" -> {
                boolean want = args[2].equals("on");
                boolean down = switch (args[1]) {
                    case "sprint" -> client.options.keySprint.isDown();
                    case "sneak" -> client.options.keyShift.isDown();
                    default -> throw new IllegalArgumentException("Unknown key " + args[1]);
                };
                System.out.println("[parity-probe] expect-down " + args[1] + "=" + down + " player-sprinting="
                        + (client.player != null && client.player.isSprinting()));
                if (down != want) throw new AssertionError(args[1] + " down=" + down + ", expected " + want);
            }
            // `open-world <folder>`: join a saved singleplayer world, as the world list's Play button does.
            case "open-world" -> client.createWorldOpenFlows().openWorld(text.substring(11), () -> {});
            // Text-field editing through the screen's own handlers (the mixin's hooks included):
            // `type <text>` sends each code point as a character, `key <name> [ctrl] [shift]` one key.
            case "type" -> text.substring(5).codePoints().forEach(cp ->
                    NativeUi.screen(client).charTyped(new net.minecraft.client.input.CharacterEvent(cp)));
            case "key" -> {
                String[] parts = text.substring(4).split(" ");
                int mods = 0;
                for (int i = 1; i < parts.length; i++) mods |= modifierBit(parts[i]);
                // Native key and SDL keycode: 26.3 EditBox switches on the keycode (shortcutKey),
                // 26.1/26.2 on the GLFW key (where the second slot is an ignored scancode).
                var key = switch (parts[0]) {
                    case "r" -> new int[]{InputConstants.KEY_R, 'r'};
                    case "d" -> new int[]{InputConstants.KEY_D, 'd'};
                    case "z" -> new int[]{InputConstants.KEY_Z, 'z'};
                    case "y" -> new int[]{InputConstants.KEY_Y, 'y'};
                    case "a" -> new int[]{InputConstants.KEY_A, 'a'};
                    case "f" -> new int[]{InputConstants.KEY_F, 'f'};
                    case "g" -> new int[]{InputConstants.KEY_G, 'g'};
                    case "s" -> new int[]{InputConstants.KEY_S, 's'};
                    case "left" -> new int[]{InputConstants.KEY_LEFT, 0x40000050};
                    case "right" -> new int[]{InputConstants.KEY_RIGHT, 0x4000004F};
                    case "up" -> new int[]{InputConstants.KEY_UP, 0x40000052};
                    case "down" -> new int[]{InputConstants.KEY_DOWN, 0x40000051};
                    case "pageup" -> new int[]{InputConstants.KEY_PAGEUP, 0x4000004B};
                    case "pagedown" -> new int[]{InputConstants.KEY_PAGEDOWN, 0x4000004E};
                    case "home" -> new int[]{InputConstants.KEY_HOME, 0x4000004A};
                    case "end" -> new int[]{InputConstants.KEY_END, 0x4000004D};
                    case "backspace" -> new int[]{InputConstants.KEY_BACKSPACE, 8};
                    case "enter" -> new int[]{InputConstants.KEY_RETURN, 13};
                    default -> throw new IllegalArgumentException("Unknown key " + parts[0]);
                };
                // Direct screen dispatch bypasses the input mode change normally made by KeyboardHandler.
                switch (parts[0]) {
                    case "left", "right", "up", "down" -> client.setLastInputType(net.minecraft.client.InputType.KEYBOARD_ARROW);
                }
                NativeUi.screen(client).keyPressed(NativeGui.keyEvent(key[0], key[1], mods));
            }
            case "expect-field" -> {
                if (!(NativeUi.screen(client).getFocused() instanceof EditBox box)) throw new AssertionError("No focused text field");
                String[] expected = new com.google.gson.Gson().fromJson(args[2], String[].class);
                if (expected.length != 2 || !box.getValue().equals(expected[0])
                        || box.getCursorPosition() != Integer.parseInt(args[1]) || !box.getHighlighted().equals(expected[1])) {
                    throw new AssertionError("Focused field value, caret or selection differs");
                }
            }
            case "field-state" -> {
                if (!(NativeUi.screen(client).getFocused() instanceof EditBox box)) throw new AssertionError("No focused text field");
                System.out.println("[parity-probe] field value=\"" + box.getValue() + "\" cursor=" + box.getCursorPosition()
                        + " selected=\"" + box.getHighlighted() + "\"");
            }
            case "capture" -> {
                var row = new KeybindSetting("Zoom", () -> config.zoomKey, key -> config.zoomKey = key);
                row.interactionControl().action().activate(SemanticFeedback.NONE, null);
                if (!row.onKeyPress(InputConstants.KEY_F7, 0)) throw new AssertionError("Key capture declined");
                if (config.zoomKey != NativeKeyboard.toStored(InputConstants.KEY_F7)) throw new AssertionError("Non-portable capture");
                AuroraConfig.save();
            }
            case "binding-defaults" -> {
                var defaults = com.aurora.client.config.AuroraConfig.defaults();
                var expected = new java.util.HashMap<String, Integer>();
                for (var binding : com.aurora.client.config.KeybindCatalog.ALL)
                    expected.put(binding.translationKey(), binding.read().applyAsInt(defaults));
                com.aurora.client.util.AuroraKeybinds.forEach((mapping, live) -> {
                    Integer factory = expected.remove(mapping.getName());
                    int reset = com.aurora.client.util.VanillaKeyCombos.storedKey(mapping.getDefaultKey());
                    if (factory == null || reset != factory)
                        throw new AssertionError(mapping.getName() + " resets to " + reset + ", expected " + factory);
                    if (mapping.isDefault() != (live == factory))
                        throw new AssertionError(mapping.getName() + " incorrect Reset availability for " + live);
                });
                if (!expected.isEmpty()) throw new AssertionError("Unregistered mappings " + expected.keySet());
            }
            case "bindings" -> {
                boolean found = false;
                for (var mapping : client.options.keyMappings) if (mapping.getName().equals("key.aurora.zoom")) {
                    found = true;
                    var bound = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(mapping);
                    if (NativeKeyboard.toStored(bound.getValue()) != config.zoomKey) throw new AssertionError("Vanilla/config binding drift");
                    if (NativeKeyboard.toStored(mapping.getDefaultKey().getValue()) != com.aurora.client.config.KeybindMigrator.fromGlfw(67))
                        throw new AssertionError("Vanilla reset uses the wrong native key");
                    System.out.println("[parity-probe] zoom=" + config.zoomKey + ", vanilla=" + bound.getName());
                }
                if (!found) throw new AssertionError("Missing vanilla zoom binding");
            }
            case "persisted" -> {
                if (config.zoomKey != NativeKeyboard.toStored(InputConstants.KEY_F7))
                    throw new AssertionError("Captured binding did not survive restart");
            }
            case "keycaps" -> {
                var method = com.aurora.client.hud.module.KeystrokesModule.class.getDeclaredMethod("rawKeyName", int.class);
                method.setAccessible(true);
                int stored = NativeKeyboard.toStored(InputConstants.KEY_F7);
                if (!"F7".equals(method.invoke(null, stored))) throw new AssertionError("Extra-key label is not F7");
                config.keystrokesExtraKeys = new java.util.ArrayList<>(java.util.List.of(stored));
            }
            // `hitreg-state none|held` asserts whether Better Hitreg's static fight target is set.
            case "hitreg-state" -> {
                var target = com.aurora.client.hitreg.Hitreg.target;
                System.out.println("[parity-probe] hitreg target=" + (target == null ? "none" : target.getType().getDescription().getString())
                        + " withinFight=" + com.aurora.client.hitreg.Hitreg.withinFight);
                if (args.length > 1 && args[1].equals("none") != (target == null))
                    throw new AssertionError("Expected hitreg target " + args[1] + ", found " + target);
            }
            case "menu" -> client.disconnect(new AuroraTitleScreen(), false);
            case "settings-page" -> {
                // Opens the Settings tab on the named page, as a search result does.
                int page = -1;
                var pages = FeatureRegistry.settingsPages();
                for (int i = 0; i < pages.size(); i++) if (pages.get(i).label().equals(text.substring(14))) page = i;
                if (page < 0) throw new IllegalArgumentException(text);
                NativeUi.setScreen(client, AuroraScreen.settings(page));
            }
            case "settings-reveal" -> {
                var feature = FeatureRegistry.settings().stream().filter(f -> f.id.equals(args[1])).findFirst().orElseThrow();
                NativeUi.setScreen(client, FeatureDetailScreen.destination(null, feature));
            }
            case "perf-loading" -> {
                // ADR 0009 loading switches, checked on the live classes.
                var tracker = new net.minecraft.client.multiplayer.LevelLoadTracker(500L);
                var delay = net.minecraft.client.multiplayer.LevelLoadTracker.class.getDeclaredField("closeDelayMs");
                delay.setAccessible(true);
                long closeDelay = delay.getLong(tracker);
                if ((closeDelay == 0L) != config.perfSkipLevelLoadDelay) throw new AssertionError("closeDelayMs=" + closeDelay);
                if (!(client instanceof com.aurora.client.mixin.MinecraftProfileAccessor a) || !a.aurora$profileFuture().isDone())
                    throw new AssertionError("profile accessor missing or profile still pending");
                System.out.println("[parity-probe] perf-loading closeDelayMs=" + closeDelay);
            }
            case "unlocked" -> {
                client.options.framerateLimit().set(260);
                client.options.enableVsync().set(false);
            }
            case "f3" -> client.debugEntries.setOverlayVisible(Boolean.parseBoolean(args[1]));
            case "fps" -> {
                // "fps <seconds> <label>": skips the first second, then reads once a second.
                restoreFpsOptions(client);
                fpsPreviousInactivity = client.options.inactivityFpsLimit().get();
                client.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
                fpsReadings.clear();
                fpsNextReading = System.nanoTime() + 2_000_000_000L;
                fpsUntil = fpsNextReading + Long.parseLong(args[1]) * 1_000_000_000L;
                fpsLabel = args[2];
            }
            case "animated-inventory" -> {
                // Items whose models use animated sprites, in every inventory slot.
                var items = java.util.List.of(net.minecraft.world.item.Items.MAGMA_BLOCK, net.minecraft.world.item.Items.SEA_LANTERN,
                        net.minecraft.world.item.Items.PRISMARINE, net.minecraft.world.item.Items.COMMAND_BLOCK,
                        net.minecraft.world.item.Items.CHAIN_COMMAND_BLOCK, net.minecraft.world.item.Items.REPEATING_COMMAND_BLOCK,
                        net.minecraft.world.item.Items.STONECUTTER, net.minecraft.world.item.Items.SCULK,
                        net.minecraft.world.item.Items.SCULK_CATALYST, net.minecraft.world.item.Items.SCULK_SENSOR,
                        net.minecraft.world.item.Items.LANTERN, net.minecraft.world.item.Items.SOUL_LANTERN);
                var server = client.getSingleplayerServer();
                var id = client.player.getUUID();
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(id);
                    // Survival shows all 36 slots; creative opens on a tab of static blocks.
                    player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                    for (int i = 0; i < 36; i++) player.getInventory().setItem(i, new net.minecraft.world.item.ItemStack(items.get(i % items.size())));
                });
                Thread.sleep(1000);
                NativeUi.setScreen(client, new net.minecraft.client.gui.screens.inventory.InventoryScreen(client.player));
            }
            case "stress" -> {
                // "stress <chests> <mobs>": a storage room of closed chests above the
                // player and resting mobs around them, for measuring per-tick costs.
                int chests = Integer.parseInt(args[1]);
                int mobs = Integer.parseInt(args[2]);
                var server = client.getSingleplayerServer();
                var id = client.player.getUUID();
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(id);
                    var level = player.level();
                    var base = player.blockPosition().above(4);
                    for (int i = 0; i < chests; i++) {
                        var pos = base.offset((i % 32) - 16, i / 1024, ((i / 32) % 32) - 16);
                        level.setBlock(pos, net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState(), 2);
                    }
                    // Looked up by id: the type constants moved to EntityTypes in 26.3.
                    var pigType = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                            .getOptional(net.minecraft.resources.Identifier.withDefaultNamespace("pig")).orElseThrow();
                    for (int i = 0; i < mobs; i++) {
                        var pig = (net.minecraft.world.entity.Mob) pigType.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                        pig.setNoAi(true);
                        pig.setPos(player.getX() + (i % 20) - 10, player.getY(), player.getZ() + (i / 20) - 10);
                        level.addFreshEntity(pig);
                    }
                });
            }
            case "count" -> {
                // "count <seconds> <label>": work counters over a window.
                Counters.LISTENER_UPDATES.set(0);
                Counters.TEXT_EFFECTS.set(0);
                Counters.ATLAS_DRAWS.set(0);
                Counters.ATLAS_NANOS.set(0);
                Counters.ATLAS_QUADS.set(0);
                Counters.ATLAS_QUADS_SKIPPED.set(0);
                countSteps = com.aurora.client.util.SpriteAnimationClock.ticks();
                countStart = System.nanoTime();
                countUntil = countStart + Long.parseLong(args[1]) * 1_000_000_000L;
                countLabel = args[2];
            }
            case "underline" -> {
                config.textUnderline = Boolean.parseBoolean(args[1]);
            }
            case "sprite-mips" -> {
                // CPU bytes held in sprite mip levels above 0, over every loaded atlas.
                long bytes = 0, sprites = 0;
                var byPath = net.minecraft.client.renderer.texture.TextureManager.class.getDeclaredField("byPath");
                byPath.setAccessible(true);
                var mipsField = net.minecraft.client.renderer.texture.SpriteContents.class.getDeclaredField("byMipLevel");
                mipsField.setAccessible(true);
                var spritesField = net.minecraft.client.renderer.texture.TextureAtlas.class.getDeclaredField("sprites");
                spritesField.setAccessible(true);
                for (Object texture : ((java.util.Map<?, ?>) byPath.get(client.getTextureManager())).values()) {
                    if (!(texture instanceof net.minecraft.client.renderer.texture.TextureAtlas atlas)) continue;
                    for (var sprite : (java.util.List<net.minecraft.client.renderer.texture.TextureAtlasSprite>) spritesField.get(atlas)) {
                        var levels = (com.mojang.blaze3d.platform.NativeImage[]) mipsField.get(sprite.contents());
                        sprites++;
                        for (int i = 1; i < levels.length; i++) bytes += (long) levels[i].getWidth() * levels[i].getHeight() * 4;
                    }
                }
                System.out.println("[parity-probe] sprite-mips " + sprites + " sprites hold " + bytes / 1024 + " KiB above level 0");
            }
            case "minimap" -> {
                // "minimap <on|off>": the minimap HUD, rotating with the player so turning repaints it.
                config.minimapEnabled = args[1].equals("on");
                config.minimapRotateWithPlayer = true;
                // The world map engine captures terrain only while enabled; both maps ship off.
                config.worldMapEnabled = true;
            }
            case "spin" -> spinPerTick = Float.parseFloat(args[1]);
            case "particles" -> particlesPerTick = Integer.parseInt(args[1]);
            case "teleport" -> {
                // "teleport <blocks>": moves the player along x on the server, to load fresh chunks.
                var server = client.getSingleplayerServer();
                var id = client.player.getUUID();
                double dx = Double.parseDouble(args[1]);
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(id);
                    player.teleportTo(player.getX() + dx, player.getY() + 40, player.getZ());
                });
            }
            case "cfg" -> AuroraConfig.class.getField(args[1]).setBoolean(config, Boolean.parseBoolean(args[2]));
            case "factory" -> {
                var defaults = new AuroraConfig();
                for (var field : AuroraConfig.class.getFields()) {
                    int flags = field.getModifiers();
                    if (!java.lang.reflect.Modifier.isStatic(flags) && !java.lang.reflect.Modifier.isFinal(flags))
                        field.set(config, field.get(defaults));
                }
                ThemeManager.reload();
            }
            case "screen" -> {
                var screen = NativeUi.screen(client);
                System.out.println("[parity-probe] screen " + screen + (screen == null ? "" :
                        " gui=" + screen.width + "x" + screen.height
                        + " scale=" + client.getWindow().getGuiScale() + " focused=" + screen.getFocused()));
            }
            case "world-map" -> {
                config.worldMapEnabled = true;
                NativeUi.setScreen(client, new com.aurora.client.worldmap.screen.WorldMapScreen());
            }
            case "reload" -> {
                reloadStarted = System.nanoTime();
                client.reloadResourcePacks();
            }
            case "chat-churn" -> {
                if (!Files.exists(root.resolve("DISPOSABLE.txt"))) throw new IllegalStateException("Disposable fixture required");
                var chat = NativeUi.chat(client);
                if (!(chat instanceof com.aurora.client.chat.ChatSuiteAccess access)
                        || !config.chatEnabled || config.chatHistoryLimit != 100 || !config.chatCompactDuplicates
                        || config.chatCompactWindow < 3 || config.chatPerServerHistory) {
                    throw new IllegalStateException("Use Chat Suite, 100 messages, duplicate window >= 3 and no saved history");
                }
                chat.clearMessages(false);
                for (int i = 0; i < 255; i++) chat.addClientSystemMessage(Component.literal("History " + i));
                chat.addClientSystemMessage(Component.literal("Repeat"));
                chat.addClientSystemMessage(Component.literal("Repeat"));
                chat.addClientSystemMessage(Component.literal("Between A"));
                chat.addClientSystemMessage(Component.literal("Between B"));
                chat.addClientSystemMessage(Component.literal("Repeat"));
                var latest = access.aurora$messageAtScreenPos(5, client.getWindow().getGuiScaledHeight() - 41);
                var meta = com.aurora.client.chat.ChatSuite.meta(latest);
                if (meta == null || meta.repeatCount() != 3 || access.aurora$totalMessageCount() != 100
                        || !"Repeat".equals(com.aurora.client.chat.ChatSuite.copyText(latest))) {
                    throw new AssertionError("Expected 100 retained messages and Repeat [x3], got " + meta);
                }
            }
            // `chat-open`: the chat screen over recent lines (add lines with `server tellraw @a ...`).
            case "chat-open" -> NativeUi.setScreen(client, new net.minecraft.client.gui.screens.ChatScreen("", false));
            case "expect-chat" -> {
                var chat = NativeUi.chat(client);
                var field = net.minecraft.client.gui.components.ChatComponent.class.getDeclaredField("trimmedMessages");
                field.setAccessible(true);
                var lines = (java.util.List<?>) field.get(chat);
                if (lines.isEmpty()) throw new IllegalStateException("No displayed chat lines");
                var line = (net.minecraft.client.multiplayer.chat.GuiMessage.Line) lines.getFirst();
                StringBuilder shown = new StringBuilder();
                line.content().accept((index, style, codepoint) -> {
                    shown.appendCodePoint(codepoint);
                    return true;
                });
                String copied = com.aurora.client.chat.ChatSuite.copyText(line.parent());
                String expected = args[1].equals("@self") ? client.getUser().getName() : text.substring(12);
                if (!shown.toString().contains(expected) || !copied.contains(expected)) {
                    throw new IllegalStateException("Latest rendered chat line or copy text did not match");
                }
            }
            case "multiplayer" -> NativeUi.setScreen(client,
                    new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(NativeUi.screen(client)));
            case "profile-options" -> NativeUi.setScreen(client, new ProfileOptionsScreen(AuroraScreen.create(), args[1]));
            case "profile-hotkey" -> {
                var mgr = com.aurora.client.config.profile.ProfileManager.getInstance();
                if (!mgr.listProfileNames().contains(args[1])) mgr.create(args[1]);
                mgr.setHotkey(args[1], Integer.parseInt(args[2]));
                System.out.println("[parity-probe] profile-hotkey " + args[1] + "=" + args[2]);
            }
            case "controls" -> {
                var kbs = new net.minecraft.client.gui.screens.options.controls.KeyBindsScreen(AuroraScreen.create(), client.options);
                NativeUi.setScreen(client, kbs);
                for (var mapping : client.options.keyMappings) {
                    if (mapping.getName().equals("key.aurora.zoom") || mapping.getName().equals("key.saveToolbarActivator")
                            || mapping.getName().equals("key.sprint") || mapping.getName().equals("key.aurora.toggle_sprint")) {
                        var extra = com.aurora.client.util.KeybindConflictLookup.extraVanillaControlsConflicts(mapping);
                        System.out.println("[parity-probe] controls " + mapping.getName()
                                + " key=" + mapping.getTranslatedKeyMessage().getString()
                                + " default=" + mapping.isDefault() + " extra=" + extra);
                    }
                }
            }
            case "hud-drag" -> {
                String[] parts = text.split(" ");
                var screen = NativeUi.screen(client);
                if (!(screen instanceof HudEditorScreen)) throw new IllegalStateException("Open the HUD Editor first");
                var button = new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT,
                        parts.length > 5 ? modifierBit(parts[5]) : 0);
                screen.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(
                        Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), button), false);
                screen.mouseReleased(new net.minecraft.client.input.MouseButtonEvent(
                        Integer.parseInt(parts[3]), Integer.parseInt(parts[4]), button));
            }
            case "hud-bounds" -> {
                String[] parts = text.split(" ");
                var mod = com.aurora.client.AuroraClient.modules().get(parts[1]);
                var screen = NativeUi.screen(client);
                int width = mod.getScaledWidth(), height = mod.getScaledHeight();
                int x = mod.screenX(screen.width, width), y = mod.screenY(screen.height, height);
                System.out.println("[parity-probe] hud-bounds " + mod.id() + " " + x + " " + y
                        + " size " + width + " " + height + " scale " + mod.scale + " enabled " + mod.enabled);
                if (parts.length > 3 && (x != Integer.parseInt(parts[2]) || y != Integer.parseInt(parts[3]))) {
                    throw new AssertionError(mod.id() + " at " + x + ", " + y);
                }
                if (parts.length > 4 && Math.abs(mod.scale - Float.parseFloat(parts[4])) > 0.001f) {
                    throw new AssertionError(mod.id() + " scale " + mod.scale);
                }
            }
            case "vhud-layout" -> {
                String[] parts = text.split(" ");
                var mod = com.aurora.client.AuroraClient.modules().get(parts[1]);
                if (mod == null) throw new IllegalArgumentException("Unknown module " + parts[1]);
                mod.anchor = com.aurora.client.hud.HudAnchor.valueOf(parts[2]);
                mod.offsetX = Integer.parseInt(parts[3]);
                mod.offsetY = Integer.parseInt(parts[4]);
                mod.scale = Float.parseFloat(parts[5]);
                if (parts.length > 6) mod.enabled = Boolean.parseBoolean(parts[6]);
            }
            case "vhud-toast" -> {
                var mgr = (net.minecraft.client.gui.components.toasts.ToastManager) (hasMethod(Minecraft.class, "getToastManager")
                        ? Minecraft.class.getMethod("getToastManager").invoke(client)
                        : client.gui.getClass().getMethod("toastManager").invoke(client.gui));
                mgr.addToast(new net.minecraft.client.gui.components.toasts.SystemToast(
                        net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.NARRATOR_TOGGLE,
                        Component.literal("Aurora Toast Test"),
                        Component.literal("Moved & scaled toast")));
            }
            // `inventory`: the survival inventory screen; `hover-slot <n>` parks the pointer on inventory slot n.
            case "inventory" -> NativeUi.setScreen(client,
                    new net.minecraft.client.gui.screens.inventory.InventoryScreen(client.player));
            case "hover-slot" -> {
                var screen = (net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) NativeUi.screen(client);
                var type = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class;
                var left = type.getDeclaredField("leftPos");
                var top = type.getDeclaredField("topPos");
                left.setAccessible(true); top.setAccessible(true);
                int index = Integer.parseInt(args[1]);
                var slot = screen.getMenu().slots.stream()
                        .filter(s -> s.container == client.player.getInventory() && s.getContainerSlot() == index)
                        .findFirst().orElseThrow();
                float scale = client.getWindow().getGuiScale();
                var mouse = client.mouseHandler;
                var x = mouse.getClass().getDeclaredField("xpos");
                var y = mouse.getClass().getDeclaredField("ypos");
                x.setAccessible(true); y.setAccessible(true);
                x.setDouble(mouse, (left.getInt(screen) + slot.x + 8) * scale);
                y.setDouble(mouse, (top.getInt(screen) + slot.y + 8) * scale);
            }
            case "stress-all" -> StressSuite.start(root, client);
            default -> throw new IllegalArgumentException(text);
        }
        System.out.println("[parity-probe] " + text);
    }

    private void restoreFpsOptions(Minecraft client) {
        if (fpsPreviousInactivity == null) return;
        client.options.inactivityFpsLimit().set(fpsPreviousInactivity);
        fpsPreviousInactivity = null;
    }
}
