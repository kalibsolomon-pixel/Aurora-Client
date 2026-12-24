# Aurora overhead budget

Set 2026-11-11 under [ADR 0005](adr/0005-performance-scope-and-overhead-budget.md). A release that exceeds this budget on the development machine does not ship.

## The budget

Measured in a world with no screen open, with factory default settings.

| Measure | Budget | Baseline (factory defaults) |
|---|---|---|
| Aurora CPU per frame, mean | 0.25 ms | 0.15 to 0.18 ms |
| Aurora CPU per frame, p95 | 0.40 ms | 0.18 to 0.24 ms |
| Glass captures per frame | 0 | 0 |
| Aurora UI fills per frame | 100 | 0 |

The budget is about 1.5 times the baseline. At 120 fps, 0.25 ms is 3% of a frame; at 240 fps it is 6%. The values live in `diagnostics/OverheadBudget`, and every diagnostics report says whether its run was within the budget.

## What is measured

**Aurora CPU per frame** is the time the render thread spends inside Aurora's own entry points: its HUD, world-render and client-tick callbacks, each wrapped by `diagnostics/Timed` and added up by `diagnostics/AuroraCost`. The benchmark records the total once per frame.

The first benchmark reserves two 16,384-entry sample buffers before starting
its clock. Sessions that never run diagnostics avoid 256 KiB of sample storage.
Later runs reuse those buffers. A completed run sorts only its recorded
prefixes in place, so a shorter run ignores all samples left by a longer one.
The public statistics helper still copies caller-owned data before sorting.

Not counted:

- **Mixin hooks inside vanilla methods.** A timer per hook would cost more than most hooks do.
- **Better Hitreg.** Its classes are Jass's timing core, trimmed to the custom hitreg on 2026-11-15, and it ships off.

A profiler run on 2026-11-11 measured how much this leaves out. JFR sampled the render thread every 1 ms in a 47-second boot with factory defaults. Leaving out startup code, the timers covered about 79% of Aurora's per-frame work, so the true cost is about 0.19 ms per frame. The work the timers count:

- **Hitbox renderer:** 57%. Hitboxes are on by default.
- **HUD renderer:** 35%.
- **Ticks:** the rest.

The untimed remainder is mostly the mouse-delta, font-width, entity-smoothing and font-decoration hooks.

**Glass captures** are glass panels claimed from the renderer's output pool. **UI fills** are `RenderUtil` fills; MC 1.21.11's GUI recording makes their cost grow faster than their count (see section 10 of [the old guide](history/AGENTS-2026-11-11.md)).

## PvP overlay allocations

The hitbox renderer skips empty visibility snapshots and target-only frames with no target. On 26.2 each vertex buffer slot reuses its full slice until the underlying buffer changes. The shield overlay stores the current entity ID as a primitive on the rendering thread.

Custom text keeps two immutable style merges per thread for the current font so alternating label and value colors can reuse both. Changing the font invalidates both entries. Icon fonts keep their own styles. Empty UI retirement queues skip iteration, and pending resources still release at the start of a frame. For a regression check, enable both hitbox modes, alternate targets, and compare render-thread allocation samples with custom HUD text visible. Keep these measurements separate from the factory-default release check.

## Baseline runs

Development machine: AMD Radeon RX 9070 XT, OpenGL, Windows 11, 28 CPU threads, Java 25. Window 854x480, GUI scale 2. Game settings: fps limit 120, vsync on, render distance 32. Each boot ran six 5-second benchmarks back to back in the saved singleplayer world.

| Boot | Runs 3 to 6, CPU mean | Runs 3 to 6, CPU p95 | Runs 1 and 2, CPU mean |
|---|---|---|---|
| Factory defaults | 0.148 to 0.179 ms | 0.176 to 0.236 ms | 0.309, 0.186 ms |
| Factory defaults, under JFR | 0.145 to 0.18 ms | up to 0.21 ms | higher while loading |
| The owner's dev config, more features on | 0.215 to 0.242 ms | 0.331 to 0.389 ms | 0.479, 0.295 ms |

Runs 1 and 2 are warm-up: chunks still load and the JIT has not compiled the hot paths yet. Their figures are recorded here, but the release check does not judge them.

Every run had no fills and no glass captures. The owner's config stays under the budget too, but the budget is defined for factory defaults.

## Release check

1. Back up `run/config/aurora.json`, `run/config/profiles/` and `run/options.txt`, then remove the first two so the boot starts from factory defaults.
2. Boot into the saved world:

   ```
   JAVA_TOOL_OPTIONS="-Daurora.diagnostics.log=true -Daurora.diagnostics.runs=6" \
     ./gradlew runClient --args='--quickPlaySingleplayer "New World"'
   ```

   Leave the game alone, with no screen open, until `[diagnostics] run 6 of 6` is in the log.
3. `python tools/overhead_check.py run/logs/latest.log`. It drops runs 1 and 2 and exits non-zero if any later run is over budget or was not measured in a world.
4. Restore the backup.

## Limits

- This machine cannot stand in for low-end hardware. Testers' reports show the same figures, and those decide how the defaults are set for weak machines (ADR 0005), not this release check.
- Only singleplayer was measured. On a busy server, more entities mean more work for the hitbox and entity-health paths.

## Optional open-screen measurements

The gameplay gate does not measure open Aurora screens. The disposable
[native probe](../tools/parity/README.md#screencache-measurements) separately
records first/warm/steady main and detail extraction times, frame intervals,
layer-cache allocations, upload payload and estimated CPU image backing bytes.
These elapsed timers can include waits and exclude deferred GUI rendering and
GPU time. They do not replace `Timed`/`AuroraCost`, establish a new release
budget, or prove GPU/FPS gains. See the
[bounded-cache audit](reports/2026-11-17-ui-cache-refinement.md) for paired
payload measurements and their limits.

## Minecraft 26.3 validation

The step 5 candidate passes the unchanged gate on native OpenGL and Vulkan,
with and without the pinned performance stack, plus Sodium + Iris on OpenGL.
Runs 3 through 6 are judged after exactly two warm-ups. Native entity sampling
now reuses bounded position records, and its pure core policy sorts the median
window only when samples change, once per frame. Per-frame easing is unchanged.
The automated benchmark waits for a world with no screen open before it starts.

OpenGL baseline: 0.141 to 0.154 ms mean, 0.175 to 0.219 ms p95. Vulkan baseline:
0.157 to 0.170 ms mean, 0.196 to 0.223 ms p95. All judged runs submit zero fills
and glass captures. See [step 5 acceptance](port/step-5.md) and the checked-in
[per-run evidence](releases/evidence/3.3.0-overhead.json). Earlier failing port
measurements remain in [MOD_MATRIX.md](MOD_MATRIX.md); the limit and warm-up
rule were not relaxed. These results describe this singleplayer fixture and
hardware, not every world or low-end machine.

## Full-parity validation

Step 5.5 ran the unchanged gate on every supported version and applicable
mod/backend row. That release required fourteen six-report boots, with
exactly two warm-ups each. The matrix runner stamps its runtime/build/pin inputs
before each boot; stale results cannot become current acceptance. The release
workflow verifies the complete evidence against its selected source before
publication. See [step 5.5 acceptance](port/step-5.5.md) and
[per-run evidence](releases/evidence/3.4.0-parity.json). A failure on one line
blocks the entire set; the original 26.3 port failures and preliminary parity
failure remain recorded separately.

## Settings and profile workloads

The release gate follows the [current matrix policy](MOD_MATRIX.md).
Measure settings latency separately with this opt-in test in PowerShell.

```powershell
$env:AURORA_SETTINGS_BENCHMARK = '1'
try {
    .\gradlew.bat :test --tests '*SettingsWorkloadBenchmark' --rerun --console=plain
    Get-Content build/minecraft-26.4.1/test-results/test/*SettingsWorkloadBenchmark.xml | Select-String '\[settings\]'
} finally {
    Remove-Item Env:AURORA_SETTINGS_BENCHMARK
}
```

The test warms up each scenario 12 times and measures 41 calls with 64 extra
HUD layouts. It drains both write queues between samples, outside the timer.
The burst includes ten edits and packet appends while a Pulsar fight offer
holds a Memory clip. The server scenario measures joining and leaving a
matching server profile, including pack replacement lookup and selection
among 201 available IDs. It simulates the network and stops before native
pack loading. Use the disposable [client probe](../tools/parity/README.md)
for actual reloads and UI measurements.

On the development workstation with Java 25 and the 26.4.1 test classpath,
a paired save with 1,000 waypoints took 4.391 ms median and 6.045 ms p95
before deferred encoding. The same workload with one shared snapshot took
0.043 ms median and 0.054 ms p95. The ten-edit burst went from 11.951 ms
median to 0.156 ms. At that stage, the server round trip took 6.952 ms median and
9.839 ms p95, including synchronous profile reads and application. These
samples describe calling-thread latency only. Disk completion, FPS and the
in-world budget require their own measurements.

The profile switch benchmark now times a matching join and disconnect twice.
It keeps the synchronous path as a reference. The asynchronous path counts
client time for both requests and both commits, and measures elapsed time
through the last commit separately. In a 41-sample run on the same workstation
with 1,000 waypoints and local history enabled, the synchronous round trip took
8.294 ms median and 11.267 ms p95. The asynchronous path occupied the client
for 0.661 ms median and 0.884 ms p95. Elapsed time was 8.674 ms median and
11.904 ms p95. The benefit is less time blocking the client. A real client
can also wait for the next tick to run a prepared commit.

A separate 26.4.1 OpenGL smoke test used a disposable single-player world.
With Memory and Pulsar enabled, the probe saved a clip and completed a
resource reload. After switching away and back and restarting, Crosshair
Size and Memory Clip Length retained the edited values. Both saved files
contained 40 waypoints and the same revision. The probe opened Crosshair,
Memory and Profiles at small and large viewport sizes. This exercise did
not include a public multiplayer server, third-party mods or Vulkan.

A second disposable 26.4.1 OpenGL check exercised the asynchronous switch
and restarted the game. The selected profile, favorite and edited Crosshair
Size survived. Restoring an older activation created a separate profile.
The Diagnostics trial rejected an idle-limited run, accepted a retest at
the trial cap and restored the original cap on Revert. The probe opened
General, Tools, Diagnostics and Memory, using 854×480 and 920×1340
viewports, both feature list preferences and opacity settings of 1.0 and
0.5 across the session. Two synthetic hit markers on a saved local clip
produced a 166-frame PNG export at 30 fps. This checks the export path,
without measuring live combat or network behavior.
