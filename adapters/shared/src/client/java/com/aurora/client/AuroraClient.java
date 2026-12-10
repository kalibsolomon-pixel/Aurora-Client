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

        registerAuroraKeybinds();
        // Profiles carry the game's own bindings too ("Separate controls"). Installed
        // after the boot-time profile load, so starting the game never rewrites them.
        ProfileManager.getInstance().setControlsBridge(new com.aurora.client.util.VanillaControlsBridge());
        ProfileManager.getInstance().setRenameCompletionExecutor(task -> {
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
            if (client != null) client.execute(task);
            else task.run();
        });
        com.aurora.client.config.profile.ServerProfileSwitcher.register();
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
            com.aurora.client.memory.MemoryExport.shutdown(client);
            com.aurora.client.hud.WorldGeometryBuffers.shutdown();
            com.aurora.client.ui.render.blur.BlurPanelRenderer.shutdown();
        });


        featureManager = new FeatureManager();
        featureManager.registerAll();

        // Fail-soft mixins (ADR 0004). Once startup is over, settle which
        // Aurora mixins applied; from then on hold the switches of any
        // feature whose mixin is not working at off. With every mixin
        // healthy the per-tick call is a single comparison.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            com.aurora.client.health.MixinAudit.run(AuroraClient.class.getClassLoader());
            com.aurora.client.health.FeatureHealth.enforce(AuroraConfig.get());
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
        // A Memory clip hides Aurora's world overlays unless the clip shows them (they would end up in exports).
        com.aurora.client.adapter.NativeUi.registerWorldOverlay(ctx -> {
            if (!com.aurora.client.memory.MemoryVisuals.hidesOverlays()) hitboxRenderer.render(ctx);
        });

        BlockOverlayRenderer blockOverlayRenderer = new BlockOverlayRenderer();
        // No block outline in a Memory clip: the camera "targets" whatever block it flies into, and the outline would be exported.
        LevelRenderEvents.BEFORE_BLOCK_OUTLINE.register(Timed.beforeBlockOutline((ctx, outline) ->
                !com.aurora.client.memory.MemoryViewer.watching() && blockOverlayRenderer.onBeforeBlockOutline(ctx, outline)));
        if (com.aurora.client.adapter.NativeUi.deferredBlockOverlay()) com.aurora.client.adapter.NativeUi.registerWorldOverlay(blockOverlayRenderer::render);

        // Container preview â€” map Aurora's tooltip data to its renderer.
        net.fabricmc.fabric.api.client.rendering.v1.ClientTooltipComponentCallback.EVENT.register(data -> {
            if (data instanceof com.aurora.client.hud.preview.AuroraContainerTooltipData acd) {
                return new com.aurora.client.hud.preview.AuroraContainerTooltipComponent(acd);
            }
            return null;
        });

        com.aurora.client.hud.WaypointRenderer waypointRenderer = new com.aurora.client.hud.WaypointRenderer();
        com.aurora.client.adapter.NativeUi.registerWorldOverlay(ctx -> {
            if (!com.aurora.client.memory.MemoryVisuals.hidesOverlays()) waypointRenderer.renderWorld(ctx);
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
                client -> com.aurora.client.util.GlintColor.tick()));

        // Two-way sync between Aurora config and the vanilla KeyMapping
        // entries we registered above. END_CLIENT_TICK runs every tick
        // regardless of world state, so rebinds made from the vanilla
        // controls screen (no world tick happens while it's open) are
        // still picked up the moment the screen closes.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(
                client -> com.aurora.client.util.AuroraKeybinds.tick()));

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
        // preview its contents from the item tooltip later.
        final String enderChestTitle =
                net.minecraft.network.chat.Component.translatable("container.enderchest").getString();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(Timed.endTick(client -> {
            if (!AuroraConfig.get().containerPreviewEnabled) return;
            if (!AuroraConfig.get().containerPreviewEnderChest) return;
            if (com.aurora.client.adapter.NativeUi.screen(client) instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> acs
                    && acs.getMenu() instanceof net.minecraft.world.inventory.ChestMenu cm
                    && cm.getRowCount() == 3
                    && acs.getTitle().getString().equals(enderChestTitle)) {
                com.aurora.client.hud.preview.EnderChestSnapshot.capture(cm);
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
            cfg.moduleLayouts.put(m.id(),
                    new AuroraConfig.ModuleLayout(m.anchor, m.offsetX, m.offsetY, m.enabled, m.scale, m.locked));
        }

    }

    public static FeatureManager features() { return featureManager; }
    public static HudRenderer hud() { return hudRenderer; }
    public static HudModuleManager modules() { return moduleManager; }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    /**
     * Register every Aurora keybind with vanilla so it shows up in the
     * vanilla controls screen under the {@code "Aurora Client"} category
     * and stays in sync with the Aurora UI's {@code KeybindSetting} rows.
     * See {@link com.aurora.client.util.AuroraKeybinds} for the sync
     * details.
     *
     * <p>Defaults here mirror the field defaults in
     * {@link AuroraConfig} â€” they are only used by vanilla's "reset to
     * default" affordance, not as initial bound values (those come from
     * the config getter at registration time).
     */
    private static void registerAuroraKeybinds() {
        AuroraConfig cfg = AuroraConfig.get();
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.pulsar", com.mojang.blaze3d.platform.InputConstants.KEY_K,
                () -> cfg.pulsarKey, v -> cfg.pulsarKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.zoom",
                com.mojang.blaze3d.platform.InputConstants.KEY_C,
                () -> cfg.zoomKey,            v -> cfg.zoomKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.free_look",
                com.mojang.blaze3d.platform.InputConstants.KEY_V,
                () -> cfg.freeLookKey,        v -> cfg.freeLookKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.toggle_sprint",
                com.mojang.blaze3d.platform.InputConstants.KEY_J,
                () -> cfg.toggleSprintKey,    v -> cfg.toggleSprintKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.toggle_sneak",
                com.mojang.blaze3d.platform.InputConstants.KEY_K,
                () -> cfg.toggleSneakKey,     v -> cfg.toggleSneakKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.hud_editor",
                com.mojang.blaze3d.platform.InputConstants.KEY_RSHIFT,
                () -> cfg.hudEditorKey,       v -> cfg.hudEditorKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.hitbox_toggle",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.hitboxToggleKey,    v -> cfg.hitboxToggleKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.totem_reset",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.totemResetKey,      v -> cfg.totemResetKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.waypoint_drop",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.waypointDropKey,    v -> cfg.waypointDropKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.waypoint_manager",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.waypointManagerKey, v -> cfg.waypointManagerKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.world_map",
                com.mojang.blaze3d.platform.InputConstants.KEY_M,
                () -> cfg.worldMapKey,         v -> cfg.worldMapKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.minimap_toggle",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.minimapToggleKey,    v -> cfg.minimapToggleKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.blur_test",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.blurTestKey,         v -> cfg.blurTestKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.chat_peek",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.chatPeekKey,         v -> cfg.chatPeekKey = v);
        com.aurora.client.chat.ChatSuite.registerLifecycle();
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.media_play_pause",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.mediaPlayPauseKey,   v -> cfg.mediaPlayPauseKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.media_next",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.mediaNextKey,        v -> cfg.mediaNextKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.media_prev",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.mediaPrevKey,        v -> cfg.mediaPrevKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.media_vol_up",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.mediaVolUpKey,       v -> cfg.mediaVolUpKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.media_vol_down",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.mediaVolDownKey,     v -> cfg.mediaVolDownKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.memory_clip",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.memoryClipKey,       v -> cfg.memoryClipKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.memory_record",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.memoryRecordKey,     v -> cfg.memoryRecordKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.memory_pause",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.memoryPauseKey,      v -> cfg.memoryPauseKey = v);
        com.aurora.client.util.AuroraKeybinds.register(
                "key.aurora.memory_marker",
                com.aurora.client.util.AuroraKey.UNBOUND,
                () -> cfg.memoryMarkerKey,     v -> cfg.memoryMarkerKey = v);
    }
}

