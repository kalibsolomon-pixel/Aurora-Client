# Aurora Client status

Updated 2026-12-28. See [ROADMAP](ROADMAP.md) for the order of work,
[architecture](ARCHITECTURE.md) for ownership, and [ADRs](adr/) for decisions.

## Aurora Client 3.16.4

This release adds OBS recording controls to Memory, updates crosshair settings,
and expands motion blur and hitbox customization.

### Hitbox settings

In **Hitbox**, choose an **Entity group** to edit players, passive mobs, neutral
mobs, hostile mobs, dropped items, projectiles, vehicles or other entities.
**Show group** controls both styles. The preview shows Normal and Targeted
side by side. The main switch and toggle key keep each group's choices intact.

- **Normal** controls the outline, eye-level line and facing line. Each style
  has its own color, line width and facing line length.
- **Targeted** can use a custom style, follow Normal or hide the box.
  For a target-only group, turn off **Show normally** and select **Custom**.
  Minecraft decides what the crosshair targets. Dropped items and many
  projectiles cannot be targeted.
- Neutral mobs use Minecraft's neutral mob type, including wolves, bees and
  endermen, even during combat. Hostile mobs include the remaining enemies
  and monsters. Other mobs use Passive. Boats and minecarts use Vehicles.
  Armor stands and item frames use Other entities.

The visibility checks and vanilla crosshair pick are unchanged. Old settings
and profiles carry over their shared styles and any projectile override to
the new groups.

## Aurora Client 3.16.3

[Aurora Client 3.16.3](releases/RELEASE_NOTES_3.16.3.md) lets each profile
choose Aurora or vanilla menus from the title screen. The vanilla title
screen includes Aurora Settings and Aurora Style. Both pause menus keep
Memory capture and Memory Library. Aurora menus and Resource Packs open
faster, and Custom Aurora Skies reuses previously rendered sections of sky.

All 12 [release checks](releases/evidence/3.16.3-parity.json) passed on
OpenGL and Vulkan across the six supported Minecraft versions. After warm-up,
the highest mean CPU time was 0.072 ms per frame and the highest 95th
percentile was 0.152 ms.

## Iris shader packs

Aurora uses the standard line renderer for hitboxes and outlines while an Iris
pack is active. Alternative Glint uses the original enchantment texture and
the pack's glint shader. Armor and trim hit tinting pause to preserve the
pack's material and depth handling. Turning the pack off restores the saved
settings. On 26.2 the OpenGL texture cache also refreshes its mip ranges
when Iris gives control back.

## Gameplay test

Directional motion blur now smooths turns between mouse reports at high frame
rates. Turning off world effects, leaving a world or encountering a shader
failure clears the previous world and its motion history. Textures stay in
the existing retirement queue until safe to close. Ephemera and Aurora also
coordinate which client samples mouse movement each frame.

## Aurora Client 3.16.2

[Aurora Client 3.16.2](releases/RELEASE_NOTES_3.16.2.md) reuses prepared
text for unchanged Potion, Info and Health labels. Each settings preview scene
now submits its rounded image strips together. Hitboxes skip empty draws and
shield overlays reuse buffer slices. Feature defaults are unchanged.

## Aurora Client 3.16.1

[Aurora Client 3.16.1](releases/RELEASE_NOTES_3.16.1.md) adds the Memory
timeline, projects and export queue, waypoint folders and block painting,
and an Aurora Sky preview. The shared menu now separates search from feature
filters and keeps text size independent of window size. HUD editing uses
direct manipulation without a selection toolbar or floating widget titles.
Menus, HUD elements and world overlays reuse more of their rendering work.

All 28 [compatibility checks](releases/evidence/3.16.1-parity.json) passed
across six Minecraft versions. After warm-up, the highest mean CPU time
was 0.072 ms per frame and the highest 95th percentile was 0.159 ms.

## Aurora Client 3.16.0

[Aurora Client 3.16.0](releases/RELEASE_NOTES_3.16.0.md) adds Minecraft 1.21.11
to the ongoing [feature parity window](adr/0008-full-feature-parity-across-supported-versions.md)
(Fabric API 0.141.4+1.21.11, Java 21) alongside the five 26.x builds. The default
development target remains 26.4.1. See the [mod matrix](MOD_MATRIX.md) for the
combinations tested.

Other players' eating and drinking animations now stay in time when a player swaps
to food and eats immediately on servers before 26.3 (`RemoteItemUseMixin`), and
**Animations** pairs first-person and third-person item-use controls side by side
in a shared **Eating & Item Use** section.

## Aurora Client 3.15.0

[Info HUD](releases/RELEASE_NOTES_3.15.0.md) has optional split panels,
four reading presets, compact labels, row ordering and an unbound toggle
or hold key. The original combined layout remains independent of split layouts.
Search recognizes older feature names. Related menus share Ping and CPS
display switches. Overlays, Visual Effects and Particles now own the settings
previously grouped under Pack Tweaks. Animations owns Classic Damage Tilt.

## Aurora Client 3.14.4

[Nametags and Streamer Mode](SETTINGS_TREE.md) have independent controls.
Quick Start creates a profile for a chosen goal. Compare Profiles can combine
selected changes in a new profile, and Local Profile History can restore earlier
settings without overwriting the original. Diagnostics supports reversible
performance trials and on-demand timing of feature callbacks.

[Memory Projects](releases/RELEASE_NOTES_3.14.4.md) save camera shots and combine
scenes from multiple clips into one reel. Memory also tracks storage use and
can recover deleted clips under a new name.

## Aurora Client 3.14.3

The [feature list](SETTINGS_TREE.md) keeps every feature directly accessible, with
optional headings and an enabled-only filter. Thirteen HUD features have live previews.
Settings now has separate Keybinds, Multiplayer and Diagnostics pages. Animations
adds first- and third-person options for food, drinks, brushes and goat horns.

On Minecraft 26.4.1 OpenGL, the interface review covered all 39 feature destinations
and eight Settings pages at 1074 × 720 and 756 × 480. No rows overlapped in the
783 measured initial-layout rows. The review also covered key conflicts and reset,
profile sharing, search and both feature list modes.

## Aurora Client 3.14.2

The [settings guide](SETTINGS_TREE.md) describes gameplay test history, reversible performance
changes, the frame time graph, profile sharing, separate resource packs and HUD editing.
[Memory and Pulsar](PULSAR.md) now support comparisons, review cues, scene selection and
three camera and export presets per profile. Players can create [PvP, SMP and Minimal
starter profiles](STARTER_PROFILES.md) without switching or overwriting an existing profile.

A disposable 26.4.1 OpenGL client ran gameplay tests at 60 and 120 FPS limits. The next launch
displayed both measurements. Applying the suggested 120 FPS limit and reverting restored 60.
Profile switching restored two folder packs in order, returned to vanilla and kept vanilla
when Separate packs was off. The HUD editor and Profiles were checked at 854 by 480 and
1040 by 900 with GUI scale 2. The tests used Dark at background opacity 0.82 and 1.0.

The Memory check used a single-player recording with synthetic hit cues at two and eight
seconds. Preview stopped at 9.25 seconds. With both scenes selected, PNG export produced
166 frames at 30 FPS, including the end frame. This check did not exercise live PvP,
encoded video or game audio.

## Minecraft 26.4 and 26.4.1

Both versions build from the same adapter with separate Fabric API pins and exact Minecraft dependencies. The default build targets 26.4.1. Existing releases are unchanged. On 26.4 and 26.4.1 Aurora submits world overlays after the terrain render pass closes so buffer uploads work on both graphics backends.

In disposable Java 25 clients, each new version loaded a copy of a single-player world on OpenGL and native Vulkan, displayed the HUD and opened Features. All 181 mixins applied in each run. Title and Settings were also checked on 26.4 OpenGL and 26.4.1 Vulkan. The [release process](RELEASE_PROCESS.md) now measures overhead during each version's OpenGL baseline.

## Interface and media

With **Custom Title Screen** enabled, In-Game Account Switcher (IAS) 9.0.8 for Fabric on Minecraft 26.1.2, 26.2 and 26.3 uses Aurora's theme and menu size for the account list, dialogs and settings. IAS still handles sign-in, password masking and account storage. Aurora skips the styling on unrecognized IAS builds. IAS remains optional.

**December 17**. Appearance offers optional feature categories and previews each bundled font in its own face. Resource Packs keeps the world visible during play. The [Pulsar dashboard](PULSAR.md) shares Aurora's sidebar, controls and menu scale. Desktop spectrum analysis requires a separate local opt-in under Media Controls. On Windows, use Next Output if the player routes to a different audio device. See the [settings guide](SETTINGS_TREE.md).

## Structure and integration

**Menu opening and screen transitions** (2026-12-27)

- Deferred font provider selection (`FontSetDeferredMixin`, `DeferredFontSet`), O(W×H) two-sweep EDT SDF glyph generation (`SdfDistanceField`), batched icon atlas uploads (`MaterialIconRenderer`), horizontal 3-slice window bevel and depth-well templates (`WindowBevel.sliceCapPixels`, `UiLayerCache.windowFaceThreeSlice`/`blitWindowThreeSlice`, `MaterialSurface.bakeThreeSlice`), and idle title/loading/pause-screen incremental warmup (`UiWarmup`, zero steps during active gameplay/chat/inventory) cut cold split-menu opening time on Minecraft 26.4.1 (`1120×900`, 3-boot median) from 372.9 ms to 38.49 ms on OpenGL (**9.7×**) and from 332.4 ms to 31.37 ms on Native Vulkan (**10.6×**).
- Heavy inspector switches improved **5.8×–16.3×** (Overlays 16.3× GL / 14.1× VK, Animations 6.8× / 8.4×, Crosshair 5.8× / 6.8×, Performance 7.7× / 5.7×); warm reopens and Features↔Settings↔Profiles transitions reuse widgets and screens in place down to ~0.9–1.2 ms open cost (near the ~0.90 ms vanilla empty-screen floor).
- Resource Packs moves disk scanning off the render thread with single-pass file/icon fingerprinting (`PackFolderTree.scanDisk`), reconciles provisional startup snapshots before refreshing the repository, eliminates O(n²) control group attachment (`SemanticControlGroup`) and selected-row movement checks, and clears translated metadata on resource reload (`ResourcePackManagerScreen.open`: 4.2× GL / 5.0× VK).
- Verified on 26.4.1 OpenGL (0.028–0.043 ms mean, 0.052–0.090 ms p95) and Native Vulkan (0.017–0.022 ms mean, 0.023–0.040 ms p95) via `tools/overhead_check.py` (4/4 judged runs within budget, 0 glass, 0 fills, all 202 mixins applied), plus a 19-capture live visual sweep across 26.4.1 OpenGL, 26.4.1 Native Vulkan, and 1.21.11 OpenGL spanning fractional 1.75× and AUTO scales, 0.30/0.82/1.00 opacities, live resize, and resource reload.

**Directional motion blur and Ephemera compatibility** (2026-12-26)

- Directional motion blur (`CameraBlur`) now filters angular velocity with a real-time 4.5 ms exponential moving average, ramps smoothly on sub-millisecond high-FPS frames, uses a 0.20–0.75 px smoothstep threshold, and clears after 12 ms idle. `WorldPostEffectRenderer` precompiles its pipeline once on the title screen, replaces Pass 1 with `copyTextureToTexture` on native Vulkan (26.2–26.4, disabled under VulkanMod and OpenGL), and skips per-frame label allocation.
- When Ephemera owns frame input sampling (`ephemera:frame_pacer` `ownsInputSampling`), Aurora stands down its duplicate decoupled-input cursor consumption while keeping Free Look, Zoom, diagnostics, and glass hooks active; when Aurora consumes frame-head motion on fallback paths, it notifies `onExternalInputConsumed` so Ephemera skips mid-frame re-polls on slow tick frames. `FontDecorationMergeMixin` now yields to Ephemera's `engine_ownership` capability, and `LivingEntityRendererExtractMixin` clears `AuroraHealthSnapshots` on skipped frames for pooled render states.
- Hot-path reductions: `MemoryRecorder` skips non-`Collection` `BundlePacket` iterables, `MemoryViewer` memoizes hideable HUD wrappers, `PlayerPose` fast-paths in-range angle diffs, and `HeldItemTweaks` fast-paths empty `itemScales`.

**Resource pack reloads** (2026-12-18)

Aurora leaves font references, shader reloads, ZIP access and final mipmap pixels to Minecraft. It skips redundant glyph warmup, reuses built-in Unifont and model definitions, and speeds up cutout coverage scans. The 26.4.1 Vulkan test with 64x textures measured a 466 ms median warm reload and 127 ms of blocking. [Measurements and regression checks](reports/2026-12-18-resource-pack-loading.md) cover the tested packs, the cost of first font use and the limits of that comparison.

**World Map and Minimap terrain caches** (2026-12-13)

- Unexplored regions keep only their cache entries until capture. A missing region no longer needs a 512 by 512 native image, a timestamp array or a texture upload. An unreadable region stays protected from writes. Explored regions load in one bulk ABGR copy.
- Zoomed-out views read resident terrain directly. Live capture updates only resolved overview tiles, and the first capture in an empty tile leaves untouched pixels transparent. The region file format and cache limits are unchanged.
- A full cache now counts clean regions and pending saves toward a reserve of four eviction candidates, one tick of incoming loads. It still submits at most two extra saves per tick. Dirty regions stay pinned until their current revision is on disk. The 30-second autosave and disconnect paths still flush changes.
- In a Java 25 microbenchmark on the 26.3 classpath, 64 missing regions held 0 MiB of native pixels, down from 64 MiB. Repainting a resident overview allocated 0 bytes on the measured thread, down from 1,048,648 bytes. Median time to install an already decoded region fell from 198 to 67 microseconds. Overview generation from saved terrain pixels fell from 296 to 217 microseconds. These are isolated cache operations, excluding disk access, GPU submission and frame timing. Each result uses three JVMs per revision and seven timed batches after warm-up, with the same pixel checksums on both revisions.

**Waypoint icons, folders and multi-block highlights** (2026-12-23)

- In **Waypoints**, bind **Drop Key** and turn on **Multi-Block Drop**. Tap to mark one spot or hold while moving to preview up to 64 distinct floor blocks. Release to save one waypoint. Opening a screen, dying or changing worlds cancels the preview. The option starts off.
- Enable **Paint with Crosshair** under **Multi-Block Drop** to paint the blocks you aim at within reach. Air is ignored. With this option off, the key follows the floor under your feet.
- In **Edit Waypoint**, open **Paint blocks** to draw on a 13×13 grid. Switch between floor and two wall views, change the layer with −/+, drag to paint and right-drag to erase. **Undo** restores one stroke. **Clear** keeps the first block. Apply the shape, then save the waypoint. Existing blocks outside the grid stay in the shape unless cleared.
- The first block is the map pin and navigation target. Editing its coordinates moves the entire shape. Connected blocks share a continuous outline. Multi-block marks ignore the single-block radius. Painting with Beam selected switches the waypoint to Both so the blocks show. The world renderer draws up to 256 extra blocks per frame, giving the destination priority.
- **Edit label** previews the HUD label. Leave **Caption** blank to follow the waypoint name or enter independent text. Search for a Minecraft item, choose **Held item** or pick a map symbol under **Symbols**. Items appear on the HUD and symbols appear in the manager and on both maps. A blank item uses the symbol on the HUD too.
- Choose a stacked or inline layout, icon only, text only or hidden. Set the fill, outline, distance and size per label. The frame and tint use the waypoint color. **Apply** returns to the waypoint draft. **Save** commits the changes. **Style** controls the in-world beam and block highlights separately.
- Existing groups appear as folders. Type a folder name in the editor or browse saved folders. **All folders** opens the searchable list with counts. Dropping from the manager while filtering by folder adds the waypoint to it. Hiding a folder still affects matching names across worlds. In the manager, press Ctrl+F to search and Enter to edit the first match.

**Waypoint navigation** (2026-12-12)

- **Waypoints** marks hidden entries and your destination. Distance sorting puts the current dimension first. **Save** and Enter keep the current destination, including when you add a marker. **Save & navigate** and **Save & stop** validate and save your edits before changing navigation.
- In the world, beams rise from the marked block and fade toward the sky. The destination has a brighter center and the floor stays marked when you approach. Block highlights use a lighter tint. With distances enabled, the destination adds a line with the distance from the player and the climb or descent when the difference is at least four blocks. Labels leave space for the crosshair, hotbar, Minimap and Keystrokes. Arrows point toward off-screen waypoints.
- On the **World Map**, click a marker to edit it or Shift-click to start or stop navigation. Press **D** to center the visible destination in its saved dimension and **P** to follow the player again. **Go** accepts X Z or the X Y Z copied from Waypoints. Distances on the maps are horizontal and only shown within the player's dimension.
- The **Minimap** gives your destination first choice of space when markers overlap at the edge. With **Waypoint Distance** enabled, up to four color-matched labels fit around the compass, player arrow and pins. Both maps keep nearby terrain first in the capture queue while a region loads.

**Split menu** (2026-12-17). Features, Settings and Profiles now share the
split inspector. The sidebar replaces the grid and list at every window size.
Arrange Features keeps the existing global `moduleCardOrder`. Reset Feature
Order restores the default groups. The HUD editor, map and nested settings
open the inspector with a return path to the calling tool.

Sprint & Sneak tracks the presses it supplies to both vanilla mappings. Turning off a toggle
or disabling the feature releases those presses in Hold and Toggle modes. An existing vanilla
toggle stays on, and a physically held keyboard key stays down until the player releases it.

Toggle sprint is remembered since 2026-12-09 (`fix/remember-sprint-toggle`). Vanilla's Sprint: Toggle lived only in the sprint key's down state: a restart forgot it, and `LocalPlayer.respawn` cleared it through `KeyMapping.resetToggleKeys` with no screen to give it back on an immediate respawn (common on PvP servers; a mouse-bound sprint key also loses it on every server switch). `SprintToggleMemory` (core) records the toggle while the player is alive in a world with no screen open, and presses it back on for each new player (join, server switch, respawn, dimension change, restart) when vanilla has not; the state is `sprintToggledVanilla`, runtime state kept out of profiles and the release defaults. Aurora's own Sprint & Sneak toggle is saved in `sprintToggledAurora`, presses the sprint key only while it is up (in Toggle mode it used to flip vanilla's toggle every tick), and lets go of the key when turned off. Checked in a disposable 26.3 dev client with the parity probe: before the fix, a restart and an immediate respawn lost the toggle; after it, the toggle survived pause, leaving and rejoining, death-screen and immediate respawn, Nether and back, and a restart, and a toggle turned off stayed off after a restart.

Overflow & visual sweep (`ui/overflow-sweep`, 2026-12-06) audited all Settings pages, feature detail screens, and manager windows across `854×480` (GUI scale 2 → `427×240`) and `1920×1080` (GUI scale 2 → `960×540`, scale 4/auto → `480×270`), list & grid views, and `0.42` / `0.85` opacity: moved `ProfileOptionsScreen`'s **Done** button to the header top-right and compacted short-window vertical spacing so **Duplicate**/**Delete** no longer collide with **Done** at `427×240` or `480×270`, widened `"Bind current server"` padding (`+ 22`) so it never ellipsizes, aligned `ScreenshotManagerScreen`'s grid/detail header title budgets and proportionally sized its 5-button crop action bar so `"Cancel crop"` and `"Confirm delete"` fit cleanly at `854×480`, removed `WaypointManagerScreen`'s pre-truncating `plainSubstrByWidth` on the group filter chip in favor of `Button`'s bounded ellipsis, and added `FullOverflowSweepTest`. Live 26.3 OpenGL dev-client verification (`build/overflow-sweep/game`, `854×480` GUI scale 2, AMD RX 9070 XT): all 147 mixins applied, 0 Aurora warnings/errors, overhead `0.048–0.061 ms` mean / `0.093–0.143 ms` p95 (3/3 judged runs within budget via `tools/overhead_check.py`).

Visual consistency and keyboard navigation pass (`ui/consistency-and-keyboard-nav`) aligns `ResourcePackManagerScreen` controls, spacing, type hierarchy (`Role.TITLE` / `Role.HEADING`, non-shadowed), scrollbar tokens (`UiDensity.SCROLLBAR_W`, `ON_BACKGROUND`), and focus states (canonical 1 px accent hairline — never focus tinting — plus cached `MaterialSurface.control` action buttons) with the Settings window and `DESIGN_LANGUAGE.md` while preserving vanilla's full-screen pack layout; adds core `GridNav` grid/list keyboard arrow stepping and completes keyboard navigation across `AuroraScreen` (Modules grid/list arrows, `FocusReveal`, `Shift+Enter` detail open), `IconPickerScreen`, `ScreenshotManagerScreen`, `ResourcePackManagerScreen` (dual-pane Left/Right jumping), `ResourcePackBrowserScreen`, and `ProfileManagerScreen` with consistent `Ctrl+F` search focus and one-level-at-a-time Escape unwinding.

Motion tokens and UI animation pass (`ui/motion-and-animations`) adds a central `Motion` token registry (`core`), an analytic frame-rate-independent `DampedSpring` integrator, `WindowMotion`/`WindowPose` (180 ms open / 120 ms close `0.96 -> 1.0` + cached-face alpha with unscaled glass across `AuroraScreen`, `FeatureDetailScreen`, `ManagerListScreen`, `ProfileOptionsScreen`, `IconPickerScreen`, and `ResourcePackBrowserScreen`), directional 160 ms `PageTransition` slides on Mods/Settings and Settings sub-pages, `ListMotion` (8-item 20 ms entrance stagger + search/layout reflow springs), critically damped rubber-band overscroll in `SmoothScroll`, 160 ms animated section height expansion in `SectionHeaderSetting`, spring physics on `ToggleSwitch`, `Button`, `IconAction`, `Slider` (jumps/steps while keeping 1:1 drag), and `SegmentedControl` (sliding selected pill), and settles all unified hover transitions onto `Motion.MICRO_MS` (140 ms) under the single `reducedMotion` setting with zero per-frame cache re-rasterization.

UX shortcuts, tooltips & descriptions (`ui/shortcuts-and-tooltips`, 2026-12-06): added `Ctrl+F` search focus in `AuroraScreen` (switching Settings → Mods with the search field focused and selected), upgraded `ProfileOptionsScreen`'s live-server shortcut to `"Bind current server"` with hover/focus tooltip, cut `TooltipPresenter.DWELL_MS` from 1500 ms to 500 ms with keyboard-focus tooltip support (`offerFocused`), compacted `FeatureDetailScreen`'s header description to one line with the full description on hover, moved Settings-page group hints (`pageSummary`) to heading tooltips (keeping active health warnings inline), added hover/focus tooltips to all icon-only actions (including `ResourcePackManagerScreen`'s mini reorder/remove buttons), added descriptions to all remaining settings in `FeatureRegistry`, and added `SettingDescriptionsAndTooltipsTest` to enforce zero undocumented settings.

Shared list states (`ui/shared-list-states`, 2026-12-06): extracted `ManagerListScreen`'s centered empty state into a reusable `ListStateView` component (`EMPTY`, `NO_RESULTS`, `LOADING`, `ERROR` variants) backed by `ListStateText` wording helpers (`No <things> match “<query>”` with curly quotes and a short hint, `…` for loading, no trailing periods on titles). Adopted across `ManagerListScreen`, `ProfileManagerScreen`, `WaypointManagerScreen`, `ResourcePackBrowserScreen` (with an inline **Retry** button on full-screen Modrinth load failures while keeping action failures as toasts), `ResourcePackManagerScreen` (both panes), `ScreenshotManagerScreen` (grid + preview loader), `AuroraScreen`, `IconPickerScreen`, `SoundVolumeSetting` (sound mixer no-results), and `SearchListSetting` / `ParticleConfigSetting`.

Crash attribution & machine-level quarantine (`feat/crash-attribution`, 2026-12-06): `CrashReportMixin` scans crashing stacks (`CrashAttribution`) using mixin handler registrations from `AuroraMixinPlugin.postApply` (`MixinHealth.mixinForHandler`) plus direct `com.aurora.*` / `dev.phenomena.*` class frames, appends an `-- Aurora --` section to crash reports, and records suspect state synchronously to `config/aurora-crash-state.json` (`CrashQuarantine`, strictly outside `aurora.json` and `profiles/`). When a crash pins to exactly one feature, Aurora quarantines it automatically so `FeatureHealth.enforce` holds its switches off across profile and server switches without altering saved config/profile preferences; on the next launch `CrashNoticeOverlay` displays a persistent title-screen card naming the feature and plain-English reason with **OK**, **Turn back on**, and **Open crash report**, and `FeatureDetailScreen` shows `"Turned off after a crash"` with a **Turn back on** button. When multiple features or only shared Aurora code appear on the stack, nothing is disabled and the title-screen card offers **OK**, **Open crash report**, and **Copy diagnostics**.

Config & profile safety net (`feat/config-safety-net`, 2026-12-06): once per launch after a clean load and migration, `AuroraConfig` snapshots `aurora.json.last-good` and `ProfileManager` snapshots `<profile>.json.last-good` through `AtomicJsonWriter` (never overwritten on routine saves). If `aurora.json` fails to load, the unreadable input is still preserved as `aurora.json.corrupt-<uuid>.bak` and Aurora restores from `aurora.json.last-good` instead of resetting to defaults. If a profile fails to load at startup or on a switch, Aurora backs up the unreadable file and restores from its `.last-good` snapshot; when no snapshot exists, it refuses to apply the profile and keeps the current settings instead of resetting every profile-scoped field. Recovery and refusal events are logged in full and queued in `ConfigRecoveryNotices` for `RecoveryToastOverlay`, which shows them once using Aurora's transient `Toast` pill (~2.5 s visible with a 250 ms fade tail, bounded-ellipsized to screen width) across title/menu screens and the HUD.

Codebase size and runtime optimization pass (`perf/codebase-size-and-speed`) deduplicated 30+ versioned adapter classes and mixins into `adapters/shared` (cutting versioned adapter code by ~70%, ~18.3k net lines removed across the repository), replaced 36 static font weight files with 9 subsetted `wght`-axis variable TTFs rendered via LWJGL FreeType (`VariableFontAxis`, `TrueTypeProviderDefinitionMixin`, `SdfFace`/`SdfStrike`), replaced the 6 bundled TwelveMonkeys WebP JARs with a zero-dependency pure-Java VP8/VP8L/VP8X+ALPH decoder (`WebPDecoder`), stripped local-variable bytecode debug tables (`-g:source,lines`) while preserving full file/line stack traces (cutting built mod JARs from ~5.88 MiB to ~4.23 MiB across 26.1.2, 26.2, and 26.3), and optimized hot paths across font hooks (`FontHook`, `AuroraFontRenderer`), lock-free health/icon/search lookups (`MixinHealth`, `FeatureHealth`, `IconCatalog`, `SearchMatcher`), world/HUD rendering (`WorldLineRenderer`, `HitboxRenderer`, `BlockOverlayRenderer`, `WaypointRenderer`, `MinimapModule`, `ScoreboardModule`), `ChunkCapturer`, `UiLayerCache` bulk pixel row transfers, and `Combos`.

Aurora's frame pacer, global/menu/background frame rate limiters, VSync override, adaptive render sleeping, and automatic Reflex latency scheduler (`FramePacer`, `FramePacing`, `AdaptivePacerCalibrator`, `ParkDiagnostics`, `EphemeraPacingBridge`, `LowLatencyFeature`, `ReflexScheduler`, `RenderSystemMixin`, `ReflexMinecraftMixin`, `GpuDeviceTimestampAccessor`, `FramerateLimitUnfocusedMixin`) were removed on 2026-11-23 so Ephemera owns frame pacing and low-latency rendering. Existing configs and profiles containing those fields load cleanly without errors.

Ephemera 1.0.0 compatibility & optimization pass adds categorized Ephemera rendering controls in Settings → Performance, direct fast-write vertex bridges (`EphemeraBridge`), immutable cached UBOs and saturation-only single-buffer VRAM savings in `WorldPostEffectRenderer`, zero-allocation Sound Volume / Chat Peek / Info HUD / Inventory HUD / Now Playing HUD / Controls conflict hot paths, and fixes `AuroraFontQuality` retrying `rescale()` every frame after a GUI-scale change with deferred fonts. Verified live on Minecraft 26.2 with Ephemera 1.0.0 across OpenGL Multi-Draw (`0.061–0.065 ms` mean), Native Vulkan `VK_EXT_mesh_shader` (`0.079–0.127 ms` mean), and a full all-features Vulkan stress pass (`0.084 ms` mean, 0 warnings/errors).

The Crosshair page edits one crosshair at a time since 2026-12-27 (`ui/crosshair-groups`): a chooser under the preview switches between the normal crosshair and the Reach Indicator, which have the same rows in one card. Vanilla Blending and Attack Cooldown sit beside them under Both crosshairs. While the Reach Indicator is off its rows are disabled, not hidden, and a search result opens the crosshair that owns the setting. Thickness and Gap still share a row (`PairSetting`) where the card is wide enough.

The Features list includes Nametags under World and Streamer Mode under Chat & Media. Settings has eight pages covering General, Keybinds, Appearance, World & HUD, Multiplayer, Performance, Diagnostics and Tools.

Pulsar's feature card opens its dashboard directly since 2026-12-10 (`feat/pulsar-dashboard-detail`): the dashboard is Pulsar's detail screen, its Settings tab holds every Pulsar setting, and a search hit on one opens that Settings section. A new Overview tab comes first: capture status with Turn on, Turn back on (crash quarantine) or Start/End recording, headline accuracy, reach, within-target and jump-candidate figures, accuracy and reach trends, and the five newest recordings. Tabs share the row by label width and keys 1–6 select them. Checked in a disposable 26.3 dev client: Pulsar off at the title screen, Turn on, ready and recording states in a world, 1120x1000 at GUI scale 2 and 3 and 854x480 at GUI scale 2, opening from the Features card and Escape back, factory theme.

Since 2026-12-10, Pulsar again counts critical hits and combos (`feat/pulsar-crits-combos`), shown only as one card each on Overview and a recording's details, and the crit-animation hook is back. It also infers results from spectator switches, respawn teleports and deaths right after your hit on servers it doesn't know, lets you change a recording's result, states your record against each opponent in History, and opens a fight's Memory clip (`feat/pulsar-inferred-results` through `feat/pulsar-watch-in-memory`). Before that, Pulsar measured only reach, aim (placement, accuracy and misses) and jump resets from 2026-12-06 (`feat/pulsar-simplify`). Combos, dominance, weapon timing, critical hits, sprint resets, shield punish, health pacing, audio feedback and chat summaries were removed from capture, analytics, settings, the dashboard and the offline report; the crit-animation packet hook went with them. Server match detection, manual sessions, history, reports, recovery and diagnostics are unchanged, and older recordings and settings files still load. The accuracy pass below is historical.

Pulsar accuracy pass fixes inclusive exchange/round end-boundary combo splitting (`Combos`), prevents live same-tick trade combo inflation (`CombatEngine`), pairs knockback `VELOCITY` packets across `[tick - 1, tick + 1]` without double-claiming and with strongest-impulse tie-breaking (`FightAnalytics`), aligns combo sprint-reset attribution with post-fight `Combos` streaks, and exposes fact-backed **Combo Rating** and **Jump-Reset / Knockback Control Rating** (`CombatBreakdown.ComboProfile` & `KnockbackControl`) across the in-game dashboard (`FlowPage`, `DefensePage`) and offline HTML reports (`ReportExporter`).

In Resource Packs, Ctrl+F selects the current query. Escape clears the search
and returns to the previous scroll position in the current folder. Keyboard
selection of the last match returns focus to search. The manager reuses a sorted
search index until pack selection or a refresh changes the available list.

Folder-Aware Resource Pack Manager (`resourcepackFoldersEnabled`, on by default, cosmetic) discovers resource packs nested inside organizing subfolders under `resourcepacks/` (path-qualified `file/<folder>/<name>` IDs while keeping top-level vanilla IDs untouched) and adds Aurora's themed `ResourcePackManagerScreen` with folder navigation, clickable breadcrumbs, global recursive search, async pack icon loading, and load-order reordering from both **Options → Resource Packs** and **Settings → Tools → Resource Packs**. The manager keeps vanilla's full-screen pack layout with Aurora's controls inside it instead of a bordered window (2026-11-23). Since 2026-12-07 its columns grow with the screen (up to 320 px, about 62% of its width; vanilla's 200 px is the floor), rows are 40 px with 32 px icons, the search spans both columns, the footer buttons share one width across that span, and selected packs wear the enabled feature card's glazed face. Selected packs reorder by dragging (2026-12-07), with the same `DragReorder` motion the Multiplayer server list now uses: the real row lifts on a glazed card, the rows between part to open its gap, the drop commits without any row jumping, Esc springs back, and a required pack bounds the range; the up/down buttons remain for keyboard use. The Modrinth browser lost its feature card and its switch (`resourcepackBrowserEnabled`, retired in `ProfileFieldSet`); it opens only from the manager's **Modrinth** button. The catalog keeps `resourcepack_browser` as the unlisted Resource Pack Manager, which owns the folder mixins and crash attribution.

The Modrinth browser checks the downloaded ZIP for a root `pack.mcmeta` and verifies
the size and SHA-512 checksum when supplied. If another file uses the same name,
Aurora leaves it in place and reports whether the contents match. Returning to
Resource Packs refreshes the list after an install. Players still choose which
packs to enable and in what order.

Memory (`memoryEnabled`, off by default, information advantage; [ADR 0012](adr/0012-memory-clean-room-packet-recorder.md)) keeps the last Clip Length (30 s to 10 min, default 2:00) of the connection's clientbound packets in a compressed rolling buffer (`core` `MemoryBuffer`, capped by RAM Limit, default 256 MB). The Save Clip key writes `<game dir>/memories/*.aurora-memory`. Packets are recorded as the client applies them (`QueuedPacketMemoryMixin`, `PacketProcessorMemoryMixin`, `ConnectionMemoryMixin`). Every 30 s a keyframe rebuilds chunks, entities, the tab list and world state from the client (`MemoryCapture`, at most 0.5 ms per tick), and the local player gets packets of their own. Recording starts with the next session after Memory is turned on. Clips play only on the version that recorded them. The viewer (`MemoryViewer`) plays a clip in an offline world through a connection that sends nothing: it leaves the current world first, after asking (`MemoryConfirmScreen`), and offers a timeline bar, Esc controls (`MemoryViewerScreen`, via `MemoryPauseMixin`), pause, 0.25×–4×, seeking that restarts at a keyframe when needed, and a free or first-person camera. Full recordings (`MemoryRecording`, `core` `MemoryRecordingFile`) stream to disk from a fresh keyframe until stopped, with pause (a cut that playback jumps over), markers, Record When Joining, Keep Recording on Server Switch (numbered parts), a recording indicator, crash recovery at launch, and a pause-menu panel (`MemoryPanelScreen`). The library (`MemoryLibraryScreen`, `core` `MemoryLibrary`, `MemoryThumbnails`) lists clips and recordings with lazily loaded 256 px world-only thumbnail previews (`<clip file>.png` sidecars captured asynchronously via `Screenshot.takeScreenshot` before the GUI renders when saving a clip, starting a recording, or trimming a range, with themed placeholders for older clips and frame-boundary GPU release via `UiLayerCache.beginFrame()`), name, kind/part, duration, marker count, date/time, file size, and server or Singleplayer (omitted in Streamer Mode), plus glass name search and Newest/Oldest/Longest/Largest sorting; renaming and deleting carry or remove both `.edits.json` and `.png` sidecars. It opens from Memory's settings, global search, the pause menu and the capture panel. The viewer edits clips without rewriting them (`MemoryEdits`, `<clip>.edits.json`): markers added there and recorded ones on the timeline with jumps between them, and in and out points whose range Save Range writes as a new clip (`MemoryClipFile.trim`). The camera (`MemoryCamera`) has Free, Their View, Follow, Orbit and Camera Path modes. Its keyframes (`MemoryCameraPath`) set position, view, FOV and roll, with Smooth, Linear, Spline or Hold (a hard cut) motion, and the path is drawn in the world. The Visuals page overrides time of day and weather and hides blocks, entities, particles, sky, fog, parts of the interface, nametags, other players or a picked target. Speeds reach 16× for timelapses. The Esc controls are a dock along the bottom and a panel on the right, both undimmed (2026-12-23). The dock has the transport, speed and an interactive timeline (`MemoryTimelineWidget`, pure zoom/pan/snap math in `core` `MemoryTimelineView`) with a row each for Camera, FOV, Speed, Time of Day and Shake keys (`core` `MemoryTrack`), a voice lane, box select, group drag, copy and paste, right-click menus and full undo. The panel has Camera, Visuals and Clip pages. The camera path is drawn in the world with a camera at each key (`MemoryPathPreview`). Voices are opt-in: the microphone (`MemoryMicrophone`) and Simple Voice Chat (`compat.SimpleVoiceChatPlugin`) go into the clip as `VOICE` records and play back in step. Shift+[ and Shift+] jump between keyframes of any kind. A feature-by-feature comparison with Lunar Rewind, Replay Mod and Flashback is in [MEMORY_COMPARISON](MEMORY_COMPARISON.md). Exports can include the clip's interface (chat, scoreboard, boss bars, titles) at the Window resolution, and keyframes now repeat scoreboards and boss bars. Exports also come as shareable GIFs (two-pass global palette, 20 fps, 640 px). Undo and redo (Ctrl+Z, Ctrl+Y) step through every edit. A hand-set lens (zoom and roll keys, kept by new camera keyframes) and frame stepping while paused complete the camera tools. Speed and time-of-day keys (`MemoryKeys`, `core` `MemoryKeyTrack`) ease playback speed (ramps, timelapses) and the sky between keyed moments, in exports too. The viewer also has a player list (`MemoryPlayersScreen`: watch, follow or hide each player), night vision, camera shake for Follow/Orbit/Path, rule-of-thirds guides, camera keyframes marked on the timeline, a themed loading card, a start view behind the recorded player, and clips that hide Aurora's hitboxes, waypoints and block outline unless asked (so exports are clean). Export (`MemoryExportScreen`, `MemoryExport`, `MemoryExportQueue`, `core` `MemoryExportSettings` / `MemoryExportPlan`) renders the in-to-out range or the whole clip through a system or downloaded FFmpeg to MP4, MKV, MOV, WebM or GIF, or to PNG frames without it. It offers a codec and encoder, quality or bitrate, preset or custom size, 1 to 240 fps, motion blur, supersampling, separate audio tracks and a queue of up to 20, on a clock that moves one video frame per rendered frame (`MemoryExportClockMixin`), reading each frame back before the interface is drawn (`MemoryExportCaptureMixin`). Custom resolutions resize `GameRenderer`'s render targets and redirect `Camera` projection/culling (`MemoryExportCameraMixin`) without mutating `Window`, present a centered letterboxed/pillarboxed Blaze3D preview so the progress bar stays unclipped on OpenGL and native Vulkan (`MemoryExportPresentMixin`), survive mid-export OS window resizes, and restore everything on finish, cancel, failure, leaving the clip and shutdown. Game audio (`memoryExportAudio`, on by default) captures Minecraft's own sounds and music via OpenAL Soft's `ALC_SOFT_loopback` (`MemoryExportAudioLibraryMixin`, `MemoryExportAudioEngineMixin`, 48 kHz 16-bit stereo, silencing speakers while exporting), stepping exact per-frame samples synced to the video clock, muxing AAC (MP4) or Opus (WebM) in a stream-copy FFmpeg pass (or saving `audio.wav` beside PNG frames), restoring the real audio device on finish/cancel/failure/leave/shutdown, and falling back to video-only with a toast if loopback is unavailable. Checked on 26.3 (OpenGL and native Vulkan), 26.2 and 26.1.2 dev clients with a portable FFmpeg on the game's `PATH`: exact `ffprobe` dimensions across Window, 720p, 1080p, 1440p, 4K and Vertical 1080×1920 with synced AAC audio (0.0000 s A/V delta), unstretched world frames with no HUD, clean pillarboxed preview and mid-export window resize recovery, and clean restoration after every export. Managed FFmpeg discovery, encoder probing and one-click download (`core` `MemoryFfmpegPlan`, `MemoryFfmpeg`, `MemoryFfmpegDownload`, `MemoryFfmpegScreen`) search `<game dir>/aurora/ffmpeg`, `PATH` and common OS install directories (Homebrew, `/usr/bin`, WinGet, Chocolatey, `%ProgramFiles%\ffmpeg\bin`), probe `ffmpeg -hide_banner -encoders` once off the client thread (selecting `libx264` → `h264_mf` → `libopenh264` → hardware for H.264 and `libvpx-vp9` → `libvpx` for WebM with per-encoder quality flags), and show a themed consent screen before downloading BtbN's LGPL-3.0 build (`win64`, `winarm64`, `linux64`, `linuxarm64`; macOS prompts `brew install ffmpeg` and downloads nothing) with SHA-256 verification, atomic unpack, `MemoryNotices` progress/cancel/error toasts and **Get FFmpeg** / **Remove Downloaded FFmpeg** settings actions (the LGPL binary is downloaded at the player's request and not bundled with Aurora). Checked live on 26.3, 26.2 and 26.1.2 with `PATH` stripped of FFmpeg: consent screen verified at 0.42 and 0.85 opacity, `ffmpeg-master-latest-win64-lgpl.zip` (179.6 MB, SHA-256 verified) installed in 7.24–7.55 s, probed `h264_mf` + `libvpx-vp9`, exported valid `ffprobe`-checked MP4 (H.264 + AAC), WebM (VP9 + Opus) and GIF on all three lines, and removed cleanly. Loading now continues past the target until the world exists, so a paused jump to the very start of a recording that began on joining (an empty first keyframe) no longer waits on "Seeking…". Checked on 26.1.2, 26.2 and 26.3 singleplayer dev clients with `-Daurora.memory.verify=true`: every clip started at a keyframe and every record read back with the session's codecs; the viewer played, sought, followed and left a clip on all three.

Reach Display samples the local vanilla pick on Fabric's client entity attack callback.
It measures the player's own action without waiting for damage confirmation. Misses leave
the previous value alone. The reading and background fade together over the final 1.5 seconds
of five and clear when the feature is disabled or the local player changes.

Media Controls remains off by default. Desktop playback shortcuts continue to use each platform's player controls. Local Music streams Ogg Vorbis, WAV and AIFF tracks from the game's `music` folder on a worker, with seek, volume and a Now Playing preview. Live Spectrum visualizes local playback or, with separate machine-only permission, the default Windows output mix. The Windows monitor stops when both the preview and HUD are hidden. [Settings and privacy details](SETTINGS_TREE.md).

Appearance includes session-only borderless window modes and Transition Speed. Pack Tweaks can use camera-directed sampling in place of temporal blur. Short custom-font labels share bounded per-thread layout and width caches keyed by source, style, language, font and reload generation. The cache yields when the font lifecycle hook is unavailable. [Validation notes](reports/2026-12-17-media-and-motion.md).

Each feature has its own fair-play class, mixin bindings and reset. When a mixin fails, the feature displays a warning.

Aurora windows keep their 460×308 size; on screens under 300 px tall the margin to the screen edge is 6 px instead of 12, and a shrunk main window shows its sidebar as an icon rail so the content column gets the room (GUI scale 4 at 1080p: 396×202 instead of 334×190); since 2026-12-09 the icon rail is the sidebar at every size, so the full window's column is 396×252. `WindowViewportMatrixTest` checks every GUI scale on 768p, 1080p, 1440p and 4K (2026-11-23).

UI cache refinement crops static captures to their panel/body bounds, keeps
unified chrome through screenshot suppression, retires screen textures after
deferred draws, and reuses one prepared setting-tooltip layout. The optional
native probe now measures open-screen extraction and cache payload separately
from gameplay overhead. [Implementation and measured limits](reports/2026-11-17-ui-cache-refinement.md).
Keystrokes has two key styles: Flat (default, Lunar-style legend on a flat coloured face) and cached Cherry-profile 3D keycaps; legends are row-sized and centred on their visible ink.

SDF rendering is the only path for Aurora's custom text, hitboxes and block outlines on all three
lines (owner, 2026-11-19; the opt-in toggles were removed). Text keeps raster layout; hitboxes and
block outlines use vanilla's translucent line pipeline with Aurora's distance-field shader
(anti-aliased edge, round caps). Bitmap text and vanilla lines remain only as the session fallback
when SDF cannot run ([ADR 0010](adr/0010-opt-in-sdf-text-with-vanilla-layout.md)). Checked in-world on 26.1.2, 26.2 and 26.3
(OpenGL; 26.3 also native Vulkan) at widths 0.5, 2 and 5.
Since 2026-11-20 SDF text also runs with ImmediatelyFast, which 3.6.0 stood it down for: ImmediatelyFast's
font atlas resizing enlarges Aurora's SDF pages too, and glyph texture coordinates now use each page's actual
size. Deferred font preparation no longer stands down for ModernFix, which owns no font set work
([report](reports/2026-11-20-sdf-immediatelyfast.md)).
SDF text and shader-drawn UI shapes also wait for the Shader Loader's first apply before judging their
shaders: with RRLS, a first draw that came before it turned both off for the session (observed in 1 of 9 boots
in the initial 26.3 pass, and deterministically under an early lookup on all three lines), and now only a
failure after the apply does ([ADR 0010](adr/0010-opt-in-sdf-text-with-vanilla-layout.md),
[report](reports/2026-11-20-sdf-immediatelyfast.md#rrls-sdf-text-and-the-first-shader-apply)).

Gradient Dithering (Settings → World & HUD, on by default, cosmetic) adds an 8x8 ordered dither of
under half an 8-bit step to the sky, sunrise glow, End sky, clouds and terrain (vanilla and
Sodium), so dusk skies, fog and dark scenes stop banding; GUI and HUD are never dithered. It
stands down for VulkanMod and while an Iris shader pack is in use. Checked on 26.1.2, 26.2 and
26.3 (OpenGL; 26.3 also native Vulkan); [evidence](reports/2026-11-20-gradient-dither.md).

Smooth Fog (Settings → World & HUD, off by default, cosmetic) replaces Minecraft's linear distance fog
ramp with a cubic Hermite S-curve over the exact same start and end distances, composing cleanly
with Sodium and Gradient Dithering in one pass; it stands down for VulkanMod and while an Iris
shader pack is in use. Checked on 26.1.2, 26.2 and 26.3 (OpenGL; 26.2 and 26.3 also native
Vulkan); [evidence](reports/2026-11-21-aurora-262-perf-and-smooth-fog.md).

Effect Expiry alerts use the same rounded-up seconds as the potion HUD. Warnings begin at the
configured tick boundary, disappear on refresh above it, and ignore infinite effects. Crowded
lists use compact columns, with the soonest expirations first and a count for any that cannot fit.

Inventory HUD (`inventory_hud`, off by default, Vanilla equivalent) renders the player's 27-slot
main inventory — and optionally the 9-slot hotbar — as a draggable, scalable HUD module with
compact packing, optional stack-count hiding, and empty-state auto-hide. Solid shows a
panel with slot dividers. None shows only the items.

HUD background menus offer None and Solid. Only Armor HUD and Potion HUD also offer
Vanilla. Inventory HUD, Scoreboard and Now Playing default to Solid. Loading a config
or applying a profile changes unsupported Vanilla backgrounds to Solid while keeping
the saved panel colors.

Nametags groups third-person visibility, shadow, background, scale, ping, totem counts and Aurora logos. The master switch preserves these preferences and only controls local display. Share Aurora Logo stays installation-wide. The Ping and Totem Pop Counter features retain their own HUD settings. Ping's tab-list readout widens its slot for three-digit latencies and supports an optional "ms" suffix and text shadow. Tab List stays under Settings → World & HUD, with header, footer, player head, highlighting and background controls.

Pack Tweaks additions bring Blaze3D world post-processing (frame-rate-independent temporal motion
blur and colour saturation, zero shader cost at neutral defaults), client-side Local Time and
Local Weather (vanilla-equivalent, off by default), Custom Skies (sky presets/color, celestial
toggles, star brightness, void dark-disc hiding), and first-person Fire Overlay controls.
Classic Damage Tilt and its strength now live only in Animations. Older Pack Tweaks settings
no longer cancel or scale the 1.8 roll. Classic Damage Tilt uses its own strength even when
Minecraft's Damage Tilt is zero. Turning off Classic Damage Tilt or Animations restores
Minecraft's saved setting. The preview waits for item data before showing held items.
The Animations preview also owns its held item models, so opening it with Ephemera
leaves other players' empty hands empty. Custom eating animations bring food to the
mouth on a slower rhythm without changing the time it takes to eat. Other players keep
that motion when they swap to food and eat at once: servers before 26.3 send the use flag
ahead of the held item, vanilla then loses the use time, and `RemoteItemUseMixin` keeps
counting it for rendering. Eating & Item Use pairs the first- and third-person controls.

Per-Sound Volume (Settings → General, cosmetic, 0–100% attenuation only) lets players lower or mute
individual Minecraft sounds through a searchable mixer with customized, recently played, and
common-sound lists across 26.1.2, 26.2, and 26.3, strictly clamped to 0–100% so sounds can never
be amplified above vanilla.

Streamer Mode (Features → Streamer Mode, off by default) masks your username (with a custom alias across title screen, tab list, chat, and
nametag), replaces your own skin with the default Steve skin, masks server addresses on Direct
Connection, Edit Server, ConnectScreen, raw-IP server list entries and chat, hides coordinates on
Info HUD and Minimap, and optionally replaces other players' nametags, tab-list entries, and chat
mentions with customizable numbered/colored opponent labels. Hide Opponent Names also covers
Pulsar’s dashboard, new Memory offers and generated fight titles in Memories, including search.
Custom titles, markers, files and exported reports retain their content.
Info HUD checks the four location rows before reusing cached text. Changes to coordinate
visibility apply on the next draw, and a fully hidden readout leaves no empty background.

Chat Suite (`chat`, Modules grid, off by default, vanilla-equivalent) adds compact duplicate
messages (`[xN]`), local timestamps (`HH:mm`, `HH:mm:ss`, 12-hour), inline online player chat heads
via vanilla `PlayerSprite`, and an in-chat search filter. Resizing chat preserves the query, selection
and keyboard focus. `Ctrl+F` selects the query for replacement. While searching, Up and Down leave
the outgoing draft alone, Enter returns to that draft, and Escape also clears the filter.
Recalling a previous message with Up keeps the message field focused.
Other options include right-click / `Ctrl+Click` message copying, a hold-to-peek keybind
(`key.aurora.chat_peek`), configurable history limits up to 5,000
lines, and atomic per-server chat history persisted off-thread via `AtomicJsonWriter`. Never sends
messages or packets.
Changing Streamer Mode refreshes earlier chat lines, including search matches and copied text.
Turning it off restores earlier unmasked lines. Messages already masked on arrival stay masked.
Opponent matching uses the current online player list. Refreshing the display leaves saved chat
and logs untouched.

Per-Server Profile Auto-Switching adds server address bindings (comma-separated hostnames, IPs,
ports, and `*` wildcards such as `*.hypixel.net`) in `ProfileOptionsScreen` and `ProfileManager`.
Joining a matching multiplayer server automatically switches to the most specific bound profile,
and disconnecting restores the prior profile unless the player manually switched profiles mid-session.
Profiles with bound servers show a globe indicator badge and are searchable by server pattern in
`ProfileManagerScreen`.

Screenshot Manager (`Settings → Tools → Screenshots`) adds a themed in-game gallery for
`screenshots/` with async thumbnail/preview decoding and deferred frame-boundary texture eviction
(`UiLayerCache.beginFrame()`), filename search, inline rename with validation, press-again delete
confirmation, and OS clipboard image copy. Crop and Redact export a new sibling PNG.
Ctrl+F selects the search text. Back returns to the filtered gallery and keeps the same
screenshot selected if it still matches. Done closes the manager. Resizing or canceling
Crop or Redact preserves a pending rename. New names allow up to 120 characters before
the extension, and existing longer names are shown in full in the editor.
In Redact, drag to cover an area or use **Add mask**. Click a mask or use Page Up
and Page Down to select it, use arrows to move it, Shift + arrows to resize it,
and Delete or Backspace to remove it.

**Settings → Keybinds → Aurora Keys → Key Portability** checks Aurora bindings and profile
hotkeys across 26.1.2, 26.2 and 26.3. Individual Aurora keybinds show warnings when their
scancodes lack support on a version. The diagnostics report also lists those warnings.
Keep each version's vanilla `options.txt` with its installation so GLFW options loading
doesn't encounter SDL-only key names.

**Settings → Diagnostics → Support** keeps the last five completed diagnostics benchmarks in
`config/aurora-diagnostics-history.json`. **Copy Diagnostics** summarizes changes from the
previous run. **Copy Diagnostics Diff** copies the comparison of the two most recent runs,
including frame times, UI fills, and mixin and feature health changes.

Pulsar integration adds Phenomena's analytics and recording as Aurora's 40th
feature, off by default. Its configuration and six-tab dashboard follow Aurora's
profile, input and theme contracts. `CombatBreakdown` adds PvP analysis for 1.9+
Sword/NethPot/SMP and Shield/Axe combat (exchange openers & trades, sprint-reset
cadence, attack-charge discipline, shield-disable punish & axe-to-sword swap speed,
health/absorption timeline & burst pacing, turning points and fact-backed takeaways)
across the in-game dashboard, format-v7 offline HTML reports and Aurora Launcher,
paired with tick-capture caching, O(N) incoming sweeps and single-pass report hashing.
See [Pulsar](PULSAR.md) for workflows, source provenance and storage compatibility.
Acceptance and council review are tracked in
[the integration report](reports/2026-11-14-pulsar-integration.md).

Aurora and Pulsar text fields share bounded undo/redo history; see [text-field behavior](DESIGN_LANGUAGE.md#1112-text-field).

Keybind conflict warnings (`KeybindConflicts`, `KeybindConflictLookup`, `KeyBindsListEntryConflictMixin`) surface duplicate bindings across Aurora's `KeybindSetting` rows, profile hotkeys (`ProfileManagerScreen`, `ProfileOptionsScreen`), and Minecraft's vanilla Controls screen (including profile hotkeys and default-vs-default collisions involving Aurora bindings, while leaving F3 debug sub-keys and plain-vs-combo `KeyCombo` pairs distinct). Checked in a disposable 26.3 dev client at factory (0.42) and high (0.85) opacity plus 854×480 narrow viewport across Zoom, Sprint & Sneak, Pulsar, Profiles, Profile Options, and vanilla Controls.

Vanilla HUD control (`vanilla_hud`, off by default, vanilla-equivalent) exposes Minecraft's boss bar, action bar, titles, subtitles, toasts, and advancement pop-ups in Aurora's HUD editor (`VanillaHudLayout`, `VanillaHudModule`, `VanillaBossBarMixin`, `VanillaHudOverlayMixin`, `VanillaToastMixin`) so each can be moved, scaled, or hidden independently across 26.1.2, 26.2, and 26.3. Checked in a disposable 26.3 singleplayer dev client across settings detail (0.42/0.85 opacity and 854×480), HUD editor off/on, live moved & scaled overlays, and selective hiding.

Roadmap steps 1–3 and the 26.1.2, 26.2 and 26.3 ports are merged through PRs
#1–#12. The owner authorized autonomous GitHub integration and publication.

Step 5 is merged in [PR #13](https://github.com/kalibsolomon-pixel/Aurora-Client/pull/13): core → ports, with all
Minecraft/Fabric code and resources under `adapters/minecraft-26.3/`. Five ports
serve real core consumers: draw coverage, text measurement, frame clock, key
state and world identity. Every mixin and the entire glass renderer belong to
the adapter. Root Gradle commands and the native UI pipeline are preserved.

Step 5.5 adds the 26.1 and 26.2 adapters to this tree, with 188 shared
Minecraft-facing implementations and common assets. Version-specific rendering,
mixins and input stay in native adapters. One shared registry owns all 39
features. `python tools/parity.py` builds/tests all three lines; each output is
isolated under `build/minecraft-<version>/libs/`.

The Java suite discovers 660 tests on 26.1.2/26.2 and 662 on 26.3 (one opt-in
stress test skipped per line). All 42 Python release/default/parity tests pass.
The build checks native dependency exclusion and shared/native source ownership,
and includes core and ports in each runtime artifact.

## Distribution

The published checkpoints have independent source commits and release checks:

| Minecraft | Aurora | Maintenance after publication |
|---|---|---|
| 26.1.2 | [3.2.2](https://github.com/kalibsolomon-pixel/Aurora-Client/releases/tag/v3.2.2) | Full parity from the next release (ADR 0008) |
| 26.2 | [3.2.3](https://github.com/kalibsolomon-pixel/Aurora-Client/releases/tag/v3.2.3) | Full parity from the next release (ADR 0008) |
| 26.3 | [3.3.0](https://github.com/kalibsolomon-pixel/Aurora-Client/releases/tag/v3.3.0) | All feature work; includes step 5 |

There was never a universal-JAR decision, and ADR 0008 keeps it that way. The
owner's 2026-11-11 revision goes further than the earlier checkpoint publication:
from the next release onward, artifact availability and feature maintenance are
joined — every line from 26.1 onward builds from one source tree and receives all
feature work. Published JARs stay immutable; parity applies to future releases.
Filenames identify both Aurora and Minecraft versions. Release tags remain
`v<aurora-version>`; every artifact has its own exact source and digest.

All three versions are published. Each immutable JAR passed anonymous
redownload and digest/identity checks. [Published artifact identities and
acceptance](releases/PUBLISHED_2026-11-11.md) record the exact source and SHA-256.
Every publication uses the protected release workflow and a verified draft.
The Latest label selects 26.3; PR #14 applies that choice at publication too.

[3.4.0](https://github.com/kalibsolomon-pixel/Aurora-Client/releases/tag/v3.4.0)
is published and Latest: all three lines built from one commit,
[7b51088](https://github.com/kalibsolomon-pixel/Aurora-Client/commit/7b510887c67a3884bd1ef300c7ac344d4a027505).
Publication required all fourteen native matrix rows and the unchanged overhead
gate, bound to runtime/build/pin inputs, then verified every JAR through handoff,
draft and anonymous public redownload. [Artifact identities](releases/PUBLISHED_2026-11-11.md#340-parity-release).

3.5.0 is the next parity release: step 6 shader-drawn shapes, the settings,
profiles, search, text, title-screen and key-combo work, the ADR 0009 performance
optimizations and the UI polish overhaul ([notes](releases/RELEASE_NOTES_3.5.0.md),
[overhaul report](reports/2026-11-14-ui-polish-overhaul.md)). All fourteen matrix rows
passed with six reports each and every judged run within budget
([evidence](releases/evidence/3.5.0-parity.json)); it publishes through the protected
workflow.

3.5.1 follows it: Pulsar analytics (PR #39), the Scoreboard HUD, Armor HUD strip,
alert HUD modules and Hit Color styles (PR #36), and the owner's pre-release polish
(PR #40: one window size, accurate hit areas, centred crosshair previews, the reload
overlay/title fade switches and entity smoothing removed, Better Hitreg trimmed to its
custom delay) ([notes](releases/RELEASE_NOTES_3.5.1.md)). All fourteen matrix rows
passed with six reports each; judged runs 0.129-0.150 ms mean and at most 0.234 ms p95,
zero fills and glass ([evidence](releases/evidence/3.5.1-parity.json)). A first matrix
attempt found that profiles saved before 3.5.1 logged a warning per removed field; restore
now skips those retired fields quietly.

3.6.0 follows: the Animations pass and regroup (PR #67), SDF-only text, hitboxes and block
outlines (PR #68), HUD colour options (PR #69), Potion HUD vanilla layouts (PR #71), the
rounded-tip logo (PR #70) and the UI depth/bevel/polish work since 3.5.1
([notes](releases/RELEASE_NOTES_3.6.0.md)). The matrix found three release blockers from
SDF-only lines and text, fixed before publication: hitboxes for every loaded entity (now
frustum-culled, with cheaper boxes), VulkanMod recompiling the line and shape shaders every
frame (now cached), and ImmediatelyFast garbling vanilla text with SDF text (SDF text now
stands down for it). Fixtures are now native worlds per line. All fourteen rows passed with
six reports each; judged runs at most 0.222 ms mean and 0.290 ms p95, zero fills and glass
([evidence](releases/evidence/3.6.0-parity.json)).

3.7.0 follows: Gradient Dithering (PR #83), Smooth Fog and the 26.2 performance pass (PR #89),
Entity & Block-Entity Occlusion Culling (PR #84), GUI Glint Baking, Flat Faces, Layering and
Left-to-Right Text fast paths (PR #78–#80, #85, #87), SDF compatibility with ImmediatelyFast
and RRLS (PR #81, #86), fixed square corners and layout/spacing polish (PR #73, #88), the
Pulsar PvP analytics/performance/layout/v7 HTML report overhaul (PR #90), and an overall world,
HUD, font and UI-baking efficiency pass ([notes](releases/RELEASE_NOTES_3.7.0.md)). The release
matrix caught a 26.2 native Vulkan crash under Sodium 0.9.2 when Gradient Dithering/Smooth Fog
twins dropped `"sodium"` from their pipeline namespace (fixed by preserving `aurora_sodium` so
Sodium's `VulkanPipelineMixin` attaches push constants). All fourteen rows passed with six
reports each; judged runs 0.034–0.089 ms mean and at most 0.167 ms p95, zero fills and glass
([evidence](releases/evidence/3.7.0-parity.json)).

3.8.0 follows: Vanilla HUD Control, Inventory HUD, Chat Suite, Media Controls & Now Playing HUD,
Pack Tweaks post-processing/skies/local time & weather, Tab List & Nametag polish, Per-Sound Volume,
Streamer Mode, Keybind Conflict Warnings, Per-Server Profile Auto-Switching, Screenshot Manager,
Folder-Aware Resource Pack Manager, Pulsar accuracy pass, and Ephemera `ObjectShare` integration
([notes](releases/RELEASE_NOTES_3.8.0.md), [evidence](releases/evidence/3.8.0-parity.json)).

3.8.1 follows: Ephemera-first engine & frame-pacing ownership (PR #111), Smooth Camera removal plus
the stress-test pass fixing 11 feature Reset prefix lists, dead/hidden settings, Escape popup
handling, Aurora-only text-scope hitboxes, and small-scale Waypoint Editor / Resource Pack Manager
layouts (PR #109), and retiring `smoothCamera` / `smoothCameraStrength` in `ProfileFieldSet` so
existing profiles upgrade without warnings ([notes](releases/RELEASE_NOTES_3.8.1.md)). All fourteen
rows passed with six reports each; judged runs 0.031–0.128 ms mean and at most 0.229 ms p95, zero
fills and glass ([evidence](releases/evidence/3.8.1-parity.json)).

3.9.0 follows: the owner's 2026-11-22 feedback (PR #113): Media Controls and Now Playing working on
Windows, with album art; Per-Sound Volume applied to one-shot sounds; one health-plus-absorption
number on the Health HUD; square Armor HUD slots growing away from the centre; a Potion HUD that
wraps toward the centre (Effects per Line); SDF text edge fix; Pack Tweaks' Lava Clarity fire switch
retired into Hide Fire Overlay; modifiers that start combos waiting for release. Also the
unbound-item-components crash fix (PR #114) ([notes](releases/RELEASE_NOTES_3.9.0.md)). All fourteen
rows passed with six reports each; judged runs 0.034–0.114 ms mean and at most 0.263 ms p95, zero
fills and glass ([evidence](releases/evidence/3.9.0-parity.json)).

3.10.0 follows: the 2026-11-23 code-review reliability pass (PR #116), compact icon-rail Settings
window on short/high-scale screens (PR #118), six-page Settings reorganisation splitting Display
Settings into individual catalog features (PR #119, PR #120), full-screen Resource Pack Manager
layout (PR #117), removal of Aurora's frame pacer, frame rate limiters, low latency and Reflex in
favour of Ephemera (PR #121, with the 10 removed profile fields retired in `ProfileFieldSet`), and
tiered linear-filtered title-screen Aurora logos (PR #122) ([notes](releases/RELEASE_NOTES_3.10.0.md)).
All fourteen rows passed with six reports each; judged runs 0.038–0.109 ms mean and at most
0.202 ms p95, zero fills and glass ([evidence](releases/evidence/3.10.0-parity.json)).

3.11.0 follows: Block Overlay edge tracing (PR #124), 28% smaller JARs with faster hot paths
(PR #125), Pulsar reduced to reach, aim and jump resets (PR #127), five-page Settings and a compact
Crosshair page (PR #128, #129, #140), Hit Color flash length (PR #130), the config safety net and
crash attribution (PR #132, #133), shared list states, Ctrl+F, faster tooltips and full setting
descriptions (PR #134, #135), motion tokens, springs and genie transitions (PR #136, #139), keyboard
navigation and the overflow sweep (PR #137, #138), tiered ceramic glaze and full-strength accent icons
(PR #141, #142), the re-proportioned pack manager without the browser card (PR #126, #143), drag to
reorder for packs and servers (PR #145), and release fixes for Full Bright's saved gamma, CI caching
and opaque title-screen notices (PR #144, #146) ([notes](releases/RELEASE_NOTES_3.11.0.md)). Crash
attribution and the safety net were checked live in a disposable 26.3 client with a forced crash and a
corrupted config. All fourteen rows passed with six reports each; judged runs 0.030–0.095 ms mean and
at most 0.172 ms p95, zero fills and glass ([evidence](releases/evidence/3.11.0-parity.json)).

Window frames now use a cached, content-clipped bevel with one fixed strength, a little lighter than the former Subtle level (the Window Bevel setting and its levels were retired on 2026-11-18). Below full opacity the rim stays as clear as the window and the glass pass bends the backdrop across the frame band. Since 2026-11-18 every window keeps a 10 px frame room, so the band is never squeezed by content (it may take up to 6 px) and content keeps a 4 px gap from it (DESIGN_LANGUAGE "Frame room").

## Acceptance and contributor readiness

See [step 5.5 evidence](port/step-5.5.md), [step 5 evidence](port/step-5.md)
and [the compatibility matrix](MOD_MATRIX.md).
Iris is tested only on OpenGL. Native Vulkan has its own baseline/performance
rows. Beryl is a possible separate shader-mod check; no Fabric 26.3 version was
returned by its Modrinth version query, so it is not advertised as tested.

The automatic benchmark now waits for the world with no screen open before
starting. It keeps two warm-up runs, four judged runs and the unchanged 0.25 ms
mean / 0.40 ms p95 budget. Earlier failed measurements remain in the history;
passing results must name the current candidate and fixture.

Contributor guidance, issue forms, a PR template, an updated architecture guide
and a security reporting policy are included. GitHub private vulnerability
reporting is enabled. Older engineering reports and superseded status documents
are retained in `docs/history/`.

## Remaining direction

Step 6 (shader-drawn shapes) is merged, PR #21: live rounded shapes draw
through a native GUI pipeline by default, with a
CPU fallback. Evidence and its limits are in the [step 6 report](reports/2026-11-11-step-6-baseline.md).
Caches are retained until measurement supports removing one. Step 7 (Apollo restrictions, then friends/status,
possible NeoForge and limited optimizations) remain future work. No new gameplay
features are included in this restructure. Apollo licensing/detection needs
verification before implementation. Third-party notices follow the published
upstream licenses and are not new permission claims.

## Step 8: client optimizations (in progress)

[ADR 0009](adr/0009-client-optimizations-aurora-owns.md) supersedes ADR 0005's scope rule: measured
optimizations ship on by default under the `performance` feature, stand down for mods that
own their area, and only the ones with a visible trade-off get a row on Settings → Performance.
PR 1 (`feat/perf-foundation`) adds the stand-down mechanism and four loading optimizations;
[evidence](reports/2026-11-12-perf-loading.md). PR 2 (`feat/perf-cpu`) adds four per-frame CPU
optimizations and records two that were measured and dropped; [evidence](reports/2026-11-12-perf-cpu.md).
PR 3 (`feat/perf-atlas`) frees uploaded sprite mipmaps and drops animated sprite ordering;
[evidence](reports/2026-11-12-perf-atlas.md). PR 4 (`feat/perf-maps`) caps the minimap's motion
repaints at 60 Hz and drops two map ideas that had nothing to save; [evidence](reports/2026-11-12-perf-maps.md).
PR 5 (`feat/perf-world-render`)
records the world-render measurements: the section copy cache and particle culling were dropped,
and the GPU-side items wait for GPU-bound tester evidence; [evidence](reports/2026-11-12-perf-world-render.md).
`perf/client-throughput` profiles the owner's reference instance: faster world map region I/O,
capture queue and north-up repaints, no per-frame font scale scan, hitboxes only at vanilla render
distance, GUI Layering and Left-to-Right Text fast paths, and HUD/crosshair trims;
[evidence](reports/2026-11-20-perf-reference-instance.md). `perf/vanilla-hotpaths-2` follows with
block-transferred map regions, fewer GUI layer and text allocations, and startup stand-down of those
optimizations for Dynamic FPS, Polytone, Gnetum, Modern UI and Caxton;
[evidence](reports/2026-11-20-gui-text-map.md).
GUI Glint Baking redraws glint-only GUI items when the glint has moved, not every frame
(never at glint strength 0), pixel-identical; [evidence](reports/2026-11-20-gui-glint-baking.md).
Entity & Block-Entity Occlusion Culling (`perfEntityOcclusion`) skips extracting entities and
contained block entities that a settled full-cube opaque terrain layer certainly hides from the
camera, stands down for `entityculling`, and is pixel-identical across all 11 verification scenes
on 26.1.2 OpenGL, 26.2 OpenGL and 26.3 native Vulkan; [evidence](reports/2026-11-20-entity-occlusion.md).
GUI Flat Faces skips exact zero-area (edge-on) quads inside GUI item atlas draws across all three
lines, pixel-identical; [evidence](reports/2026-11-20-gui-flat-faces.md).
Performance follow-ups (`fix/perf-followups`): `HitboxRenderer` follows main-world visible entities after
vanilla, Sodium, EntityCulling and Aurora occlusion (`HitboxVisibleEntitiesMixin`); `CrosshairRenderer` and
target hitboxes reuse vanilla's block-clipped `crosshairPickEntity`; Item Physics tracks frame-rate-independent
landing ease and settled state per `ItemEntity` (`ItemPhysicsSmoothing`); and `AuroraTitleScreen` waits for
`EntityModelSet` under RRLS.
Aurora 26.2 performance pass (`perf/aurora-262-pass`): upgraded `EntityOcclusion` with direct chunk-section
reads, cross-frame `terrainStamp` block-solidity caching, exact sweep-decision caching and tick/packet-invalidated
leash tracking (`OcclusionLeashMixin`), cutting its render-thread share from 8.8–12.9% to 0.0–1.0% on the
owner's 26.2 instance; added 26.2 OpenGL dispatch caching (`perfGlDispatch`: texture mip-range, per-pass
`glDrawBuffers`, single-target `FrameBufferCache`, `VertexArrayCache$Separate` identity lookup; -3.6% to -7.8%
median frame time, pixel-identical); measured and dropped `DynamicAtlasAllocator` and 26.1/26.3 OpenGL dispatch
hooks that showed no reliable gain; [evidence](reports/2026-11-21-aurora-262-perf-and-smooth-fog.md).
Ephemera integration (`feat/ephemera-integration`): yields overlapping ADR 0009 engine hooks to `ephemera`,
connects zero-compile-coupling Fabric `ObjectShare` bridges (`EphemeraBridge`) for direct SDF glyph/line
native fast-write delegation and live `Ephemera Engine` controls under Settings → Performance, eliminates
steady-state `WeakHashMap` locking in `AuroraFontQuality.beginFrame`, increases `WorldGeometryBuffers`
staging capacity (`64 KiB`), and hoists config/stationary-entity checks in `HitboxRenderer`.
In-house hot paths (`perf/inhouse-hot-paths`, stacked on the Ephemera integration): SDF glyph texture
coordinates are computed once per atlas cell instead of per draw; world lines pack their colour once per
line or box (`setColor(int)`, byte-identical); `WorldGeometryBuffers` reuses per-type slots instead of a map
rebuilt every frame (`RenderType.prepare()` still runs per frame: it captures the model-view and scissor);
the Ping HUD keeps its label until the latency changes; and the copied diagnostics report gains an
`Ephemera:` line with its status and whether the direct fast-write bridge is active. The allocation-free
frustum fallback was not done: 26.2/26.3 expose only `Frustum.isVisible(AABB)`, so it would need a new mixin.

## Next work

The rendering/HUD follow-up from `feat/render-hud-quality` is merged (PR #36):
the odd-radius motion blur alias is reproduced and fixed across the three
OpenGL adapters and native 26.3 Vulkan; unused font preparation is deferred
with measured reload gains, while the selected family stays eager. The reload
overlay and title fade switches were later removed (2026-11-15), so resource
reloads behave as vanilla. [Investigation and evidence](reports/2026-11-12-render-hud-quality.md)
track the remaining HUD work, FPS comparison and acceptance checks.

Step 5.5 (ADR 0008) is complete; step 6 (shader-drawn shapes) is merged, PR #21.
The earlier 26.3 OpenGL overhead failure was resolved before 3.3.0 publication;
the failed historical measurements remain documented. Broader release validation
should add a packaged-client launcher boot, multiplayer and another GPU or
lower-end machine. Vulkan shader-mod support requires a separate pinned build
and shader-pack checks. A broken-feature indicator on grid cards remains a
small UI proposal, not part of the completed restructure.

The SDF line option for hitboxes and block outlines (PR #61, off by default) and the council UI polish pass (PR #62) are on master for the next release. The council pass ended at a unanimous 8 overall from five vision reviewers after 15 rounds, with every round's click and hit-box checks passing ([report](reports/2026-11-18-ui-polish-council.md)).
