# Tested mod matrix

This file records which combinations of Minecraft, renderers and mods were tested with Aurora. Every release checks OpenGL on each version and includes extended coverage where the runtime changed as described below.

## Minecraft 1.21.11 (2026-12-21, unreleased)

The remapped JAR joined a fresh singleplayer world on Java 21 with Fabric
Loader 0.20.1 and Fabric API 0.141.4+1.21.11. The [pinned sets](../tools/matrix/pins-1.21.11.json)
covered OpenGL with Fabric API alone, the performance stack, Sodium with Iris,
and a separate VulkanMod run. All four runs accounted for all 199 mixins and
passed the overhead budget across the four measured samples after two warm-ups.
A separate development run exercised a glint item in the hotbar and the Zoom
screen in Dark mode at 960×650 (82% opacity) and 1280×930 (100% opacity).
Multiplayer and shader packs were outside the scope of these checks.

## Aurora nametag sharing (2026-12-19)

A 26.4.1 dev client connected to three loopback setups with **Share Aurora Logo** on
and off. A temporary server plugin read the brand and raw skin parts after login.

| Connection | Sharing on | Sharing off |
|---|---|---|
| Paper 26.4.1 build 76 | `fabric,aurora`, 255 | `fabric`, 127 |
| Velocity 4.4.1 → the same Paper server | `fabric,aurora`, 255 | `fabric`, 127 |
| ViaVersion 5.13.2 on Purpur 26.3 build 2662 | `fabric,aurora`, 255 | `fabric`, 127 |

All seven skin layers were enabled. Each sharing-on diagnostic boot saw the flag on
the local avatar. These offline-mode fixtures did not test public server policies,
disguise plugins or whether a particular proxy forwards the flag to every viewer.

## 3.14.4 verification

On December 21, 2026, [all 24 combinations](releases/evidence/3.14.4-parity.json)
passed on Windows with Java 25 and a Radeon RX 9070 XT. Each version used a
disposable single-player world, factory Aurora settings, 12-chunk render
distance, VSync and a 120 FPS cap. All five versions ran OpenGL alone, with
the performance mods and with Sodium and Iris. The Vulkan tests used VulkanMod
on 26.1.2 and native Vulkan alone and with the performance mods on later versions.
The HUD was visible on both renderers on each version.

Each client closed normally after six reports. After two warm-ups per launch,
all 96 measured reports passed. The highest CPU mean was 0.178 ms per frame
and the highest p95 was 0.379 ms. All measured reports recorded zero UI fills
and zero glass captures. Aurora logged no warnings or errors.

Minecraft logged offline account and Realms errors. VulkanMod again logged two
invalid `terrain_earlyZ` paths and a missing Normal vertex element on 26.1.2.
These runs did not cover authenticated multiplayer, Realms or shader packs.

## 3.14.3 verification

On December 20, 2026, [all five OpenGL baselines](releases/evidence/3.14.3-parity.json) passed on Windows with Java 25 and a Radeon RX 9070 XT. Each client loaded a disposable, version-matched single-player world with factory Aurora settings, a 12-chunk render distance, VSync and a 120 FPS limit. The HUD was visible on all five versions. Each client produced six reports and closed normally.

After two warm-ups per version, all 20 measured runs stayed within budget. The highest mean CPU time was 0.105 ms per frame and the highest p95 was 0.200 ms. All measured runs recorded zero UI fills and zero glass captures. Minecraft logged offline account and Realms errors. Aurora reported healthy features and logged no warnings or errors. These runs covered OpenGL single-player without third-party mods.

## 3.14.2 verification

On December 19, 2026, [all five OpenGL baselines](releases/evidence/3.14.2-parity.json) passed on Windows, Java 25 and a Radeon RX 9070 XT. Each disposable single-player world used factory Aurora settings, a 12-chunk render distance, VSync and a 120 FPS limit. All five clients reported healthy features and closed normally. Across 20 measured runs after warm-up, the highest mean was 0.080 ms per frame and the highest p95 was 0.170 ms. No run recorded UI fills or glass captures after warm-up.

These offline boots did not exercise authenticated multiplayer, Realms, Vulkan or third-party mod combinations. Minecraft logged offline account and Realms errors. Aurora logged no warnings or errors.

## 3.14.1 verification

On December 18, 2026, all 24 [required combinations](releases/evidence/3.14.1-parity.json) passed on Windows 11, Java 25 and a Radeon RX 9070 XT. Each used factory Aurora settings in a disposable single-player world with 12-chunk render distance, VSync on and a 120 FPS limit. After two warm-ups per combination, all 96 measured reports passed the CPU, fill and glass limits (0 fills, 0 glass captures). The highest mean was 0.107 ms per frame and the highest p95 was 0.214 ms.

All five versions ran OpenGL alone, with the performance stack and with Sodium and Iris. Minecraft 26.2 through 26.4.1 also ran native Vulkan alone and with the performance stack. The 26.4.1 stack omits Mod Menu and Placeholder API pending a compatible dependency pair.

On 26.1.2, the separate VulkanMod run logged the same two invalid `terrain_earlyZ` paths and missing Normal vertex element seen in 3.13.6 and 3.14.0. It completed all six reports and exited normally. No Aurora health failures or Aurora warnings were reported. These offline runs do not exercise Realms, authenticated multiplayer or shader packs.

## 3.14.0 verification

On December 18, 2026, all 24 [required combinations](releases/evidence/3.14.0-parity.json) passed on Windows 11, Java 25 and a Radeon RX 9070 XT. Each used factory Aurora settings in a disposable single-player world with 12-chunk render distance, VSync on and a 120 FPS limit. After two warm-ups per combination, all 96 measured reports passed the CPU, fill and glass limits. The highest mean was 0.099 ms per frame and the highest p95 was 0.249 ms.

All five versions ran OpenGL alone, with the performance stack and with Sodium and Iris. Minecraft 26.2 through 26.4.1 also ran native Vulkan alone and with the performance stack. The 26.4.1 stack omits Mod Menu and Placeholder API pending a compatible dependency pair.

On 26.1.2, the separate VulkanMod run logged two invalid `terrain_earlyZ` paths and a missing Normal vertex element, also seen in the 3.13.6 logs. It completed all six reports and exited normally. No Aurora health failures or Aurora warnings were reported. These offline runs do not exercise Realms, authenticated multiplayer or shader packs.

Earlier parity-candidate results are in [step 5.5 acceptance](port/step-5.5.md).
The earlier [step 5 acceptance](port/step-5.md) resolved the initial 26.3
OpenGL overhead failure before 3.3.0 shipped.
The port-checkpoint measurements below are retained as historical evidence.
Iris applies only to OpenGL; native Vulkan shader mods need separate pins and
acceptance. Forced-Iris Vulkan failures below are excluded from required rows.

## Performance mod ownership

Fabric checks these mod IDs at startup. Aurora skips the listed hooks for the
session and records the owner in diagnostics. Each saved preference still applies
when the owning mod is absent.

| Installed mod | Aurora optimization that yields | Shared work |
|---|---|---|
| Polytone (`polytone`) | GUI layering | Selects GUI depth nodes |
| Gnetum (`gnetum`) | GUI layering | Routes HUD submissions into cached and live layers |
| Modern UI (`modernui`) or Caxton (`caxton`) | Left-to-right text, Unifont reload cache | Owns visual ordering of styled text and font provider loading |
| ModernFix (`modernfix`) | Unifont reload cache (`perfUnihexCache`), model/blockstate/item reload cache (`perfModelLoadCache`) | Makes Unifont providers lazy and optimizes model loading |
| ImmediatelyFast (`immediatelyfast`) | GUI Item Baking | Redraws animated GUI items in its own atlas |
| Entity Culling (`entityculling`) | Entity and block-entity occlusion culling | Skips terrain-occluded entities and block entities during extraction |
| VulkanMod (`vulkanmod`) | Blaze3D OpenGL dispatch caching (`perfGlDispatch`, 26.2) | Replaces OpenGL draw dispatch |
| Ephemera (`ephemera`) | Engine performance hooks (`perfEntityOcclusion`, `perfGlDispatch`, `perfGuiLayering`, `perfLeftToRightText`, `perfFreeSpriteMipmaps`, `perfDebugEntryCache`, `perfSoundListenerThrottle`, `perfSkipLevelLoadDelay`, `perfFastMipmaps`, `perfUnihexCache`, `perfModelLoadCache`) | Builds advertising engine ownership also handle animated GUI item redraws. Aurora keeps its glint styling, flat-face culling, SDF text, deferred Aurora fonts, HUD, and overlays. World shader ownership is advertised per Minecraft line. The `ObjectShare` bridges expose Ephemera's settings and fast vertex writers. |

The [GUI, text and map measurements](reports/2026-11-20-gui-text-map.md) record
the mod combinations and backends exercised.

## Text editing

Modern UI (`modernui`) handles undo, redo and Unicode navigation when installed.
Aurora skips its editing hooks and disables the two Text Editing controls for
that session. Themed field rendering remains independent.

## Text rendering

Modern UI and Caxton replace text rendering, so Aurora's SDF text stands down
for them and Aurora text uses its bitmap fallback. Two former stand-downs were
removed on 2026-11-20 after their causes were read in source and the result was
checked in the owner's instances ([report](reports/2026-11-20-sdf-immediatelyfast.md)):

| Installed mod | Runs alongside | Why there is no conflict |
|---|---|---|
| ImmediatelyFast 1.16.5 (26.2), 1.17.1 (26.3) | SDF text | `font_atlas_resizing` also enlarges Aurora's SDF pages; SDF glyphs use each page's actual size |
| ModernFix 5.27.20 (26.3) | Deferred Aurora font preparation | Its only font patch makes unihex providers lazy; it owns no `FontManager` or `FontSet` work |

RRLS (Remove Reloading Screen 5.2.8 on 26.3 and 26.2, 5.2.6 on 26.1.2) is in both of the owner's
instances. It reloads the Shader Loader early and lets screens draw before it applies, when Minecraft still
compiles from the vanilla-only startup fallback cache (26.3) or an empty shader table (26.1.2, 26.2) and
Aurora's shaders do not exist. Aurora waits for that first apply before it judges its own shaders, so a first
draw that comes first no longer turns SDF text (or shader-drawn shapes) off for the session; a failure after
the apply still does
([report](reports/2026-11-20-sdf-immediatelyfast.md#rrls-sdf-text-and-the-first-shader-apply)).

### Background Reloads and third-person animations

Aurora's optional **Background Reloads** keeps menus and gameplay available during subsequent
pack reloads. Minecraft still prepares and applies the resources, so large packs can still cause
brief pauses. Startup and recovery use the normal overlay. Ephemera can shorten its fade.
With [RRLS](https://github.com/dima-dencep/rrls) installed, Aurora leaves reloads to RRLS.

On 26.3, RRLS 5.2.8 makes the GUI item drawing method public. Ephemera 1.11.0 expects
a private method and skips its item drawing optimization. Reloads still complete. Using
Aurora's Background Reloads without RRLS avoids that conflict.

[Not Enough Animations](https://github.com/tr7zw/NotEnoughAnimations) takes precedence over
the **Third Person** section of Animations. First-person meals, brushing, goat horn use and the other animation controls remain available.
Both integrations keep the saved settings so they work again when the other mod is removed.
Aurora implements these behaviors independently and bundles no code or assets from either mod.

### Checking the active configuration

**Settings → Diagnostics → Compatibility** lists other mods taking over Aurora hooks. Multiple hooks owned by the same mod share one entry. **Optimization Owners** uses the current Minecraft adapter, startup decisions and session failures. An owner indicates which project controls that area. Check that project's switches to see what is enabled.

With a compatible Ephemera build, Aurora groups its live controls by category, marks restart requirements and explains backend and terrain dependencies. **Copy Diagnostics** adds the ownership list, Ephemera's engine health and shared option values to the usual local frame report. Aurora works without the bridge.

The player preview and third-person poses, including detailed eating, drinking, brushing and goat horn use, all yield to Not Enough Animations. Changing an animation preset while it is installed preserves the saved third-person choices. Reduced Motion freezes the preview and steadies repeated bites, sips and brush strokes.

## World shader stand-downs

Gradient Dithering and Smooth Fog patch world shaders, so both step aside where
something else owns them. Their switches keep their saved values throughout.

| Installed mod or state | What stands down | How |
|---|---|---|
| VulkanMod (`vulkanmod`, 1.21.11 and 26.1.2) | Gradient Dithering and Smooth Fog mixins | Skipped at startup for the session; diagnostics list them as stood down |
| Iris (`iris`) with a shader pack in use | Gradient Dithering and Smooth Fog pipelines (and 26.2 `perfGlDispatch` GL skips) | Checked on every pipeline/draw lookup; vanilla's pipelines draw, and the pack replaces them as usual. Resumes when the pack is turned off |
| Iris with no shader pack | Nothing | The world uses Gradient Dithering and Smooth Fog as without Iris |
| A resource pack whose replacement sky, terrain, cloud, sunrise or fog shader lacks the expected hook | That shader only | Left as the pack wrote it; its pipelines draw unpatched |

The [Gradient Dithering report](reports/2026-11-20-gradient-dither.md) and [Aurora 26.2 performance & Smooth Fog report](reports/2026-11-21-aurora-262-perf-and-smooth-fog.md) record
the boots that checked these rows.

## How to run it

1. Back up `run/config/aurora.json`, `run/config/profiles/` and `run/options.txt`.
2. `python -I tools/matrix/fetch.py tools/matrix/pins-<mc>.json <dir outside the repo>`. Downloads the pinned Fabric builds from Modrinth and checks each SHA-512 against the hash Modrinth publishes.
3. `python -I tools/matrix/run.py tools/matrix/pins-<mc>.json <that dir> <out dir>`. Boots once per set into the saved world with three diagnostics reports, then closes normally. `run/mods` is emptied afterwards.
4. `python -I tools/matrix/summarize.py <out dir>`, then restore the backup.

For port checks, copy the world/config into a disposable game directory and pass `--run-dir <copy>` to the runner. On 26.2 and later add `--graphics-backend OPENGL` or `VULKAN`; it checks the backend reported by diagnostics. Use `--runs 6` and `python tools/overhead_check.py <set-latest.log>` for the release overhead check (two warm-ups, at least three judged runs).

The runner selects `-Paurora.minecraft` from the pins, verifies staged mod
versions/hashes, and closes only game windows opened during that invocation.
Do not run builds or other GPU tests during judged measurements. The owner’s
live `run/` is not a parity fixture.

## Release baseline and extended matrix

Run `python -B tools/parity_acceptance.py plan --changed` from a complete checkout with release tags.
The planner compares the working tree with the latest release tag on the first-parent
history starting at the parent of HEAD. Rechecking a tagged release therefore
uses the preceding release as its baseline.
It includes deletions, both sides of renames and untracked files. Every line keeps its OpenGL baseline.

- Native adapter changes and pin updates add every supported combination for the affected versions. The 26.4 adapter also serves 26.4.1. Changes to a shared binding cover every line that selects it in `gradle/minecraft-versions.json`.
- Shared adapter changes include rendering, mixins and pack loading. All shared adapter changes require the full matrix because game callbacks also live outside renderer packages.
- Ports, shared resource and rendering code, mod compatibility declarations, version and dependency changes, build scripts and matrix tooling require all lines. This includes changes to the parity builder, acceptance planner and overhead checker. All three scripts are part of the evidence fingerprint. A version-only bump in `gradle.properties` is exempt.
- Documentation, tests and ordinary core settings changes alone keep the six baselines. Missing tags or shallow history require full coverage.

The complete matrix covers 28 combinations. Pins declare applicable backends.
Iris is always OpenGL-only. 1.21.11 and 26.1.2 use VulkanMod for Vulkan.

| Minecraft | OpenGL | Vulkan |
|---|---|---|
| 1.21.11 | baseline, A-performance-stack, B-sodium-iris | C-vulkanmod |
| 26.1.2 | baseline, A-performance-stack, B-sodium-iris | C-vulkanmod |
| 26.2 | baseline, A-performance-stack, B-sodium-iris | baseline, A-performance-stack |
| 26.3 | baseline, A-performance-stack, B-sodium-iris | baseline, A-performance-stack |
| 26.4 | baseline, A-performance-stack, B-sodium-iris | baseline, A-performance-stack |
| 26.4.1 | baseline, A-performance-stack, B-sodium-iris | baseline, A-performance-stack |

The six baseline boots each produce six reports, with all four judged runs within
0.25 ms mean / 0.40 ms p95, zero glass captures and at most 100 fills. Every
adapter must report its complete native mixin set and all features working.
`tools/parity_acceptance.py` validates the selected rows (`--changed` for
publication, all combinations when omitted) and binds the
retained evidence to the runtime/build/pin inputs. The publication workflow
fails closed when the evidence is missing, stale, incomplete or over budget.

A set passes when every Aurora mixin applies, no feature is reported as not working, no Aurora warning or error is logged, and the game closes normally. A three-report boot is only a quick compatibility check; parity acceptance requires six reports and judges runs 3–6.

## Minecraft 1.21.11, 2026-11-11

Dev client, Aurora 3.2.0 with the core module, Fabric Loader 0.19.2, Fabric API 0.141.4. Windows 11, AMD Radeon RX 9070 XT, the owner's dev config, 120 fps cap. Mods are loaded from `run/mods`, where Fabric Loader remaps them for the development environment; a production launcher was not used.

| Set | Mods | Renderer | Result | Aurora CPU per frame, runs 2 and 3 (mean) |
|---|---|---|---|---|
| A | Sodium 0.8.14, Lithium 0.21.4, ImmediatelyFast 1.14.3, EntityCulling 1.11.3, Mod Menu 17.0.1, Text Placeholder API 2.8.2 | OpenGL | Pass | 0.198, 0.172 ms |
| B | Sodium 0.8.14, Iris 1.10.8 (no shader pack) | OpenGL | Pass | 0.220, 0.186 ms |
| C | VulkanMod 0.6.8 | Vulkan | Pass | 0.200, 0.189 ms |

In every set all 72 Aurora mixins applied, every feature reported as working, and no Aurora warning or error was logged. Sodium logged its own `AMD_GAME_OPTIMIZATION_BROKEN` workaround and Iris a dev-only refmap warning; neither concerns Aurora. Glass captures per frame were 0 in-world in every set.

Pinned versions and file hashes: `tools/matrix/pins-1.21.11.json`; `fetch.py` refuses a file whose SHA-512 differs from Modrinth's.

Not covered: shader packs under Iris, multiplayer, a production launcher, and opening Aurora's screens with these mods (the reports measure in-world only).

## Minecraft 26.1.2, 2026-11-11 (port branch)

Dev client from `port/26.1`, Fabric Loader 0.20.1, Fabric API 0.155.3+26.1.2, a 26.1 copy of the owner's world and config; same machine and method as above. Pins: `tools/matrix/pins-26.1.2.json`.

| Set | Mods | Renderer | Result | Aurora CPU per frame, run 3 (mean) |
|---|---|---|---|---|
| A | Sodium 0.9.2, Lithium 0.24.7, ImmediatelyFast 1.15.3, EntityCulling 1.11.3, Mod Menu 18.0.2, Text Placeholder API 3.0.0 | OpenGL | Pass | 0.195 ms |
| B | Sodium 0.9.2, Iris 1.11.4 (no shader pack) | OpenGL | Pass | 0.195 ms |
| C | VulkanMod 0.6.8 | Vulkan | Pass | 0.212 ms |

All 73 mixins applied in every set, every feature reported as working, no Aurora warning or error was logged, and every boot closed normally. Run 2 of each set was slightly over budget (0.243 to 0.264 ms mean): with these mods the warm-up takes a little longer than on 1.21.11. Not checked: Aurora's glass under VulkanMod by eye (Minecraft's screenshot grab returns a black image under VulkanMod in the dev client; the glass ran one panel per frame without errors).


## Minecraft 26.2, 2026-11-11 (port branch)

`port/26.2`, Loader 0.20.1, Fabric API 0.161.0+26.2, Java 25, Windows 11 / RX 9070 XT. A disposable upgraded world, factory Aurora settings, 120 fps cap. Minecraft 26.2 provides native Vulkan and Sodium supports it, so native backend rows replace the old VulkanMod set. Pins: `tools/matrix/pins-26.2.json`.

Set A: Sodium 0.9.2, Lithium 0.25.3, ImmediatelyFast 1.16.5, EntityCulling 1.11.3, Mod Menu 20.0.3, Text Placeholder API 3.1.0-beta.1. Set B: Sodium 0.9.2 + Iris 1.11.4, no shader pack.

| Set | Native backend | Result | Aurora CPU mean, runs 3?6 | Aurora CPU p95, runs 3?6 |
|---|---|---|---|---|
| A | OpenGL | Pass | 0.195?0.231 ms | 0.308?0.387 ms |
| B | OpenGL | Pass | 0.192?0.217 ms | 0.299?0.336 ms |
| A | Vulkan | Pass | 0.155?0.178 ms | 0.194?0.242 ms |
| B | Vulkan forced | Fails in Iris initialization | No reports | No reports |

Every passing set applied all 72 Aurora mixins, reported every feature working, logged no Aurora warning/error, closed normally and passed `overhead_check.py` after two warm-ups. The first two runs include startup/JIT cost and can exceed budget. The initial OpenGL runner returned a failure because its backend parser matched an earlier driver information line; the report lines confirm OpenGL. The parser now anchors the diagnostics line. The Vulkan A run exercises the corrected parser.

**Iris limitation:** with `--graphicsBackend VULKAN`, Iris 1.11.4 calls `GlStateManager._getInteger` from `SamplerLimits` / `IrisRenderSystem` without an OpenGL context, aborting the JVM during renderer initialization. This is not a passing Vulkan row and was not patched in Aurora. The same native abort reproduces with Fabric explicitly skipping Aurora and the temporary probe (`-Dfabric.debug.disableModIds=aurora,portprobe`), isolating it from Aurora. Use OpenGL for this pinned Iris build. Sodium without Iris runs on native Vulkan.

Aurora's screens and glass were inspected on both native backends without these matrix mods. Matrix reports cover the in-world baseline; they do not cover shader packs, multiplayer or every screen with each mod combination. Console/log evidence is under ignored `build/port-26.2/matrix-opengl/` and `matrix-vulkan/`.

## Minecraft 26.3, 2026-11-11 (port branch)

`port/26.3`, stacked on PR #11, Loader 0.20.1, Fabric API 0.166.0+26.3, Java 25. Windows 11 / RX 9070 XT, a disposable upgraded world, factory Aurora settings, 854x480 / GUI scale 2, 120 fps cap, render distance 32. Pins: `tools/matrix/pins-26.3.json`; downloaded files were checked against Modrinth SHA-512 hashes. Native Vulkan replaces VulkanMod, which was superseded in 26.2.

Set A: Sodium 0.9.2, Lithium 0.26.3, ImmediatelyFast 1.17.1, EntityCulling 1.11.3, Mod Menu 21.0.0, Text Placeholder API 3.2.0. Set B: Sodium 0.9.2 + Iris 1.11.7, no shader pack. Iris requires this stable Sodium build; newer Sodium betas were not substituted.

Boot compatibility and the overhead gate are separate results. CPU ranges below cover runs 3 to 6 after the two prescribed warm-ups.

| Set | Native backend | Boot compatibility | CPU mean | CPU p95 | Overhead gate |
|---|---|---|---|---|---|
| Aurora + Fabric only | OpenGL, VSync on | Pass | 0.258 to 0.295 ms | 0.333 to 0.442 ms | Fail |
| A | OpenGL, VSync on | Pass | 0.174 to 0.263 ms | 0.211 to 0.371 ms | Fail: run 3 mean |
| B | OpenGL, VSync on | Pass | 0.159 to 0.180 ms | 0.193 to 0.244 ms | Pass |
| Aurora + Fabric only | Vulkan, VSync off | Pass | 0.201 to 0.222 ms | 0.238 to 0.290 ms | Pass |
| A | Vulkan, VSync off | Pass | 0.195 to 0.200 ms | 0.229 to 0.268 ms | Pass |
| B | Vulkan forced | Fails in Iris initialization | No reports | No reports | Not measured |

Every successful boot produced six reports, applied all 73 mixins, reported all features working, logged no Aurora warning/error and closed normally. All judged in-world runs submitted zero fills and zero glass captures. The baseline and A rows on OpenGL still fail the unchanged release budget. **The 26.3 port must not be published until this release gate is resolved.**

An earlier VSync-off OpenGL matrix also exceeded the budget: baseline mean 0.267 to 0.387 ms, p95 0.362 to 0.547 ms; A mean 0.220 to 0.243 ms, p95 0.335 to 0.438 ms; B mean 0.214 to 0.249 ms, p95 0.263 to 0.421 ms. A concurrent build contaminated part of that first baseline, so the VSync-on run above is the unprofiled reference. Its failures remain. A separate delayed 1 ms JFR recording observed lower steady-state costs (runs 3 to 8: 0.175 to 0.188 ms mean, p95 up to 0.279 ms); this diagnostic result does not replace the failing release checks. Samples attribute the counted work mainly to existing hitbox/world overlays and HUD work. No default, budget threshold or warm-up rule was changed to make the gate pass.

**Iris limitation:** Iris 1.11.7 still requests OpenGL sampler limits from `SamplerLimits` / `IrisRenderSystem` when Vulkan is forced, aborting without a current GL context before diagnostics. The identical native abort reproduces with `-Dfabric.debug.disableModIds=aurora`; Fabric confirms Aurora is skipped. Use OpenGL with this pinned Iris build. Sodium without Iris works on Vulkan.

Screens and glass were inspected on both backends without matrix mods: Dark, SQUARE/19% and ROUND/33%, grid/list, small/large viewports, detail screens, native text focus and title/menu transitions. Enchanted translucent held glass exercises the glint/OIT path on both backends. Matrix rows measure the in-world baseline; shader packs, multiplayer, production launchers and all screen/mod combinations remain outside this check. Evidence is under ignored `build/port-26.3/matrix-opengl/`, `matrix-opengl-reference/`, `matrix-vulkan/`, `profile/` and the dedicated Iris reproduction log.
