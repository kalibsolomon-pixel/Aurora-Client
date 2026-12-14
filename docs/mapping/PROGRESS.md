# Unified mapping overhaul — progress

Started 2026-10-19 at `fdc1ba5` on `codex/performance-initiative-ii`.
Working branch: `codex/unified-mapping`. No push, merge or publication.

Protected: existing `run/` data, benchmark evidence, two pre-existing untracked
CPERF notes, Frame Pacer, Reflex, JVM/Launcher policies, glass renderer, Hitreg core.
Starting status and file inventory are alongside this document.

## Audit and architecture

Retain ChunkCapturer, versioned WMR regions, primitive RegionCache LRU,
OverviewCache LOD, HUD placement and shared Aurora widgets. Client thread owns
terrain access/images/textures; a serial worker owns disk operations.

Map marker textures expire after 120 unused frames, even if both maps stay
closed. At frame start the cache releases expired entries in order of last
use. If it fills during drawing, entries used that frame remain protected
and removed textures are freed at the next frame boundary.

Confirmed defects/limitations:

- Minimap duplicates live column analysis on render, and its cache is optional.
- Archive browsing replaces the live capture context.
- Load queues are cleared on switch but old worker callbacks can repopulate them.
- Region images use uninitialized allocation despite promising transparency.
- Lossy sanitized identities can collide; SP display names do not identify saves.
- IO work/results are unbounded and dirty is cleared before save success.
- Waypoints have no stable ID, visibility/group/description/navigation or draw cap.
- Minimap yaw-zero arrow points north although Minecraft yaw zero is south.

Plan: one live capture context plus one optional read-only archive context, shared
cached terrain for both maps, identity directories hashed from authoritative save
path/server address, conservative recoverable legacy import, generation/lifetime
safe async loads, bounded request/result/upload work, shared waypoint filtering
and selection, Aurora-native editor/manager improvements, targeted tests and
disposable Java 21/Sodium runtime acceptance. No new library is needed.

## Validation log

- Baseline automated suite started before production edits.
- Native baseline/final fixtures will be separate copied worlds/configurations.
- Runtime measurements must distinguish component work from whole-game frame time.
- Native visual/runtime acceptance and performance comparisons remain pending.

## Implementation checkpoint

Shared engine, hashed save/server identity, separate archive contexts, unique
texture lifetimes, bounded disk/load/upload work, pending-save context reuse,
failure backoff, dirty eviction protection and modded-dimension index implemented.
Minimap is now a shared-data presentation with one cached masked terrain/border
blit, bounded motion updates and tick-cached entity/waypoint overlays. Circular
borders reuse their antialiased spans over fresh terrain until geometry or border
opacity changes. Switching to a square or releasing the image drops the spans.
Added waypoint IDs, description/group/style/visibility, bounded shared selection and
navigation; transactional two-page editor; searchable/sortable/dimension/group
filtered manager with viewport-bounded control caches. World map has eased
cursor-anchored zoom, coordinate navigation, LOD, marker picking, settings links.
Legacy import is explicit, copy-only, merges only previously unexplored chunks
and preserves original files; repeated waypoint imports are idempotent. Settings
reset no longer clears stored waypoint data. Old cache-choice field remains
readable for config compatibility; shared data is now authoritative.

562 tests passed at the latest checkpoint. New tests exercise format round-trips,
malformed/legacy payloads, copy-only migration, cache pressure, identity collision
resistance, map transforms and 10,000-waypoint selection. Reference and initial
candidate native stress workloads exited normally. Candidate minimap visually
inspected. Initial candidate precedes final lifecycle fixes and is diagnostic,
not final acceptance. Dedicated native acceptance driver is under validation.
Raw logs/worlds remain under new `Temp/aurora-mapping-*` roots.

### Evidence corrections and refinement

Initial baseline-01/candidate-01 and acceptance-01/02 launch templates retained
the previous performance initiative's reference classpath. Those runs are excluded
from candidate/overhaul evidence; initial visual assessment was premature. Fixture
preparation now normalizes classpaths AND JVM classpath groups and hashes frozen
runtime files. acceptance-03 loaded verified current classes and passed through
resource reload/GUI checks, then its driver re-entered during Minecraft's nested
disconnect rendering. The driver now guards reentrancy; its failed run is retained.

reference-02 exited normally but reported no-op fill setup failures in an already
populated copied scene; it is excluded from performance comparisons. A separate
mapping performance workload now resets only its disposable scene before setup.
Original performance tools/evidence are unchanged. acceptance-04 is exercising
the corrected final workflow, including map-created waypoints, far LOD and panning.

Runtime visual refinement added overlap-free HUD/map labels, a separate default
16-beam budget, no waypoint overlays behind screens, full Delete labels, center-first
tile requests and empty-overview fast resolution. Giant viewports constrain zoom
to bounded residency instead of drawing blank cropped edges. Tests/build pass.

## Preserved at desktop-input interruption

The owner stopped Computer Use with physical Escape during performance foreground
selection. No further desktop input was issued. Do not mark the initiative fully
accepted: foreground matched performance and loopback multiplayer remain pending.

- acceptance-04: 19/19 native checks, normal exit, 270.45 seconds; map creation,
  editing, 10,002 markers, far overview/pan, archive/live isolation, portals,
  toggles, resource reload, GUI scale 3 at 1280x720 and scale 4 at 1600x1000,
  disconnect/reconnect. Selected real GPU screenshots are under `screenshots/`.
- Same game directory, separate final-code process: 3/3 relaunch checks and normal
  exit, 140.61 seconds. Edited waypoint, large collection and terrain survived.
- Native desktop observations: brief M press opened map; right-click opened new
  editor; text entry and Save worked. Queued mapping actions fixed missed taps.
- Near-camera beam fade corrected the observed full-screen wall when standing
  inside an opaque double-sided marker. Labels avoid overlap; UI overlays no
  longer draw waypoint labels/beams behind screens.
- reference-03 completed but **all measured frames lacked focus**, activating
  native 10 FPS throttling. Excluded from foreground performance conclusions.
- final-02 timed candidate was already launched before the interruption; it has
  an automatic bounded stop. Its raw results must be reviewed before use and are
  excluded from comparison here. No foreground focus or FPS gain is claimed.
- 565 tests and normal builds pass. A final Java 21 rerun is recorded separately.

Raw fixture roots: `Temp/aurora-mapping-acceptance-04`, `...reference-03`,
`...final-02`. Earlier failed/stale roots are retained. Final runtime manifests
freeze client classes/resources; probes are opt-in and absent from ordinary jars.
`Temp/aurora-mapping-multiplayer-01` and `...server-01` are prepared, not run.
Use the final frozen runtime override when resuming that MP fixture; copy-only
SP data has already been supplied to verify world isolation.

## Resumed acceptance (2026-10-19)

The owner explicitly resumed the work. Foreground reference-04 and final-03 both
exited normally with zero invalid-focus frames. Identical copied input manifests
and identical performance probe hashes were verified. The paired results and
whole-recording JFR summaries are in performance-results.json. No whole-game FPS
improvement is claimed. Neither gameplay phase had a >50 ms interval. Mixed small
P99 differences and modestly increased RSS are recorded rather than hidden.

Loopback multiplayer-01 with final frozen production classes passed 7/7 checks:
server-address identity, SP waypoint isolation, captured terrain, new-marker
navigation selection, reconnect identity/waypoint/terrain. Its map was inspected
visually and copied to screenshots/. Vanilla server-02 stopped normally with all
dimensions saved. Initial server-01 was excluded before any client test because
its flat-world fixture omitted layer settings; its closed stdin also prevented a
console stop, so only that exact disposable server process was terminated.

Extended-01 is now visiting forty genuine client-observed region centers with an
eight-region cache, then browsing far LOD and reconnecting. No synthetic map pixels
are seeded. Its config/profile cache override was set to eight after preparation;
the original input manifest predates that explicit override. Future fixture
preparation supports --cache-regions 8 so the manifest includes it directly.
Final durable-pixel verification and documentation completion follow this run.

## Completed bounded acceptance

Extended-01 passed 6/6 native assertions and exited normally after 219.01 seconds.
It created 41 partially observed region files with 1,540 stamped chunks. Independent
post-exit verification matched all 40 recorded ABGR pixels and chunk stamps;
43,327,693 decoded bytes / 172,203 compressed bytes. No invented terrain was seeded.
Peak full tiles=8, in-flight loads=8, overview entries=390, full textures=2,
overview textures=42. The larger-map and overview screenshots were inspected and
preserved. Catch-up warnings during rapid native terrain generation are retained;
this is functional pressure evidence, not a traversal FPS claim.

Native assertions total 35 (19 SP + 3 relaunch + 7 MP + 6 extended). Foreground
matched performance, loopback MP and cache-pressure/persistence are no longer
pending. The final report supersedes the earlier interrupted status. Hardware,
public-authenticated-server and multi-hour limitations remain explicitly stated.

Final Java 21 ordinary test/build succeeded with tasks up to date; existing XML
results confirm 565 tests, zero failures/errors/skips. Frozen final native classes
and resources exactly match current build hashes. Production jar contains no
research/ or mappingprobe/ classes. All selected screenshot hashes verified.
Protected pacing/Reflex/Hitreg/glass/Launcher/build-policy files have no diff.
No unexpected deletions; original run/ and the two original untracked notes remain
untouched. All final clients exited normally and the corrected server stopped
normally. No push, merge, publication or original-instance installation occurred.

Acceptance evidence/tooling checkpoint: `d082494`. Final documentation follows in its own local commit.
