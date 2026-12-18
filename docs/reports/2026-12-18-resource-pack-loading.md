# Faster resource pack reloads

Measured December 18, 2026 on Windows 11, Java 25, Core i7-14700F and Radeon RX 9070 XT. The timing runs below used Minecraft 26.4.1 Vulkan with a disposable game directory and `-Dfabric.log.level=debug`. Minecraft's profiled reload reports elapsed time and the sum of tasks on the reload thread. A listener's summed worker times can exceed elapsed time.

## What changed

- `perfDeferAuroraFonts` keeps Minecraft's JSON loading, font references, filters, ownership and missing-font checks. After resolution, provider lists containing Aurora TrueType faces get the usual fallback without a redundant scan of every supported glyph. Aurora font sets select providers on first use. This replaces the earlier special case that prepared every size and weight in the selected family immediately.
- `perfModelLoadCache` batches work on the supplied executor. It stores up to 8,192 built-in unbaked models, 2,048 blockstate dispatchers and 2,048 items. Items with registry swappers, parse failures and external resources bypass storage. Each reload enumerates resources, applies the blockstate stack in order, discovers dependencies and bakes models again.
- `perfUnihexCache` keeps at most four parsed built-in Unifont tables. The key includes size overrides, which other packs can vary. A pack replacing the underlying file is read fresh.
- `perfFastMipmaps` reads two rows of alpha values at a time. Cells entirely above or below the cutoff can skip 16 samples. Minecraft still performs the scale search, blending, bias addition and pixel writes.

All four machine settings default on. [Mod ownership](../MOD_MATRIX.md) and [ADR 0009](../adr/0009-client-optimizations-aurora-owns.md) describe when the hooks stand down.

## Measurements

| Workload | Warm reload | Blocking |
|---|---:|---:|
| 64× textures, earlier master run with apply-only font deferral | 1,492 ms | 792 ms |
| 64× textures, revised implementation | 466 ms | 127 ms |
| 128× cutouts and six extra ZIP packs, coverage optimization off | 559 ms | 120.5 ms |
| 128× cutouts and six extra ZIP packs, coverage optimization on | 424.5 ms | 124 ms |

The 64× workload paired Fresh Animations with a synthetic ZIP containing 800 replacement textures, 400 models and 2,000 extra entries. The revised run also mounted an empty folder pack for the subsequent reference test. After startup, the five reloads took 522, 496, 466, 447 and 554 ms. The table uses the median of the last three, matching the earlier report. The baseline comes from a separate session. Disabling all four switches also disables the old font optimization and would exaggerate the gain over master.

The 128× run used one warm-up and three reloads per block with coverage on, off, off, on. Median elapsed time fell 24%. The small increase in median blocking is included above. These samples do not establish a startup improvement, a single uninterrupted freeze duration or a speedup on other machines.

### Isolating the caches

With the same 64× pack, a separate session used three reloads per block, with both caches on, models off, Unifont off, Unifont off, models off and both on. The median fell from 501.5 ms without the model cache to 449 ms with both. Summed model listener time fell from 3,625 to 1,666.5 ms. Blocking was 104 and 105 ms respectively.

With just the Unifont cache off, that run took 432.5 ms. Since those samples were all in the middle of the session, a second run isolated Unifont with seven warm-ups and 24 interleaved reloads. The order was on/off/off/on then off/on/on/off, repeated three times. Across 12 samples per setting, the cache reduced the median reload from 427.5 to 407.5 ms and blocking from 119.5 to 112 ms. The three Unifont files were read on every disabled reload and only at startup with caching enabled. The modest elapsed-time gain and lower blocking in the interleaved test support keeping the bounded cache.

To exercise cache invalidation, the warm client loaded a folder pack overriding `models/block/dirt.json`, `blockstates/dirt.json` and `items/apple.json`. Changing all three files to malformed JSON produced the three expected errors. Correcting the files and then removing them each produced a clean reload in the same client.

## Why two prototype changes were removed

On the 64× pack, deferred fonts plus model and Unifont caching took 420 ms against 411 ms with all six prototype optimizations. On the 128× pack, adding fast mipmaps took 453 ms against 439.5 ms with all six. These are medians of six warm reloads per configuration, before the font and mipmap corrections. The small additional gains did not justify overriding shader resource lifetimes or indexing entire ZIPs for metadata queries. Reading just the synthetic pack's metadata in a separate warm-disk test took 0.229 ms directly and 0.663 ms with index construction.

## Regression checks

Use a [disposable parity client](../../tools/parity/README.md) and the matching adapter. Build the test probe with `./gradlew -I tools/parity/runtime.init.gradle build parityProbeJar` and the quoted Minecraft version property.

- Mount a folder pack. In `assets/minecraft/font/default.json`, put `{"providers":[{"type":"reference","id":"aurora:material_symbols"}]}`. Run `reload-resources` with deferral on and off. The prototype removed the referenced font before resolution, causing Minecraft to drop every selected pack. Both modes now retain the pack. Without this extra reference, `font-check` on 26.4.1 gave the same width checksum for all 506 faces in both modes (`-6357363651533327318`). A first width lookup for `aurora:figtree_semibold_italic_13` took 18.7 ms with deferral, outside the reload timing.
- Run `mipmap-check` with the mixin active. It compares the final pixels at every mip level for three cutout strategies, four biases and two input patterns. The old arithmetic gave alpha 128 instead of 127 for a uniform source with alpha 26 and bias 0.375. Unit tests also compare the coverage function to the selected version of Minecraft.
- Cache tests cover edited pack and server overrides, returning to the built-in layer, retrying failures, uncacheable results and identity-preserving merges. On the 64× run, the three built-in Unifont files were parsed only at startup.
- In a copy of the test world on 26.4.1 Vulkan with factory settings, `tools/overhead_check.py` passed four judged runs after two warm-ups. CPU mean ranged from 0.065 to 0.077 ms and p95 from 0.124 to 0.177 ms. All 193 mixins applied. The in-world Aurora Features screen displayed legible text and icons at 854×480.

### Supported versions

The Gradle build and tests passed on all five lines. Across the five client suites, 9,691 tests passed with zero failures. Each skipped the opt-in persistence stress test. Each disposable client ran `mipmap-check` and then reloaded the reference pack with all four settings on, off and back on. The test pack stayed selected through every reload. After re-enabling the settings, the Inter Medium UI sample measured 117 on all five clients.

| Minecraft | Backend tested | Mixins applied / stood down | Reference pack on / off / on (ms) |
|---|---|---:|---:|
| 26.1.2 | OpenGL | 192 / 4 | 495 / 6,557 / 452 |
| 26.2 | OpenGL | 195 / 4 | 448 / 8,464 / 462 |
| 26.3 | OpenGL | 192 / 4 | 514 / 7,629 / 514 |
| 26.4 | Vulkan | 193 / 0 | 493 / 8,684 / 515 |
| 26.4.1 | Vulkan | 193 / 0 | 479 / 7,493 / 425 |

These are single reloads to exercise the switches. The off column forces eager font selection for every Aurora face, including work already skipped on master. The four inactive mixins patch In-Game Account Switcher, which was absent. Offline development accounts reported authentication errors for user properties and Realms. No resource reload failed.

## Follow-up on the Aurora menu panorama

A Java Flight Recorder sample of the revised code showed the texture manager decoding six bundled 1152×1152 JPEGs on each reload. The files come from Aurora's classpath. Changing packs cannot replace them. The menu now keeps its existing GPU texture through the reload and releases it at a frame boundary when the menu stops using it. The Resource Pack backdrop continues to load through Minecraft.

### Repeat measurements

These runs compare the first revision (`945fec26`) with the panorama change on 26.4.1 Vulkan using the 64× workload above. Each pair used separate client sessions on the title screen. The built-in scene is randomly chosen at launch. Texture times are sums reported by the texture listener and can overlap other work.

| Background Reloads | Version | Median elapsed | Median blocking | Texture preparation | Texture apply |
|---|---|---:|---:|---:|---:|
| Off | First revision | 446.5 ms | 119.5 ms | 325 ms | 9 ms |
| Off | Reuse panorama | 438.5 ms | 126 ms | 92 ms | 4 ms |
| On | First revision | 429 ms | 119 ms | 303.5 ms | 9 ms |
| On | Reuse panorama | 425 ms | 114 ms | 84 ms | 4 ms |

The off runs used one warm-up and ten samples each. The on runs used three warm-ups and twelve samples each. With Background Reloads on, the first revision ranged from 359 to 507 ms and the new version from 389 to 442 ms. Both comparisons show substantially less texture work. The 4–8 ms differences in total time fall within run-to-run variation. With Background Reloads off, median blocking increased by 6.5 ms. This optimization only applies while the bundled scene is active. It cannot speed up first decode or an in-world reload after the scene has been released.

A separate experiment caching model vertices increased median reload time from 383.5 to 392.5 ms over 12 interleaved samples per setting. That experiment was removed.

### Background Reloads regression check

With the Aurora backdrop active and RRLS absent, run these steps in a disposable client with the [parity probe](../../tools/parity/README.md).

1. Run `panorama-view remember`, then `reload-resources`. After the overlay closes, `panorama-view same` must pass.
2. Run `config resourcepackBackgroundReload true` followed by `background-reload`. The probe checks that the first reload detaches the overlay and two more requests share one queued reload.
3. Open `settings` while the reload runs. Check `expect-screen FeatureDetailScreen` before and after the completion message. Return with `escape` and verify `panorama-view same`.
4. Switch to `config customTitleBackdrop RESOURCE_PACK`, reload, then switch back to `config customTitleBackdrop ROTATION`. Once the scene appears, `panorama-view changed` verifies that the old GPU view was replaced. Disable Background Reloads and reload again.

The sequence passed on 26.1.2, 26.2 and 26.3 OpenGL and 26.4 and 26.4.1 Vulkan. On each line the client completed exactly two reloads for the three requests. The 26.4.1 test used the 64× pack with Fresh Animations. The other four used the base resources and a test folder pack. At 854×480 the progress bar and Features screen were visible during the reload. The Aurora scene and Resource Pack scene were visually distinct on both 26.1.2 and 26.4.1.

In a disposable copy of the test world on 26.4.1 Vulkan, the four judged diagnostics runs before the reload were within budget (0.061–0.075 ms mean, 0.117–0.169 ms p95). With Background Reloads enabled in the world, the same queue test completed in two reloads of 537 and 517 ms. The Features screen stayed usable and closing it returned to gameplay. These checks used no RRLS.
