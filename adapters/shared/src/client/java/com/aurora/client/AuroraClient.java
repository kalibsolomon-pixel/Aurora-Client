package com.aurora.client;

import com.aurora.client.hud.BlockOverlayRenderer;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.feature.FeatureManager;
import com.aurora.client.diagnostics.Timed;
import com.aurora.client.hud.HudRenderer;
import com.aurora.client.hud.module.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import com.aurora.client.hud.HitboxRenderer;

public class AuroraClient implements ClientModInitializer {
    public static final String MOD_ID = "aurora";
    public static final Logger LOGGER = LoggerFactory.getLogger("Aurora");

    private static FeatureManager featureManager;
    private static HudRenderer hudRenderer;
    private static HudModuleManager moduleManager;
    private static boolean lastLocalTimeEnabled;
    private static int lastLocalTimeTicks = Integer.MIN_VALUE;

    @Override
    public void onInitializeClient() {
        com.aurora.client.adapter.NativePorts.install();
        LOGGER.info("Initializing Aurora Client...");
        com.aurora.client.config.ConfigDirectory.set(
                net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());

        com.aurora.client.launcher.LauncherActivityIntegration.initialize();

        AuroraConfig.load();
        com.aurora.client.config.EffectExpiryMigrator.runOnce();
        com.aurora.client.health.CrashQuarantine.load();
        com.aurora.client.health.FeatureHealth.enforce(AuroraConfig.get());

        // Load + apply the active profile (or create the default one on first
        // run). MUST happen after AuroraConfig.load() (reads activeProfile)
        // and before keybind registration so the keybind getters see the
        // profile's values.
        ProfileManager.getInstance().load();

        // One-time migration of the vendored BetterHitreg config
        // (config/hitreg.properties) into AuroraConfig. It runs HERE, after
        // the active profile is applied, rather than inside
        // AuroraConfig.load(): applyProfile resets every profile-scoped
        // field to its default before overlaying the profile, which would
        // silently wipe values migrated any earlier. Never throws; guarded
        // by cfg.migratedHitregProperties so it fires exactly once.
        com.aurora.client.hitreg.settings.HitregMigrator.runOnce();

        dev.phenomena.PhenomenaClient.initialize();

        com.aurora.client.util.AuroraKeybinds.registerAll();
        com.aurora.client.chat.ChatSuite.registerLifecycle();
        if (AuroraConfig.get().startupChime) {
            net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                    Timed.endTick(new com.aurora.client.ui.interaction.StartupChime()::tick));
        }
        // Profiles carry the game's own bindings too ("Separate controls"). Installed
        // after the boot-time profile load, so starting the game never rewrites them.
        ProfileManager.getInstance().setControlsBridge(new com.aurora.client.util.VanillaControlsBridge());
        ProfileManager.getInstance().setRenameCompletionExecutor(task -> {
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
            if (client != null) client.execute(task);
            else task.run();
        });
        com.aurora.client.config.profile.ServerProfileSwitcher.register();
        com.aurora.client.resourcepack.BackgroundReload.register();
        com.aurora.client.resourcepack.ProfilePacks.register();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents.CHUNK_LOAD.register(
                (level, chunk) -> com.aurora.client.diagnostics.HardwareMonitor.chunkLoaded());
        com.aurora.client.screen.AuroraScreen.registerSearch();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                Timed.endTick(com.aurora.client.modrinth.PackUpdater::tick));
        com.aurora.client.ui.component.RecoveryToastOverlay.register();
        com.aurora.client.ui.component.CrashNoticeOverlay.register();

        // Better Hitreg (Jass's BetterHitreg, integrated; only the custom
        // client-side hitreg remains): sets Hitreg.client first, then
        // registers its tick hook. Needs the config + active profile loaded
        // (its settings layer reads AuroraConfig).
        com.aurora.client.hitreg.BetterHitreg.initialize();
        // Entity occlusion must see every entity and chunk load from the start.
        com.aurora.client.performance.EntityOcclusion.initialize();

        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            com.aurora.client.diagnostics.HardwareMonitor.shutdown();
            com.aurora.client.screen.BrowserTheme.closeScene();
            com.aurora.client.media.MediaPlayback.shutdown();
            com.aurora.client.memory.MemoryExport.shutdown(client);
            com.aurora.client.memory.MemoryRecording.shutdown();
            com.aurora.client.memory.MemoryStorage.closeIndex();
            com.aurora.client.hud.WorldGeometryBuffers.shutdown();
            com.aurora.client.ui.render.blur.BlurPanelRenderer.shutdown();
            com.aurora.client.render.WorldPostEffectRenderer.shutdown();
        });


        featureManager = new FeatureManager();
        featureManager.registerAll();

        // Fail-soft mixins (ADR 0004). Once startup is over, settle which
        // Aurora mixins applied; from then on hold the switches of any
        // feature whose mixin is not working at off. With every mixin
        // healthy the per-tick call is a single comparison.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            com.aurora.client.diagnostics.HardwareMonitor.recover(client);
            com.aurora.client.health.MixinAudit.run(AuroraClient.class.getClassLoader());
            com.aurora.client.health.FeatureHealth.enforce(AuroraConfig.get());
            com.aurora.client.screen.FeatureRegistry.prepareMenus();
        });
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.START_CLIENT_TICK.register(Timed.startTick(
                client -> com.aurora.client.health.FeatureHealth.enforce(AuroraConfig.get())));

        // Diagnostics report (ADR 0004): remember recent Aurora warnings, and
        // let a benchmark that saw no frames still finish.
        com.aurora.client.diagnostics.RecentErrors.install();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(
                com.aurora.client.diagnostics.DiagnosticsReport::tick));

        moduleManager = new HudModuleManager();
        moduleManager.register(new InfoModule());
        moduleManager.register(new InfoModule(InfoModule.Panel.PERFORMANCE));
        moduleManager.register(new InfoModule(InfoModule.Panel.POSITION));
        moduleManager.register(new InfoModule(InfoModule.Panel.WORLD));
        moduleManager.register(new CpsModule());
        moduleManager.register(new ArmorModule());
        moduleManager.register(new InventoryModule());
        moduleManager.register(new ReachModule());
        moduleManager.register(new ToggleSprintSneakModule());
        // Two independent single-row modules (sprint / sneak) used only
        // when the Toggle Sprint/Sneak HUD is in INDIVIDUAL display mode.
        // They stay dormant (invisible) until that mode is selected.
        moduleManager.register(new ToggleIndividualModule(ToggleIndividualModule.Kind.SPRINT));
        moduleManager.register(new ToggleIndividualModule(ToggleIndividualModule.Kind.SNEAK));
        moduleManager.register(new PotionModule());
        moduleManager.register(new ArmorAlertHudModule());
        moduleManager.register(new EffectExpiryHudModule());
        moduleManager.register(new PingModule());
        moduleManager.register(new com.aurora.client.hud.module.HealthHudModule());
        moduleManager.register(new com.aurora.client.hud.module.TotemPopModule());
        moduleManager.register(new KeystrokesModule());
        moduleManager.register(new MinimapModule());
        // Scoreboard HUD: replaces vanilla's sidebar via ScoreboardSidebarMixin.
        moduleManager.register(new com.aurora.client.hud.module.ScoreboardModule());
        com.aurora.client.hud.module.VanillaHudModule.registerAll(moduleManager);
        moduleManager.register(new com.aurora.client.hud.module.NowPlayingModule());
        // 26.2+ flag F1 on Hud.isHidden(); 26.1 uses Options.hideGui instead.
        com.aurora.client.hud.module.ScoreboardModule.vanillaHudHidden =
                () -> com.aurora.client.adapter.NativeUi.isHudHidden(net.minecraft.client.Minecraft.getInstance());

        HitboxRenderer hitboxRenderer = new HitboxRenderer();
        BlockOverlayRenderer blockOverlayRenderer = new BlockOverlayRenderer();
        com.aurora.client.hud.WaypointRenderer waypointRenderer = new com.aurora.client.hud.WaypointRenderer();
        // No block outline in a Memory clip: the camera "targets" whatever block it flies into, and the outline would be exported.
        LevelRenderEvents.BEFORE_BLOCK_OUTLINE.register(Timed.beforeBlockOutline((ctx, outline) ->
                !com.aurora.client.memory.MemoryViewer.watching() && blockOverlayRenderer.onBeforeBlockOutline(com.aurora.client.adapter.NativeWorld.outline(ctx), outline)));

        // Unify world overlays into one callback and one WorldGeometryBuffers batch so 26.2+ can
        // upload vertices once and share a single Vulkan/OpenGL RenderPass per frame.
        boolean deferredOutline = com.aurora.client.adapter.NativeUi.deferredBlockOverlay();
        com.aurora.client.adapter.NativeUi.registerWorldOverlay(Timed.world(ctx -> {
            try (com.aurora.client.hud.WorldGeometryBuffers ignored = com.aurora.client.hud.WorldGeometryBuffers.begin(ctx)) {
                boolean hide = com.aurora.client.memory.MemoryVisuals.hidesOverlays();
                if (!hide) hitboxRenderer.render(ctx);
                if (deferredOutline) blockOverlayRenderer.render(ctx);
                if (!hide) waypointRenderer.renderWorld(ctx);
                com.aurora.client.memory.MemoryPathPreview.render(ctx);
            }
        }));

        // Container preview â€” map Aurora's tooltip data to its renderer.
        net.fabricmc.fabric.api.client.rendering.v1.ClientTooltipComponentCallback.EVENT.register(data -> {
            if (data instanceof com.aurora.client.hud.preview.AuroraContainerTooltipData acd) {
                return new com.aurora.client.hud.preview.AuroraContainerTooltipComponent(acd);
            }
            return null;
        });

        // HUD layers draw after vanilla's, in this registration order (as HudRenderCallback did).
        HudElementRegistry.addLast(id("waypoint_labels"), Timed.hud((ctx, tickCounter) -> {
            if (com.aurora.client.memory.MemoryVisuals.hidesOverlays()) return;
            com.aurora.client.ui.util.AuroraFontRenderer.setDrawingHud(true);
            try {
                waypointRenderer.renderHud(ctx, tickCounter);
            } finally {
                com.aurora.client.ui.util.AuroraFontRenderer.setDrawingHud(false);
            }
        }));

        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_LEVEL_TICK.register(Timed.endLevelTick(
                client -> com.aurora.client.util.OverlayReloadListener.callEvent()));

        // Enchant Glint Recolor: END_CLIENT_TICK (not WORLD) so glint config
        // edits apply even from no-world screens; ticks run between frames,
        // which is what makes the texture reload safe (GlintColor.tick).
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(
                client -> {
                    com.aurora.client.util.GlintColor.tick();
                    AuroraConfig cfg = AuroraConfig.get();
                    if ((cfg.overlaysEnabled && cfg.localTimeEnabled) != lastLocalTimeEnabled || cfg.localTimeTicks != lastLocalTimeTicks) {
                        lastLocalTimeEnabled = cfg.overlaysEnabled && cfg.localTimeEnabled;
                        lastLocalTimeTicks = cfg.localTimeTicks;
                        if (client != null && client.level != null && !com.aurora.client.memory.MemoryViewer.watching()) {
                            client.level.environmentAttributes().invalidateTickCache();
                        }
                    }
                }));

        // Two-way sync between Aurora config and the vanilla KeyMapping
        // entries we registered above. END_CLIENT_TICK runs every tick
        // regardless of world state, so rebinds made from the vanilla
        // controls screen (no world tick happens while it's open) are
        // still picked up the moment the screen closes.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(
                client -> {
                    com.aurora.client.util.AuroraKeybinds.tick();
                    InfoModule.tick(client);
                }));

        // Isolated blur-panel test screen â€” verification harness for the
        // blur+tint panel foundation. Opens only in-world with no other
        // screen open; never reachable from another Aurora screen.
        final com.aurora.client.util.AuroraKey.EdgeDetector blurTestEdge =
                new com.aurora.client.util.AuroraKey.EdgeDetector();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(client -> {
            if (blurTestEdge.justPressed(AuroraConfig.get().blurTestKey)
                    && com.aurora.client.adapter.NativeUi.screen(client) == null && client.player != null) {
                com.aurora.client.adapter.NativeUi.setScreen(client, new com.aurora.client.ui.render.blur.BlurTestScreen());
            }
        }));

        // Snapshot the local ender chest while its screen is open so we can
        // preview its contents from the item tooltip later. Checks the translation key
        // directly (with live localized fallback) so runtime language switches still work.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(client -> {
            if (!AuroraConfig.get().containerPreviewEnabled) return;
            if (!AuroraConfig.get().containerPreviewEnderChest) return;
            if (com.aurora.client.adapter.NativeUi.screen(client) instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> acs
                    && acs.getMenu() instanceof net.minecraft.world.inventory.ChestMenu cm
                    && cm.getRowCount() == 3) {
                var title = acs.getTitle();
                boolean isEnderChest = (title.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc
                        && "container.enderchest".equals(tc.getKey()))
                        || title.getString().equals(net.minecraft.network.chat.Component.translatable("container.enderchest").getString());
                if (isEnderChest) {
                    com.aurora.client.hud.preview.EnderChestSnapshot.capture(cm);
                }
            }
        }));

        // Hydrate module state from saved layouts (if any).
        moduleManager.applyLayouts(AuroraConfig.get().moduleLayouts);

        // Refresh in-memory HUD module positions whenever a profile is
        // applied (startup load + runtime switch), because applyProfile
        // overwrites AuroraConfig.moduleLayouts but the live HudModule
        // objects hold their own copies of those fields.
        ProfileManager.getInstance().onProfileApplied(n -> moduleManager.applyLayouts(AuroraConfig.get().moduleLayouts));

        hudRenderer = new HudRenderer();
        HudElementRegistry.addLast(id("hud_modules"), Timed.hud(hudRenderer::render));

        // Unified alert popup renderer â€” serves all alert sources
        // (durability, hunger, effect expiry).
        com.aurora.client.hud.AlertRenderer alertRenderer = new com.aurora.client.hud.AlertRenderer();
        HudElementRegistry.addLast(id("alerts"), Timed.hud((ctx, tickCounter) -> {
            com.aurora.client.ui.util.AuroraFontRenderer.setDrawingHud(true);
            try {
                alertRenderer.render(ctx);
            } finally {
                com.aurora.client.ui.util.AuroraFontRenderer.setDrawingHud(false);
            }
        }));

        // Persist module layouts on exit so the drag editor's changes stick.
        // Uses the BLOCKING save variant here: the async save() hands its disk
        // write to a daemon thread that the JVM will not wait for on exit, so
        // a final flush during shutdown must run inline to guarantee it lands.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            captureLayouts(moduleManager);
            // Persist the active profile BEFORE the blocking config save so
            // the outgoing state lands on disk. Uses the blocking variant
            // because the async profile save runs on a daemon thread the JVM
            // will not wait for on exit â€” same rationale as saveBlocking().
            ProfileManager.getInstance().saveCurrentBlocking();
            AuroraConfig.saveBlocking();
            com.aurora.client.health.CrashQuarantine.flushPending(AuroraConfig.SHUTDOWN_FLUSH_MS);
            com.aurora.client.diagnostics.DiagnosticsReport.flushPending(AuroraConfig.SHUTDOWN_FLUSH_MS);
        }, "Aurora-ConfigSave"));

        LOGGER.info("Aurora Client ready.");
    }

    /** Read current module fields back into the config map. */
    public static void captureLayouts(HudModuleManager mgr) {
        AuroraConfig cfg = AuroraConfig.get();
        if (mgr == null) return;
        for (HudModule m : mgr.all()) {
            cfg.moduleLayouts.put(mgr.layoutPrefix() + m.id(),
                    new AuroraConfig.ModuleLayout(m.anchor, m.offsetX, m.offsetY, m.enabled, m.scale, m.locked));
        }

    }

    public static FeatureManager features() { return featureManager; }
    public static HudRenderer hud() { return hudRenderer; }
    public static HudModuleManager modules() { return moduleManager; }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }
}
