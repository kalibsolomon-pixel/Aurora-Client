# Pulsar analytics

Pulsar brings [Phenomena](https://github.com/kalibsolomon-pixel/Phenomena) into Aurora as an optional feature. The imported source is pinned at `0f01577a6ab8e475b7d106c7a107137ee074eb8a`. The upstream analytics, event model, recording formats and offline report viewer retain the `dev.phenomena` namespace. Aurora owns feature enablement, configuration, profiles, key bindings, native adapters and dashboard styling.

Pulsar ships **off**, classified as an information advantage because its measurements describe other players. Its feature card opens the dashboard directly: the dashboard is Pulsar's feature detail screen, and its Settings tab holds every Pulsar setting (an Aurora search hit on one opens the Settings section that holds it). K and `/pulsar` open the same window. Pulsar can be turned on from its Features card or from the dashboard's Overview. Capture runs while enabled even when the dashboard is closed. Disabling Pulsar finalizes an active recording as Interrupted and continues accepted background saves. Opening the dashboard while disabled allows inspection of local history.

## Dashboard and recording

Pulsar records three things: **reach**, **aim** (hitbox placement, hit accuracy and misses) and **jump resets**. Everything else it once derived (combos, dominance, weapon timing, critical hits, sprint resets, shield punish, health pacing, audio and chat feedback) was removed on 2026-12-06.

| Surface | Available workflows |
|---|---|
| Overview | Landing tab: capture status with the one action that applies (Turn on, Turn back on after a crash quarantine, Start or End recording); accuracy, average reach, within-target share and jump candidates over the chosen scope; accuracy and reach trends; the five newest recordings, each opening its History details |
| Reach | Within-target share, average, deviation, target error and maximum reach; histogram and per-weapon split |
| Aim | Accuracy, attempts, hits, misses, uncertain attacks and confirmed shield blocks; hitbox placement, aim grades and distance from the ideal point |
| Jump Resets | Attributed incoming hits classed by the nearest actual jump (same tick, within the window, outside it, none) and the experimental post-knockback speed comparison |
| History | Start/end manual recording, sort and outcome filters, accuracy/reach trend, selection, details, offline report, export and confirmed delete |
| Settings | Capture (recording, retention, server capture & diagnostics), Combat & thresholds (timeouts, correlation window, reach target and jump window), Appearance, Data & exports, Controls & reset |

Keys 1–6 select tabs; tabs share the row by label width. Tab navigates controls; arrow keys operate sliders, lists and tab peers; Enter activates; Page Up/Down and Home/End scroll. Escape and Done return to the invoking Aurora screen. Local command aliases `/phenomena` and `/kwm` remain available with the same recording and diagnostics subcommands. No additional network sends are introduced.

Automatic capture preserves the six upstream server adapters and their evidence rules: MCPvP, CatPvP, Minemen, PvPHQ, FishFFA and PvPLegacy. Unconfigured hosts use generic combat capture. There, a result can also be inferred from the last exchange, as vanilla credits a kill to the last attacker: your confirmed hit landing in the 3 s before the opponent dies or switches to spectator is an inferred win, and your switch to spectator is an inferred loss. A teleport of more than 16 blocks (within four ticks) that both players make within 1 s of each other, or that sends you back at full health, names whoever took the last hit in the previous 3 s as the loser. A lone teleport without healing (an ender pearl) and a lone opponent teleport (servers can hide other players' health) name no one. These inferences rank below every server message, including a third-party kill. A configured match requires its announcement; inactivity or a death never substitutes for it. Manual sessions continue across arena/world replacement and interruptions produce recoverable records. Fixture coverage does not establish fresh live-server acceptance on these Minecraft versions.

Accuracy remains confirmed hits divided by unique eligible attempts minus confirmed shield blocks. Uncertain attempts remain in the denominator. Reach and aim are client geometry. Reach is the distance from the eye to the point vanilla's tick attack pick hit, the same measurement as Reach Display, so in vanilla survival a hit never exceeds 3.0 blocks (servers and weapon attack-range components can change the range); frame-interpolated positions are never used, because each player's momentum over the leftover partial tick would add distance the game did not allow. Attacks made in creative (5.0-block range) are recorded with their true distance but kept out of every reach statistic. An empty swing sends no attack packet, so server evidence never confirms one, and a real attack in the same two-tick input replaces an empty swing as that input's measurement; an empty swing's miss distance therefore never becomes a hit's reach. Jump timing does not establish knockback cancellation. Results retain classification, evidence source and confidence independently. Historical missing data stays unavailable rather than becoming zero.

## Preferences, files and privacy

Aurora stores `pulsarEnabled`, `pulsarKey` (portable SDL key combo), and nested `pulsarSettings` in `config/aurora.json`. Profiles snapshot the nested settings independently. Reset restores the Pulsar prefix; controller references remain stable when a profile replaces the settings object. Unsupported nested schemas fall back safely. Invalid input in aurora.json is backed up before replacement; an imported profile's original fields remain recoverable.

Existing `phenomena/` recordings and exports are reused in place. Upstream `kwamster/` migration remains non-destructive. Standalone preferences are imported explicitly in Settings → Data & exports; import reads `config/phenomena.json`, falling back to `config/kwamster.json`, and preserves the input. Aurora's appearance, key and feature state remain under Aurora's controls.

| Data | Location relative to the game directory |
|---|---|
| Recordings | `phenomena/fights/` |
| Offline reports | `phenomena/exports/` |
| Manual recovery checkpoints | `phenomena/pending-sessions/` |
| Opt-in local diagnostics | `phenomena/diagnostics/` |
| Server compatibility inventory | `phenomena/server-compatibility.json` |

Nothing is uploaded. Export anonymization is on by default; local recordings retain their known opponent labels. Source-compatible recording and report formats allow standalone history to remain readable. Recovery is performed on the bounded storage worker, with the upstream 512 MiB individual-recording limit and a bounded startup pass. Additional preserved checkpoints can recover on a later startup.

The retired upstream HUD, summary popup and movement indicator remain absent. Aurora supplies the existing theme, font, roundness and window material; standalone palette/density/key settings do not create a second design system. The offline viewer (`report-viewer.html`, format version 8) stays self-contained and offline-only with strict CSP. It is one page: result, date, duration and headline accuracy, average reach and jump resets; then reach (mean, max, perfect-window share, hit and miss reach histogram), aim (accuracy and misses, placement, aim grades and the hitbox impact view) and jump resets (counts and the client-tick timeline), with a collapsed per-attack table. Manual-session reports keep the participant and exchange scope selector. The embedded payload carries only those values; the full recording is `report.json` beside it. Format 8 makes stored fights re-export once on the next startup.

## Engineering and verification

Pure analytics (`FightAnalytics`, `Aggregate`) and storage reside in core; native capture and fail-soft mixins reside in the adapters; dashboard/runtime glue is shared. Capture keeps only the observations those analytics read: attacks and empty swings, confirmed hits, shield sounds (a confirmed block leaves the accuracy denominator), incoming damage, actual jumps, server velocity and sampled motion (experimental jump-reset effect), deaths, removals, disconnects and announcements. Recordings written before the simplification still decode: retired event kinds and fields are kept or ignored, never rejected. The feature gate is checked fresh by every native hook. Tick callbacks use `Timed`; `ClientCapture` caches weapon keys, world IDs and player names to avoid per-tick allocations; `FightAnalytics.incoming` uses pre-extracted O(N) sweeps; `DataCache` indexes history by ID; and `AutoReports` streams receipt digests and reuses export digests without re-reading written files from disk. Disabled startup does not initialize storage. Shapes use Aurora's renderer, and texture retirement waits for a frame boundary.

See the integration report in `docs/reports/2026-11-14-pulsar-integration.md` for actual tests, screenshots, performance measurements and independent council results. Upstream source provenance is also recorded in THIRD_PARTY_NOTICES.md; its pinned repository contains no LICENSE file, so no upstream license is asserted here.
