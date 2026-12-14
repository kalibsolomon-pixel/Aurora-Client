# Performance pass against the owner's reference instance (2026-11-20)

Branch `perf/client-throughput`. The owner asked for performance work with no limit on area (chunks, world generation, sky) and compatibility with the mods in their Aurora Launcher instances. Every item below was measured before it shipped or was dropped ([ADR 0009](../adr/0009-client-optimizations-aurora-owns.md)).

## Where the time goes

Profile setup: a disposable copy of the owner's 26.2 instance (its `config/`, `options.txt` and mods; Spark, Simple Voice Chat, CrashAssistant and the installed Aurora jar left out) on a fresh 26.2 world. GUI scale 4, render distance 16, uncapped, OpenGL on the RX 9070 XT. JFR sampled the render thread every 1 ms.

- About 2,000 fps, a 0.44 ms median frame. Aurora's timers report 0.036 ms per frame.
- Aurora's code was on the stack in about 20% of render-thread samples, including untimed mixin hooks:
  - **Hitboxes:** 7.4%.
  - **HUD:** 6.1%.
  - **Frame-start glass hook:** 4.5%. 3% of that was one font re-raster when the window changed monitors (GUI scale 3 to 4); 1.3% was the per-frame font scale check below.
- Vanilla areas the instance's mods already own:
  - **Entity visibility (13.7%):** Sodium, BadOptimizations, EntityCulling, EMF/ETF and MoreCulling patch it.
  - **Terrain:** Sodium.
  - **World generation:** C2ME on the 26.3 profile; on servers it is not client work.
  - **Sky (2.3%):** draw submission only. Iris and Sodium Extra patch `SkyRenderer` on the 26.3 profile.

  An Aurora patch in these areas would stand down for those mods and do nothing in the owner's setup.
- **GUI render-state bookkeeping:** layer search, sort and traversal, about 10%. No mod in either instance patches it, so it was the one unowned vanilla candidate (below).

## Shipped

| Change | Before | After |
|---|---|---|
| World map region save (real 512×512 region) | 62 ms | 28 ms |
| World map region load | 32 ms | 9 ms |
| Capture queue, 4,096-chunk burst | 0.60 ms, 1.44 MB allocated | 0.21 ms, 0.47 MB |
| North-up minimap repaint, 512 px | 0.31 ms | 0.05 ms (identical pixels) |
| Font scale check per frame (`AuroraFontQuality.anyStale`) | 1.3% of render-thread samples in world, 1.0% in Settings | not sampled; the whole hook is 0.26% |

- **Region files:** the primitive writes and reads are buffered in front of gzip. The file format is unchanged.
- **Capture queue:** one primitive linked set, with the same order, dedup and capacity rules.
- **Font scale check:** re-scans the providers only after one registers, instead of iterating a synchronized weak map of 170 entries every frame. A real scale change still re-rasterizes: verified by moving the window from GUI scale 3 to 4.

## Second pass (owner: "any gain is a good one")

The owner approved the hitbox change and asked for every UI gain. GUI Layering, first measured and dropped (below), came back with the Left-to-Right Text change, whose gain was larger. Measurements alternate a gate on and off inside one boot unless noted.

**Hitboxes at render distance.** Each entity now passes vanilla's `Entity.shouldRender(camera)` before the frustum test, as vanilla does before drawing it, so a box no longer appears for a model the game does not draw. Spectator over a coast (separate boots, runs 3 to 6):

| | Before | After |
|---|---|---|
| Aurora CPU per frame, mean | 0.051–0.054 ms | 0.033–0.034 ms |
| `HitboxRenderer.render`, render-thread samples | 20.4% | 11.5% |
| Average fps | 2,055–2,224 | 2,154–2,338 |

**GUI Layering and Left-to-Right Text.** Both are exact.
- **GUI Layering (`perfGuiLayering`).** Layer lists index their elements' bounds as flat ints with a union box. The element sort uses a written-out comparator with the same keys, without boxing.
- **Left-to-Right Text (`perfLeftToRightText`).** In a left-to-right language, text with no right-to-left letters, Arabic digits or direction controls skips ICU's bidirectional pass, and its pieces are built directly.
- **Tests.** Random layers, every comparator pair, the stable sort, and 5,000 random styled strings (visit index, style and code point) all match vanilla.

| | Off | On |
|---|---|---|
| `GuiRenderState.sortElements` | 1.77–1.79% | 0.67–0.90% |
| `FormattedBidiReorder.reorder` | 0.86–1.57% | 0.31–0.45% |
| Aurora Settings screen extraction, mean | 0.047–0.052 ms | 0.038–0.039 ms |

Render-thread allocation on the HUD fell from 180 to 163 MB/s at about 2,600 fps.

The same in-boot ABBA on the other lines, render-thread samples in each HUD window:

| Line | Sort, on / off | Bidi reorder, on / off | Settings extraction, on / off |
|---|---|---|---|
| 26.1.2, no mods, OpenGL | 0.20–0.31% / 0.66–0.79% | 0.04–0.10% / 0.24–0.82% | 0.054–0.056 / 0.065–0.074 ms |
| 26.3, owner's profile, native Vulkan | 0.39–0.72% / 0.86–2.14% | 0.49–0.85% / 1.67–2.83% | 0.050–0.054 / 0.066–0.075 ms |

The first "on" Settings run of each boot is warm-up and left out.

**End to end (master vs this branch).** PvP loadout on the owner's 26.2 config and mods, six boots alternating master and branch, runs 3 to 6 of six diagnostics reports:

| | Average fps per boot | Aurora CPU per frame |
|---|---|---|
| master | 1,775 / 1,737 / 1,644 | 0.066–0.070 ms |
| branch | 1,620 / 1,765 / 1,736 | 0.058 ms |

Total frame rate is unchanged within boot-to-boot noise (about ±5%). In this scene the glint-item atlas and vanilla entity work dominate the frame, and neither changed. Aurora's own cost is consistently 13% lower.

**HUD and screen trims (exact).**
- **Scoreboard.** With no sidebar it returns before sizing its ten-line editor sample, which it did twice a frame (1.1% of render-thread samples).
- **Health HUD.** Measures its readout once per frame.
- **`MixinHealth.failed`.** Skips the map lookup while nothing has failed.
- **SDF text health.** The answer is cached until mixin health changes. Together with the line above, 0.9% on the feature detail screen.
- **Custom crosshairs.** Rows merge into rectangles: the owner's crosshair is 3 fills instead of 9. A 160 px crop around the crosshair is pixel-identical.

Fresh in-world profile of the owner's config after the second pass, compared with the first A/B window:

| | Before | After |
|---|---|---|
| Aurora HUD renderer | 7.7% | 2.8% |
| `Font.width` | 2.1% | 0.3% |
| `Gui.extractRenderState` | 10.7% | 7.4% |
| `GuiRenderer.render` | 7.5% | 4.5% |

**Background Frame Limit (new, off by default).**
- **What it does.** `perfUnfocusedLimit` and `perfUnfocusedFps` (5 to 120, default 30) cap the frame rate while another window has focus, as Dynamic FPS does. Vanilla only slows down when minimized or after a minute idle.
- **Visible.** It is a visible trade-off, so it has rows on Settings → Performance and ships off.
- **Pacing.** It lowers the vanilla tracker's limit, which Aurora's frame pacer already reads.
- **Measured.** With the window marked unfocused (the probe's new `window-focused` command), 30.0 fps on and 2,312 fps off.
- **Layout.** Checked at 854×480 and at 1440×2560.

**Allocation and GC.**
- **Pauses.** Uncapped on the owner's config, G1 runs about one young pause a second, median 5 ms and up to 25 ms.
- **Aurora's share.** About 13% of the HUD scene's render-thread allocation. Most of it is the vanilla render-pass objects behind Aurora's world-overlay draws, plus the GUI Layering bounds arrays.
- **Trims.** The bounds arrays are now allocated on first use at 8 ints instead of 32, and the armor HUD counts its slots without building a list.

**Compact object headers (`-XX:+UseCompactObjectHeaders`, JDK 25).** Six alternating boots, runs 3 to 6:

| | Default | Compact headers |
|---|---|---|
| Average fps | 2,305 / 2,424 / 2,434 | 2,291 / 2,352 / 2,115 |
| Young pauses, mean | 5.7–7.1 ms | 5.9–7.2 ms |
| Heap after GC | 538–563 MB | 509–524 MB |

No frame-rate benefit, about 5% less heap. Not recommended as a performance flag.

**For the owner's 26.3 profile.** EntityCulling issue #324 reports frame spikes every 0.3–0.5 s on servers with many players. They come from a main-thread copy of entity data. EntityCulling 1.11.3 exposes that copy as `safeMode` (true in the owner's `config/entityculling.json`). Turning it off may remove the spikes, but EntityCulling warns it can crash with some mods. This report does not change the instance.

**Delegated investigations (2026-11-20).**
- **HUD frame cache (Exordium-style).** Prototype on 26.2 OpenGL: median frame 0.3537–0.3747 ms with the cache on against 0.3664–0.3839 ms off (about 5%), and Aurora CPU about 20% lower. Refresh frames were within 1/255 per channel. Stopped before production: native Vulkan did not complete, 26.1.2 and 26.3 are untested, and the crosshair, vignette, scene overlays, glass and picture-in-picture must stay live. Blend inventory and freshness rules: [hud-frame-cache](2026-11-20-hud-frame-cache.md).
- **Sodium 0.9.2.** Two `.requires("sodium")` prototypes, both dropped.
  - *Ordered expiry in `ClonedChunkSectionCache.cleanup`:* no consistent gain.
  - *`Integer.expand` interleave in Sodium's section tree:* noisy results with three dev clients sharing the machine. It also compiles to PDEP, which is microcoded and very slow on AMD Zen 1 and Zen 2, so it could regress on those CPUs.
- **GUI item atlas (the largest cost in a real PvP loadout).** With enchanted weapons, golden apples and enchanted armor in the hotbar and armor HUD on the owner's 26.2 config, `GuiRenderer.prepareItemElements` takes 15.3% of render-thread samples. Every glint item is redrawn into the atlas each frame, with a full feature pass per item. ImmediatelyFast batches only the clears.
  - *Batching prototype* (local branch `perf/gui-item-batch`, not pushed). The per-slot scissor and glint preparation have to stay per slot: the oversized flag comes from the model, and glint reads the clock while it prepares. That leaves upload and execution to batch.
  - *Measured* (26.2 OpenGL ABBA): atlas preparation 18.4% and 19.6% off, 17.0% and 18.0% on. The animated atlas was byte-identical at GUI scales 3 and 4.
  - *Not shippable yet.* A static-atlas difference in a mixed loadout and a Vulkan startup crash are unresolved, and the prototype drives vanilla's feature internals directly.
  - *A larger lever* is a visible, default-off option that redraws glint items at a capped rate. It would need ImmediatelyFast's animated atlas, which clears every frame, to step aside.
- **Blaze3D dispatch** (local branch `perf/blaze-dispatch-retry`, not pushed). Prototypes reuse `FrameBufferCache`'s lookup key while the attachments are unchanged, plus a Vulkan barrier change. Both are unmeasured: the agent hit its usage limit.

**Not changed.**
- **Blaze3D's OpenGL dispatch.** `trySetup`, `bindVertexArray` and `createRenderPass` cost 6–8% of render-thread samples on the HUD, on uniform and sampler hash maps per draw.
- **Particle Core.** It allocates about 22 MB/s boxing doubles at 2,600 fps.
- **The owner's launcher settings.** The instance runs with a 2 GB heap and default G1; its JVM crashed with a native out-of-memory error on 2026-11-13. The launcher's own JVM policy is evidence-gated (`aurora-launcher/docs/performance-p1`), so this report only records it.

## Measured and dropped (first pass)

**GUI Layering:** a `GuiRenderState` layer list that indexed its elements' bounds as flat ints plus a union box, and a comparator with the same element order as `GuiRenderer`'s, without boxing. Both are exact; the tests compared them with vanilla's scan and stable sort.

The measurements alternated on and off inside one boot:

| Scene | On | Off |
|---|---|---|
| Aurora Settings, screen extraction (mean) | 0.0455, 0.0458 ms | 0.0500, 0.0499, 0.0474 ms |
| Aurora Settings, whole frame (mean interval) | 0.723–0.736 ms | 0.717–0.738 ms |
| In world, HUD, median frame | 0.504–0.531 ms | 0.472–0.547 ms |

The first "on" run is left out of the extraction row; it was still warming up.

A model of the same search on an item panel (slot, item and count per slot):

| Slots | Vanilla | Indexed |
|---|---|---|
| 45 | 0.0058 ms | 0.0056 ms |
| 200 | 0.047 ms | 0.041 ms |
| 500 | 0.300 ms | 0.212 ms |

On a full panel the union box cannot prune anything, so the search stays linear. The gain is a few microseconds on real screens and is not visible in frame time. That does not pay for three mixins in GUI code other mods also hook, so it was dropped.

## Follow-ups resolved (2026-11-20)

- **Hitboxes beyond render distance & occlusion.** Hitboxes now follow the main-world visible-entity list (`HitboxVisibleEntitiesMixin` → `HitboxVisibleEntities`) after vanilla distance/frustum, Sodium, EntityCulling and Aurora's `perfEntityOcclusion` culling, matching `F3+B` and cutting crowd hitbox cost further.
- **Crosshair and target hitbox through walls.** `CrosshairRenderer.isAimingAtEntity` and `HitboxRenderer.resolveTarget` now reuse vanilla's block-clipped `client.crosshairPickEntity` / `client.hitResult` instead of running an unclipped `ProjectileUtil.getEntityHitResult` raycast every frame.
- **Item Physics smoothing.** `AuroraItemPhysicsSnapshots` now tracks landing ease (`120 ms`, frame-rate-independent via `ItemPhysicsSmoothing`) and the sticky `settled` latch per `ItemEntity` instead of per freshly allocated `ItemEntityRenderState`, and clears tracks on world join/respawn.
- **RRLS title-screen resize guard.** `AuroraTitleScreen` now waits for `EntityModelSet` to finish loading (`models != EntityModelSet.EMPTY`) and catches missing-layer `IllegalArgumentException` so mid-reload window resizes under RRLS cannot crash `PlayerSkinWidget`.

## Crosshair raster follow-up (2026-12-13)

The built-in shapes and reduced-size canvas combine vertically adjacent spans
when their left edge, width and alpha match. The cached rectangles use the
existing blend and inversion paths. Only a raster rebuild needs the index
of previous spans. A Java 25 comparison with the prior row encoder checked
20,020 shapes and reductions for identical pixel coverage and no overlap.

A temporary Minecraft 26.3 Vulkan probe switched between the original and
updated renderers over a fixed background. All ten 140×140 center crops
matched exactly at 854×480 (GUI scale 2) and 1121×841 (scale 3), including
translucent and inverted shapes. Median render-thread allocations for the
shape draw alone were as follows.

| Shape | GUI scale | Fills before / after | Bytes before / after |
| --- | ---: | ---: | ---: |
| Default dot | 2 | 12 / 9 | 2,480 / 1,848 |
| Square, size 14 and thickness 2 | 2 | 108 / 4 | 21,488 / 776 |
| Same square | 3 | 486 / 12 | 97,200 / 2,480 |
| Circle, size 15 and thickness 2 | 3 | 710 / 660 | 151,152 / 141,000 |

Curved edges offer fewer matching spans. Timings for the small dot varied
across boots. These results describe draw submissions and allocations,
without an estimate of the effect on FPS.

### Submitting each raster as one GUI element

A second comparison used the merged rectangles above as the baseline.
Aurora now packs the coverage and coordinates once per raster change.
Each frame it submits one pose, clip and tint for the entire shape.
Minecraft emits the same quads later through its normal GUI pipelines.
The direct full-size custom canvas and cross arms still use ordinary fills.

The 26.3 probe alternated implementations in one session per backend.
All ten fixed-background comparisons on each of Vulkan and OpenGL matched
pixel for pixel. Median submission allocations on both backends fell from
1,848 to 128 bytes for the default dot at GUI scale 2 and from 141,000 to
128 bytes for the size 15 circle at scale 3.

The OpenGL probe also timed the later preparation of the **entire GUI**,
including vertex emission. Each cell shows median elapsed microseconds
before and after over 112–118 frames per case.

| Shape | Scale | Crosshair submission | Whole GUI preparation |
| --- | ---: | ---: | ---: |
| Default dot | 2 | 9.7 / 1.4 | 72.6 / 76.4 |
| Size 15 circle | 2 | 103.0 / 1.6 | 93.4 / 81.0 |
| Size 15 circle | 3 | 168.8 / 1.5 | 105.9 / 79.9 |

The circle improved in both phases. For the dot the later phase was
slightly slower in this sample and includes unrelated work. Treat the
dot result as an allocation saving. These timings exclude GPU execution.

## Still deferred; for the owner

- **GPU-side items.** The deferred list in the [world-render report](2026-11-12-perf-world-render.md) still needs GPU-bound evidence. This machine runs the owner's instance at about 2,000 fps.
